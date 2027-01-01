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
import android.graphics.drawable.ColorDrawable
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
import android.view.KeyEvent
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
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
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
        private const val APP_VERSION = "2.2"
        private const val DEFAULT_AUTHOR = "Trần Phạm Thành"

        private const val PREFS_NAME = "karaoke_youtube_prefs"
        private const val PREF_FAV_KEY = "favorites_json"
        private const val PREF_AUTHOR_KEY = "app_author_name"
        private const val PREF_PLAYER_MODE = "player_mode"
        private const val PREF_VIDEO_QUALITY = "video_quality"
        private const val PREF_ORIENTATION_MODE = "orientation_mode"
        private const val PREF_AUTO_KARAOKE = "auto_karaoke_suffix"
        private const val PREF_AUTO_NEXT = "auto_next_song"
        private const val PREF_KEEP_SCREEN_ON = "keep_screen_on"
        private const val PREF_AUTO_MINI_SEARCH = "auto_mini_on_search"
        private const val PREF_YOUTUBE_API_KEY = "youtube_api_key"

        private const val PLAYER_MODE_DIRECT = "direct"
        private const val PLAYER_MODE_IFRAME = "iframe"

        private const val QUALITY_720P = "hd720"
        private const val QUALITY_480P = "large"
        private const val QUALITY_1080P = "hd1080"
        private const val QUALITY_AUTO = "auto"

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

    /**
     * 3-mode stage controller shared seamlessly across Android Box (TV) & Android Phone:
     * - NORMAL: Split view (2-column on TV/Landscape, 16:9 top + list on Phone Portrait)
     * - EXPANDED: Fullscreen TV / Phone stage with quick "Thu nhỏ tìm bài" bar
     * - MINIMIZED: Live mini-player while singing so Search & Song List expand huge & clear
     */
    private enum class StageViewMode(val wireName: String) {
        NORMAL("normal"),
        EXPANDED("expanded"),
        MINIMIZED("minimized");

        companion object {
            fun fromWire(value: String?): StageViewMode = when (value?.lowercase()?.trim()) {
                "expanded", "fullscreen", "theater" -> EXPANDED
                "minimized", "mini", "compact" -> MINIMIZED
                else -> NORMAL
            }
        }
    }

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
                    connectTimeout = 8000
                    readTimeout = 8000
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

            // Tier 1: Optional user-provided YouTube Data API v3 Key
            val hasCustomKey = apiKey.isNotBlank() && apiKey != "DAN_YOUTUBE_API_KEY_CUA_BAN_VAO_DAY"
            if (hasCustomKey) {
                try {
                    val apiResults = searchViaDataApi(finalQuery, apiKey)
                    if (apiResults.isNotEmpty()) return apiResults
                } catch (_: Exception) {
                    // Fallback below
                }
            }

            // Tier 2: Direct YouTube InnerTube JSON API (fast, no HTML consent walls — ideal for Android Box)
            try {
                val innerTubeResults = searchViaInnerTube(finalQuery)
                if (innerTubeResults.isNotEmpty()) return innerTubeResults
            } catch (_: Exception) {
                // Fallback below
            }

            // Tier 3: Direct YouTube HTML search with consent cookie fallback
            return try {
                searchDirectYouTubeHtml(finalQuery)
            } catch (_: Exception) {
                emptyList()
            }
        }

        private fun searchViaDataApi(finalQuery: String, apiKey: String): List<KaraokeSong> {
            val encodedQuery = URLEncoder.encode(finalQuery, "UTF-8")
            val endpoint = "https://www.googleapis.com/youtube/v3/search" +
                "?part=snippet&type=video&maxResults=16" +
                "&q=$encodedQuery&key=${URLEncoder.encode(apiKey, "UTF-8")}"

            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 9000
                readTimeout = 9000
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

        private fun searchViaInnerTube(finalQuery: String): List<KaraokeSong> {
            val endpoint = "https://www.youtube.com/youtubei/v1/search?prettyPrint=false"
            val payload = JSONObject().apply {
                put(
                    "context",
                    JSONObject().put(
                        "client",
                        JSONObject().apply {
                            put("clientName", "WEB")
                            put("clientVersion", "2.20250101.00.00")
                            put("hl", "vi")
                            put("gl", "VN")
                        }
                    )
                )
                put("query", finalQuery)
            }.toString()

            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 9000
                readTimeout = 9000
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Accept-Language", "vi-VN,vi;q=0.9,en;q=0.8")
                setRequestProperty("Origin", "https://www.youtube.com")
                setRequestProperty("Referer", "https://www.youtube.com/")
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
                )
                setRequestProperty("Cookie", "SOCS=CAI; CONSENT=YES+cb")
            }
            conn.outputStream.use { os ->
                os.write(payload.toByteArray(StandardCharsets.UTF_8))
                os.flush()
            }
            val code = conn.responseCode
            val body = readStreamText(conn)
            conn.disconnect()
            if (code !in 200..299 || body.isBlank()) return emptyList()

            val root = JSONObject(body)
            val results = mutableListOf<KaraokeSong>()
            val seen = HashSet<String>()
            collectVideoRenderers(root, results, seen)
            return results
        }

        private fun searchDirectYouTubeHtml(finalQuery: String): List<KaraokeSong> {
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
                setRequestProperty("Cookie", "SOCS=CAI; CONSENT=YES+cb")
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
                if (start >= html.length || html[start] != '{') continue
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

        private fun readTextField(obj: JSONObject?): String {
            if (obj == null) return ""
            val simple = obj.optString("simpleText", "").trim()
            if (simple.isNotEmpty()) return simple
            val runs = obj.optJSONArray("runs") ?: return ""
            return buildString {
                for (i in 0 until runs.length()) {
                    append(runs.optJSONObject(i)?.optString("text", "").orEmpty())
                }
            }.trim()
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
                        ?: node.optJSONObject("compactVideoRenderer")
                    if (vr != null) {
                        val videoId = vr.optString("videoId", "")
                        if (idPattern.matcher(videoId).matches() && !seen.contains(videoId)) {
                            val title = readTextField(vr.optJSONObject("title"))
                            val channel = readTextField(vr.optJSONObject("ownerText"))
                                .ifBlank { readTextField(vr.optJSONObject("longBylineText")) }
                                .ifBlank { readTextField(vr.optJSONObject("shortBylineText")) }
                                .ifBlank { "YouTube" }
                            val duration = readTextField(vr.optJSONObject("lengthText"))

                            // Skip live-only streams (badges containing LIVE when no duration)
                            val isLive = duration.isEmpty() && vr.toString().contains("BADGE_STYLE_TYPE_LIVE_NOW")
                            if (title.isNotEmpty() && !isLive) {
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
    private var videoQuality: String = QUALITY_720P
    private var orientationMode: String = ORIENTATION_AUTO
    private var autoKaraokeSuffix: Boolean = true
    private var autoNextSong: Boolean = true
    private var keepScreenOn: Boolean = true
    private var autoMiniOnSearch: Boolean = false
    private var youtubeApiKey: String = ""

    // --- Runtime Player & Queue State ---
    private val stateLock = Any()
    private val executor: ExecutorService = Executors.newCachedThreadPool()
    private val thumbnailExecutor: ExecutorService = Executors.newFixedThreadPool(4)
    private lateinit var thumbnailCache: LruCache<String, Bitmap>

    private var currentSong: KaraokeSong? = null
    private var isPlaying = false
    private var stageViewMode: StageViewMode = StageViewMode.NORMAL
    private var activeVideoLoadedInDirectMode = false
    private var iframeHtmlLoaded = false
    private var lastAutoEndedQueueId: String? = null
    private var lastInjectedVideoKey: String = ""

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
    private lateinit var topBar: LinearLayout
    private lateinit var bodyContainer: LinearLayout
    private lateinit var stagePane: LinearLayout
    private lateinit var controlBar: LinearLayout
    private lateinit var expandedOverlayBar: LinearLayout
    private lateinit var consolePane: LinearLayout
    private lateinit var fullscreenContainer: FrameLayout
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private lateinit var authorSubtitleView: TextView
    private lateinit var rotateBtn: Button
    private lateinit var playerWebView: WebView
    private lateinit var nowPlayingTitleView: TextView
    private lateinit var nowPlayingSubView: TextView
    private lateinit var playPauseBtn: Button
    private lateinit var nextBtn: Button
    private lateinit var minimizeBtn: Button
    private lateinit var expandBtn: Button

    // Expanded fullscreen overlay controls
    private lateinit var overlayTitleView: TextView
    private lateinit var overlayPlayBtn: Button
    private lateinit var overlayNextBtn: Button

    // Search & list controls
    private lateinit var consoleMiniToggleBtn: Button
    private lateinit var consoleExpandBtn: Button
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
        val target = when (orientationMode) {
            ORIENTATION_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            ORIENTATION_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> if (isTelevisionDevice()) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_FULL_USER
            }
        }
        runCatching { requestedOrientation = target }
    }

    private fun toggleOrientationMode() {
        val currentlyLand = isCurrentlyLandscape()
        orientationMode = if (currentlyLand) ORIENTATION_PORTRAIT else ORIENTATION_LANDSCAPE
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

    private fun setStageViewMode(newMode: StageViewMode, showToast: Boolean = false) {
        synchronized(stateLock) {
            stageViewMode = newMode
        }
        runOnUiThread {
            applyResponsiveLayout(isCurrentlyLandscape())
            if (newMode == StageViewMode.MINIMIZED) {
                searchInput.requestFocus()
            }
            if (showToast) {
                val msg = when (newMode) {
                    StageViewMode.EXPANDED -> "Đã phóng to toàn màn hình"
                    StageViewMode.MINIMIZED -> "Đã thu nhỏ video để tìm bài hát"
                    StageViewMode.NORMAL -> "Đã chuyển chế độ chia đôi mặc định"
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun toggleMinimizeMode() {
        val next = if (stageViewMode == StageViewMode.MINIMIZED) {
            StageViewMode.NORMAL
        } else {
            StageViewMode.MINIMIZED
        }
        setStageViewMode(next, showToast = false)
    }

    private fun toggleExpandMode() {
        val next = if (stageViewMode == StageViewMode.EXPANDED) {
            StageViewMode.NORMAL
        } else {
            StageViewMode.EXPANDED
        }
        setStageViewMode(next, showToast = false)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val land = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE ||
            resources.displayMetrics.widthPixels > resources.displayMetrics.heightPixels
        applyResponsiveLayout(land)
    }

    private fun applyResponsiveLayout(isLandscape: Boolean) {
        if (!::bodyContainer.isInitialized) return
        val metrics = resources.displayMetrics
        val widthPx = metrics.widthPixels
        val heightPx = metrics.heightPixels
        val mode = synchronized(stateLock) { stageViewMode }

        rotateBtn.text = if (isLandscape) "Quay dọc" else "Quay ngang"

        when (mode) {
            StageViewMode.EXPANDED -> {
                // Fullscreen singing mode on BOTH Android Box (TV) and Android Phone
                topBar.visibility = View.GONE
                consolePane.visibility = View.GONE
                controlBar.visibility = View.GONE
                expandedOverlayBar.visibility = View.VISIBLE

                bodyContainer.orientation = if (isLandscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                stagePane.orientation = LinearLayout.VERTICAL
                stagePane.setPadding(0, 0, 0, 0)
                stagePane.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                playerWebView.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
            }

            StageViewMode.MINIMIZED -> {
                // Mini-player while singing so Search & Song List expand huge & clear
                topBar.visibility = View.VISIBLE
                consolePane.visibility = View.VISIBLE
                controlBar.visibility = View.VISIBLE
                expandedOverlayBar.visibility = View.GONE

                if (isLandscape) {
                    // Android Box / TV Landscape: Compact 28% mini video column on left + Huge 72% search console on right
                    bodyContainer.orientation = LinearLayout.HORIZONTAL
                    stagePane.orientation = LinearLayout.VERTICAL
                    stagePane.setPadding(dp(8), dp(6), dp(4), dp(6))
                    stagePane.layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        0.40f
                    )
                    consolePane.layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        1.0f
                    )
                    val miniW = (widthPx * 0.28f).toInt().coerceAtLeast(dp(180))
                    val miniH = (miniW * 9 / 16).coerceIn(dp(108), (heightPx * 0.36f).toInt().coerceAtLeast(dp(120)))
                    playerWebView.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        miniH
                    )
                    controlBar.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    nowPlayingSubView.visibility = View.GONE
                } else {
                    // Android Phone Portrait: Sleek top horizontal Mini-Player bar + 82% Search List below
                    bodyContainer.orientation = LinearLayout.VERTICAL
                    stagePane.orientation = LinearLayout.HORIZONTAL
                    stagePane.setGravity(Gravity.CENTER_VERTICAL)
                    stagePane.setPadding(dp(8), dp(6), dp(8), dp(6))
                    stagePane.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    consolePane.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        0,
                        1f
                    )
                    playerWebView.layoutParams = LinearLayout.LayoutParams(dp(124), dp(70)).apply {
                        marginEnd = dp(8)
                    }
                    controlBar.layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1f
                    )
                    nowPlayingSubView.visibility = View.GONE
                }
            }

            StageViewMode.NORMAL -> {
                // Balanced Split View (Android Box 2-column / Phone stacked 16:9)
                topBar.visibility = View.VISIBLE
                consolePane.visibility = View.VISIBLE
                controlBar.visibility = View.VISIBLE
                expandedOverlayBar.visibility = View.GONE
                nowPlayingSubView.visibility = View.VISIBLE
                stagePane.orientation = LinearLayout.VERTICAL
                stagePane.setPadding(0, 0, 0, 0)

                if (isLandscape) {
                    bodyContainer.orientation = LinearLayout.HORIZONTAL
                    stagePane.layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        1.32f
                    )
                    consolePane.layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        1.0f
                    )
                    playerWebView.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        0,
                        1f
                    )
                    controlBar.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                } else {
                    bodyContainer.orientation = LinearLayout.VERTICAL
                    stagePane.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    consolePane.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        0,
                        1f
                    )
                    val portraitHeight = (widthPx * 9 / 16).coerceIn(dp(185), (heightPx * 0.36f).toInt().coerceAtLeast(dp(195)))
                    playerWebView.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        portraitHeight
                    )
                    controlBar.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
            }
        }

        // Sync zoom/mini labels clearly across both panes
        minimizeBtn.text = if (mode == StageViewMode.MINIMIZED) "Chia đôi" else "Thu nhỏ tìm bài"
        expandBtn.text = "Phóng to"
        consoleMiniToggleBtn.text = if (mode == StageViewMode.MINIMIZED) "Mở rộng video" else "Thu nhỏ video"
        consoleExpandBtn.text = "Phóng to TV"

        bodyContainer.requestLayout()
    }

    private fun loadSettings() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        authorName = prefs.getString(PREF_AUTHOR_KEY, DEFAULT_AUTHOR)?.trim()
            .orEmpty().ifEmpty { DEFAULT_AUTHOR }
        playerMode = prefs.getString(PREF_PLAYER_MODE, PLAYER_MODE_DIRECT) ?: PLAYER_MODE_DIRECT
        videoQuality = prefs.getString(PREF_VIDEO_QUALITY, QUALITY_720P) ?: QUALITY_720P
        val defaultOrientation = if (isTelevisionDevice()) ORIENTATION_LANDSCAPE else ORIENTATION_AUTO
        orientationMode = prefs.getString(PREF_ORIENTATION_MODE, defaultOrientation) ?: defaultOrientation
        autoKaraokeSuffix = prefs.getBoolean(PREF_AUTO_KARAOKE, true)
        autoNextSong = prefs.getBoolean(PREF_AUTO_NEXT, true)
        keepScreenOn = prefs.getBoolean(PREF_KEEP_SCREEN_ON, true)
        autoMiniOnSearch = prefs.getBoolean(PREF_AUTO_MINI_SEARCH, false)
        youtubeApiKey = prefs.getString(PREF_YOUTUBE_API_KEY, "")?.trim().orEmpty()
    }

    private fun saveSettings() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putString(PREF_AUTHOR_KEY, authorName)
            .putString(PREF_PLAYER_MODE, playerMode)
            .putString(PREF_VIDEO_QUALITY, videoQuality)
            .putString(PREF_ORIENTATION_MODE, orientationMode)
            .putBoolean(PREF_AUTO_KARAOKE, autoKaraokeSuffix)
            .putBoolean(PREF_AUTO_NEXT, autoNextSong)
            .putBoolean(PREF_KEEP_SCREEN_ON, keepScreenOn)
            .putBoolean(PREF_AUTO_MINI_SEARCH, autoMiniOnSearch)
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
                intArrayOf(android.R.attr.state_pressed),
                roundedBg(fillHex, radiusDp, "#F59E0B", 2)
            )
            addState(
                intArrayOf(),
                roundedBg(fillHex, radiusDp)
            )
        }
    }

    private fun focusableInputBg(fillHex: String = "#13161E", radiusDp: Int = 10): StateListDrawable {
        return StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_focused),
                roundedBg(fillHex, radiusDp, "#F59E0B", 2)
            )
            addState(
                intArrayOf(),
                roundedBg(fillHex, radiusDp, "#2A3040", 1)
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

        // 1. Header Bar
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(7), dp(12), dp(5))
            setBackgroundColor(Color.parseColor("#0B0D12"))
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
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

        // Responsive Body Container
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

        // 2. YouTube WebView Stage (Android Box + Phone compatible API 21+)
        val screenWidth = resources.displayMetrics.widthPixels
        val playerHeight = (screenWidth * 9 / 16).coerceAtLeast(dp(190))
        playerWebView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, playerHeight)
            setBackgroundColor(Color.BLACK)
            // Keep default native hardware compositing (avoid redundant full-screen offscreen FBO on Android Box GPUs)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching { setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false) }
            }
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            settings.userAgentString =
                "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            addJavascriptInterface(PlayerJsBridge(), "AndroidBridge")
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val uri = request?.url ?: return false
                    return shouldBlockUrl(uri.scheme, uri.host)
                }

                @Deprecated("Compatibility for Android 5/6 Android Boxes")
                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                    if (url.isNullOrBlank()) return false
                    val parsed = runCatching { android.net.Uri.parse(url) }.getOrNull() ?: return false
                    return shouldBlockUrl(parsed.scheme, parsed.host)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    maybeInjectDirectController(url)
                }

                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    super.doUpdateVisitedHistory(view, url, isReload)
                    maybeInjectDirectController(url)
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
                    runCatching { requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }
                }

                override fun onHideCustomView() {
                    exitVideoFullscreen()
                }
            }
        }
        runCatching {
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(playerWebView, true)
        }
        stagePane.addView(playerWebView)

        // 3. Now Playing & Transport Controls (Visible in NORMAL & MINIMIZED)
        controlBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#13161E"))
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }

        nowPlayingTitleView = TextView(this).apply {
            text = "Chưa phát bài hát nào"
            setTextColor(Color.parseColor("#FFFFFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        nowPlayingSubView = TextView(this).apply {
            text = "Chọn bài hát hoặc tìm theo tên / giọng nói / link YouTube"
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        controlBar.addView(nowPlayingTitleView)
        controlBar.addView(nowPlayingSubView)

        val transportRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        playPauseBtn = makeActionButton("Phát / Dừng", "#F59E0B", "#0B0D12", 10).apply {
            setOnClickListener { togglePlayback() }
        }
        val unmuteBtn = makeActionButton("Bật tiếng", "#1E2433", "#FBBF24", 9).apply {
            setOnClickListener { unmutePlayback() }
        }
        val replayBtn = makeActionButton("Hát lại", "#1E2433", "#E5E7EB", 9).apply {
            setOnClickListener { replayCurrentSong() }
        }
        nextBtn = makeActionButton("Qua bài (0)", "#1E2433", "#E5E7EB", 9).apply {
            setOnClickListener { playNextFromQueue() }
        }
        minimizeBtn = makeActionButton("Thu nhỏ tìm bài", "#1A2E25", "#6EE7B7", 9).apply {
            setOnClickListener { toggleMinimizeMode() }
        }
        expandBtn = makeActionButton("Phóng to", "#1B2845", "#93C5FD", 9).apply {
            setOnClickListener { toggleExpandMode() }
        }
        val clearBtn = makeActionButton("Xóa chờ", "#2A1B22", "#FDA4AF", 9).apply {
            setOnClickListener { clearQueue() }
        }

        val btnMargin = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(5) }

        transportRow.addView(playPauseBtn, LinearLayout.LayoutParams(btnMargin))
        transportRow.addView(unmuteBtn, LinearLayout.LayoutParams(btnMargin))
        transportRow.addView(replayBtn, LinearLayout.LayoutParams(btnMargin))
        transportRow.addView(nextBtn, LinearLayout.LayoutParams(btnMargin))
        transportRow.addView(minimizeBtn, LinearLayout.LayoutParams(btnMargin))
        transportRow.addView(expandBtn, LinearLayout.LayoutParams(btnMargin))
        transportRow.addView(clearBtn)

        val transportScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(transportRow)
        }
        controlBar.addView(transportScroll)
        stagePane.addView(controlBar)

        // 3b. Compact Fullscreen Bottom Bar (Visible ONLY in EXPANDED mode — lets user shrink to search while singing!)
        expandedOverlayBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#E60B0D12"))
            setPadding(dp(12), dp(6), dp(12), dp(6))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        overlayTitleView = TextView(this).apply {
            text = "Đang hát Karaoke"
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        val overlayBtnsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val overlayShrinkBtn = makeActionButton("Thu nhỏ tìm bài", "#F59E0B", "#0B0D12", 10).apply {
            setOnClickListener { setStageViewMode(StageViewMode.MINIMIZED, showToast = false) }
        }
        val overlaySplitBtn = makeActionButton("Chia đôi", "#1E2433", "#93C5FD", 9).apply {
            setOnClickListener { setStageViewMode(StageViewMode.NORMAL, showToast = false) }
        }
        overlayPlayBtn = makeActionButton("Tạm dừng", "#1E2433", "#F4F5F7", 9).apply {
            setOnClickListener { togglePlayback() }
        }
        val overlayUnmuteBtn = makeActionButton("Bật tiếng", "#1E2433", "#FBBF24", 9).apply {
            setOnClickListener { unmutePlayback() }
        }
        overlayNextBtn = makeActionButton("Qua bài (0)", "#1E2433", "#E5E7EB", 9).apply {
            setOnClickListener { playNextFromQueue() }
        }
        overlayBtnsRow.addView(overlayShrinkBtn, LinearLayout.LayoutParams(btnMargin))
        overlayBtnsRow.addView(overlaySplitBtn, LinearLayout.LayoutParams(btnMargin))
        overlayBtnsRow.addView(overlayPlayBtn, LinearLayout.LayoutParams(btnMargin))
        overlayBtnsRow.addView(overlayUnmuteBtn, LinearLayout.LayoutParams(btnMargin))
        overlayBtnsRow.addView(overlayNextBtn)
        val overlayBtnsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(overlayBtnsRow)
        }
        expandedOverlayBar.addView(overlayTitleView)
        expandedOverlayBar.addView(overlayBtnsScroll)
        stagePane.addView(expandedOverlayBar)

        // 4. Console Quick Zoom/Minimize Toolbar + Search Bar (Always visible when searching on Android Box & Phone)
        val consoleHeaderBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(2))
        }
        val consoleHeading = TextView(this).apply {
            text = "Tìm & Chọn bài hát"
            setTextColor(Color.parseColor("#D1D5DB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        consoleMiniToggleBtn = makeActionButton("Thu nhỏ video", "#1A2E25", "#6EE7B7", 9).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(5) }
            setOnClickListener { toggleMinimizeMode() }
        }
        consoleExpandBtn = makeActionButton("Phóng to TV", "#1B2845", "#93C5FD", 9).apply {
            setOnClickListener { toggleExpandMode() }
        }
        consoleHeaderBar.addView(consoleHeading)
        consoleHeaderBar.addView(consoleMiniToggleBtn)
        consoleHeaderBar.addView(consoleExpandBtn)
        consolePane.addView(consoleHeaderBar)

        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }
        searchInput = EditText(this).apply {
            hint = "Nhập tên bài hát hoặc dán link YouTube..."
            setHintTextColor(Color.parseColor("#6B7280"))
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = focusableInputBg("#13161E", 10)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            isSingleLine = true
            isFocusable = true
            isFocusableInTouchMode = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                marginEnd = dp(6)
            }
            setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus && autoMiniOnSearch && currentSong != null && stageViewMode == StageViewMode.NORMAL) {
                    setStageViewMode(StageViewMode.MINIMIZED, showToast = false)
                }
            }
            setOnEditorActionListener { _, actionId, event ->
                val isSearchAction = actionId == EditorInfo.IME_ACTION_SEARCH ||
                    actionId == EditorInfo.IME_ACTION_DONE ||
                    actionId == EditorInfo.IME_ACTION_GO ||
                    actionId == EditorInfo.IME_ACTION_SEND ||
                    actionId == EditorInfo.IME_NULL ||
                    (event != null && event.action == KeyEvent.ACTION_DOWN &&
                        (event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER))
                if (isSearchAction) {
                    performSearch(text.toString())
                    hideKeyboard()
                    true
                } else {
                    false
                }
            }
            setOnKeyListener { _, keyCode, event ->
                if (event != null && event.action == KeyEvent.ACTION_DOWN &&
                    (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
                ) {
                    performSearch(text.toString())
                    hideKeyboard()
                    true
                } else {
                    false
                }
            }
        }
        val voiceBtn = makeActionButton("Mic", "#1E2433", "#F59E0B", 11).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)).apply {
                marginEnd = dp(5)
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
            setPadding(dp(12), dp(2), dp(12), dp(6))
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
            setTextColor(Color.parseColor("#FBBF24"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(14), dp(2), dp(14), dp(4))
            visibility = View.GONE
        }
        consolePane.addView(statusTextView)

        // 7. Song ListView (D-Pad friendly for Android Box remote!)
        songAdapter = SongListAdapter()
        songListView = ListView(this).apply {
            adapter = songAdapter
            setItemsCanFocus(true)
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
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

    private fun shouldBlockUrl(rawScheme: String?, rawHost: String?): Boolean {
        val scheme = rawScheme?.lowercase().orEmpty()
        if (scheme != "http" && scheme != "https") {
            return true
        }
        val host = rawHost?.lowercase().orEmpty()
        val isAllowed = host.endsWith("youtube.com") ||
            host.endsWith("youtu.be") ||
            host.endsWith("google.com") ||
            host.endsWith("googlevideo.com") ||
            host.endsWith("ytimg.com") ||
            host == "com.example.karaokeyoutube"
        return !isAllowed
    }

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (customView != null) {
                    exitVideoFullscreen()
                } else if (stageViewMode == StageViewMode.EXPANDED) {
                    setStageViewMode(StageViewMode.NORMAL, showToast = false)
                } else if (stageViewMode == StageViewMode.MINIMIZED) {
                    setStageViewMode(StageViewMode.NORMAL, showToast = false)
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
            Toast.makeText(this, "Thiết bị chưa cài nhận diện giọng nói (Google Voice).", Toast.LENGTH_SHORT).show()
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
                    statusTextView.text = "Không tìm thấy bài phù hợp. Kiểm tra mạng hoặc dán trực tiếp link YouTube."
                    statusTextView.visibility = View.VISIBLE
                } else {
                    statusTextView.visibility = View.GONE
                }
                refreshUi()
                if (found.isNotEmpty()) {
                    songListView.setSelection(0)
                }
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

    private fun maybeInjectDirectController(url: String?) {
        if (url == null || !url.contains("youtube.com/watch")) return
        val curSong = synchronized(stateLock) { currentSong }
        val activeQueueId = curSong?.queueId.orEmpty()
        val videoKey = "${curSong?.videoId.orEmpty()}|$activeQueueId"
        if (videoKey == lastInjectedVideoKey) return
        lastInjectedVideoKey = videoKey
        injectDirectYouTubeController(activeQueueId)
    }

    private fun loadVideoIntoPlayer(videoId: String, forceDirect: Boolean) {
        val safeId = videoId.replace(Regex("[^A-Za-z0-9_-]"), "")
        if (safeId.isBlank()) return

        lastInjectedVideoKey = ""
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
                val safeQid = synchronized(stateLock) { currentSong?.queueId.orEmpty().replace("'", "") }
                playerWebView.evaluateJavascript(
                    "if (window.loadKaraokeVideo) window.loadKaraokeVideo('$safeId', '$safeQid', '$videoQuality');",
                    null
                )
            }
        }
    }

    /**
     * Pure ES5-safe controller injected ONCE per song into m.youtube.com.
     * Prevents Android Box mid-song buffering/stutter loops by:
     * 1) Avoiding repeated scrollTo / CSS re-injection loops that starve MediaSource decoding.
     * 2) Enforcing stable video quality (default 720p HD on Android Box) so decoder never chokes on 1080p60/4K.
     * 3) Detecting buffer-ahead decode stalls (spinner while white bar is ahead) and gently recovering + stepping down quality.
     */
    private fun injectDirectYouTubeController(queueId: String) {
        val safeQid = queueId.replace("'", "")
        val safeQuality = videoQuality.replace("'", "")
        val script = """
            (function() {
              try {
                if (!document.getElementById('karaoke-stage-css')) {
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
                }

                window.__karaokeQid = '$safeQid';
                window.__karaokeEndedSent = false;
                window.__karaokeUnmuteTaps = 0;
                window.__karaokeQuality = '$safeQuality';
                window.__karaokeQualityApplied = false;
                window.__karaokeLastTime = -1;
                window.__karaokeStallTicks = 0;
                window.__karaokeRecoveries = 0;

                function safePlay(v) {
                  try {
                    var p = v.play();
                    if (p && typeof p.catch === 'function') {
                      p.catch(function(){});
                    }
                  } catch (e) {}
                }

                function applyQualityCap(targetQ) {
                  if (!targetQ || targetQ === 'auto') return;
                  try {
                    var mp = document.getElementById('movie_player');
                    if (!mp) return;
                    if (typeof mp.setPlaybackQualityRange === 'function') {
                      mp.setPlaybackQualityRange('medium', targetQ);
                    }
                    if (typeof mp.setPlaybackQuality === 'function') {
                      mp.setPlaybackQuality(targetQ);
                    }
                    window.__karaokeQualityApplied = true;
                  } catch (e) {}
                }

                function stepDownQuality() {
                  var order = ['hd1080', 'hd720', 'large', 'medium'];
                  var cur = window.__karaokeQuality || 'hd720';
                  var idx = order.indexOf(cur);
                  var nextQ = (idx >= 0 && idx < order.length - 1) ? order[idx + 1] : 'large';
                  window.__karaokeQuality = nextQ;
                  applyQualityCap(nextQ);
                }

                window.setKaraokeQuality = function(q) {
                  window.__karaokeQuality = q || 'hd720';
                  window.__karaokeQualityApplied = false;
                  applyQualityCap(window.__karaokeQuality);
                };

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
                    safePlay(v);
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
                  window.__karaokeStallTicks = 0;
                  safePlay(v);
                };
                window.stopKaraoke = function() {
                  var v = document.querySelector('video');
                  if (v) v.pause();
                };

                function getBufferedAhead(v) {
                  try {
                    var t = v.currentTime || 0;
                    var b = v.buffered;
                    if (!b) return 0;
                    for (var i = 0; i < b.length; i++) {
                      if (t >= b.start(i) - 0.5 && t <= b.end(i)) {
                        return b.end(i) - t;
                      }
                    }
                  } catch (e) {}
                  return 0;
                }

                if (window.__karaokeWatcher) clearInterval(window.__karaokeWatcher);
                var autoPlayAttempts = 0;
                window.__karaokeWatcher = setInterval(function() {
                  var skipBtn = document.querySelector('.ytp-skip-ad-button, .ytp-ad-skip-button, .ytp-ad-skip-button-modern');
                  if (skipBtn) { try { skipBtn.click(); } catch(e) {} }

                  if (window.__karaokeUnmuteTaps < 2) {
                    var unmuteOverlay = document.querySelector('.ytp-unmute, button.ytp-unmute');
                    if (unmuteOverlay) {
                      var rect = unmuteOverlay.getBoundingClientRect();
                      if (rect.width > 4 && rect.height > 4) {
                        window.__karaokeUnmuteTaps++;
                        window.unmuteKaraoke(true);
                      }
                    }
                  }

                  var v = document.querySelector('video');
                  if (!v) return;
                  var isAd = !!document.querySelector('.ad-showing, .ad-interrupting');

                  if (!window.__karaokeQualityApplied && !isAd && v.readyState >= 1) {
                    applyQualityCap(window.__karaokeQuality);
                  }

                  if (v.muted && !isAd) {
                    v.muted = false;
                    v.volume = 1.0;
                    var mp = document.getElementById('movie_player');
                    if (mp && typeof mp.unMute === 'function') {
                      try { mp.unMute(); mp.setVolume(100); } catch(e) {}
                    }
                  }

                  if (!v.getAttribute('data-karaoke-hooked')) {
                    v.setAttribute('data-karaoke-hooked', '1');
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

                  if (autoPlayAttempts < 4 && v.paused && !isAd && v.currentTime < 1) {
                    autoPlayAttempts++;
                    v.muted = false;
                    v.volume = 1.0;
                    safePlay(v);
                  }

                  // Smart Stall Auto-Healer: detects spinner frozen while white buffer bar is loaded ahead
                  if (!v.paused && !v.ended && !isAd && v.duration > 5) {
                    var curT = v.currentTime || 0;
                    var ahead = getBufferedAhead(v);
                    if (window.__karaokeLastTime >= 0 && Math.abs(curT - window.__karaokeLastTime) < 0.08 && ahead >= 1.5) {
                      window.__karaokeStallTicks++;
                      if (window.__karaokeStallTicks >= 2) {
                        window.__karaokeStallTicks = 0;
                        window.__karaokeRecoveries++;
                        try {
                          if (window.__karaokeRecoveries >= 2) {
                            stepDownQuality();
                          }
                          var nextPos = Math.min(curT + 0.2, Math.max(0, v.duration - 1));
                          v.currentTime = nextPos;
                          safePlay(v);
                        } catch (e) {}
                      }
                    } else {
                      window.__karaokeStallTicks = 0;
                    }
                    window.__karaokeLastTime = curT;
                  } else {
                    window.__karaokeStallTicks = 0;
                  }
                }, 1400);
              } catch (err) {}
            })();
        """.trimIndent()
        playerWebView.evaluateJavascript(script, null)
    }

    private fun buildYouTubeIframeHtml(initialVideoId: String): String {
        val currentQid = synchronized(stateLock) { currentSong?.queueId.orEmpty().replace("'", "") }
        val safeQuality = videoQuality.replace("'", "")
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
                var preferredQuality = '$safeQuality';
                var bufferTicks = 0;
                var iframeRecoveries = 0;

                function applyIframeQuality(q) {
                  if (!player || !q || q === 'auto') return;
                  try {
                    if (player.setPlaybackQualityRange) player.setPlaybackQualityRange('medium', q);
                    if (player.setPlaybackQuality) player.setPlaybackQuality(q);
                  } catch (e) {}
                }

                function stepDownIframeQuality() {
                  var order = ['hd1080', 'hd720', 'large', 'medium'];
                  var idx = order.indexOf(preferredQuality);
                  preferredQuality = (idx >= 0 && idx < order.length - 1) ? order[idx + 1] : 'large';
                  applyIframeQuality(preferredQuality);
                }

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
                      onReady: function(e) {
                        applyIframeQuality(preferredQuality);
                        e.target.playVideo();
                      },
                      onStateChange: function(e) {
                        if (e.data === YT.PlayerState.PLAYING) {
                          bufferTicks = 0;
                          applyIframeQuality(preferredQuality);
                          AndroidBridge.onStateChanged(true);
                        } else if (e.data === YT.PlayerState.PAUSED) {
                          bufferTicks = 0;
                          AndroidBridge.onStateChanged(false);
                        } else if (e.data === YT.PlayerState.ENDED) {
                          bufferTicks = 0;
                          AndroidBridge.onVideoEnded(activeQid);
                        }
                      },
                      onError: function(e) {
                        AndroidBridge.onPlayerError(e.data);
                      }
                    }
                  });

                  // Auto-recover if IFrame stalls in BUFFERING while white buffer bar is loaded ahead
                  setInterval(function() {
                    if (!player || !player.getPlayerState) return;
                    try {
                      if (player.getPlayerState() === YT.PlayerState.BUFFERING) {
                        var dur = player.getDuration ? player.getDuration() : 0;
                        var cur = player.getCurrentTime ? player.getCurrentTime() : 0;
                        var loaded = player.getVideoLoadedFraction ? player.getVideoLoadedFraction() : 0;
                        var curFrac = dur > 0 ? (cur / dur) : 0;
                        if (dur > 5 && loaded > curFrac + 0.025) {
                          bufferTicks++;
                          if (bufferTicks >= 2) {
                            bufferTicks = 0;
                            iframeRecoveries++;
                            if (iframeRecoveries >= 2) stepDownIframeQuality();
                            player.seekTo(Math.min(cur + 0.25, Math.max(0, dur - 1)), true);
                            player.playVideo();
                          }
                        }
                      } else {
                        bufferTicks = 0;
                      }
                    } catch (e) {}
                  }, 1500);
                }

                window.setKaraokeQuality = function(q) {
                  preferredQuality = q || 'hd720';
                  applyIframeQuality(preferredQuality);
                };
                window.loadKaraokeVideo = function(vid, qid, q) {
                  pendingVideoId = vid;
                  if (qid) activeQid = qid;
                  if (q) preferredQuality = q;
                  bufferTicks = 0;
                  iframeRecoveries = 0;
                  if (player && player.loadVideoById) {
                    player.loadVideoById(vid);
                    applyIframeQuality(preferredQuality);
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
                  bufferTicks = 0;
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
            val changed: Boolean
            synchronized(stateLock) {
                changed = (isPlaying != playing)
                isPlaying = playing
            }
            if (changed) {
                runOnUiThread { refreshPlaybackUi() }
            }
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
                        "Tự động chuyển sang YouTube trực tiếp để tránh lỗi $code...",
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

    // --- Unified Dark Settings Dialog (Identical & clean on Android Phone AND Android Box TV) ---

    private fun showSettingsDialog() {
        val rootCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#13161E", 14, "#2A3040", 1)
        }

        // Fixed Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F1219"))
            setPadding(dp(18), dp(14), dp(18), dp(12))
        }
        val titleTv = TextView(this).apply {
            text = "Cài đặt ứng dụng (v$APP_VERSION)"
            setTextColor(Color.parseColor("#FFFFFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val subTv = TextView(this).apply {
            text = "Tác giả: $authorName · Hỗ trợ Điện thoại & Android Box"
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2), 0, 0)
        }
        header.addView(titleTv)
        header.addView(subTv)
        rootCard.addView(header)

        // Scrollable Body
        val maxBodyHeight = (resources.displayMetrics.heightPixels * 0.62f).toInt().coerceAtLeast(dp(240))
        val scroll = ScrollView(this).apply {
            isScrollbarFadingEnabled = false
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(14))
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

        addSectionLabel("Tên tác giả / Chủ phòng hát", 2)
        val authorInput = EditText(this).apply {
            setText(authorName)
            hint = "Nhập tên tác giả..."
            setHintTextColor(Color.parseColor("#6B7280"))
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = focusableInputBg("#0B0D12", 8)
            setPadding(dp(10), dp(9), dp(10), dp(9))
            isSingleLine = true
        }
        container.addView(authorInput)

        addSectionLabel("Chế độ xoay màn hình (Điện thoại / Android Box)")
        val orientGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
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
        val modeGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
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

        addSectionLabel("Chất lượng video (Chống dừng hình / giật trên Android Box)")
        val qualityGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val rbQ720 = RadioButton(this).apply {
            id = View.generateViewId()
            text = "720p HD ổn định (Khuyên dùng cho Android Box / TV)"
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        val rbQ480 = RadioButton(this).apply {
            id = View.generateViewId()
            text = "480p siêu mượt (Box cấu hình thấp / Mạng chậm)"
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        val rbQ1080 = RadioButton(this).apply {
            id = View.generateViewId()
            text = "1080p Full HD (Máy mạnh / Mạng cáp quang)"
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        val rbQAuto = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Tự động theo YouTube"
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        qualityGroup.addView(rbQ720)
        qualityGroup.addView(rbQ480)
        qualityGroup.addView(rbQ1080)
        qualityGroup.addView(rbQAuto)
        qualityGroup.check(
            when (videoQuality) {
                QUALITY_480P -> rbQ480.id
                QUALITY_1080P -> rbQ1080.id
                QUALITY_AUTO -> rbQAuto.id
                else -> rbQ720.id
            }
        )
        container.addView(qualityGroup)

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
        val cbAutoMiniSearch = CheckBox(this).apply {
            text = "Tự thu nhỏ video khi bấm vào ô tìm kiếm lúc đang hát"
            isChecked = autoMiniOnSearch
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        container.addView(cbAutoKaraoke)
        container.addView(cbAutoNext)
        container.addView(cbKeepScreen)
        container.addView(cbAutoMiniSearch)

        addSectionLabel("YouTube Data API v3 Key (Tùy chọn)")
        val apiKeyInput = EditText(this).apply {
            setText(youtubeApiKey)
            hint = "Để trống để tìm trực tiếp không cần Key"
            setHintTextColor(Color.parseColor("#6B7280"))
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = focusableInputBg("#0B0D12", 8)
            setPadding(dp(10), dp(9), dp(10), dp(9))
            isSingleLine = true
        }
        container.addView(apiKeyInput)

        val clearFavBtn = makeActionButton("Xóa toàn bộ bài Yêu thích", "#2A1B22", "#FDA4AF", 12).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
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

        val scrollWrapper = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxBodyHeight)
            addView(scroll)
        }
        rootCard.addView(scrollWrapper)

        // Fixed Dark Footer Bar (Never cut off on 16:9 TV screens!)
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0F1219"))
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        val dialog = AlertDialog.Builder(this)
            .setView(rootCard)
            .create()

        val closeBtn = makeActionButton("Đóng", "#1E2433", "#E5E7EB", 16).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(40)
            ).apply { marginEnd = dp(8) }
            setOnClickListener { dialog.dismiss() }
        }
        val saveBtn = makeActionButton("Lưu cài đặt", "#F59E0B", "#0B0D12", 18).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(40)
            )
            setOnClickListener {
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
                val newQuality = when (qualityGroup.checkedRadioButtonId) {
                    rbQ480.id -> QUALITY_480P
                    rbQ1080.id -> QUALITY_1080P
                    rbQAuto.id -> QUALITY_AUTO
                    else -> QUALITY_720P
                }
                val modeChanged = newMode != playerMode
                val qualityChanged = newQuality != videoQuality

                authorName = newAuthor
                orientationMode = newOrient
                playerMode = newMode
                videoQuality = newQuality
                autoKaraokeSuffix = cbAutoKaraoke.isChecked
                autoNextSong = cbAutoNext.isChecked
                keepScreenOn = cbKeepScreen.isChecked
                autoMiniOnSearch = cbAutoMiniSearch.isChecked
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
                } else if (qualityChanged) {
                    playerWebView.evaluateJavascript(
                        "if (window.setKaraokeQuality) window.setKaraokeQuality('$videoQuality');",
                        null
                    )
                }
                Toast.makeText(this@MainActivity, "Đã lưu cài đặt v$APP_VERSION", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }
        footer.addView(closeBtn)
        footer.addView(saveBtn)
        rootCard.addView(footer)

        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val targetW = (resources.displayMetrics.widthPixels * 0.90f).toInt().coerceAtMost(dp(560))
            setLayout(targetW, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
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

    /**
     * Lightweight UI update called on playback play/pause state events (does NOT rebuild ListView rows).
     */
    private fun refreshPlaybackUi() {
        val cur: KaraokeSong?
        val playing: Boolean
        val queueSize: Int
        val nextTitle: String?

        synchronized(stateLock) {
            cur = currentSong
            playing = isPlaying
            queueSize = queue.size
            nextTitle = queue.firstOrNull()?.title
        }

        nowPlayingTitleView.text = cur?.title ?: "Chưa phát bài hát nào"
        nowPlayingSubView.text = when {
            cur != null && nextTitle != null -> "${cur.channel} · Tiếp theo: $nextTitle"
            cur != null -> cur.channel
            else -> "Chọn bài hát hoặc tìm theo tên / giọng nói / link YouTube"
        }
        playPauseBtn.text = if (playing) "Tạm dừng" else "Phát"
        nextBtn.text = "Qua bài ($queueSize)"

        overlayTitleView.text = cur?.title ?: "Chưa phát bài hát nào"
        overlayPlayBtn.text = if (playing) "Tạm dừng" else "Phát"
        overlayNextBtn.text = "Qua bài ($queueSize)"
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
            else -> "Chọn bài hát hoặc tìm theo tên / giọng nói / link YouTube"
        }
        playPauseBtn.text = if (playing) "Tạm dừng" else "Phát"
        nextBtn.text = "Qua bài ($queueSize)"

        overlayTitleView.text = cur?.title ?: "Chưa phát bài hát nào"
        overlayPlayBtn.text = if (playing) "Tạm dừng" else "Phát"
        overlayNextBtn.text = "Qua bài ($queueSize)"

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

            // Bottom section: KTV Action Buttons (D-Pad focusable on Android Box)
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

    // --- Built-in Wi-Fi / LAN Remote HTTP Server (Full Android Box + Phone 2-way Sync + QR Code) ---

    private fun getLocalIpAddresses(): List<String> {
        val prioritized = mutableListOf<Pair<Int, String>>()
        try {
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            for (ni in interfaces) {
                if (!ni.isUp || ni.isLoopback || ni.isVirtual) continue
                val name = ni.name.lowercase()
                if (name.startsWith("tun") || name.startsWith("tap") || name.startsWith("docker") ||
                    name.startsWith("dummy") || name.startsWith("rmnet") || name.startsWith("ccmni") ||
                    name.startsWith("p2p")
                ) {
                    continue
                }
                for (addr in Collections.list(ni.inetAddresses)) {
                    if (!addr.isLoopbackAddress && !addr.isLinkLocalAddress && addr is Inet4Address) {
                        val ip = addr.hostAddress ?: continue
                        val score = when {
                            name.startsWith("wlan") && ip.startsWith("192.168.") -> 1
                            name.startsWith("eth") && ip.startsWith("192.168.") -> 2
                            ip.startsWith("192.168.") -> 3
                            name.startsWith("wlan") || name.startsWith("eth") -> 4
                            ip.startsWith("10.") || ip.startsWith("172.") -> 5
                            else -> 6
                        }
                        prioritized.add(score to ip)
                    }
                }
            }
        } catch (_: Exception) {
            // Fallback below
        }
        val sorted = prioritized.sortedBy { it.first }.map { it.second }.distinct()
        return if (sorted.isNotEmpty()) sorted else listOf("127.0.0.1")
    }

    private fun generateQrBitmap(content: String, sizePx: Int): Bitmap? {
        return try {
            val hints = mapOf(
                EncodeHintType.MARGIN to 1,
                EncodeHintType.CHARACTER_SET to "UTF-8"
            )
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val pixels = IntArray(sizePx * sizePx)
            for (y in 0 until sizePx) {
                val offset = y * sizePx
                for (x in 0 until sizePx) {
                    pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565).apply {
                setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun showRemoteInfoDialog() {
        if (!remoteServerRunning) {
            startWifiRemoteServer()
        }
        val ips = getLocalIpAddresses()
        val primaryUrl = "http://${ips.first()}:$remotePort"

        val rootCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#13161E", 14, "#2A3040", 1)
            setPadding(dp(18), dp(16), dp(18), dp(14))
        }

        val titleTv = TextView(this).apply {
            text = "Remote Karaoke qua Wi-Fi / LAN"
            setTextColor(Color.parseColor("#FFFFFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val subTv = TextView(this).apply {
            text = "Dùng điện thoại cùng mạng Wi-Fi/LAN quét mã QR hoặc mở đường dẫn bên dưới để chọn bài, ưu tiên, phóng to/thu nhỏ từ xa:"
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(4), 0, dp(10))
        }
        rootCard.addView(titleTv)
        rootCard.addView(subTv)

        val contentRow = LinearLayout(this).apply {
            orientation = if (isCurrentlyLandscape()) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
        }

        val qrSize = dp(168)
        val qrBmp = generateQrBitmap(primaryUrl, qrSize)
        if (qrBmp != null) {
            val qrFrame = FrameLayout(this).apply {
                background = roundedBg("#FFFFFF", 12)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (isCurrentlyLandscape()) marginEnd = dp(14) else bottomMargin = dp(12)
                }
            }
            val qrView = ImageView(this).apply {
                setImageBitmap(qrBmp)
                layoutParams = FrameLayout.LayoutParams(qrSize, qrSize)
            }
            qrFrame.addView(qrView)
            contentRow.addView(qrFrame)
        }

        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = if (isCurrentlyLandscape()) {
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            } else {
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
        }
        val urlBox = TextView(this).apply {
            text = primaryUrl
            setTextColor(Color.parseColor("#FBBF24"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundedBg("#0B0D12", 10, "#F59E0B", 1)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        infoCol.addView(urlBox)

        if (ips.size > 1) {
            val altUrls = ips.drop(1).joinToString("\n") { "http://$it:$remotePort" }
            val altTv = TextView(this).apply {
                text = "Địa chỉ mạng khác:\n$altUrls"
                setTextColor(Color.parseColor("#9CA3AF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(0, dp(8), 0, 0)
            }
            infoCol.addView(altTv)
        }

        val statusTv = TextView(this).apply {
            text = if (remoteServerRunning) {
                "Trạng thái: Đang hoạt động (Cổng $remotePort) · Đồng bộ 2 chiều tự động"
            } else {
                "Trạng thái: Đang khởi động lại máy chủ Remote..."
            }
            setTextColor(Color.parseColor("#6EE7B7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(8), 0, 0)
        }
        infoCol.addView(statusTv)
        contentRow.addView(infoCol)
        rootCard.addView(contentRow)

        val dialog = AlertDialog.Builder(this)
            .setView(rootCard)
            .create()

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, 0)
        }
        val copyBtn = makeActionButton("Sao chép link", "#F59E0B", "#0B0D12", 14).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(40)
            ).apply { marginEnd = dp(8) }
            setOnClickListener {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Karaoke Remote URL", primaryUrl))
                Toast.makeText(this@MainActivity, "Đã sao chép: $primaryUrl", Toast.LENGTH_SHORT).show()
            }
        }
        val closeBtn = makeActionButton("Đóng", "#1E2433", "#E5E7EB", 16).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(40)
            )
            setOnClickListener { dialog.dismiss() }
        }
        footer.addView(copyBtn)
        footer.addView(closeBtn)
        rootCard.addView(footer)

        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val targetW = (resources.displayMetrics.widthPixels * 0.90f).toInt().coerceAtMost(dp(560))
            setLayout(targetW, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun startWifiRemoteServer() {
        if (remoteServerRunning) return
        remoteServerRunning = true
        executor.execute {
            val ports = listOf(8088, 8089, 8090, 8091)
            var server: ServerSocket? = null
            for (p in ports) {
                try {
                    server = ServerSocket(p).apply { reuseAddress = true }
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

    /**
     * Byte-accurate HTTP line & body reader (fixes UTF-8 Vietnamese JSON hangs on Android Box Remote).
     */
    private fun readHttpLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        var anyRead = false
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (anyRead) out.toString("UTF-8") else null
            }
            anyRead = true
            if (b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
        }
        return out.toString("UTF-8")
    }

    private fun readExactBytes(input: InputStream, count: Int): ByteArray {
        val safeCount = count.coerceIn(0, 131072)
        val buf = ByteArray(safeCount)
        var offset = 0
        while (offset < safeCount) {
            val r = input.read(buf, offset, safeCount - offset)
            if (r <= 0) break
            offset += r
        }
        return if (offset == safeCount) buf else buf.copyOf(offset)
    }

    private fun handleRemoteClient(socket: Socket) {
        socket.use { s ->
            try {
                s.soTimeout = 10000
                val input = BufferedInputStream(s.getInputStream())
                val requestLine = readHttpLine(input) ?: return
                var contentLength = 0
                while (true) {
                    val line = readHttpLine(input) ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Content-Length:", ignoreCase = true)) {
                        contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                    }
                }
                val parts = requestLine.split(" ")
                val method = parts.getOrNull(0)?.uppercase() ?: "GET"
                val fullTarget = parts.getOrNull(1) ?: "/"
                val path = fullTarget.substringBefore("?")
                val queryParams = parseQueryParams(fullTarget.substringAfter("?", ""))

                val out = s.getOutputStream()
                if (method == "OPTIONS") {
                    writeHttpResponse(out, 204, "text/plain; charset=utf-8", "")
                    return
                }

                val body = if (contentLength > 0) {
                    String(readExactBytes(input, contentLength), StandardCharsets.UTF_8)
                } else {
                    ""
                }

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
                    "/api/favorite" -> {
                        val json = runCatching { JSONObject(body) }.getOrNull()
                        if (json != null) {
                            val song = KaraokeSong.fromJson(json)
                            if (song.videoId.isNotBlank()) {
                                toggleFavorite(song)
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
                    "/api/clear" -> {
                        clearQueue()
                        writeHttpResponse(out, 200, "application/json; charset=utf-8", buildStateJson())
                    }
                    "/api/toggle" -> {
                        togglePlayback()
                        writeHttpResponse(out, 200, "application/json; charset=utf-8", buildStateJson())
                    }
                    "/api/unmute" -> {
                        unmutePlayback()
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
                    "/api/viewmode" -> {
                        val mode = StageViewMode.fromWire(queryParams["mode"])
                        setStageViewMode(mode, showToast = false)
                        writeHttpResponse(out, 200, "application/json; charset=utf-8", buildStateJson())
                    }
                    "/api/rotate" -> {
                        runOnUiThread { toggleOrientationMode() }
                        writeHttpResponse(out, 200, "application/json; charset=utf-8", buildStateJson())
                    }
                    else -> writeHttpResponse(out, 404, "text/plain; charset=utf-8", "Not Found")
                }
            } catch (_: Exception) {
                // Ignore closed client sockets
            }
        }
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val map = mutableMapOf<String, String>()
        for (pair in query.split("&")) {
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = runCatching { URLDecoder.decode(pair.substring(0, idx), "UTF-8") }.getOrDefault("")
                val v = runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrDefault("")
                if (k.isNotEmpty()) map[k] = v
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
            obj.put("stageViewMode", stageViewMode.wireName)
            obj.put("isLandscape", isCurrentlyLandscape())
            val qArr = JSONArray()
            for (item in queue) qArr.put(item.toJson())
            obj.put("queue", qArr)
            val fArr = JSONArray()
            for (item in favorites) fArr.put(item.toJson())
            obj.put("favorites", fArr)
        }
        return obj.toString()
    }

    private fun writeHttpResponse(out: OutputStream, status: Int, contentType: String, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val statusText = when (status) {
            204 -> "No Content"
            404 -> "Not Found"
            else -> "OK"
        }
        val header = "HTTP/1.1 $status $statusText\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n" +
            "Access-Control-Allow-Headers: Content-Type\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(StandardCharsets.UTF_8))
        if (bytes.isNotEmpty()) out.write(bytes)
        out.flush()
    }

    private fun buildRemoteWebUiHtml(): String {
        val safeAuthor = authorName.replace("<", "&lt;").replace(">", "&gt;")
        return """
            <!doctype html>
            <html lang="vi">
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0">
              <title>Karaoke YouTube Remote v$APP_VERSION</title>
              <style>
                * { box-sizing:border-box; }
                body { margin:0; font-family:system-ui,-apple-system,sans-serif; background:#0B0D12; color:#F4F5F7; padding:12px; }
                h2 { margin:0; font-size:18px; color:#F59E0B; }
                .sub { font-size:12px; color:#9CA3AF; margin:2px 0 10px; }
                .card { background:#13161E; border:1px solid #242A38; border-radius:12px; padding:12px; margin-bottom:10px; }
                .row { display:flex; gap:6px; align-items:center; flex-wrap:wrap; }
                .song-head { display:flex; gap:10px; align-items:center; margin-bottom:8px; }
                .thumb { width:96px; height:54px; border-radius:8px; object-fit:cover; background:#1B202C; flex-shrink:0; }
                input { flex:1; min-width:150px; height:42px; border-radius:10px; border:1px solid #2C3345; background:#0B0D12; color:#fff; padding:0 12px; font-size:14px; }
                button { height:36px; border:none; border-radius:9px; padding:0 11px; font-weight:600; cursor:pointer; background:#1F2535; color:#F4F5F7; font-size:12.5px; }
                button.primary { background:#F59E0B; color:#0B0D12; }
                button.green { background:#1A2E25; color:#6EE7B7; }
                button.blue { background:#1B2845; color:#93C5FD; }
                button.danger { background:#3B1724; color:#FDA4AF; }
                button.active { outline:2px solid #F59E0B; }
                .tabs { display:flex; gap:6px; margin-bottom:10px; }
                .tabs button { flex:1; height:38px; }
                .item { border-top:1px solid #1E2433; padding:10px 0; }
                .item:first-child { border-top:none; }
                .title { font-size:14px; font-weight:600; margin-bottom:3px; line-height:1.3; }
                .meta { font-size:12px; color:#9CA3AF; }
                .toast { position:fixed; bottom:16px; left:50%; transform:translateX(-50%); background:#F59E0B; color:#0B0D12; padding:8px 14px; border-radius:10px; font-weight:700; font-size:13px; display:none; z-index:99; }
              </style>
            </head>
            <body>
              <h2>Karaoke YouTube Remote</h2>
              <div class="sub">Phiên bản $APP_VERSION · Tác giả: $safeAuthor · Đồng bộ Android Box</div>

              <div class="card">
                <div class="song-head" style="margin-bottom:6px;">
                  <img id="nowThumb" class="thumb" style="display:none;" alt="" />
                  <div>
                    <div id="nowTitle" class="title">Chưa phát bài hát</div>
                    <div id="nowMeta" class="meta">Sẵn sàng điều khiển TV / Android Box</div>
                  </div>
                </div>
                <div class="row" style="margin-top:6px;">
                  <button id="playBtn" class="primary" onclick="cmd('/api/toggle')">Phát / Dừng</button>
                  <button onclick="cmd('/api/unmute', 'Đã bật tiếng')">Bật tiếng</button>
                  <button onclick="cmd('/api/replay', 'Đang hát lại')">Hát lại</button>
                  <button onclick="cmd('/api/next', 'Đã qua bài')">Qua bài</button>
                </div>
                <div class="row" style="margin-top:6px;">
                  <button id="vmExpand" class="blue" onclick="cmd('/api/viewmode?mode=expanded', 'Phóng to TV')">Phóng to TV</button>
                  <button id="vmMini" class="green" onclick="cmd('/api/viewmode?mode=minimized', 'Thu nhỏ video tìm bài')">Thu nhỏ tìm bài</button>
                  <button id="vmNormal" onclick="cmd('/api/viewmode?mode=normal', 'Chia đôi mặc định')">Chia đôi</button>
                  <button onclick="cmd('/api/rotate', 'Đã đổi hướng xoay')">Xoay màn hình</button>
                </div>
              </div>

              <div class="tabs">
                <button id="tSearch" class="primary" onclick="setTab('search')">Tìm kiếm</button>
                <button id="tQueue" onclick="setTab('queue')">Hàng chờ (<span id="qCount">0</span>)</button>
                <button id="tFav" onclick="setTab('fav')">Yêu thích (<span id="fCount">0</span>)</button>
              </div>

              <div id="paneSearch" class="card">
                <div class="row">
                  <input id="q" placeholder="Nhập tên bài hát hoặc dán link YouTube..." />
                  <button class="primary" onclick="doSearch()">Tìm</button>
                </div>
                <div id="results" style="margin-top:10px;"></div>
              </div>

              <div id="paneQueue" class="card" style="display:none;">
                <div class="row" style="justify-content:space-between; margin-bottom:6px;">
                  <div class="title" style="margin:0;">Danh sách hàng chờ</div>
                  <button class="danger" onclick="cmd('/api/clear', 'Đã xóa hàng chờ')">Xóa hết</button>
                </div>
                <div id="queueList"></div>
              </div>

              <div id="paneFav" class="card" style="display:none;">
                <div class="title">Bài hát yêu thích</div>
                <div id="favList"></div>
              </div>

              <div id="toast" class="toast"></div>

              <script>
                var currentTab = 'search';
                var lastState = { queue: [], favorites: [] };

                function showToast(msg) {
                  if (!msg) return;
                  var el = document.getElementById('toast');
                  el.textContent = msg;
                  el.style.display = 'block';
                  clearTimeout(window.__tTimer);
                  window.__tTimer = setTimeout(function() { el.style.display = 'none'; }, 1800);
                }

                function setTab(t) {
                  currentTab = t;
                  document.getElementById('paneSearch').style.display = t === 'search' ? 'block' : 'none';
                  document.getElementById('paneQueue').style.display = t === 'queue' ? 'block' : 'none';
                  document.getElementById('paneFav').style.display = t === 'fav' ? 'block' : 'none';
                  document.getElementById('tSearch').className = t === 'search' ? 'primary' : '';
                  document.getElementById('tQueue').className = t === 'queue' ? 'primary' : '';
                  document.getElementById('tFav').className = t === 'fav' ? 'primary' : '';
                }

                function isFavId(vid) {
                  var favs = lastState.favorites || [];
                  for (var i = 0; i < favs.length; i++) {
                    if (favs[i].videoId === vid) return true;
                  }
                  return false;
                }

                function renderSongCard(container, s, isQueue, idx) {
                  var div = document.createElement('div');
                  div.className = 'item';
                  var imgSrc = 'https://i.ytimg.com/vi/' + encodeURIComponent(s.videoId) + '/mqdefault.jpg';
                  var prefix = isQueue ? ((idx + 1) + '. ') : '';
                  var meta = esc(s.channel) + (s.duration ? ' · ' + esc(s.duration) : '') + (isQueue && s.isPriority ? ' · Ưu tiên' : '');
                  div.innerHTML = '<div class="song-head"><img class="thumb" src="' + imgSrc + '" alt="" /><div>' +
                    '<div class="title">' + prefix + esc(s.title) + '</div>' +
                    '<div class="meta">' + meta + '</div></div></div>';
                  var row = document.createElement('div');
                  row.className = 'row';
                  if (isQueue) {
                    var bPlay = document.createElement('button');
                    bPlay.className = 'primary';
                    bPlay.textContent = 'Hát ngay';
                    bPlay.onclick = function() { playNow(s); };
                    row.appendChild(bPlay);
                    if (idx > 0) {
                      var bTop = document.createElement('button');
                      bTop.textContent = 'Đẩy lên đầu';
                      bTop.onclick = function() { cmd('/api/prioritize?id=' + encodeURIComponent(s.queueId), 'Đã đẩy lên đầu'); };
                      row.appendChild(bTop);
                    }
                    var bDel = document.createElement('button');
                    bDel.className = 'danger';
                    bDel.textContent = 'Xóa';
                    bDel.onclick = function() { cmd('/api/remove?id=' + encodeURIComponent(s.queueId), 'Đã xóa khỏi hàng chờ'); };
                    row.appendChild(bDel);
                  } else {
                    var bNow = document.createElement('button');
                    bNow.className = 'primary';
                    bNow.textContent = 'Hát ngay';
                    bNow.onclick = function() { playNow(s); };
                    var bPrio = document.createElement('button');
                    bPrio.textContent = 'Ưu tiên';
                    bPrio.onclick = function() { addSong(s, true); };
                    var bAdd = document.createElement('button');
                    bAdd.textContent = '+ Chờ';
                    bAdd.onclick = function() { addSong(s, false); };
                    var bFav = document.createElement('button');
                    bFav.className = isFavId(s.videoId) ? 'danger' : '';
                    bFav.textContent = isFavId(s.videoId) ? 'Đã thích' : 'Thích';
                    bFav.onclick = function() { toggleFav(s); };
                    row.appendChild(bNow);
                    row.appendChild(bPrio);
                    row.appendChild(bAdd);
                    row.appendChild(bFav);
                  }
                  div.appendChild(row);
                  container.appendChild(div);
                }

                function applyState(d) {
                  lastState = d;
                  var nt = document.getElementById('nowThumb');
                  if (d.currentSong) {
                    nt.src = 'https://i.ytimg.com/vi/' + encodeURIComponent(d.currentSong.videoId) + '/mqdefault.jpg';
                    nt.style.display = 'block';
                    document.getElementById('nowTitle').textContent = d.currentSong.title;
                    document.getElementById('nowMeta').textContent = (d.isPlaying ? 'Đang hát · ' : 'Tạm dừng · ') + (d.currentSong.channel || 'YouTube');
                  } else {
                    nt.style.display = 'none';
                    document.getElementById('nowTitle').textContent = 'Chưa phát bài hát';
                    document.getElementById('nowMeta').textContent = 'Chọn bài hát để phát trên Android Box';
                  }
                  document.getElementById('playBtn').textContent = d.isPlaying ? 'Tạm dừng' : 'Phát';
                  document.getElementById('qCount').textContent = (d.queue || []).length;
                  document.getElementById('fCount').textContent = (d.favorites || []).length;

                  document.getElementById('vmExpand').className = 'blue' + (d.stageViewMode === 'expanded' ? ' active' : '');
                  document.getElementById('vmMini').className = 'green' + (d.stageViewMode === 'minimized' ? ' active' : '');
                  document.getElementById('vmNormal').className = (d.stageViewMode === 'normal' ? 'active' : '');

                  var ql = document.getElementById('queueList');
                  ql.innerHTML = '';
                  if (!d.queue || !d.queue.length) {
                    ql.innerHTML = '<div class="meta">Hàng chờ đang trống.</div>';
                  } else {
                    for (var i = 0; i < d.queue.length; i++) renderSongCard(ql, d.queue[i], true, i);
                  }

                  var fl = document.getElementById('favList');
                  fl.innerHTML = '';
                  if (!d.favorites || !d.favorites.length) {
                    fl.innerHTML = '<div class="meta">Chưa có bài hát yêu thích nào.</div>';
                  } else {
                    for (var j = 0; j < d.favorites.length; j++) renderSongCard(fl, d.favorites[j], false, j);
                  }
                }

                function refreshState() {
                  fetch('/api/state', { cache: 'no-store' })
                    .then(function(r) { return r.json(); })
                    .then(applyState)
                    .catch(function() {});
                }

                function doSearch() {
                  var q = document.getElementById('q').value.trim();
                  if (!q) return;
                  var box = document.getElementById('results');
                  box.textContent = 'Đang tìm kiếm...';
                  fetch('/api/search?q=' + encodeURIComponent(q), { cache: 'no-store' })
                    .then(function(r) { return r.json(); })
                    .then(function(d) {
                      box.innerHTML = '';
                      if (!d.results || !d.results.length) {
                        box.textContent = 'Không tìm thấy bài phù hợp.';
                        return;
                      }
                      for (var i = 0; i < d.results.length; i++) {
                        renderSongCard(box, d.results[i], false, i);
                      }
                    })
                    .catch(function() {
                      box.textContent = 'Lỗi kết nối đến Android Box. Hãy thử lại.';
                    });
                }

                function addSong(song, priority) {
                  var body = Object.assign({}, song, { isPriority: priority });
                  fetch('/api/add', { method: 'POST', headers: {'Content-Type':'application/json'}, body: JSON.stringify(body) })
                    .then(function(r) { return r.json(); })
                    .then(function(d) { applyState(d); showToast(priority ? 'Đã thêm ưu tiên' : 'Đã thêm hàng chờ'); });
                }

                function playNow(song) {
                  fetch('/api/play', { method: 'POST', headers: {'Content-Type':'application/json'}, body: JSON.stringify(song) })
                    .then(function(r) { return r.json(); })
                    .then(function(d) { applyState(d); showToast('Đang phát trên TV'); });
                }

                function toggleFav(song) {
                  fetch('/api/favorite', { method: 'POST', headers: {'Content-Type':'application/json'}, body: JSON.stringify(song) })
                    .then(function(r) { return r.json(); })
                    .then(function(d) { applyState(d); showToast('Đã cập nhật Yêu thích'); });
                }

                function cmd(url, toastText) {
                  fetch(url, { cache: 'no-store' })
                    .then(function(r) { return r.json(); })
                    .then(function(d) { applyState(d); showToast(toastText); });
                }

                function esc(t) {
                  var d = document.createElement('div');
                  d.textContent = t || '';
                  return d.innerHTML;
                }

                document.getElementById('q').addEventListener('keydown', function(e) {
                  if (e.key === 'Enter') doSearch();
                });
                refreshState();
                setInterval(refreshState, 1800);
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
