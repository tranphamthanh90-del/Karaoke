package com.example.karaokeyoutube

import android.annotation.SuppressLint
import android.app.UiModeManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognizerIntent
import android.text.Html
import android.text.TextUtils
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.regex.Pattern

class MainActivity : AppCompatActivity() {

    companion object {
        private const val APP_VERSION = "2.0"
        private const val DEFAULT_AUTHOR = "Trần Phạm Thành"

        private const val PREFS_NAME = "karaoke_youtube_prefs"
        private const val PREF_FAV_KEY = "favorites_json"
        private const val PREF_AUTHOR_KEY = "app_author_name"
        private const val PREF_PLAYER_MODE = "player_mode"
        private const val PREF_ORIENTATION_MODE = "orientation_mode"
        private const val PREF_AUTO_KARAOKE = "auto_karaoke_suffix"
        private const val PREF_AUTO_NEXT = "auto_next_song"
        private const val PREF_KEEP_SCREEN_ON = "keep_screen_on"
        private const val PREF_YOUTUBE_API_KEY = "youtube_api_key"

        private const val PLAYER_MODE_DIRECT = "direct"
        private const val PLAYER_MODE_IFRAME = "iframe"

        private const val ORIENTATION_AUTO = "auto"
        private const val ORIENTATION_LANDSCAPE = "landscape"
        private const val ORIENTATION_PORTRAIT = "portrait"
    }

    data class KaraokeSong(
        val videoId: String,
        val title: String,
        val channel: String,
        val duration: String = "",
        val isPriority: Boolean = false,
        val queueId: String = UUID.randomUUID().toString()
    ) {
        val thumbnailUrl: String
            get() = "https://i.ytimg.com/vi/$videoId/mqdefault.jpg"

        fun toJson(): JSONObject = JSONObject().apply {
            put("videoId", videoId)
            put("title", title)
            put("channel", channel)
            put("duration", duration)
            put("thumbnail", thumbnailUrl)
            put("isPriority", isPriority)
            put("queueId", queueId)
        }

        companion object {
            fun fromJson(obj: JSONObject): KaraokeSong = KaraokeSong(
                videoId = obj.optString("videoId", ""),
                title = obj.optString("title", "Không rõ tiêu đề"),
                channel = obj.optString("channel", "YouTube"),
                duration = obj.optString("duration", ""),
                isPriority = obj.optBoolean("isPriority", false),
                queueId = obj.optString("queueId", UUID.randomUUID().toString())
            )
        }
    }

    private enum class ActiveTab { SEARCH, QUEUE, FAVORITES }

    private object YouTubeSearchHelper {
        private val urlPattern = Pattern.compile(
            "(?:youtu\\.be/|youtube\\.com/(?:watch\\?.*v=|embed/|shorts/|live/))([A-Za-z0-9_-]{11})"
        )
        private val idPattern = Pattern.compile("^[A-Za-z0-9_-]{11}$")

        fun extractVideoId(input: String): String? {
            val text = input.trim()
            if (idPattern.matcher(text).matches()) return text
            val matcher = urlPattern.matcher(text)
            return if (matcher.find()) matcher.group(1) else null
        }

