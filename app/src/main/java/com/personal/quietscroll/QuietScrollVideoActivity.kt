package com.personal.quietscroll

import com.music.laya.download.VideoExports
import com.music.laya.download.VideoExportService
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import android.annotation.SuppressLint
import com.music.laya.data.settings.AppSettings
import com.music.laya.data.settings.ThemeMode
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.ComponentName
import android.content.ServiceConnection
import android.os.IBinder
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.*
import android.widget.*
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.ScriptHandler
import org.json.JSONObject
import java.io.ByteArrayInputStream

/** Native controls with the same playback engine as iOS. No JavascriptInterface. */
class QuietScrollVideoActivity : androidx.activity.ComponentActivity() {
    private data class Session(var auto: Boolean = false, var speed: Double = 1.0,
        @Volatile var adBlock: Boolean = true, var deadline: Double? = null,
        var delayMs: Int = 0, var clipLimit: Int = 0, var completedClips: Int = 0,
        var resumeURL: String? = null, var resumeSeconds: Double? = null, var resumeToken: String? = null,
        val history: MutableList<String> = mutableListOf())
    private val sessions = mapOf("youtube" to Session(), "instagram" to Session())
    @Volatile private var site = "youtube"
    private val session get() = sessions.getValue(site)
    private lateinit var web: WebView
    private lateinit var chrome: PlayerChrome
    private var dragging = false
    private var dragGeneration = 0
    private var dragClip = ""
    private var panelOpen = false
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    private val handler = Handler(Looper.getMainLooper())
    private var state = JSONObject()
    private var ready = false
    private var foreground = true
    private var restore = false
    private var generation = 0
    private var lastRendered = ""
    private var adScript: ScriptHandler? = null
    private var earlyAdBlock = false
    private var lastBookmarkWrite = 0L
    private var pauseController: com.google.common.util.concurrent.ListenableFuture<androidx.media3.session.MediaController>? = null
    private fun pauseNativeMusic() {
        val token = androidx.media3.session.SessionToken(this,
            ComponentName(this, com.music.laya.playback.PlaybackService::class.java))
        val future = androidx.media3.session.MediaController.Builder(this, token).buildAsync()
        pauseController = future
        future.addListener({
            runCatching { if (!isFinishing && !isDestroyed) future.get().pause() }
        }, androidx.core.content.ContextCompat.getMainExecutor(this))
    }

