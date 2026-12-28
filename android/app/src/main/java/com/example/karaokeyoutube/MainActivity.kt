package com.example.karaokeyoutube

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.text.Html
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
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

    // Tùy chọn: Dán YouTube Data API v3 Key vào đây nếu muốn dùng API chính thức.
    // Nếu để mặc định, ứng dụng vẫn tự tìm kiếm bài hát Karaoke YouTube trực tiếp và hỗ trợ dán link/Video ID.
    private val youtubeApiKey = "DAN_YOUTUBE_API_KEY_CUA_BAN_VAO_DAY"

    private val prefsName = "karaoke_youtube_prefs"
    private val prefsFavKey = "favorites_json"

    data class KaraokeSong(
        val videoId: String,
        val title: String,
        val channel: String,
        val duration: String = "",
        val isPriority: Boolean = false,
        val queueId: String = UUID.randomUUID().toString()
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("videoId", videoId)
            put("title", title)
            put("channel", channel)
            put("duration", duration)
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

        fun searchKaraoke(rawQuery: String, apiKey: String): List<KaraokeSong> {
            val trimmed = rawQuery.trim()
            if (trimmed.isEmpty()) return emptyList()

            val directId = extractVideoId(trimmed)
            if (directId != null) {
                return listOf(fetchOEmbed(directId))
            }

            val finalQuery = if (trimmed.contains("karaoke", ignoreCase = true)) {
                trimmed
            } else {
                "$trimmed karaoke"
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

    private val stateLock = Any()
    private val executor: ExecutorService = Executors.newCachedThreadPool()

    private var currentSong: KaraokeSong? = null
    private var isPlaying = false
    private val queue = mutableListOf<KaraokeSong>()
    private val searchResults = mutableListOf<KaraokeSong>()
    private val favorites = mutableListOf<KaraokeSong>()
    private var activeTab = ActiveTab.SEARCH

    private var remoteServerSocket: ServerSocket? = null
    private var remotePort = 8088
    @Volatile
    private var remoteServerRunning = false

    private lateinit var rootContainer: FrameLayout
    private lateinit var mainContentLayout: LinearLayout
    private lateinit var fullscreenContainer: FrameLayout
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private lateinit var playerWebView: WebView
    private var playerHtmlLoaded = false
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
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        loadFavorites()
        buildUi()
        setupBackHandler()
        startWifiRemoteServer()

        // Tải sẵn danh sách nhạc trẻ karaoke khi mở ứng dụng
        performSearch("nhạc trẻ karaoke beat chuẩn")
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private fun roundedBg(fillHex: String, radiusDp: Int = 10, strokeHex: String? = null): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) {
                setStroke(dp(1), Color.parseColor(strokeHex))
            }
        }
    }

    private fun makeActionButton(
        text: String,
        bgHex: String,
        textHex: String = "#F4F5F7",
        horizontalPadDp: Int = 12
    ): Button {
        return Button(this).apply {
            this.text = text
            isAllCaps = false
            setTextColor(Color.parseColor(textHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(bgHex, 10)
            minHeight = dp(38)
            minimumHeight = dp(38)
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(horizontalPadDp), dp(6), dp(horizontalPadDp), dp(6))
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
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(8))
        }
        val brandTitle = TextView(this).apply {
            text = "Karaoke YouTube"
            setTextColor(Color.parseColor("#F4F5F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val remoteBtn = makeActionButton("Remote Wi-Fi", "#F59E0B", "#0B0D12", 14).apply {
            setOnClickListener { showRemoteInfoDialog() }
        }
        topBar.addView(brandTitle)
        topBar.addView(remoteBtn)
        mainContentLayout.addView(topBar)

        // 2. YouTube WebView Stage (16:9 ratio)
        val screenWidth = resources.displayMetrics.widthPixels
        val playerHeight = (screenWidth * 9 / 16).coerceAtLeast(dp(205)).coerceAtMost(dp(340))
        playerWebView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, playerHeight)
            setBackgroundColor(Color.parseColor("#07090D"))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.userAgentString =
                "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            addJavascriptInterface(PlayerJsBridge(), "AndroidBridge")
            webViewClient = WebViewClient()
            webChromeClient = object : WebChromeClient() {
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
        mainContentLayout.addView(playerWebView)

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
            text = "Tìm tên bài hát, nói giọng nói hoặc dán link YouTube bên dưới"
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
        playPauseBtn = makeActionButton("Phát / Dừng", "#F59E0B", "#0B0D12", 14).apply {
            setOnClickListener { togglePlayback() }
        }
        val replayBtn = makeActionButton("Hát lại", "#1E2433", "#E5E7EB", 12).apply {
            setOnClickListener { replayCurrentSong() }
        }
        nextBtn = makeActionButton("Qua bài (0)", "#1E2433", "#E5E7EB", 12).apply {
            setOnClickListener { playNextFromQueue() }
        }
        val clearBtn = makeActionButton("Xóa chờ", "#2A1B22", "#FDA4AF", 10).apply {
            setOnClickListener { clearQueue() }
        }

        val btnMargin = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(8) }

        transportRow.addView(playPauseBtn, LinearLayout.LayoutParams(btnMargin))
        transportRow.addView(replayBtn, LinearLayout.LayoutParams(btnMargin))
        transportRow.addView(nextBtn, LinearLayout.LayoutParams(btnMargin))
        transportRow.addView(clearBtn)
        controlBar.addView(transportRow)
        mainContentLayout.addView(controlBar)

        // 4. Search Bar + Voice Search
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
        mainContentLayout.addView(searchRow)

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
        mainContentLayout.addView(tabsRow)

        // 6. Status line
        statusTextView = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(14), dp(2), dp(14), dp(4))
            visibility = View.GONE
        }
        mainContentLayout.addView(statusTextView)

        // 7. Song ListView
        songAdapter = SongListAdapter()
        songListView = ListView(this).apply {
            adapter = songAdapter
            divider = GradientDrawable().apply {
                setColor(Color.parseColor("#1D2230"))
                setSize(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            }
            dividerHeight = dp(1)
            setPadding(dp(8), 0, dp(8), dp(10))
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        mainContentLayout.addView(songListView)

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
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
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

        executor.execute {
            val found = try {
                YouTubeSearchHelper.searchKaraoke(q, youtubeApiKey)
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
        synchronized(stateLock) {
            queue.removeAll { it.queueId == song.queueId }
            currentSong = song
            isPlaying = true
        }
        runOnUiThread {
            loadVideoInWebView(song.videoId)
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
                loadVideoInWebView(item.videoId)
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
                picked
            } else {
                currentSong = null
                isPlaying = false
                null
            }
        }
        runOnUiThread {
            if (nextSong != null) {
                loadVideoInWebView(nextSong.videoId)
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

    private fun replayCurrentSong() {
        runOnUiThread {
            playerWebView.evaluateJavascript("if (window.replayKaraoke) window.replayKaraoke();", null)
        }
    }

    private fun loadVideoInWebView(videoId: String) {
        val safeId = videoId.replace(Regex("[^A-Za-z0-9_-]"), "")
        if (!playerHtmlLoaded) {
            playerHtmlLoaded = true
            val html = buildYouTubePlayerHtml(safeId)
            playerWebView.loadDataWithBaseURL(
                "https://www.youtube.com",
                html,
                "text/html",
                "UTF-8",
                null
            )
        } else {
            playerWebView.evaluateJavascript("if (window.loadKaraokeVideo) window.loadKaraokeVideo('$safeId');", null)
        }
    }

    private fun buildYouTubePlayerHtml(initialVideoId: String): String {
        return """
            <!doctype html>
            <html>
            <head>
              <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0">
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
                function onYouTubeIframeAPIReady() {
                  player = new YT.Player('player', {
                    width: '100%',
                    height: '100%',
                    videoId: pendingVideoId,
                    playerVars: {
                      autoplay: 1,
                      playsinline: 1,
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
                          AndroidBridge.onVideoEnded();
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
                    player.playVideo();
                  }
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
        fun onVideoEnded() {
            playNextFromQueue()
        }

        @JavascriptInterface
        fun onStateChanged(playing: Boolean) {
            synchronized(stateLock) {
                isPlaying = playing
            }
            runOnUiThread { refreshUi() }
        }

        @JavascriptInterface
        fun onPlayerError(code: Int) {
            runOnUiThread {
                Toast.makeText(
                    this@MainActivity,
                    "Video không hỗ trợ phát nhúng (mã $code). Hãy chuyển bài khác.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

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
        val prefs = getSharedPreferences(prefsName, MODE_PRIVATE)
        val raw = prefs.getString(prefsFavKey, "[]") ?: "[]"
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
        getSharedPreferences(prefsName, MODE_PRIVATE)
            .edit()
            .putString(prefsFavKey, arr.toString())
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

        nowPlayingTitleView.text = cur?.title ?: "Chưa phát bài hát nào"
        nowPlayingSubView.text = when {
            cur != null && nextTitle != null -> "${cur.channel} · Tiếp theo: $nextTitle"
            cur != null -> cur.channel
            else -> "Tìm tên bài hát, bấm Mic hoặc dán link YouTube"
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
            button.background = roundedBg("#F59E0B", 10)
            button.setTextColor(Color.parseColor("#0B0D12"))
        } else {
            button.background = roundedBg("#151923", 10)
            button.setTextColor(Color.parseColor("#9CA3AF"))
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
                setPadding(dp(10), dp(10), dp(10), dp(10))
                setBackgroundColor(Color.parseColor("#0B0D12"))
            }

            val titlePrefix = if (mode == ActiveTab.QUEUE) "${position + 1}. " else ""
            val titleView = TextView(this@MainActivity).apply {
                text = titlePrefix + song.title
                setTextColor(Color.parseColor("#F4F5F7"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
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
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, dp(3), 0, dp(8))
            }

            val actionsRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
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
                val prioBtn = makeActionButton("Ưu tiên", "#2B2111", "#FBBF24", 12).apply {
                    setOnClickListener { enqueueSong(song, true) }
                }
                val addBtn = makeActionButton("+ Hàng chờ", "#1E2433", "#F4F5F7", 12).apply {
                    setOnClickListener { enqueueSong(song, false) }
                }
                val favSelected = isFavorite(song.videoId)
                val favBtn = makeActionButton(
                    if (favSelected) "Đã thích" else "Yêu thích",
                    if (favSelected) "#3B1724" else "#161B26",
                    if (favSelected) "#FDA4AF" else "#9CA3AF",
                    10
                ).apply {
                    setOnClickListener { toggleFavorite(song) }
                }
                actionsRow.addView(prioBtn, LinearLayout.LayoutParams(actionMargin))
                actionsRow.addView(addBtn, LinearLayout.LayoutParams(actionMargin))
                actionsRow.addView(favBtn)
            }

            row.addView(titleView)
            row.addView(metaView)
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
                "Kết nối điện thoại khác cùng mạng Wi-Fi, sau đó mở trình duyệt và truy cập địa chỉ:\n\n$url\n\nBạn có thể tìm bài, bấm Ưu tiên, Qua bài và Tạm dừng từ xa."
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
                        YouTubeSearchHelper.searchKaraoke(q, youtubeApiKey)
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
        return """
            <!doctype html>
            <html lang="vi">
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width, initial-scale=1.0">
              <title>Karaoke YouTube Remote</title>
              <style>
                body { margin:0; font-family:system-ui,sans-serif; background:#0B0D12; color:#F4F5F7; padding:14px; }
                h2 { margin:0 0 10px; font-size:18px; color:#F59E0B; }
                .card { background:#13161E; border:1px solid #242A38; border-radius:12px; padding:12px; margin-bottom:12px; }
                .row { display:flex; gap:8px; align-items:center; flex-wrap:wrap; }
                input { flex:1; min-width:160px; height:42px; border-radius:10px; border:1px solid #2C3345; background:#0B0D12; color:#fff; padding:0 12px; font-size:14px; }
                button { height:40px; border:none; border-radius:10px; padding:0 14px; font-weight:600; cursor:pointer; background:#1F2535; color:#F4F5F7; }
                button.primary { background:#F59E0B; color:#0B0D12; }
                button.danger { background:#3B1724; color:#FDA4AF; }
                .item { border-top:1px solid #1E2433; padding:10px 0; }
                .item:first-child { border-top:none; }
                .title { font-size:14px; font-weight:600; margin-bottom:4px; }
                .meta { font-size:12px; color:#9CA3AF; margin-bottom:8px; }
              </style>
            </head>
            <body>
              <h2>Karaoke YouTube Remote</h2>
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
                    div.innerHTML = '<div class="title">' + (idx + 1) + '. ' + esc(s.title) + '</div>' +
                      '<div class="meta">' + esc(s.channel) + (s.isPriority ? ' · Ưu tiên' : '') + '</div>' +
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
                    div.innerHTML = '<div class="title">' + esc(s.title) + '</div><div class="meta">' + esc(s.channel) + (s.duration ? ' · ' + esc(s.duration) : '') + '</div>';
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

    override fun onDestroy() {
        remoteServerRunning = false
        try {
            remoteServerSocket?.close()
        } catch (_: Exception) {
            // Ignore
        }
        executor.shutdownNow()
        playerWebView.destroy()
        super.onDestroy()
    }
}