        private fun readStreamText(conn: HttpURLConnection): String {
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            if (stream == null) return ""
            BufferedInputStream(stream).use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                    val len = input.read(buf)
                    if (len <= 0) break
                    out.write(buf, 0, len)
                }
                return out.toString("UTF-8")
            }
        }

        private fun decodeHtml(input: String): String {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                Html.fromHtml(input, Html.FROM_HTML_MODE_LEGACY).toString()
            } else {
                @Suppress("DEPRECATION")
                Html.fromHtml(input).toString()
            }
        }

        fun fetchOEmbed(videoId: String): KaraokeSong {
            val fallback = KaraokeSong(
                videoId = videoId,
                title = "Karaoke YouTube ($videoId)",
                channel = "YouTube"
            )
            return try {
                val target = URLEncoder.encode("https://www.youtube.com/watch?v=$videoId", "UTF-8")
                val conn = (URL("https://www.youtube.com/oembed?url=$target&format=json").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 7000
                    readTimeout = 7000
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                }
                val code = conn.responseCode
                val body = readStreamText(conn)
                conn.disconnect()
                if (code !in 200..299 || body.isBlank()) return fallback
                val json = JSONObject(body)
                KaraokeSong(
                    videoId = videoId,
                    title = json.optString("title", fallback.title).ifBlank { fallback.title },
                    channel = json.optString("author_name", "YouTube").ifBlank { "YouTube" }
                )
            } catch (_: Exception) {
                fallback
            }
        }

        fun searchKaraoke(rawQuery: String, apiKey: String, autoKaraoke: Boolean): List<KaraokeSong> {
            val trimmed = rawQuery.trim()
            if (trimmed.isEmpty()) return emptyList()

            val directId = extractVideoId(trimmed)
            if (directId != null) {
                return listOf(fetchOEmbed(directId))
            }

            val finalQuery = if (autoKaraoke && !trimmed.contains("karaoke", ignoreCase = true)) {
                "$trimmed karaoke"
            } else {
                trimmed
            }

            val hasCustomKey = apiKey.isNotBlank() && apiKey != "DAN_YOUTUBE_API_KEY_CUA_BAN_VAO_DAY"
            if (hasCustomKey) {
                try {
                    val apiResults = searchViaDataApi(finalQuery, apiKey)
                    if (apiResults.isNotEmpty()) return apiResults
                } catch (_: Exception) {
                    // Fallback to direct YouTube search below
                }
            }
            return searchDirectYouTube(finalQuery)
        }

        private fun searchViaDataApi(finalQuery: String, apiKey: String): List<KaraokeSong> {
            val encodedQuery = URLEncoder.encode(finalQuery, "UTF-8")
            val endpoint = "https://www.googleapis.com/youtube/v3/search" +
                "?part=snippet&type=video&videoEmbeddable=true&maxResults=15" +
                "&q=$encodedQuery&key=${URLEncoder.encode(apiKey, "UTF-8")}"

            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
            }
            val code = conn.responseCode
            val body = readStreamText(conn)
            conn.disconnect()
            if (code !in 200..299) {
                throw IllegalStateException("YouTube API HTTP $code")
            }

            val items = JSONObject(body).optJSONArray("items") ?: JSONArray()
            val out = mutableListOf<KaraokeSong>()
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val vid = item.optJSONObject("id")?.optString("videoId").orEmpty()
                if (vid.isBlank()) continue
                val snippet = item.optJSONObject("snippet") ?: continue
                out.add(
                    KaraokeSong(
                        videoId = vid,
                        title = decodeHtml(snippet.optString("title", "Không rõ tiêu đề")),
                        channel = decodeHtml(snippet.optString("channelTitle", "YouTube"))
                    )
                )
            }
            return out
        }

        private fun searchDirectYouTube(finalQuery: String): List<KaraokeSong> {
            val encoded = URLEncoder.encode(finalQuery, "UTF-8")
            val endpoint = "https://www.youtube.com/results?search_query=$encoded&hl=vi&gl=VN"
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 9000
                readTimeout = 9000
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
                )
                setRequestProperty("Accept-Language", "vi-VN,vi;q=0.9,en;q=0.8")
            }
            val code = conn.responseCode
            val html = readStreamText(conn)
            conn.disconnect()
            if (code !in 200..299 || html.isBlank()) return emptyList()

            val jsonText = extractYtInitialDataJson(html) ?: return emptyList()
            val root = JSONObject(jsonText)
            val results = mutableListOf<KaraokeSong>()
            val seen = HashSet<String>()
            collectVideoRenderers(root, results, seen)
            return results
        }

        private fun extractYtInitialDataJson(html: String): String? {
            val markers = listOf(
                "var ytInitialData = ",
                "window[\"ytInitialData\"] = ",
                "ytInitialData = "
            )
            for (marker in markers) {
                val idx = html.indexOf(marker)
                if (idx == -1) continue
                val start = idx + marker.length
                var depth = 0
                var inString = false
                var escaped = false
                for (i in start until html.length) {
                    val c = html[i]
                    if (inString) {
                        if (escaped) {
                            escaped = false
                        } else if (c == '\\') {
                            escaped = true
                        } else if (c == '"') {
                            inString = false
                        }
                        continue
                    }
                    when (c) {
                        '"' -> inString = true
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) {
                                return html.substring(start, i + 1)
                            }
                        }
                    }
                }
            }
            return null
        }

        private fun collectVideoRenderers(
            node: Any?,
            out: MutableList<KaraokeSong>,
            seen: MutableSet<String>
        ) {
            if (node == null || out.size >= 18) return
            when (node) {
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        collectVideoRenderers(node.opt(i), out, seen)
                        if (out.size >= 18) return
                    }
                }
                is JSONObject -> {
                    val vr = node.optJSONObject("videoRenderer")
                    if (vr != null) {
                        val videoId = vr.optString("videoId", "")
                        if (idPattern.matcher(videoId).matches() && !seen.contains(videoId)) {
                            val titleObj = vr.optJSONObject("title")
                            val titleRuns = titleObj?.optJSONArray("runs")
                            val title = buildString {
                                if (titleRuns != null) {
                                    for (i in 0 until titleRuns.length()) {
                                        append(titleRuns.optJSONObject(i)?.optString("text", "").orEmpty())
                                    }
                                } else {
                                    append(titleObj?.optString("simpleText", "").orEmpty())
                                }
                            }.trim()

                            val ownerRuns = vr.optJSONObject("ownerText")?.optJSONArray("runs")
                                ?: vr.optJSONObject("longBylineText")?.optJSONArray("runs")
                            val channel = ownerRuns?.optJSONObject(0)?.optString("text", "YouTube")
                                ?.ifBlank { "YouTube" } ?: "YouTube"
                            val duration = vr.optJSONObject("lengthText")?.optString("simpleText", "").orEmpty()

                            if (title.isNotEmpty() && duration.isNotEmpty()) {
                                seen.add(videoId)
                                out.add(
                                    KaraokeSong(
                                        videoId = videoId,
                                        title = title,
                                        channel = channel,
                                        duration = duration
                                    )
                                )
                            }
                        }
                        return
                    }

                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val child = node.opt(key)
                        if (child is JSONObject || child is JSONArray) {
                            collectVideoRenderers(child, out, seen)
                            if (out.size >= 18) return
                        }
                    }
                }
            }
        }
    }

    // --- App Settings State ---
    private var authorName: String = DEFAULT_AUTHOR
    private var playerMode: String = PLAYER_MODE_DIRECT
    private var autoKaraokeSuffix: Boolean = true
    private var autoNextSong: Boolean = true
    private var keepScreenOn: Boolean = true
    private var youtubeApiKey: String = ""

    // --- Runtime Player & Queue State ---
    private val stateLock = Any()
    private val executor: ExecutorService = Executors.newCachedThreadPool()
    private val thumbnailExecutor: ExecutorService = Executors.newFixedThreadPool(4)
    private lateinit var thumbnailCache: LruCache<String, Bitmap>

    private var currentSong: KaraokeSong? = null
    private var isPlaying = false
    private var activeVideoLoadedInDirectMode = false
    private var iframeHtmlLoaded = false
    private var lastAutoEndedQueueId: String? = null

    private val queue = mutableListOf<KaraokeSong>()
    private val searchResults = mutableListOf<KaraokeSong>()
    private val favorites = mutableListOf<KaraokeSong>()
    private var activeTab = ActiveTab.SEARCH

    private var remoteServerSocket: ServerSocket? = null
    private var remotePort = 8088
    @Volatile
    private var remoteServerRunning = false

    // --- Views ---
    private lateinit var rootContainer: FrameLayout
    private lateinit var mainContentLayout: LinearLayout
    private lateinit var bodyContainer: LinearLayout
    private lateinit var stagePane: LinearLayout
    private lateinit var consolePane: LinearLayout
    private lateinit var fullscreenContainer: FrameLayout
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private var orientationMode: String = ORIENTATION_AUTO
    private var theaterMode: Boolean = false

    private lateinit var authorSubtitleView: TextView
    private lateinit var rotateBtn: Button
    private lateinit var theaterBtn: Button
    private lateinit var playerWebView: WebView
    private lateinit var nowPlayingTitleView: TextView
    private lateinit var nowPlayingSubView: TextView
    private lateinit var playPauseBtn: Button
    private lateinit var nextBtn: Button
    private lateinit var searchInput: EditText
    private lateinit var tabSearchBtn: Button
    private lateinit var tabQueueBtn: Button
    private lateinit var tabFavBtn: Button
    private lateinit var statusTextView: TextView
    private lateinit var songListView: ListView
    private lateinit var songAdapter: SongListAdapter

    private val voiceLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()?.trim().orEmpty()
            if (spoken.isNotEmpty()) {
                searchInput.setText(spoken)
                performSearch(spoken)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val maxMemKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
        val cacheKb = (maxMemKb / 10).coerceIn(4096, 24576)
        thumbnailCache = object : LruCache<String, Bitmap>(cacheKb) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
        }

        loadSettings()
        applyKeepScreenOnFlag()
        applyOrientationSetting()
        loadFavorites()
        buildUi()
        applyResponsiveLayout(isCurrentlyLandscape())
        setupBackHandler()
        startWifiRemoteServer()

        performSearch("nhạc trẻ karaoke beat chuẩn")
    }

    private fun isTelevisionDevice(): Boolean {
        val uiModeManager = getSystemService(UI_MODE_SERVICE) as? UiModeManager
        return uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }

    private fun isCurrentlyLandscape(): Boolean {
        return resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
            resources.displayMetrics.widthPixels > resources.displayMetrics.heightPixels
    }

    private fun applyOrientationSetting() {
        requestedOrientation = when (orientationMode) {
            ORIENTATION_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            ORIENTATION_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        }
    }

    private fun toggleOrientationMode() {
        val currentlyLand = isCurrentlyLandscape()
        orientationMode = if (currentlyLand) ORIENTATION_PORTRAIT else ORIENTATION_LANDSCAPE
        if (orientationMode == ORIENTATION_PORTRAIT) {
            theaterMode = false
        }
        saveSettings()
        applyOrientationSetting()
        applyResponsiveLayout(orientationMode == ORIENTATION_LANDSCAPE)
        val msg = if (orientationMode == ORIENTATION_LANDSCAPE) {
            "Đã chuyển chế độ Quay ngang (Android Box / TV)"
        } else {
            "Đã chuyển chế độ Quay dọc (Điện thoại)"
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun toggleTheaterMode() {
        theaterMode = !theaterMode
        if (theaterMode && !isCurrentlyLandscape()) {
            orientationMode = ORIENTATION_LANDSCAPE
            saveSettings()
            applyOrientationSetting()
        }
        applyResponsiveLayout(isCurrentlyLandscape() || orientationMode == ORIENTATION_LANDSCAPE)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val land = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (!land) {
            theaterMode = false
        }
        applyResponsiveLayout(land)
    }

    private fun applyResponsiveLayout(isLandscape: Boolean) {
        if (!::bodyContainer.isInitialized) return
        val metrics = resources.displayMetrics
        val widthPx = metrics.widthPixels

        if (isLandscape) {
            bodyContainer.orientation = LinearLayout.HORIZONTAL
            if (theaterMode) {
                consolePane.visibility = View.GONE
                stagePane.layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    1f
                )
            } else {
                consolePane.visibility = View.VISIBLE
                stagePane.layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    1.38f
                )
                consolePane.layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    1f
                )
            }
            playerWebView.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            rotateBtn.text = "Quay dọc"
            theaterBtn.visibility = View.VISIBLE
            theaterBtn.text = if (theaterMode) "Hiện bài hát" else "Phóng to TV"
        } else {
            bodyContainer.orientation = LinearLayout.VERTICAL
            consolePane.visibility = View.VISIBLE
            stagePane.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            consolePane.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            val portraitHeight = (widthPx * 9 / 16).coerceAtLeast(dp(200))
            playerWebView.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                portraitHeight
            )
            rotateBtn.text = "Quay ngang"
            theaterBtn.visibility = View.GONE
        }
        bodyContainer.requestLayout()
    }

    private fun loadSettings() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        authorName = prefs.getString(PREF_AUTHOR_KEY, DEFAULT_AUTHOR)?.trim()
            .orEmpty().ifEmpty { DEFAULT_AUTHOR }
        playerMode = prefs.getString(PREF_PLAYER_MODE, PLAYER_MODE_DIRECT) ?: PLAYER_MODE_DIRECT
        val defaultOrientation = if (isTelevisionDevice()) ORIENTATION_LANDSCAPE else ORIENTATION_AUTO
        orientationMode = prefs.getString(PREF_ORIENTATION_MODE, defaultOrientation) ?: defaultOrientation
        autoKaraokeSuffix = prefs.getBoolean(PREF_AUTO_KARAOKE, true)
        autoNextSong = prefs.getBoolean(PREF_AUTO_NEXT, true)
        keepScreenOn = prefs.getBoolean(PREF_KEEP_SCREEN_ON, true)
        youtubeApiKey = prefs.getString(PREF_YOUTUBE_API_KEY, "")?.trim().orEmpty()
    }

    private fun saveSettings() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putString(PREF_AUTHOR_KEY, authorName)
            .putString(PREF_PLAYER_MODE, playerMode)
            .putString(PREF_ORIENTATION_MODE, orientationMode)
            .putBoolean(PREF_AUTO_KARAOKE, autoKaraokeSuffix)
            .putBoolean(PREF_AUTO_NEXT, autoNextSong)
            .putBoolean(PREF_KEEP_SCREEN_ON, keepScreenOn)
            .putString(PREF_YOUTUBE_API_KEY, youtubeApiKey)
            .apply()
    }

    private fun applyKeepScreenOnFlag() {
        if (keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private fun roundedBg(fillHex: String, radiusDp: Int = 10, strokeHex: String? = null, strokeWidthDp: Int = 1): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) {
                setStroke(dp(strokeWidthDp), Color.parseColor(strokeHex))
            }
        }
    }

    private fun focusableButtonBg(fillHex: String, radiusDp: Int = 9): StateListDrawable {
        return StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_focused),
                roundedBg(fillHex, radiusDp, "#FBBF24", 2)
            )
            addState(
                intArrayOf(),
                roundedBg(fillHex, radiusDp)
            )
        }
    }

    private fun makeActionButton(
        text: String,
        bgHex: String,
        textHex: String = "#F4F5F7",
        horizontalPadDp: Int = 11
    ): Button {
        return Button(this).apply {
            this.text = text
            isAllCaps = false
            isFocusable = true
            setTextColor(Color.parseColor(textHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            background = focusableButtonBg(bgHex, 9)
            minHeight = dp(36)
            minimumHeight = dp(36)
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(horizontalPadDp), dp(5), dp(horizontalPadDp), dp(5))
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildUi() {
        rootContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0B0D12"))
        }

        mainContentLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B0D12"))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        ViewCompat.setOnApplyWindowInsetsListener(mainContentLayout) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        // 1. Header Bar with Author & Version 2.0 + Rotate (Android Box) + Settings + Remote Wi-Fi
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(6))
        }

        val brandBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        }
        val brandTitle = TextView(this).apply {
            text = "Karaoke YouTube"
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        authorSubtitleView = TextView(this).apply {
            text = "v$APP_VERSION · Tác giả: $authorName"
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        brandBlock.addView(brandTitle)
        brandBlock.addView(authorSubtitleView)

        rotateBtn = makeActionButton("Quay ngang", "#1A202E", "#FBBF24", 9).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(5) }
            setOnClickListener { toggleOrientationMode() }
        }
        val settingsBtn = makeActionButton("Cài đặt", "#1A202E", "#E5E7EB", 9).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(5) }
            setOnClickListener { showSettingsDialog() }
        }
        val remoteBtn = makeActionButton("Remote", "#F59E0B", "#0B0D12", 10).apply {
            setOnClickListener { showRemoteInfoDialog() }
        }

        topBar.addView(brandBlock)
        topBar.addView(rotateBtn)
        topBar.addView(settingsBtn)
        topBar.addView(remoteBtn)
        mainContentLayout.addView(topBar)

        // Responsive Body Container (Vertical on Phone Portrait, 2-Column Split on Android Box / Landscape)
        bodyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        stagePane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B0D12"))
        }
        consolePane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F1219"))
        }
        bodyContainer.addView(stagePane)
        bodyContainer.addView(consolePane)
        mainContentLayout.addView(bodyContainer)

        // 2. YouTube WebView Stage (Exact 16:9 ratio + Hardware Layer for crisp video decoding)
        val screenWidth = resources.displayMetrics.widthPixels
        val playerHeight = (screenWidth * 9 / 16).coerceAtLeast(dp(200))
        playerWebView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, playerHeight)
            setBackgroundColor(Color.BLACK)
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            settings.userAgentString =
                "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            addJavascriptInterface(PlayerJsBridge(), "AndroidBridge")
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val uri = request?.url ?: return false
                    val scheme = uri.scheme?.lowercase().orEmpty()
                    if (scheme != "http" && scheme != "https") {
                        // Block intent:// or vnd.youtube:// jumps out of app
                        return true
                    }
                    val host = uri.host?.lowercase().orEmpty()
                    val isAllowed = host.endsWith("youtube.com") ||
                        host.endsWith("youtu.be") ||
                        host.endsWith("google.com") ||
                        host.endsWith("googlevideo.com") ||
                        host.endsWith("ytimg.com") ||
                        host == "com.example.karaokeyoutube"
                    return !isAllowed
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (url != null && url.contains("youtube.com/watch")) {
                        val activeQueueId = synchronized(stateLock) { currentSong?.queueId.orEmpty() }
                        injectDirectYouTubeController(activeQueueId)
                    }
                }

                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    super.doUpdateVisitedHistory(view, url, isReload)
                    if (url != null && url.contains("youtube.com/watch")) {
                        val activeQueueId = synchronized(stateLock) { currentSong?.queueId.orEmpty() }
                        injectDirectYouTubeController(activeQueueId)
                    }
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun getDefaultVideoPoster(): Bitmap {
                    return Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).apply {
                        eraseColor(Color.BLACK)
                    }
                }

                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                    if (view == null) return
                    customView?.let { fullscreenContainer.removeView(it) }
                    customView = view
                    customViewCallback = callback
                    fullscreenContainer.addView(
                        view,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    )
                    fullscreenContainer.visibility = View.VISIBLE
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                }

                override fun onHideCustomView() {
                    exitVideoFullscreen()
                }
            }
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(playerWebView, true)
        stagePane.addView(playerWebView)

        // 3. Now Playing & Transport Controls
        val controlBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#13161E"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        nowPlayingTitleView = TextView(this).apply {
            text = "Chưa phát bài hát nào"
            setTextColor(Color.parseColor("#FFFFFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        nowPlayingSubView = TextView(this).apply {
            text = "Chọn bài hát bên dưới hoặc tìm theo tên / giọng nói / link YouTube"
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        controlBar.addView(nowPlayingTitleView)
        controlBar.addView(nowPlayingSubView)

        val transportRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        playPauseBtn = makeActionButton("Phát / Dừng", "#F59E0B", "#0B0D12", 11).apply {
            setOnClickListener { togglePlayback() }
        }
        val unmuteBtn = makeActionButton("Bật tiếng", "#1E2433", "#FBBF24", 10).apply {
            setOnClickListener { unmutePlayback() }
        }
        val replayBtn = makeActionButton("Hát lại", "#1E2433", "#E5E7EB", 10).apply {
            setOnClickListener { replayCurrentSong() }
        }
        nextBtn = makeActionButton("Qua bài (0)", "#1E2433", "#E5E7EB", 10).apply {
            setOnClickListener { playNextFromQueue() }
        }
        theaterBtn = makeActionButton("Phóng to TV", "#1E2433", "#93C5FD", 10).apply {
            visibility = View.GONE
            setOnClickListener { toggleTheaterMode() }
        }
        val clearBtn = makeActionButton("Xóa chờ", "#2A1B22", "#FDA4AF", 9).apply {
            setOnClickListener { clearQueue() }
        }

        val btnMargin = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(6) }

        transportRow.addView(playPauseBtn, LinearLayout.LayoutParams(btnMargin))
        transportRow.addView(unmuteBtn, LinearLayout.LayoutParams(btnMargin))
        transportRow.addView(replayBtn, LinearLayout.LayoutParams(btnMargin))
        transportRow.addView(nextBtn, LinearLayout.LayoutParams(btnMargin))
        transportRow.addView(theaterBtn, LinearLayout.LayoutParams(btnMargin))
        transportRow.addView(clearBtn)
        val transportScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(transportRow)
        }
        controlBar.addView(transportScroll)
        stagePane.addView(controlBar)

        // 4. Search Bar + Voice Search (Inside consolePane)
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(6))
        }
        searchInput = EditText(this).apply {
            hint = "Nhập tên bài hát hoặc dán link YouTube..."
            setHintTextColor(Color.parseColor("#6B7280"))
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = roundedBg("#13161E", 10, "#2A3040")
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                marginEnd = dp(8)
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    performSearch(text.toString())
                    hideKeyboard()
                    true
                } else {
                    false
                }
            }
        }
        val voiceBtn = makeActionButton("Mic", "#1E2433", "#F59E0B", 12).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { startVoiceSearch() }
        }
        val searchBtn = makeActionButton("Tìm", "#F59E0B", "#0B0D12", 14).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44))
            setOnClickListener {
                performSearch(searchInput.text.toString())
                hideKeyboard()
            }
        }
        searchRow.addView(searchInput)
        searchRow.addView(voiceBtn)
        searchRow.addView(searchBtn)
        consolePane.addView(searchRow)

        // 5. Tabs Row
        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(4), dp(12), dp(6))
        }
        val tabParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
            marginEnd = dp(6)
        }
        tabSearchBtn = makeActionButton("Tìm kiếm", "#F59E0B", "#0B0D12", 8).apply {
            layoutParams = LinearLayout.LayoutParams(tabParams)
            setOnClickListener { switchTab(ActiveTab.SEARCH) }
        }
        tabQueueBtn = makeActionButton("Hàng chờ (0)", "#151923", "#9CA3AF", 8).apply {
            layoutParams = LinearLayout.LayoutParams(tabParams)
            setOnClickListener { switchTab(ActiveTab.QUEUE) }
        }
        tabFavBtn = makeActionButton("Yêu thích (${favorites.size})", "#151923", "#9CA3AF", 8).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
            setOnClickListener { switchTab(ActiveTab.FAVORITES) }
        }
        tabsRow.addView(tabSearchBtn)
        tabsRow.addView(tabQueueBtn)
        tabsRow.addView(tabFavBtn)
        consolePane.addView(tabsRow)

        // 6. Status line
        statusTextView = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(14), dp(2), dp(14), dp(4))
            visibility = View.GONE
        }
        consolePane.addView(statusTextView)

        // 7. Song ListView (with Thumbnail Images)
        songAdapter = SongListAdapter()
        songListView = ListView(this).apply {
            adapter = songAdapter
            divider = GradientDrawable().apply {
                setColor(Color.parseColor("#1D2230"))
                setSize(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            }
            dividerHeight = dp(1)
            setPadding(dp(8), 0, dp(8), dp(12))
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        consolePane.addView(songListView)

        fullscreenContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        rootContainer.addView(mainContentLayout)
        rootContainer.addView(fullscreenContainer)
        setContentView(rootContainer)
    }

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (customView != null) {
                    exitVideoFullscreen()
                } else if (theaterMode) {
                    theaterMode = false
                    applyResponsiveLayout(isCurrentlyLandscape())
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun exitVideoFullscreen() {
        customView?.let { fullscreenContainer.removeView(it) }
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        fullscreenContainer.visibility = View.GONE
        applyOrientationSetting()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
    }

    private fun startVoiceSearch() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Nói tên bài hát Karaoke...")
        }
        try {
            voiceLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "Thiết bị chưa hỗ trợ nhận diện giọng nói.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun switchTab(tab: ActiveTab) {
        activeTab = tab
        refreshUi()
    }

    private fun performSearch(rawQuery: String) {
        val q = rawQuery.trim()
        if (q.isEmpty()) return

        activeTab = ActiveTab.SEARCH
        statusTextView.text = "Đang tìm bài Karaoke cho \"$q\"..."
        statusTextView.visibility = View.VISIBLE
        refreshUi()

        val apiKeySnapshot = youtubeApiKey
        val autoSuffixSnapshot = autoKaraokeSuffix

        executor.execute {
            val found = try {
                YouTubeSearchHelper.searchKaraoke(q, apiKeySnapshot, autoSuffixSnapshot)
            } catch (_: Exception) {
                emptyList()
            }
            runOnUiThread {
                synchronized(stateLock) {
                    searchResults.clear()
                    searchResults.addAll(found)
                }
                if (found.isEmpty()) {
                    statusTextView.text = "Không tìm thấy kết quả. Bạn có thể dán trực tiếp link YouTube."
                    statusTextView.visibility = View.VISIBLE
                } else {
                    statusTextView.visibility = View.GONE
                }
                refreshUi()
            }
        }
    }

    private fun playSongNow(song: KaraokeSong) {
        val item = if (song.queueId.isBlank()) song.copy(queueId = UUID.randomUUID().toString()) else song
        synchronized(stateLock) {
            queue.removeAll { it.queueId == item.queueId }
            currentSong = item
            isPlaying = true
            lastAutoEndedQueueId = null
        }
        runOnUiThread {
            loadVideoIntoPlayer(item.videoId, forceDirect = false)
            refreshUi()
        }
    }

    private fun enqueueSong(song: KaraokeSong, priority: Boolean) {
        var shouldStartNow = false
        val item = song.copy(
            queueId = UUID.randomUUID().toString(),
            isPriority = priority
        )
        synchronized(stateLock) {
            if (currentSong == null) {
                currentSong = item
                isPlaying = true
                lastAutoEndedQueueId = null
                shouldStartNow = true
            } else if (priority) {
                var idx = 0
                while (idx < queue.size && queue[idx].isPriority) {
                    idx++
                }
                queue.add(idx, item)
            } else {
                queue.add(item)
            }
        }
        runOnUiThread {
            if (shouldStartNow) {
                loadVideoIntoPlayer(item.videoId, forceDirect = false)
                Toast.makeText(this, "Đang phát: ${item.title}", Toast.LENGTH_SHORT).show()
            } else {
                val msg = if (priority) "Đã ưu tiên: ${item.title}" else "Đã thêm hàng chờ: ${item.title}"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
            refreshUi()
        }
    }

    private fun moveQueueItemToTop(queueId: String) {
        synchronized(stateLock) {
            val idx = queue.indexOfFirst { it.queueId == queueId }
            if (idx > 0) {
                val item = queue.removeAt(idx).copy(isPriority = true)
                queue.add(0, item)
            }
        }
        runOnUiThread { refreshUi() }
    }

    private fun removeFromQueue(queueId: String) {
        synchronized(stateLock) {
            queue.removeAll { it.queueId == queueId }
        }
        runOnUiThread { refreshUi() }
    }

    private fun clearQueue() {
        synchronized(stateLock) {
            queue.clear()
        }
        runOnUiThread {
            Toast.makeText(this, "Đã xóa toàn bộ hàng chờ", Toast.LENGTH_SHORT).show()
            refreshUi()
        }
    }

    private fun playNextFromQueue() {
        val nextSong: KaraokeSong? = synchronized(stateLock) {
            if (queue.isNotEmpty()) {
                val picked = queue.removeAt(0)
                currentSong = picked
                isPlaying = true
                lastAutoEndedQueueId = null
                picked
            } else {
                currentSong = null
                isPlaying = false
                lastAutoEndedQueueId = null
                null
            }
        }
        runOnUiThread {
            if (nextSong != null) {
                loadVideoIntoPlayer(nextSong.videoId, forceDirect = false)
            } else {
                playerWebView.evaluateJavascript("if (window.stopKaraoke) window.stopKaraoke();", null)
                Toast.makeText(this, "Đã hết bài trong hàng chờ", Toast.LENGTH_SHORT).show()
            }
            refreshUi()
        }
    }

    private fun togglePlayback() {
        runOnUiThread {
            playerWebView.evaluateJavascript("if (window.toggleKaraoke) window.toggleKaraoke();", null)
        }
    }

    private fun unmutePlayback() {
        runOnUiThread {
            playerWebView.evaluateJavascript("if (window.unmuteKaraoke) window.unmuteKaraoke(true);", null)
        }
    }

    private fun replayCurrentSong() {
        runOnUiThread {
            playerWebView.evaluateJavascript("if (window.replayKaraoke) window.replayKaraoke();", null)
        }
    }

    private fun dispatchTrustedWebViewTap(xRatio: Float, yRatio: Float) {
        val w = playerWebView.width
        val h = playerWebView.height
        if (w <= 0 || h <= 0) return
        val x = (xRatio.coerceIn(0.02f, 0.98f)) * w
        val y = (yRatio.coerceIn(0.02f, 0.98f)) * h
        val downTime = SystemClock.uptimeMillis()
        val downEvent = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
        val upEvent = MotionEvent.obtain(downTime, downTime + 45, MotionEvent.ACTION_UP, x, y, 0)
        playerWebView.dispatchTouchEvent(downEvent)
        playerWebView.dispatchTouchEvent(upEvent)
        downEvent.recycle()
        upEvent.recycle()
    }

    /**
     * Loads a YouTube video using either:
     * 1) Direct Mobile YouTube player (m.youtube.com/watch?v=...) — avoids Error 152-4 and preserves native video surface.
     * 2) Fixed IFrame Embed player (with valid app origin https://com.example.karaokeyoutube) + auto-fallback to Direct mode on Error 152/153/150/101.
     */
    private fun loadVideoIntoPlayer(videoId: String, forceDirect: Boolean) {
        val safeId = videoId.replace(Regex("[^A-Za-z0-9_-]"), "")
        if (safeId.isBlank()) return

        val useDirect = forceDirect || playerMode == PLAYER_MODE_DIRECT
        if (useDirect) {
            activeVideoLoadedInDirectMode = true
            iframeHtmlLoaded = false
            playerWebView.loadUrl("https://m.youtube.com/watch?v=$safeId")
        } else {
            activeVideoLoadedInDirectMode = false
            if (!iframeHtmlLoaded) {
                iframeHtmlLoaded = true
                val html = buildYouTubeIframeHtml(safeId)
                playerWebView.loadDataWithBaseURL(
                    "https://com.example.karaokeyoutube",
                    html,
                    "text/html",
                    "UTF-8",
                    null
                )
            } else {
                playerWebView.evaluateJavascript(
                    "if (window.loadKaraokeVideo) window.loadKaraokeVideo('$safeId');",
                    null
                )
            }
        }
    }

    private fun injectDirectYouTubeController(queueId: String) {
        val safeQid = queueId.replace("'", "")
        val script = """
            (function() {
              try {
                var oldStyle = document.getElementById('karaoke-stage-css');
                if (oldStyle) oldStyle.remove();
                var st = document.createElement('style');
                st.id = 'karaoke-stage-css';
                st.textContent =
                  'html, body { margin:0 !important; padding:0 !important; background:#000 !important; overflow:hidden !important; } ' +
                  'ytm-mobile-topbar-renderer, .mobile-topbar-header, #header-bar, ytm-app-header, ' +
                  'ytm-pivot-bar-renderer, ytm-open-app-button-renderer, ytm-mealbar-promo-renderer, ' +
                  'ytm-promoted-sparkles-web-renderer, ytm-watch-metadata, .watch-below-the-player, ' +
                  'ytm-item-section-renderer, ytm-engagement-panel-section-list-renderer, .ytm-autonav-bar { display:none !important; } ' +
                  '#app, .page-container, ytm-watch { margin-top:0 !important; padding-top:0 !important; top:0 !important; } ' +
                  '#player-container-id { top:0 !important; margin-top:0 !important; padding-top:0 !important; }';
                document.head.appendChild(st);
                window.scrollTo(0, 0);

                window.__karaokeQid = '$safeQid';
                window.__karaokeEndedSent = false;
                window.__karaokeUnmuteTaps = 0;

                window.unmuteKaraoke = function(allowTap) {
                  try {
                    var mp = document.getElementById('movie_player');
                    if (mp && typeof mp.unMute === 'function') {
                      mp.unMute();
                      if (typeof mp.setVolume === 'function') mp.setVolume(100);
                    }
                    var v = document.querySelector('video');
                    if (v) {
                      v.muted = false;
                      v.volume = 1.0;
                    }
                    var btn = document.querySelector('.ytp-unmute, button.ytp-unmute, .ytm-mute-button, [aria-label*="Bật tiếng"], [aria-label*="bật tiếng"], [aria-label*="Unmute"], [aria-label*="unmute"]');
                    if (btn) {
                      var r = btn.getBoundingClientRect();
                      if (r.width > 4 && r.height > 4) {
                        btn.click();
                        if (allowTap && window.innerWidth > 0 && window.innerHeight > 0) {
                          var rx = (r.left + r.width / 2) / window.innerWidth;
                          var ry = (r.top + r.height / 2) / window.innerHeight;
                          AndroidBridge.tapWebView(rx, ry);
                        }
                      }
                    }
                  } catch (e) {}
                };

                window.toggleKaraoke = function() {
                  var v = document.querySelector('video');
                  if (!v) return;
                  if (v.paused) {
                    v.muted = false;
                    v.volume = 1.0;
                    v.play().catch(function(){});
                  } else {
                    v.pause();
                  }
                };
                window.replayKaraoke = function() {
                  var v = document.querySelector('video');
                  if (!v) return;
                  v.currentTime = 0;
                  v.muted = false;
                  v.volume = 1.0;
                  v.play().catch(function(){});
                };
                window.stopKaraoke = function() {
                  var v = document.querySelector('video');
                  if (v) v.pause();
                };

                if (window.__karaokeWatcher) clearInterval(window.__karaokeWatcher);
                var autoPlayAttempts = 0;
                window.__karaokeWatcher = setInterval(function() {
                  window.scrollTo(0, 0);

                  var skipBtn = document.querySelector('.ytp-skip-ad-button, .ytp-ad-skip-button, .ytp-ad-skip-button-modern');
                  if (skipBtn) { try { skipBtn.click(); } catch(e) {} }

                  // Auto-unmute whenever YouTube displays the "Nhấn để bật tiếng" overlay or mutes the video
                  var unmuteOverlay = document.querySelector('.ytp-unmute, button.ytp-unmute');
                  if (unmuteOverlay) {
                    var rect = unmuteOverlay.getBoundingClientRect();
                    if (rect.width > 4 && rect.height > 4 && window.__karaokeUnmuteTaps < 3) {
                      window.__karaokeUnmuteTaps++;
                      window.unmuteKaraoke(true);
                    }
                  }

                  var v = document.querySelector('video');
                  if (!v) return;
                  var isAd = !!document.querySelector('.ad-showing, .ad-interrupting');

                  if (v.muted && !isAd) {
                    v.muted = false;
                    v.volume = 1.0;
                    var mp = document.getElementById('movie_player');
                    if (mp && typeof mp.unMute === 'function') {
                      try { mp.unMute(); mp.setVolume(100); } catch(e) {}
                    }
                  }

                  if (!v.dataset.karaokeHooked) {
                    v.dataset.karaokeHooked = '1';
                    v.addEventListener('play', function() { AndroidBridge.onStateChanged(true); });
                    v.addEventListener('pause', function() { AndroidBridge.onStateChanged(false); });
                    v.addEventListener('ended', function() {
                      var adNow = !!document.querySelector('.ad-showing, .ad-interrupting');
                      if (!adNow && !window.__karaokeEndedSent) {
                        window.__karaokeEndedSent = true;
                        AndroidBridge.onVideoEnded(window.__karaokeQid || '');
                      }
                    });
                  }

                  if (autoPlayAttempts < 6 && v.paused && !isAd) {
                    autoPlayAttempts++;
                    v.muted = false;
                    v.volume = 1.0;
                    v.play().catch(function(){});
                  }
                }, 450);
              } catch (err) {}
            })();
        """.trimIndent()
        playerWebView.evaluateJavascript(script, null)
    }

    private fun buildYouTubeIframeHtml(initialVideoId: String): String {
        val currentQid = synchronized(stateLock) { currentSong?.queueId.orEmpty().replace("'", "") }
        return """
            <!doctype html>
            <html>
            <head>
              <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0">
              <meta name="referrer" content="strict-origin-when-cross-origin">
              <style>
                html, body { margin: 0; padding: 0; width: 100%; height: 100%; background: #07090D; overflow: hidden; }
                #player { width: 100%; height: 100%; }
              </style>
            </head>
            <body>
              <div id="player"></div>
              <script src="https://www.youtube.com/iframe_api"></script>
              <script>
                var player = null;
                var pendingVideoId = '$initialVideoId';
                var activeQid = '$currentQid';
                function onYouTubeIframeAPIReady() {
                  player = new YT.Player('player', {
                    width: '100%',
                    height: '100%',
                    videoId: pendingVideoId,
                    playerVars: {
                      autoplay: 1,
                      playsinline: 1,
                      enablejsapi: 1,
                      origin: 'https://com.example.karaokeyoutube',
                      widget_referrer: 'https://com.example.karaokeyoutube',
                      rel: 0,
                      modestbranding: 1,
                      fs: 1
                    },
                    events: {
                      onReady: function(e) { e.target.playVideo(); },
                      onStateChange: function(e) {
                        if (e.data === YT.PlayerState.PLAYING) {
                          AndroidBridge.onStateChanged(true);
                        } else if (e.data === YT.PlayerState.PAUSED) {
                          AndroidBridge.onStateChanged(false);
                        } else if (e.data === YT.PlayerState.ENDED) {
                          AndroidBridge.onVideoEnded(activeQid);
                        }
                      },
                      onError: function(e) {
                        AndroidBridge.onPlayerError(e.data);
                      }
                    }
                  });
                }
                window.loadKaraokeVideo = function(vid) {
                  pendingVideoId = vid;
                  if (player && player.loadVideoById) {
                    player.loadVideoById(vid);
                  }
                };
                window.toggleKaraoke = function() {
                  if (!player || !player.getPlayerState) return;
                  if (player.getPlayerState() === YT.PlayerState.PLAYING) {
                    player.pauseVideo();
                  } else {
                    if (player.unMute) player.unMute();
                    if (player.setVolume) player.setVolume(100);
                    player.playVideo();
                  }
                };
                window.unmuteKaraoke = function() {
                  if (!player) return;
                  if (player.unMute) player.unMute();
                  if (player.setVolume) player.setVolume(100);
                };
                window.replayKaraoke = function() {
                  if (!player || !player.seekTo) return;
                  player.seekTo(0, true);
                  player.playVideo();
                };
                window.stopKaraoke = function() {
                  if (player && player.stopVideo) player.stopVideo();
                };
              </script>
            </body>
            </html>
        """.trimIndent()
    }

    inner class PlayerJsBridge {
        @JavascriptInterface
        fun onVideoEnded(endedQueueId: String) {
            if (!autoNextSong) return
            val shouldAdvance: Boolean
            synchronized(stateLock) {
                val curId = currentSong?.queueId
                if (curId != null && (endedQueueId.isBlank() || endedQueueId == curId) && lastAutoEndedQueueId != curId) {
                    lastAutoEndedQueueId = curId
                    shouldAdvance = true
                } else {
                    shouldAdvance = false
                }
            }
            if (shouldAdvance) {
                playNextFromQueue()
            }
        }

        @JavascriptInterface
        fun onStateChanged(playing: Boolean) {
            synchronized(stateLock) {
                isPlaying = playing
            }
            runOnUiThread { refreshUi() }
        }

        @JavascriptInterface
        fun tapWebView(xRatio: Float, yRatio: Float) {
            runOnUiThread {
                dispatchTrustedWebViewTap(xRatio, yRatio)
            }
        }

        @JavascriptInterface
        fun onPlayerError(code: Int) {
            val fallbackVideoId = synchronized(stateLock) { currentSong?.videoId }
            runOnUiThread {
                if (!activeVideoLoadedInDirectMode && !fallbackVideoId.isNullOrBlank()) {
                    Toast.makeText(
                        this@MainActivity,
                        "Tự động chuyển sang trình phát YouTube trực tiếp để tránh lỗi $code...",
                        Toast.LENGTH_SHORT
                    ).show()
                    loadVideoIntoPlayer(fallbackVideoId, forceDirect = true)
                } else {
                    Toast.makeText(
                        this@MainActivity,
                        "Không phát được video (mã $code). Hãy chọn bài khác.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    // --- Settings Dialog (v1.1) ---

    private fun showSettingsDialog() {
        val scroll = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(10))
            setBackgroundColor(Color.parseColor("#13161E"))
        }
        scroll.addView(container)

        fun addSectionLabel(text: String, topMarginDp: Int = 12) {
            val tv = TextView(this).apply {
                this.text = text
                setTextColor(Color.parseColor("#F59E0B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(topMarginDp), 0, dp(4))
            }
            container.addView(tv)
        }

        val infoText = TextView(this).apply {
            text = "Karaoke YouTube · Phiên bản $APP_VERSION\nTác giả: $authorName"
            setTextColor(Color.parseColor("#E5E7EB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBg("#0B0D12", 10, "#252B3B")
        }
        container.addView(infoText)

        addSectionLabel("Tên tác giả / Chủ phòng hát")
        val authorInput = EditText(this).apply {
            setText(authorName)
            hint = "Nhập tên tác giả..."
            setHintTextColor(Color.parseColor("#6B7280"))
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = roundedBg("#0B0D12", 8, "#2A3040")
            setPadding(dp(10), dp(8), dp(10), dp(8))
            isSingleLine = true
        }
        container.addView(authorInput)

        addSectionLabel("Chế độ xoay màn hình (Điện thoại / Android Box)")
        val orientGroup = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
        }
        val rbOrientAuto = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Tự động xoay theo thiết bị"
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        val rbOrientLand = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Luôn quay ngang (Khuyên dùng cho Android Box / TV)"
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        val rbOrientPort = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Luôn quay dọc (Điện thoại)"
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        orientGroup.addView(rbOrientAuto)
        orientGroup.addView(rbOrientLand)
        orientGroup.addView(rbOrientPort)
        orientGroup.check(
            when (orientationMode) {
                ORIENTATION_LANDSCAPE -> rbOrientLand.id
                ORIENTATION_PORTRAIT -> rbOrientPort.id
                else -> rbOrientAuto.id
            }
        )
        container.addView(orientGroup)

        addSectionLabel("Chế độ phát video YouTube")
        val modeGroup = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
        }
        val rbDirect = RadioButton(this).apply {
            id = View.generateViewId()
            text = "YouTube trực tiếp (Chống lỗi 152 - Khuyên dùng)"
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        val rbIframe = RadioButton(this).apply {
            id = View.generateViewId()
            text = "IFrame nhúng (Tự chuyển trực tiếp khi gặp lỗi 152)"
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        modeGroup.addView(rbDirect)
        modeGroup.addView(rbIframe)
        modeGroup.check(if (playerMode == PLAYER_MODE_IFRAME) rbIframe.id else rbDirect.id)
        container.addView(modeGroup)

        addSectionLabel("Tùy chọn hát Karaoke")
        val cbAutoKaraoke = CheckBox(this).apply {
            text = "Tự thêm chữ \"karaoke\" khi tìm kiếm"
            isChecked = autoKaraokeSuffix
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        val cbAutoNext = CheckBox(this).apply {
            text = "Tự động chuyển bài tiếp theo khi hát xong"
            isChecked = autoNextSong
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        val cbKeepScreen = CheckBox(this).apply {
            text = "Giữ màn hình luôn sáng khi hát"
            isChecked = keepScreenOn
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        container.addView(cbAutoKaraoke)
        container.addView(cbAutoNext)
        container.addView(cbKeepScreen)

        addSectionLabel("YouTube Data API v3 Key (Tùy chọn)")
        val apiKeyInput = EditText(this).apply {
            setText(youtubeApiKey)
            hint = "Để trống để tìm trực tiếp không cần Key"
            setHintTextColor(Color.parseColor("#6B7280"))
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = roundedBg("#0B0D12", 8, "#2A3040")
            setPadding(dp(10), dp(8), dp(10), dp(8))
            isSingleLine = true
        }
        container.addView(apiKeyInput)

        val clearFavBtn = makeActionButton("Xóa toàn bộ bài Yêu thích", "#2A1B22", "#FDA4AF", 12).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
            setOnClickListener {
                synchronized(stateLock) {
                    favorites.clear()
                    saveFavoritesLocked()
                }
                refreshUi()
                Toast.makeText(this@MainActivity, "Đã xóa toàn bộ danh sách Yêu thích", Toast.LENGTH_SHORT).show()
            }
        }
        container.addView(clearFavBtn)

        AlertDialog.Builder(this)
            .setTitle("Cài đặt ứng dụng (v$APP_VERSION)")
            .setView(scroll)
            .setPositiveButton("Lưu cài đặt") { _, _ ->
                val newAuthor = authorInput.text.toString().trim().ifEmpty { DEFAULT_AUTHOR }
                val newOrient = when (orientGroup.checkedRadioButtonId) {
                    rbOrientLand.id -> ORIENTATION_LANDSCAPE
                    rbOrientPort.id -> ORIENTATION_PORTRAIT
                    else -> ORIENTATION_AUTO
                }
                val newMode = if (modeGroup.checkedRadioButtonId == rbIframe.id) {
                    PLAYER_MODE_IFRAME
                } else {
                    PLAYER_MODE_DIRECT
                }
                val modeChanged = newMode != playerMode

                authorName = newAuthor
                orientationMode = newOrient
                if (orientationMode == ORIENTATION_PORTRAIT) {
                    theaterMode = false
                }
                playerMode = newMode
                autoKaraokeSuffix = cbAutoKaraoke.isChecked
                autoNextSong = cbAutoNext.isChecked
                keepScreenOn = cbKeepScreen.isChecked
                youtubeApiKey = apiKeyInput.text.toString().trim()

                saveSettings()
                applyKeepScreenOnFlag()
                applyOrientationSetting()
                applyResponsiveLayout(
                    if (orientationMode == ORIENTATION_LANDSCAPE) true
                    else if (orientationMode == ORIENTATION_PORTRAIT) false
                    else isCurrentlyLandscape()
                )
                authorSubtitleView.text = "v$APP_VERSION · Tác giả: $authorName"

                if (modeChanged) {
                    val curVid = synchronized(stateLock) { currentSong?.videoId }
                    if (!curVid.isNullOrBlank()) {
                        loadVideoIntoPlayer(curVid, forceDirect = false)
                    }
                }
                Toast.makeText(this, "Đã lưu cài đặt v$APP_VERSION", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    // --- Favorites Storage ---

    private fun isFavorite(videoId: String): Boolean {
        synchronized(stateLock) {
            return favorites.any { it.videoId == videoId }
        }
    }

    private fun toggleFavorite(song: KaraokeSong) {
        val added: Boolean
        synchronized(stateLock) {
            val idx = favorites.indexOfFirst { it.videoId == song.videoId }
            if (idx >= 0) {
                favorites.removeAt(idx)
                added = false
            } else {
                favorites.add(0, song.copy(isPriority = false))
                added = true
            }
            saveFavoritesLocked()
        }
        runOnUiThread {
            Toast.makeText(
                this,
                if (added) "Đã lưu vào Yêu thích" else "Đã bỏ khỏi Yêu thích",
                Toast.LENGTH_SHORT
            ).show()
            refreshUi()
        }
    }

    private fun loadFavorites() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val raw = prefs.getString(PREF_FAV_KEY, "[]") ?: "[]"
        try {
            val arr = JSONArray(raw)
            synchronized(stateLock) {
                favorites.clear()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val song = KaraokeSong.fromJson(obj)
                    if (song.videoId.isNotBlank()) {
                        favorites.add(song)
                    }
                }
            }
        } catch (_: Exception) {
            // Ignore malformed storage
        }
    }

    private fun saveFavoritesLocked() {
        val arr = JSONArray()
        for (song in favorites) {
            arr.put(song.toJson())
        }
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putString(PREF_FAV_KEY, arr.toString())
            .apply()
    }

    private fun refreshUi() {
        val cur: KaraokeSong?
        val playing: Boolean
        val queueSize: Int
        val nextTitle: String?
        val favSize: Int
        val displayItems: List<KaraokeSong>

        synchronized(stateLock) {
            cur = currentSong
            playing = isPlaying
            queueSize = queue.size
            nextTitle = queue.firstOrNull()?.title
            favSize = favorites.size
            displayItems = when (activeTab) {
                ActiveTab.SEARCH -> searchResults.toList()
                ActiveTab.QUEUE -> queue.toList()
                ActiveTab.FAVORITES -> favorites.toList()
            }
        }

        authorSubtitleView.text = "v$APP_VERSION · Tác giả: $authorName"
        nowPlayingTitleView.text = cur?.title ?: "Chưa phát bài hát nào"
        nowPlayingSubView.text = when {
            cur != null && nextTitle != null -> "${cur.channel} · Tiếp theo: $nextTitle"
            cur != null -> cur.channel
            else -> "Chọn bài hát bên dưới hoặc tìm theo tên / giọng nói / link YouTube"
        }
        playPauseBtn.text = if (playing) "Tạm dừng" else "Phát"
        nextBtn.text = "Qua bài ($queueSize)"

        styleTabButton(tabSearchBtn, activeTab == ActiveTab.SEARCH, "Tìm kiếm")
        styleTabButton(tabQueueBtn, activeTab == ActiveTab.QUEUE, "Hàng chờ ($queueSize)")
        styleTabButton(tabFavBtn, activeTab == ActiveTab.FAVORITES, "Yêu thích ($favSize)")

        songAdapter.submit(displayItems, activeTab)
    }

    private fun styleTabButton(button: Button, selected: Boolean, label: String) {
        button.text = label
        if (selected) {
            button.background = focusableButtonBg("#F59E0B", 10)
            button.setTextColor(Color.parseColor("#0B0D12"))
        } else {
            button.background = focusableButtonBg("#151923", 10)
            button.setTextColor(Color.parseColor("#9CA3AF"))
        }
    }

    // --- Async Thumbnail Loader with LruCache ---

    private fun loadThumbnailInto(imageView: ImageView, song: KaraokeSong) {
        val key = song.videoId
        imageView.tag = key
        val cached = thumbnailCache.get(key)
        if (cached != null) {
            imageView.setImageBitmap(cached)
            return
        }
        imageView.setImageDrawable(null)
        thumbnailExecutor.execute {
            val bmp = try {
                val conn = (URL(song.thumbnailUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 6000
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                }
                val stream = conn.inputStream
                val decoded = BitmapFactory.decodeStream(stream)
                stream.close()
                conn.disconnect()
                decoded
            } catch (_: Exception) {
                null
            }
            if (bmp != null) {
                thumbnailCache.put(key, bmp)
                runOnUiThread {
                    if (imageView.tag == key) {
                        imageView.setImageBitmap(bmp)
                    }
                }
            }
        }
    }

    private inner class SongListAdapter : BaseAdapter() {
        private var items: List<KaraokeSong> = emptyList()
        private var mode: ActiveTab = ActiveTab.SEARCH

        fun submit(newItems: List<KaraokeSong>, newMode: ActiveTab) {
            items = newItems
            mode = newMode
            notifyDataSetChanged()
        }

        override fun getCount(): Int = items.size
        override fun getItem(position: Int): KaraokeSong = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val song = items[position]
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(10), dp(8), dp(10))
                setBackgroundColor(Color.parseColor("#0B0D12"))
            }

            // Top section: Thumbnail Image + Title & Channel Metadata
            val topInfoRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val thumbView = ImageView(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(112), dp(63)).apply {
                    marginEnd = dp(10)
                }
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = roundedBg("#161B26", 8, "#252B3B")
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, dp(8).toFloat())
                    }
                }
                setOnClickListener { playSongNow(song) }
            }
            loadThumbnailInto(thumbView, song)

            val textCol = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }

            val titlePrefix = if (mode == ActiveTab.QUEUE) "${position + 1}. " else ""
            val titleView = TextView(this@MainActivity).apply {
                text = titlePrefix + song.title
                setTextColor(Color.parseColor("#F4F5F7"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setOnClickListener { playSongNow(song) }
            }

            val metaParts = mutableListOf(song.channel)
            if (song.duration.isNotBlank()) metaParts.add(song.duration)
            if (mode == ActiveTab.QUEUE && song.isPriority) metaParts.add("Ưu tiên")
            val metaView = TextView(this@MainActivity).apply {
                text = metaParts.joinToString(" · ")
                setTextColor(
                    if (mode == ActiveTab.QUEUE && song.isPriority) Color.parseColor("#FBBF24")
                    else Color.parseColor("#9CA3AF")
                )
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(4), 0, 0)
            }

            textCol.addView(titleView)
            textCol.addView(metaView)

            topInfoRow.addView(thumbView)
            topInfoRow.addView(textCol)

            // Bottom section: KTV Action Buttons
            val actionsRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, 0)
            }
            val actionMargin = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }

            if (mode == ActiveTab.QUEUE) {
                val playNowBtn = makeActionButton("Hát ngay", "#F59E0B", "#0B0D12", 12).apply {
                    setOnClickListener { playSongNow(song) }
                }
                actionsRow.addView(playNowBtn, LinearLayout.LayoutParams(actionMargin))
                if (position > 0) {
                    val topBtn = makeActionButton("Đẩy lên đầu", "#1E2433", "#FBBF24", 12).apply {
                        setOnClickListener { moveQueueItemToTop(song.queueId) }
                    }
                    actionsRow.addView(topBtn, LinearLayout.LayoutParams(actionMargin))
                }
                val delBtn = makeActionButton("Xóa", "#2A1B22", "#FDA4AF", 12).apply {
                    setOnClickListener { removeFromQueue(song.queueId) }
                }
                actionsRow.addView(delBtn)
            } else {
                val playBtn = makeActionButton("Hát ngay", "#F59E0B", "#0B0D12", 11).apply {
                    setOnClickListener { playSongNow(song) }
                }
                val prioBtn = makeActionButton("Ưu tiên", "#2B2111", "#FBBF24", 11).apply {
                    setOnClickListener { enqueueSong(song, true) }
                }
                val addBtn = makeActionButton("+ Chờ", "#1E2433", "#F4F5F7", 11).apply {
                    setOnClickListener { enqueueSong(song, false) }
                }
                val favSelected = isFavorite(song.videoId)
                val favBtn = makeActionButton(
                    if (favSelected) "Đã thích" else "Thích",
                    if (favSelected) "#3B1724" else "#161B26",
                    if (favSelected) "#FDA4AF" else "#9CA3AF",
                    10
                ).apply {
                    setOnClickListener { toggleFavorite(song) }
                }
                actionsRow.addView(playBtn, LinearLayout.LayoutParams(actionMargin))
                actionsRow.addView(prioBtn, LinearLayout.LayoutParams(actionMargin))
                actionsRow.addView(addBtn, LinearLayout.LayoutParams(actionMargin))
                actionsRow.addView(favBtn)
            }

            row.addView(topInfoRow)
            row.addView(actionsRow)
            return row
        }
    }

    // --- Built-in Wi-Fi Remote HTTP Server ---

    private fun getLocalIpAddress(): String {
        try {
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            for (ni in interfaces) {
                if (!ni.isUp || ni.isLoopback) continue
                for (addr in Collections.list(ni.inetAddresses)) {
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        val ip = addr.hostAddress
                        if (!ip.isNullOrBlank()) return ip
                    }
                }
            }
        } catch (_: Exception) {
            // Fallback below
        }
        return "127.0.0.1"
    }

    private fun showRemoteInfoDialog() {
        val url = "http://${getLocalIpAddress()}:$remotePort"
        AlertDialog.Builder(this)
            .setTitle("Remote Karaoke qua Wi-Fi")
            .setMessage(
                "Kết nối điện thoại khác cùng mạng Wi-Fi, sau đó mở trình duyệt và truy cập địa chỉ:\n\n$url\n\nBạn có thể tìm bài có hình ảnh, bấm Ưu tiên, Qua bài và Tạm dừng từ xa."
            )
            .setPositiveButton("Sao chép link") { _, _ ->
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Karaoke Remote URL", url))
                Toast.makeText(this, "Đã sao chép: $url", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun startWifiRemoteServer() {
        if (remoteServerRunning) return
        remoteServerRunning = true
        executor.execute {
            val ports = listOf(8088, 8089, 8090)
            var server: ServerSocket? = null
            for (p in ports) {
                try {
                    server = ServerSocket(p)
                    remotePort = p
                    break
                } catch (_: Exception) {
                    // Try next port
                }
            }
            remoteServerSocket = server
            if (server == null) {
                remoteServerRunning = false
                return@execute
            }

            while (remoteServerRunning && !server.isClosed) {
                try {
                    val client = server.accept()
                    executor.execute { handleRemoteClient(client) }
                } catch (_: Exception) {
                    if (!remoteServerRunning) break
                }
            }
        }
    }

    private fun handleRemoteClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 10000
            val reader = s.getInputStream().bufferedReader(StandardCharsets.UTF_8)
            val requestLine = reader.readLine() ?: return
            var contentLength = 0
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                }
            }
            val parts = requestLine.split(" ")
            val fullTarget = parts.getOrNull(1) ?: "/"
            val path = fullTarget.substringBefore("?")
            val queryParams = parseQueryParams(fullTarget.substringAfter("?", ""))

            val body = if (contentLength > 0) {
                val chars = CharArray(contentLength.coerceAtMost(65536))
                val read = reader.read(chars)
                if (read > 0) String(chars, 0, read) else ""
            } else {
                ""
            }

            val out = s.getOutputStream()
            when (path) {
                "/" -> writeHttpResponse(out, 200, "text/html; charset=utf-8", buildRemoteWebUiHtml())
                "/api/state" -> writeHttpResponse(out, 200, "application/json; charset=utf-8", buildStateJson())
                "/api/search" -> {
                    val q = queryParams["q"].orEmpty()
                    val found = try {
                        YouTubeSearchHelper.searchKaraoke(q, youtubeApiKey, autoKaraokeSuffix)
                    } catch (_: Exception) {
                        emptyList()
                    }
                    val arr = JSONArray()
                    found.forEach { arr.put(it.toJson()) }
                    val resp = JSONObject().put("results", arr).toString()
                    writeHttpResponse(out, 200, "application/json; charset=utf-8", resp)
                }
                "/api/add" -> {
                    val json = runCatching { JSONObject(body) }.getOrNull()
                    if (json != null) {
                        val song = KaraokeSong.fromJson(json)
                        val priority = json.optBoolean("isPriority", false)
                        if (song.videoId.isNotBlank()) {
                            enqueueSong(song, priority)
                        }
                    }
                    writeHttpResponse(out, 200, "application/json; charset=utf-8", buildStateJson())
                }
                "/api/play" -> {
                    val json = runCatching { JSONObject(body) }.getOrNull()
                    if (json != null) {
                        val song = KaraokeSong.fromJson(json)
                        if (song.videoId.isNotBlank()) {
                            playSongNow(song)
                        }
                    }
                    writeHttpResponse(out, 200, "application/json; charset=utf-8", buildStateJson())
                }
                "/api/prioritize" -> {
                    val qid = queryParams["id"].orEmpty()
                    if (qid.isNotBlank()) moveQueueItemToTop(qid)
                    writeHttpResponse(out, 200, "application/json; charset=utf-8", buildStateJson())
                }
                "/api/remove" -> {
                    val qid = queryParams["id"].orEmpty()
                    if (qid.isNotBlank()) removeFromQueue(qid)
                    writeHttpResponse(out, 200, "application/json; charset=utf-8", buildStateJson())
                }
                "/api/toggle" -> {
                    togglePlayback()
                    writeHttpResponse(out, 200, "application/json; charset=utf-8", buildStateJson())
                }
                "/api/replay" -> {
                    replayCurrentSong()
                    writeHttpResponse(out, 200, "application/json; charset=utf-8", buildStateJson())
                }
                "/api/next" -> {
                    playNextFromQueue()
                    writeHttpResponse(out, 200, "application/json; charset=utf-8", buildStateJson())
                }
                else -> writeHttpResponse(out, 404, "text/plain; charset=utf-8", "Not Found")
            }
        }
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val map = mutableMapOf<String, String>()
        for (pair in query.split("&")) {
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                map[k] = v
            }
        }
        return map
    }

    private fun buildStateJson(): String {
        val obj = JSONObject()
        synchronized(stateLock) {
            obj.put("version", APP_VERSION)
            obj.put("author", authorName)
            obj.put("currentSong", currentSong?.toJson() ?: JSONObject.NULL)
            obj.put("isPlaying", isPlaying)
            val arr = JSONArray()
            for (item in queue) {
                arr.put(item.toJson())
            }
            obj.put("queue", arr)
        }
        return obj.toString()
    }

    private fun writeHttpResponse(out: OutputStream, status: Int, contentType: String, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val header = "HTTP/1.1 $status OK\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(StandardCharsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    private fun buildRemoteWebUiHtml(): String {
        val safeAuthor = authorName.replace("<", "&lt;").replace(">", "&gt;")
        return """
            <!doctype html>
            <html lang="vi">
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width, initial-scale=1.0">
              <title>Karaoke YouTube Remote v$APP_VERSION</title>
              <style>
                body { margin:0; font-family:system-ui,sans-serif; background:#0B0D12; color:#F4F5F7; padding:14px; }
                h2 { margin:0; font-size:18px; color:#F59E0B; }
                .sub { font-size:12px; color:#9CA3AF; margin:2px 0 12px; }
                .card { background:#13161E; border:1px solid #242A38; border-radius:12px; padding:12px; margin-bottom:12px; }
                .row { display:flex; gap:8px; align-items:center; flex-wrap:wrap; }
                .song-head { display:flex; gap:10px; align-items:center; margin-bottom:8px; }
                .thumb { width:96px; height:54px; border-radius:8px; object-fit:cover; background:#1B202C; flex-shrink:0; }
                input { flex:1; min-width:160px; height:42px; border-radius:10px; border:1px solid #2C3345; background:#0B0D12; color:#fff; padding:0 12px; font-size:14px; }
                button { height:38px; border:none; border-radius:9px; padding:0 12px; font-weight:600; cursor:pointer; background:#1F2535; color:#F4F5F7; font-size:13px; }
                button.primary { background:#F59E0B; color:#0B0D12; }
                button.danger { background:#3B1724; color:#FDA4AF; }
                .item { border-top:1px solid #1E2433; padding:10px 0; }
                .item:first-child { border-top:none; }
                .title { font-size:14px; font-weight:600; margin-bottom:3px; line-height:1.3; }
                .meta { font-size:12px; color:#9CA3AF; }
              </style>
            </head>
            <body>
              <h2>Karaoke YouTube Remote</h2>
              <div class="sub">Phiên bản $APP_VERSION · Tác giả: $safeAuthor</div>
              <div class="card">
                <div id="nowTitle" class="title">Chưa phát bài hát</div>
                <div class="row" style="margin-top:8px;">
                  <button class="primary" onclick="cmd('/api/toggle')">Phát / Dừng</button>
                  <button onclick="cmd('/api/replay')">Hát lại</button>
                  <button onclick="cmd('/api/next')">Qua bài</button>
                </div>
              </div>
              <div class="card">
                <div class="row">
                  <input id="q" placeholder="Nhập tên bài hát hoặc dán link YouTube..." />
                  <button class="primary" onclick="doSearch()">Tìm</button>
                </div>
                <div id="results" style="margin-top:10px;"></div>
              </div>
              <div class="card">
                <div class="title">Hàng chờ (<span id="qCount">0</span>)</div>
                <div id="queueList"></div>
              </div>
              <script>
                async function refreshState() {
                  const r = await fetch('/api/state');
                  const d = await r.json();
                  document.getElementById('nowTitle').textContent = d.currentSong ? ('Đang phát: ' + d.currentSong.title) : 'Chưa phát bài hát';
                  document.getElementById('qCount').textContent = d.queue.length;
                  const ql = document.getElementById('queueList');
                  ql.innerHTML = '';
                  d.queue.forEach((s, idx) => {
                    const div = document.createElement('div');
                    div.className = 'item';
                    const imgSrc = 'https://i.ytimg.com/vi/' + encodeURIComponent(s.videoId) + '/mqdefault.jpg';
                    div.innerHTML = '<div class="song-head"><img class="thumb" src="' + imgSrc + '" alt="" /><div>' +
                      '<div class="title">' + (idx + 1) + '. ' + esc(s.title) + '</div>' +
                      '<div class="meta">' + esc(s.channel) + (s.isPriority ? ' · Ưu tiên' : '') + '</div></div></div>' +
                      '<div class="row"><button onclick="cmd(\'/api/prioritize?id=' + encodeURIComponent(s.queueId) + '\')">Đẩy lên đầu</button>' +
                      '<button class="danger" onclick="cmd(\'/api/remove?id=' + encodeURIComponent(s.queueId) + '\')">Xóa</button></div>';
                    ql.appendChild(div);
                  });
                }
                async function doSearch() {
                  const q = document.getElementById('q').value.trim();
                  if (!q) return;
                  const box = document.getElementById('results');
                  box.textContent = 'Đang tìm kiếm...';
                  const r = await fetch('/api/search?q=' + encodeURIComponent(q));
                  const d = await r.json();
                  box.innerHTML = '';
                  if (!d.results.length) { box.textContent = 'Không tìm thấy bài phù hợp.'; return; }
                  d.results.forEach(s => {
                    const div = document.createElement('div');
                    div.className = 'item';
                    const imgSrc = 'https://i.ytimg.com/vi/' + encodeURIComponent(s.videoId) + '/mqdefault.jpg';
                    div.innerHTML = '<div class="song-head"><img class="thumb" src="' + imgSrc + '" alt="" /><div>' +
                      '<div class="title">' + esc(s.title) + '</div><div class="meta">' + esc(s.channel) + (s.duration ? ' · ' + esc(s.duration) : '') + '</div></div></div>';
                    const b1 = document.createElement('button');
                    b1.className = 'primary';
                    b1.textContent = 'Ưu tiên';
                    b1.onclick = () => addSong(s, true);
                    const b2 = document.createElement('button');
                    b2.textContent = '+ Hàng chờ';
                    b2.onclick = () => addSong(s, false);
                    const b3 = document.createElement('button');
                    b3.textContent = 'Hát ngay';
                    b3.onclick = () => playNow(s);
                    const row = document.createElement('div');
                    row.className = 'row';
                    row.append(b1, b2, b3);
                    div.appendChild(row);
                    box.appendChild(div);
                  });
                }
                async function addSong(song, priority) {
                  await fetch('/api/add', { method: 'POST', headers: {'Content-Type':'application/json'}, body: JSON.stringify(Object.assign({}, song, { isPriority: priority })) });
                  refreshState();
                }
                async function playNow(song) {
                  await fetch('/api/play', { method: 'POST', headers: {'Content-Type':'application/json'}, body: JSON.stringify(song) });
                  refreshState();
                }
                async function cmd(url) { await fetch(url); refreshState(); }
                function esc(t) { const d = document.createElement('div'); d.textContent = t || ''; return d.innerHTML; }
                document.getElementById('q').addEventListener('keydown', e => { if (e.key === 'Enter') doSearch(); });
                refreshState();
                setInterval(refreshState, 3000);
              </script>
            </body>
            </html>
        """.trimIndent()
    }

    override fun onResume() {
        super.onResume()
        playerWebView.onResume()
    }

    override fun onPause() {
        playerWebView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        remoteServerRunning = false
        try {
            remoteServerSocket?.close()
        } catch (_: Exception) {
            // Ignore
        }
        executor.shutdownNow()
        thumbnailExecutor.shutdownNow()
        playerWebView.destroy()
        super.onDestroy()
    }
}