    private val adBlockScript by lazy { assets.open("youtube-adblock.js").bufferedReader().use { it.readText() } }
    private val prefs by lazy { getSharedPreferences("playback", MODE_PRIVATE) }
    private val engine by lazy {
        listOf("player-core.js", "site-adapters.js", "player-bridge.js").joinToString("\n") {
            assets.open(it).bufferedReader().use { reader -> reader.readText() }
        }
    }
    private val poll = object : Runnable {
        override fun run() {
            if (!foreground) return
            if (ready && owns(web.url)) {
                val expected = generation
                web.evaluateJavascript("JSON.stringify(globalThis.__quietState || {})") { encoded ->
                    if (expected == generation) runCatching {
                        val decoded = org.json.JSONTokener(encoded).nextValue() as? String ?: return@runCatching
                        val fingerprint = "$decoded|${session.speed}|${web.url}"
                        if (fingerprint != lastRendered) { lastRendered = fingerprint; render(JSONObject(decoded)) }
                    }
                }
            }
            handler.postDelayed(this, 400)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pauseNativeMusic()
        if (com.music.laya.BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0 && intent.getBooleanExtra("quietscroll_test_muted", false))
            getSharedPreferences("qa", MODE_PRIVATE).edit().putBoolean("music-muted", true).apply()
        sessions.forEach { (key, value) ->
            value.speed = prefs.getFloat("speed-$key", 1f).toDouble()
            value.adBlock = prefs.getBoolean("block-$key", true)
            value.delayMs = prefs.getInt("delay-$key", 0).takeIf { it in listOf(0, 500, 1000, 2000) } ?: 0
            value.clipLimit = prefs.getInt("limit-$key", 0).takeIf { it in listOf(0, 10, 20, 30, 50) } ?: 0
        }
        site = prefs.getString("last-site", "youtube").orEmpty().takeIf { it in sessions.keys } ?: "youtube"
        chrome = PlayerChrome(this, ::action, {
            dragging = true; dragGeneration = generation; dragClip = state.optString("clipURL")
            command("seekBegin")
        }, { fraction, release ->
            val valid = !release || (dragging && dragGeneration == generation && dragClip == state.optString("clipURL"))
            dragging = false
            if (valid) command("seek", "fraction" to fraction) else command("seekCancel")
        }, { visible -> panelOpen = visible; command("panel", "value" to visible) })
        applyAppearance()
        setContentView(chrome.root)
        chrome.root.requestApplyInsets()
        web = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            webChromeClient = object : WebChromeClient() {
                override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                    if (fullscreenCallback != null) { callback.onCustomViewHidden(); return }
                    fullscreenCallback = callback; chrome.showFullscreen(view)
                }
                override fun onHideCustomView() { exitFullscreen() }
            }
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                    generation++; ready = false; state = JSONObject(); dragging = false; lastRendered = ""
                    chrome.loading(playbackPage(url))
                }
                override fun onPageFinished(view: WebView, url: String?) {
                    if (!owns(url)) { chrome.message("사이트에서 로그인해 주세요"); return }
                    val expected = generation
                    if (site == "youtube" && !earlyAdBlock) {
                        view.evaluateJavascript("globalThis.__quietAdBlockEnabled=${session.adBlock};\n" + adBlockScript, null)
                    }
                    // The shim only stores playback status in page memory. No native API is exposed.
                    val shim = "globalThis.webkit = {messageHandlers:{quietScroll:{postMessage:function(s){globalThis.__quietState=s;}}}};"
                    view.evaluateJavascript(shim + engine) {
                        if (expected != generation) return@evaluateJavascript
                        ready = true
                        command("configure", "auto" to session.auto, "speed" to session.speed,
                            "adBlock" to session.adBlock, "deadline" to session.deadline,
                            "delayMs" to session.delayMs, "clipLimit" to session.clipLimit, "completedClips" to session.completedClips,
                            "resumePosition" to session.resumeURL?.let { JSONObject().put("url", it).put("seconds", session.resumeSeconds ?: 0.0).put("token", session.resumeToken) },
                            "restore" to restore, "suspended" to (!this@QuietScrollVideoActivity.foreground), "panel" to panelOpen)
                        restore = false
                    }
                }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (!request.isForMainFrame) return false
                    if (allowed(request.url)) return false
                    if (request.hasGesture() && request.url.scheme == "https") {
                        AlertDialog.Builder(this@QuietScrollVideoActivity).setMessage("외부 브라우저에서 열까요?\n${request.url.host}")
                            .setPositiveButton("열기") { _, _ -> startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                            .setNegativeButton("취소", null).show()
                    }
                    return true
                }
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    val host = request.url.host ?: return null
                    val adHost = listOf("doubleclick.net", "googlesyndication.com", "googleadservices.com")
                        .any { host == it || host.endsWith(".$it") }
                    val youtubeAd = (host == "youtube.com" || host.endsWith(".youtube.com")) &&
                        (request.url.path?.startsWith("/pagead/") == true || request.url.path == "/api/stats/ads")
                    if (session.adBlock && !request.isForMainFrame && (adHost || youtubeAd)) {
                        return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(byteArrayOf()))
                    }
                    return null
                }
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) { ready = false; session.auto = false; chrome.message("연결을 확인하고 앱 메뉴에서 새로고침해 주세요") }
                }
            }
        }
        installAdFilter()
        chrome.attach(web)
        val saved = bookmark()
        if (saved != null) { session.resumeURL = saved.first; session.resumeSeconds = saved.second; session.resumeToken = java.util.UUID.randomUUID().toString() }
        web.loadUrl(saved?.first ?: home())
        if (intent.getBooleanExtra("open_music", false)) openMusic()
    }
    private fun render(data: JSONObject) {
        if (data.optString("type") != "state" || data.optString("site") != site) return
        state = data
        session.auto = data.optBoolean("auto")
        session.completedClips = data.optInt("completedClips")
        if ((data.optBoolean("resumeApplied") || data.optBoolean("resumeCancelled")) && data.optString("resumeToken") == session.resumeToken) cancelResume()
        session.deadline = if (data.isNull("deadline")) null else data.optDouble("deadline").takeIf { it.isFinite() }
        val tab = if (site == "instagram") "instagram" else if (Uri.parse(web.url).path?.startsWith("/shorts") == true) "shorts" else "youtube"
        chrome.render(data, session.speed, tab, playbackPage(web.url))
        // Music has a native service; web page playback never owns its queue.
        val url = clip(data.optString("clipURL"))
        if (url != null && session.history.lastOrNull() != url) {
            session.history.add(url)
            if (session.history.size > 30) session.history.removeAt(0)
        }
        saveBookmark()
    }
    private fun bookmark(): Pair<String, Double>? = runCatching {
        val saved = JSONObject(prefs.getString("bookmark-$site", "") ?: "")
        val url = clip(saved.optString("url")) ?: return@runCatching null
        val seconds = saved.optDouble("seconds")
        if (!seconds.isFinite() || seconds < 0 || seconds >= 360000) null else url to seconds
    }.getOrNull()
    private fun saveBookmark(force: Boolean = false) {
        if (!state.optBoolean("canSeek") || state.optBoolean("scrubbing") || session.resumeURL != null || state.optBoolean("resuming")) return
        val url = clip(state.optString("clipURL")) ?: return
        val seconds = state.optDouble("currentTime")
        val duration = state.optDouble("duration")
        if (!seconds.isFinite() || !duration.isFinite() || seconds < 0 || seconds >= duration - .5) return
        val now = System.currentTimeMillis()
        if (!force && now - lastBookmarkWrite < 3000) return
        lastBookmarkWrite = now
        prefs.edit().putString("bookmark-$site", JSONObject().put("url", url).put("seconds", seconds).toString()).apply()
    }
    private fun resumeBookmark() {
        val saved = bookmark() ?: return
        command("auto", "value" to false); session.auto = false; restore = false
        session.resumeURL = saved.first; session.resumeSeconds = saved.second
        session.resumeToken = java.util.UUID.randomUUID().toString()
        web.loadUrl(saved.first)
    }
    private fun cancelResume() { session.resumeURL = null; session.resumeSeconds = null; session.resumeToken = null }
    private fun command(type: String, vararg fields: Pair<String, Any?>) {
        if (!ready || !owns(web.url)) return
        val payload = JSONObject().put("type", type)
        fields.forEach { (key, value) -> payload.put(key, value ?: JSONObject.NULL) }
        web.evaluateJavascript("globalThis.QuietScrollPlayer?.command($payload)", null)
    }
    private fun openMusic() { com.music.laya.auth.BrowserLogin.cancel(this); finish() }
    private fun previous() {
        cancelResume()
        if (state.optBoolean("blocked")) { Toast.makeText(this, "댓글·설명을 닫고 다시 눌러 주세요", Toast.LENGTH_SHORT).show(); return }
        if (session.history.size < 2) { command("previous"); return }
        session.history.removeAt(session.history.lastIndex)
        session.auto = false; restore = true
        command("restorePending")
        web.loadUrl(session.history.last())
    }
    private fun switchSite(value: String, target: String? = null) {
        if (site == value && target == null) return
        command("suspend", "value" to true)
        saveBookmark(true)
        site = value; restore = false; ready = false
        cancelResume()
        prefs.edit().putString("last-site", site).apply()
        web.loadUrl(target ?: session.history.lastOrNull() ?: home())
    }
    private fun action(value: String) {
        if (value in listOf("auto", "playPause", "next", "previous")) cancelResume()
        when (value) {
            "music" -> openMusic()
            "youtube" -> { chrome.selectTab("youtube"); switchSite("youtube", "https://m.youtube.com/") }
            "shorts" -> { chrome.selectTab("shorts"); switchSite("youtube", "https://m.youtube.com/shorts/") }
            "instagram" -> { chrome.selectTab("instagram"); switchSite("instagram") }
            "download" -> downloadSheet()
            "menu" -> menu()
            "playback" -> playback()
            "speed" -> speeds()
            "delay" -> delays()
            "clipLimit" -> limits()
            "auto" -> { session.auto = !state.optBoolean("auto"); command("auto", "value" to session.auto) }
            else -> command(value)
        }
    }
    private val lightMode get() = when (AppSettings.themeMode.value) {
        ThemeMode.LIGHT -> true
        ThemeMode.DARK -> false
        ThemeMode.SYSTEM -> resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK != android.content.res.Configuration.UI_MODE_NIGHT_YES
    }
    private fun applyAppearance() {
        chrome.setAppearance(lightMode)
        val canvas = (if (lightMode) com.music.laya.design.PlayerDesign.LIGHT_CANVAS else com.music.laya.design.PlayerDesign.DARK_CANVAS).toInt()
        window.decorView.setBackgroundColor(canvas)
        window.statusBarColor = canvas
        window.navigationBarColor = canvas
        androidx.core.view.WindowInsetsControllerCompat(window, chrome.root).apply {
            isAppearanceLightStatusBars = lightMode
            isAppearanceLightNavigationBars = lightMode
        }
    }
    private fun appearance() {
        chrome.appearanceSheet(AppSettings.themeMode.value) { mode ->
            AppSettings.setThemeMode(mode)
            applyAppearance()
        }
    }
    private fun downloadSheet() {
        chrome.showSheet("동영상 다운로드", "MP4 · 소리 포함 · 최대 720p") { body, dialog ->
            val statusText = TextView(this).apply {
                setPadding(16, 16, 16, 16); textSize = 14f
                setTextColor(if (lightMode) Color.rgb(17, 19, 22) else Color.rgb(245, 245, 245))
            }
            body.addView(statusText)
            val currentId = VideoExports.videoId(state.optString("clipURL").ifBlank { web.url.orEmpty() })
            chrome.sheetRow(body, "download", "현재 영상 저장", "YouTube 일반 영상·쇼츠") {
                if (currentId == null) Toast.makeText(this, "먼저 저장할 YouTube 영상을 열어 주세요", Toast.LENGTH_SHORT).show()
                else androidx.core.content.ContextCompat.startForegroundService(this,
                    Intent(this, VideoExportService::class.java).putExtra("videoId", currentId)
                        .putExtra("title", state.optString("title").ifBlank { web.title.orEmpty() }))
            }
            chrome.sheetRow(body, "close", "다운로드 취소", "완료되지 않은 임시 파일도 삭제해요") { VideoExports.cancel() }
            chrome.sheetRow(body, "play", "저장한 영상 열기", "완료한 MP4 파일") {
                val path = VideoExports.state.value.path
                if (path.startsWith("content://")) runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(path), "video/mp4")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }.onFailure { Toast.makeText(this, "갤러리의 Movies/Voryve에서 확인해 주세요", Toast.LENGTH_LONG).show() }
            }
            val job = lifecycleScope.launch { VideoExports.state.collect { value ->
                val phase = when (value.phase) {
                    "resolving" -> "영상 준비 중"; "downloading" -> "다운로드 중"; "muxing" -> "영상과 소리를 합치는 중"
                    "completed" -> "저장 완료 · Movies/Voryve"; "failed" -> value.message
                    "cancelled" -> "취소됨"; else -> "저장할 영상을 먼저 열어 주세요"
                }
                statusText.text = listOf(value.title, phase, if (value.active) (value.progress * 100).toInt().toString() + "%" else "").filter { it.isNotBlank() }.joinToString("\n")
            } }
            statusText.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) = Unit
                override fun onViewDetachedFromWindow(view: View) { job.cancel() }
            })
        }
    }
    private fun menu() {
        chrome.showSheet("Voryve", "영상에 집중하는 시간") { body, dialog ->
            bookmark()?.let { saved ->
                chrome.sheetRow(body, "play", "이어서 보기", "${if (site == "youtube") "YouTube" else "Reels"} · ${PlayerChrome.clock(saved.second)}부터") { dialog.dismiss(); resumeBookmark() }
            }
            chrome.sheetRow(body, "play", "Music", "지역별 차트 · 음악 검색 · 나의 보관함") { dialog.dismiss(); openMusic() }
            chrome.sheetRow(body, "download", "동영상 다운로드", "MP4 · 소리 포함 · 최대 720p") { dialog.dismiss(); downloadSheet() }
            chrome.sheetRow(body, "sliders", "자동 스크롤·재생 설정", "자동 스크롤 · 넘김 여유 · 시청 종료") { playback() }
            chrome.sheetRow(body, "sliders", "화면 설정", if (lightMode) "라이트 · 음악과 함께 적용" else "다크 · 음악과 함께 적용") { appearance() }
            chrome.sheetRow(body, "link", "링크로 바로 보기", "유튜브 · 쇼츠 · 릴스") { openLink() }
            chrome.sheetRow(body, "focus", "몰입 모드", "조작창을 숨기고 더 크게 보기") { dialog.dismiss(); chrome.setFocus(true) }
            chrome.sheetRow(body, "shield", if (site == "youtube") "유튜브 광고 차단" else "광고 서버 차단",
                if (session.adBlock) "켜짐 · 이 사이트에 적용" else "꺼짐", session.adBlock) {
                session.adBlock = !session.adBlock
                prefs.edit().putBoolean("block-$site", session.adBlock).apply()
                if (site == "youtube") installAdFilter()
                dialog.dismiss(); web.reload()
            }
            chrome.sheetRow(body, "link", "브라우저에서 계정 연결", "Firefox 연결 확장이 필요해요. Chrome은 지원하지 않아요.") {
                dialog.dismiss()
                val service = if (site == "instagram") com.music.laya.auth.BrowserLoginEnvelope.Service.instagram else com.music.laya.auth.BrowserLoginEnvelope.Service.youtube
                com.music.laya.auth.BrowserLogin.begin(this, service, com.music.laya.auth.BrowserLoginEnvelope.Destination.video)?.let {
                    android.widget.Toast.makeText(this, it, android.widget.Toast.LENGTH_LONG).show()
                }
            }
            chrome.sheetRow(body, "refresh", "새로고침", "페이지를 다시 불러오기") { dialog.dismiss(); web.reload() }
            chrome.sheetRow(body, "mark", "앱 정보", "QuietScroll 0.12.0 · 앱 자체 광고 없음") {
                chrome.showSheet("Voryve", "버전 0.12.0") { info, _ ->
                    chrome.note(info, "앱 자체 광고와 분석 SDK가 없습니다. 쇼츠·릴스가 끝나면 자동으로 다음 영상으로 이동합니다.")
                    chrome.note(info, "유튜브 광고 배치·요청·배너를 차단합니다. 영상에 합쳐진 광고와 제작자 협찬은 제외됩니다.")
                    if (!earlyAdBlock) chrome.note(info, "광고 차단이 제한됩니다. Android System WebView를 업데이트해 주세요.")
                }
            }
        }
    }
    private fun playback() {
        chrome.showSheet("재생 설정") { body, dialog ->
            chrome.settingsGroup(body, "재생") { group ->
            chrome.setting(group, "자동 스크롤", if (!state.optBoolean("feed")) "쇼츠·릴스 전용" else if (session.auto) "켜짐" else "꺼짐", session.auto, session.auto || state.optBoolean("canAuto")) { action("auto"); dialog.dismiss() }
            chrome.setting(group, "넘김 여유", if (session.delayMs == 0) "없음" else "${session.delayMs / 1000.0}초") { delays() }
            chrome.setting(group, "재생 속도", PlayerChrome.speedText(session.speed)) { speeds() }
            chrome.setting(group, "이번 영상 반복", if (state.optBoolean("repeat")) "켜짐" else "꺼짐", state.optBoolean("repeat"), state.optBoolean("active")) {
                val value = !state.optBoolean("repeat"); state.put("repeat", value)
                command("repeat", "value" to value); dialog.dismiss()
            }
            }
            val timerLabel = if (state.isNull("remaining")) "설정 안 함" else if (state.optInt("remaining") == 0) "이번 영상 끝에 종료" else "${PlayerChrome.clock(state.optDouble("remaining"))} 남음"
            chrome.settingsGroup(body, "시청 종료") { group ->
                chrome.setting(group, "종료 예약", timerLabel) { timers() }
                chrome.setting(group, "영상 개수로 종료", if (session.clipLimit == 0) "설정 안 함" else "${session.completedClips}/${session.clipLimit}개") { limits() }
            }
            chrome.settingsGroup(body, "보기") { group ->
                chrome.setting(group, "이전 영상", "반복 재생", enabled = session.history.size > 1 || state.optBoolean("canAuto")) { dialog.dismiss(); previous() }
                chrome.setting(group, "몰입 모드", "전체 화면") { dialog.dismiss(); chrome.setFocus(true) }
            }
        }
    }
    private fun delayText(value: Int) = if (value == 0) "즉시 넘김" else "${value / 1000.0}초 · 마지막 장면 유지"
    private fun delays() {
        chrome.showSheet("넘김 여유", "영상이 끝난 뒤 마지막 장면을 잠깐 유지해요.") { body, dialog ->
            intArrayOf(0, 500, 1000, 2000).forEach { value ->
                chrome.sheetRow(body, "next", delayText(value), selected = session.delayMs == value) {
                    session.delayMs = value; prefs.edit().putInt("delay-$site", value).apply()
                    command("delay", "value" to value); dialog.dismiss()
                }
            }
        }
    }
    private fun limits() {
        chrome.showSheet("영상 개수로 종료", "끝까지 본 쇼츠·릴스만 셉니다. 같은 영상의 반복은 한 개로 계산해요.") { body, dialog ->
            intArrayOf(0, 10, 20, 30, 50).forEach { value ->
                chrome.sheetRow(body, "clock", if (value == 0) "개수 제한 끄기" else "${value}개 보고 종료", if (value == session.clipLimit && value > 0) "${session.completedClips}개 시청 · 다시 선택하면 초기화" else null, session.clipLimit == value) {
                    session.clipLimit = value; session.completedClips = 0
                    prefs.edit().putInt("limit-$site", value).apply(); command("clipLimit", "value" to value); dialog.dismiss()
                }
            }
        }
    }
    private fun speeds() {
        chrome.showSheet("재생 속도", "지금 보고 있는 사이트에 적용됩니다.") { body, dialog ->
            doubleArrayOf(.75, 1.0, 1.25, 1.5, 2.0).forEach { value ->
                chrome.sheetRow(body, "speed", PlayerChrome.speedText(value), if (value == 1.0) "기본 속도" else null, session.speed == value) {
                    session.speed = value; prefs.edit().putFloat("speed-$site", value.toFloat()).apply()
                    command("speed", "value" to value); dialog.dismiss()
                }
            }
        }
    }
    private fun timers() {
        chrome.showSheet("언제 멈출까요?", "예약 시간이 지나도 보고 있는 영상은 끝까지 재생해요.") { body, dialog ->
            intArrayOf(0, 10, 20, 30, 60).forEach { value ->
                chrome.sheetRow(body, "clock", if (value == 0) "예약 끄기" else "${value}분 후", selected = value == 0 && state.isNull("remaining")) {
                    command("timer", "minutes" to value); dialog.dismiss()
                }
            }
        }
    }
    private fun installAdFilter() {
        earlyAdBlock = false
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            earlyAdBlock = true
            adScript?.remove(); adScript = null
            adScript = WebViewCompat.addDocumentStartJavaScript(web,
                "globalThis.__quietAdBlockEnabled=${sessions.getValue("youtube").adBlock};\n" + adBlockScript,
                setOf("https://youtube.com", "https://www.youtube.com", "https://m.youtube.com"))
        }
    }
    private fun openLink() {
        chrome.linkEntry { value ->
            val host = Uri.parse(value).host
            val platform = if (host in setOf("instagram.com", "www.instagram.com")) "instagram" else "youtube"
            val url = clip(value, platform)
            if (url == null) false else {
                restore = false; switchSite(platform, url); true
            }
        }
    }
    private fun home() = if (site == "youtube") "https://m.youtube.com/shorts/" else "https://www.instagram.com/reels/"
    private fun playbackPage(url: String?): Boolean {
        if (!owns(url)) return false
        val path = Uri.parse(url).path ?: return false
        return if (site == "youtube") path.startsWith("/shorts") || path == "/watch"
            else path.startsWith("/reel")
    }
    private fun owns(value: String?, platform: String = site): Boolean {
        if (value == null) return false
        val uri = Uri.parse(value)
        return uri.scheme == "https" && uri.host in if (platform == "youtube") setOf("youtube.com", "www.youtube.com", "m.youtube.com") else setOf("instagram.com", "www.instagram.com")
    }
    private fun allowed(uri: Uri) = owns(uri.toString()) || (uri.scheme == "https" && uri.host in
        if (site == "youtube") setOf("accounts.google.com", "consent.google.com", "consent.youtube.com")
        else setOf("www.facebook.com", "m.facebook.com", "accountscenter.instagram.com"))
    private fun clip(value: String, platform: String = site): String? {
        val shared = Uri.parse(value)
        if (platform == "youtube" && shared.scheme == "https" && shared.host == "youtu.be" && Regex("^/[\\w-]+/?$").matches(shared.path ?: "")) {
            return "https://m.youtube.com/watch?v=${shared.path!!.trim('/')}"
        }
        if (!owns(value, platform)) return null
        val uri = Uri.parse(value)
        if (platform == "youtube" && uri.path == "/watch" && Regex("^[\\w-]+$").matches(uri.getQueryParameter("v") ?: "")) {
            return "https://m.youtube.com/watch?v=${uri.getQueryParameter("v")}"
        }
        val pattern = if (platform == "youtube") Regex("^/shorts/[\\w-]+/?$") else Regex("^/reels?/[\\w-]+/?$")
        return if (pattern.matches(uri.path ?: "")) uri.buildUpon().clearQuery().fragment(null).build().toString() else null
    }
    private fun exitFullscreen() {
        val callback = fullscreenCallback ?: return
        fullscreenCallback = null; chrome.hideFullscreen(); callback.onCustomViewHidden()
    }
    override fun onResume() {
        super.onResume(); foreground = true
        if (::web.isInitialized) { web.onResume(); command("suspend", "value" to false); handler.removeCallbacks(poll); handler.post(poll) }
    }
    override fun onPause() {
        saveBookmark(true)
        dragging = false
        foreground = false; handler.removeCallbacks(poll)
        command("suspend", "value" to true)
        web.evaluateJavascript("document.querySelectorAll('video,audio').forEach(v=>v.pause())", null)
        web.onPause(); CookieManager.getInstance().flush(); super.onPause()
    }
    @Deprecated("Legacy back navigation for API 26 support")
    override fun onBackPressed() {
        when {
            fullscreenCallback != null -> exitFullscreen()
            chrome.focused -> chrome.setFocus(false)
            web.canGoBack() -> web.goBack()
            else -> super.onBackPressed()
        }
    }
    override fun onDestroy() {
        pauseController?.let { androidx.media3.session.MediaController.releaseFuture(it) }; pauseController = null
        chrome.dispose(); handler.removeCallbacksAndMessages(null); web.destroy(); super.onDestroy()
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent); setIntent(intent)
        if (intent.getBooleanExtra("open_music", false)) openMusic()
    }
}
