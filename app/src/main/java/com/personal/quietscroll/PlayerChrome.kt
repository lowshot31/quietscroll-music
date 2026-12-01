package com.personal.quietscroll

import com.music.laya.R
import com.music.laya.design.PlayerDesign
import com.music.laya.data.settings.ThemeMode

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityManager
import android.text.TextUtils
import android.view.*
import android.widget.*
import org.json.JSONObject

/** QuietScroll's chrome. Service content and social controls stay inside the WebView. */
class PlayerChrome(private val activity: Activity, private val action: (String) -> Unit,
    private val seekStart: () -> Unit, private val seek: (Double, Boolean) -> Unit,
    private val sheetVisibility: (Boolean) -> Unit) {
    private val lightState = androidx.compose.runtime.mutableStateOf(false)
    private var light: Boolean
        get() = lightState.value
        set(value) { lightState.value = value }
    private val bg get() = (if (light) PlayerDesign.LIGHT_CANVAS else PlayerDesign.DARK_CANVAS).toInt()
    private val panel get() = (if (light) PlayerDesign.LIGHT_SURFACE else PlayerDesign.DARK_SURFACE).toInt()
    private val raised get() = (if (light) PlayerDesign.LIGHT_RAISED else PlayerDesign.DARK_RAISED).toInt()
    private val ink get() = (if (light) PlayerDesign.LIGHT_INK else PlayerDesign.DARK_INK).toInt()
    private val muted get() = (if (light) PlayerDesign.LIGHT_MUTED else PlayerDesign.DARK_MUTED).toInt()
    private val separator get() = if (light) 0xffd9dade.toInt() else 0xff333336.toInt()
    private val accent get() = ink
    private fun foreground(color: Int) = if (Color.luminance(color) > .179f) Color.BLACK else Color.WHITE
    private val headerInk get() = ink
    private val glassSecondary get() = if (light) 0xC0000000.toInt() else 0xDCFFFFFF.toInt()
    private val serviceTabs = row()
    private val navigation = row()
    private val musicReturn = icon("music", "음악으로 돌아가기") { action("music") }
    private val pageTitle = label("동영상", 22f, ink, true).apply { gravity = Gravity.CENTER_VERTICAL }
    val root = FrameLayout(activity)
    private val layout = column()
    private val header = row()
    private val viewport = VideoBackdropViewport(activity)
    private val glassViews = mutableListOf<androidx.compose.ui.platform.ComposeView>()
    private lateinit var dockContainer: FrameLayout
    private val dock = column()
    private val timeline = row()
    private val timelinePanel = FrameLayout(activity)
    private val transport = row()
    private val leadingActions = row()
    private val trailingActions = row().apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
    private val status = label("영상을 불러오는 중", 12f, muted)
    private val elapsed = label("0:00", 11f, muted)
    private val duration = label("--:--", 11f, muted)
    private val play = icon("play", "재생") { dispatch("playPause") }
    private val next = icon("next", "다음 영상") { dispatch("next") }
    private val primary = FrameLayout(activity)
    private val primaryTitle = label("자동 스크롤", 13f, ink, true)
    private val primaryState = label("시작", 11f, muted)
    private val primaryGlyph = ImageView(activity)
    private val primaryDot = View(activity)
    private val options = icon("sliders", "재생 설정") { action("playback") }
    private val restore = icon("collapse", "몰입 모드 끝내기") { setFocus(false) }
    private val focusBar = column()
    private lateinit var focusContainer: FrameLayout
    private val focusHandler = Handler(Looper.getMainLooper())
    private val hideFocus = Runnable { focusContainer.visibility = View.GONE }
    private var lastInteraction = 0
    private val tabs = mutableMapOf<String, TextView>()
    private val loading = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal)
    val progress = SeekBar(activity)
    var focused = false; private set
    private var feed = true
    private var playbackPage = true
    private var landscape = false
    private var scrubbing = false
    private var length = 0.0
    private var lastPlay: String? = null
    private var lastPrimary: String? = null
    private var lastGlassClip = ""
    private var lastGlassTime = Double.NaN
    private var sheet: Dialog? = null
    private var fullscreen: View? = null

    init {
        root.setBackgroundColor(bg)
        layout.gravity = Gravity.CENTER_HORIZONTAL
        viewport.ambientHost = root
        val ambient = object : View(activity) {
            override fun onDraw(canvas: Canvas) { viewport.drawAmbient(canvas) }
        }
        if (Build.VERSION.SDK_INT >= 31) ambient.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(dp(16).toFloat(), dp(16).toFloat(), android.graphics.Shader.TileMode.CLAMP))
        viewport.onRecorded = { ambient.invalidate() }
        root.addView(ambient, FrameLayout.LayoutParams(-1, -1))
        root.addView(layout, FrameLayout.LayoutParams(-1, -1))
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val wide = activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            if (wide != landscape) adaptOrientation(wide)
        }
        root.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            insets
        }
        header.setPadding(dp(8), 0, dp(8), 0)
        pageTitle.setPadding(dp(8), 0, 0, 0)
        header.addView(pageTitle, LinearLayout.LayoutParams(0, dp(44), 1f))
        serviceTabs.setPadding(dp(4), dp(4), dp(4), dp(4))
        listOf("youtube" to "YouTube", "shorts" to "Shorts", "instagram" to "Reels").forEach { (key, title) ->
            val tab = button(title) { action(key) }.apply {
                textSize = 12f; setPadding(0, dp(5), 0, dp(4)); compoundDrawablePadding = dp(3)
                setCompoundDrawablesWithIntrinsicBounds(null, LineIcon(key, ink, dp(PlayerDesign.NAV_ICON_SIZE)), null, null)
            }
            tabs[key] = tab
            serviceTabs.addView(tab, LinearLayout.LayoutParams(0, dp(56), 1f))
        }
        navigation.gravity = Gravity.CENTER_VERTICAL
        navigation.setPadding(dp(16), dp(4), dp(16), dp(8))
        navigation.addView(glassShell(serviceTabs, 32f), LinearLayout.LayoutParams(0, dp(64), 1f).apply { marginEnd = dp(10) })
        musicReturn.background = ripple(Color.TRANSPARENT, 32f)
        musicReturn.scaleType = ImageView.ScaleType.CENTER
        musicReturn.setImageDrawable(LineIcon("music", ink, dp(PlayerDesign.NAV_ICON_SIZE)))
        navigation.addView(glassShell(musicReturn, 32f), LinearLayout.LayoutParams(dp(64), dp(64)))
        header.addView(icon("download", "동영상 다운로드") { action("download") }, LinearLayout.LayoutParams(dp(44), dp(48)))
        header.addView(options, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(icon("more", "앱 메뉴") { action("menu") }, LinearLayout.LayoutParams(dp(48), dp(48)))
        layout.addView(header, LinearLayout.LayoutParams(-1, dp(48)))
        loading.progressTintList = ColorStateList.valueOf(accent)
        loading.indeterminateTintList = ColorStateList.valueOf(accent)
        loading.isIndeterminate = true
        layout.addView(loading, LinearLayout.LayoutParams(-1, dp(2)))
        layout.addView(viewport, LinearLayout.LayoutParams(-1, 0, 1f))
        dock.setPadding(dp(12), dp(4), dp(12), dp(4))
        dock.background = null
        dock.elevation = 0f
        dock.outlineProvider = ViewOutlineProvider.BACKGROUND
        status.setPadding(dp(2), 0, dp(2), 0); status.setSingleLine(true)
        status.ellipsize = TextUtils.TruncateAt.END; status.minHeight = dp(PlayerDesign.STATUS_LINE_HEIGHT)

        elapsed.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        elapsed.setPadding(0, dp(12), 0, 0)
        duration.setPadding(0, dp(12), 0, 0)
        duration.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        elapsed.fontFeatureSettings = "tnum"; duration.fontFeatureSettings = "tnum"
        timeline.addView(elapsed, LinearLayout.LayoutParams(dp(42), -1))
        progress.apply {
            max = 1000; isEnabled = false; contentDescription = "영상 재생 위치"
            progressTintList = ColorStateList.valueOf(accent)
            progressBackgroundTintList = ColorStateList.valueOf(Color.rgb(60, 65, 74))
            thumb = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(accent); setSize(dp(10), dp(10)) }
            setPadding(dp(8), dp(12), dp(8), 0); splitTrack = false
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) { scrubbing = true; seekStart() }
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    elapsed.text = clock(value / 1000.0 * length)
                    if (!scrubbing) seek(value / 1000.0, false)
                }
                override fun onStopTrackingTouch(bar: SeekBar) { scrubbing = false; seek(bar.progress / 1000.0, true) }
            })
        }
        timeline.addView(progress, LinearLayout.LayoutParams(0, dp(44), 1f))
        timeline.addView(duration, LinearLayout.LayoutParams(dp(42), -1))
        timelinePanel.addView(timeline, FrameLayout.LayoutParams(-1, dp(44)))
        timelinePanel.addView(status, FrameLayout.LayoutParams(-1, dp(PlayerDesign.STATUS_LINE_HEIGHT), Gravity.TOP))
        dock.addView(timelinePanel, LinearLayout.LayoutParams(-1, dp(44)))
        play.background = ripple(Color.TRANSPARENT, 24f); play.imageTintList = ColorStateList.valueOf(ink)
        play.setImageDrawable(LineIcon("play", ink))
        primary.apply {
            setPadding(dp(6), 0, dp(6), 0)
            isClickable = true; isFocusable = true; setOnClickListener { dispatch("auto") }
        }
        val primaryWords = column().apply {
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        for (word in listOf(primaryTitle, primaryState)) {
            word.gravity = Gravity.CENTER; word.setSingleLine(true); word.ellipsize = TextUtils.TruncateAt.END
            primaryWords.addView(word, LinearLayout.LayoutParams(-1, -2).apply { if (word === primaryState) topMargin = dp(2) })
        }
        primary.addView(primaryWords, FrameLayout.LayoutParams(-1, -1))
        primaryGlyph.setImageDrawable(LineIcon("auto", ink, dp(18)))
        primaryGlyph.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        primary.addView(primaryGlyph, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.START or Gravity.CENTER_VERTICAL))
        primaryDot.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        primary.addView(primaryDot, FrameLayout.LayoutParams(dp(5), dp(5), Gravity.END or Gravity.CENTER_VERTICAL))
        primary.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val textWidth = maxOf(primaryTitle.paint.measureText(primaryTitle.text.toString()),
                primaryState.paint.measureText(primaryState.text.toString()))
            primaryGlyph.visibility = if (right - left >= textWidth + dp(52)) View.VISIBLE else View.INVISIBLE
        }
        play.setPadding(dp(10), dp(10), dp(10), dp(10))
        next.setPadding(dp(10), dp(10), dp(10), dp(10))
        leadingActions.addView(play, LinearLayout.LayoutParams(dp(44), dp(44)))
        trailingActions.addView(next, LinearLayout.LayoutParams(dp(44), dp(44)))
        transport.addView(leadingActions); transport.addView(primary); transport.addView(trailingActions)
        arrangeTransport()
        dock.addView(transport, LinearLayout.LayoutParams(-1, dp(44)))
        dockContainer = glassShell(dock, 28f)
        layout.addView(dockContainer, dockLayout(false))
        layout.addView(navigation, LinearLayout.LayoutParams(-1, dp(80)))
        restore.visibility = View.GONE; restore.background = ripple(panel, 24f)
        focusBar.setPadding(dp(8), dp(8), dp(8), dp(8)); focusBar.background = null
        focusContainer = glassShell(focusBar, 32f)
        focusContainer.visibility = View.GONE
        root.addView(focusContainer, FrameLayout.LayoutParams(dp(360), dp(64), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(12) })
        root.addView(restore, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(8); marginEnd = dp(12)
        })
        serviceTabs.background = null
        selectTab("shorts")
        loading()
    }

    fun setAppearance(useLight: Boolean) {
        light = useLight
        root.setBackgroundColor(bg)
        header.setBackgroundColor(Color.TRANSPARENT)
        serviceTabs.background = null
        pageTitle.setTextColor(ink)
        musicReturn.setImageDrawable(LineIcon("music", ink, dp(PlayerDesign.NAV_ICON_SIZE)))
        musicReturn.background = ripple(Color.TRANSPARENT, 32f)
        (header.getChildAt(header.childCount - 1) as ImageButton).setImageDrawable(LineIcon("more", headerInk))
        val current = tabs.entries.firstOrNull { it.value.isSelected }?.key ?: "shorts"
        tabs.values.forEach { it.tag = null }
        selectTab(current)
        dock.background = null
        play.background = ripple(Color.TRANSPARENT, 24f)
        listOf(status, elapsed, duration).forEach { it.setTextColor(glassSecondary); it.setShadowLayer(dp(1).toFloat(), 0f, 0f, if (light) 0x60FFFFFF else 0xA0000000.toInt()) }
        progress.progressTintList = ColorStateList.valueOf(accent)
        progress.thumbTintList = ColorStateList.valueOf(accent)
        progress.progressBackgroundTintList = ColorStateList.valueOf(if (light) separator else 0xff3c414a.toInt())
        loading.indeterminateTintList = ColorStateList.valueOf(accent)
        play.setImageDrawable(LineIcon(lastPlay ?: "play", ink))
        play.imageTintList = ColorStateList.valueOf(ink)
        next.setImageDrawable(LineIcon("next", ink))
        options.setImageDrawable(LineIcon("sliders", ink))
        restore.setImageDrawable(LineIcon("collapse", ink))
        restore.background = ripple(panel, 24f)
        focusBar.background = null
        stylePrimary(primary.isSelected)
        systemBars(activity.window)
    }

    @Suppress("DEPRECATION")
    private fun systemBars(window: Window) {
        window.statusBarColor = bg
        window.navigationBarColor = bg
        val flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        val previous = window.decorView.systemUiVisibility
        window.decorView.systemUiVisibility = if (light) previous or flags else previous and flags.inv()
    }

    private fun stylePrimary(selected: Boolean) {
        primary.background = ripple(if (selected) accent else (if (light) 0x50FFFFFF else 0x18FFFFFF), 24f)
        val textColor = if (selected) foreground(accent) else ink
        primaryTitle.setTextColor(textColor)
        primaryState.setTextColor(if (selected) textColor else glassSecondary)
        primaryGlyph.setImageDrawable(LineIcon("auto", textColor, dp(18)))
        primaryDot.background = shape(textColor, 3f)
        primaryDot.visibility = if (selected) View.VISIBLE else View.GONE
    }

    fun attach(view: View) { viewport.addView(view, FrameLayout.LayoutParams(-1, -1)) }
    private fun arrangeTransport() {
        val wide = landscape && !focused
        val timelineParent = if (wide) leadingActions else dock
        if (timelinePanel.parent !== timelineParent) {
            (timelinePanel.parent as? ViewGroup)?.removeView(timelinePanel)
            if (wide) leadingActions.addView(timelinePanel, 0, LinearLayout.LayoutParams(0, dp(44), 1f))
            else dock.addView(timelinePanel, 0, LinearLayout.LayoutParams(-1, dp(if (playbackPage) 44 else PlayerDesign.STATUS_LINE_HEIGHT)))
        }
        val sideWidth = dp(44)
        for (side in listOf(leadingActions, trailingActions)) {
            side.layoutParams = if (wide) LinearLayout.LayoutParams(0, dp(44), 1f)
                else LinearLayout.LayoutParams(sideWidth, dp(44))
        }
        primary.layoutParams = LinearLayout.LayoutParams(if (wide) dp(148) else 0, dp(44), if (wide) 0f else 1f).apply {
            marginStart = dp(4); marginEnd = dp(4)
        }
    }
    private fun adaptOrientation(wide: Boolean) {
        landscape = wide
        header.layoutParams = LinearLayout.LayoutParams(if (wide) minOf(root.width, dp(600)) else -1, dp(48))
        dock.gravity = Gravity.CENTER_VERTICAL
        dockContainer.layoutParams = dockLayout(wide)
        arrangeTransport()
        focusContainer.layoutParams = FrameLayout.LayoutParams(minOf(root.width - dp(24), dp(360)), dp(64), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(12) }
        status.visibility = if (wide) View.GONE else View.VISIBLE
        sheet?.window?.setLayout(minOf(activity.resources.displayMetrics.widthPixels, dp(560)), -2)
    }
    fun selectTab(key: String) {
        tabs.forEach { (name, view) ->
            val selected = name == key
            if (view.tag == selected) return@forEach
            view.tag = selected; view.isSelected = selected
            view.setTextColor(if (selected) ink else glassSecondary)
            view.setCompoundDrawablesWithIntrinsicBounds(null, LineIcon(name, if (selected) ink else glassSecondary, dp(PlayerDesign.NAV_ICON_SIZE)), null, null)
            if (selected) pageTitle.text = view.text
            view.typeface = activity.resources.getFont(if (selected) R.font.sf_pro_display_semibold else R.font.sf_pro_display_regular)
            view.background = ripple(if (selected) (if (light) 0x80FFFFFF.toInt() else 0x24FFFFFF) else Color.TRANSPARENT, 28f)

        }
    }
    fun loading(displayPlayer: Boolean = true) {
        playbackPage = displayPlayer
        viewport.playbackActive = false
        viewport.clearAmbient()
        lastGlassClip = ""; lastGlassTime = Double.NaN
        loading.visibility = if (focused) View.GONE else View.VISIBLE
        scrubbing = false; progress.isEnabled = false; progress.progress = 0
        elapsed.text = "0:00"; duration.text = "--:--"; length = 0.0
        status.text = "영상을 불러오는 중"; status.visibility = if (landscape) View.GONE else View.VISIBLE
        timeline.visibility = if (playbackPage) View.VISIBLE else View.GONE
        val timelineHeight = dp(if (playbackPage) 44 else PlayerDesign.STATUS_LINE_HEIGHT)
        if (timelinePanel.parent === dock && timelinePanel.layoutParams.height != timelineHeight)
            timelinePanel.layoutParams = LinearLayout.LayoutParams(-1, timelineHeight)
        transport.visibility = if (playbackPage) View.VISIBLE else View.GONE
        play.isEnabled = false; primary.isEnabled = false; next.isEnabled = false
        primaryState.text = "영상 준비 중"; primary.contentDescription = "자동 스크롤, 영상 준비 중"; lastPrimary = null
        play.alpha = .35f; primary.alpha = .4f; next.alpha = .35f
    }
    fun message(value: String) {
        loading.visibility = View.GONE; status.text = value; status.visibility = if (landscape) View.GONE else View.VISIBLE
    }
    fun render(data: JSONObject, speed: Double, tab: String, displayPlayer: Boolean) {
        playbackPage = displayPlayer
        loading.visibility = View.GONE; selectTab(tab)
        val showNext = tab == "shorts" || tab == "instagram"
        if (feed != showNext) { feed = showNext; arrangeTransport() }
        val active = data.optBoolean("active")
        viewport.playbackActive = active
        val canSeek = data.optBoolean("canSeek")
        val automated = data.optBoolean("auto")
        val paused = data.optBoolean("paused", true)
        val details = mutableListOf<String>()
        if (speed != 1.0) details.add(speedText(speed))
        if (data.optBoolean("repeat")) details.add("반복 중")
        if (!data.isNull("remaining")) details.add(if (data.optInt("remaining") == 0) "이번 영상 끝에 종료" else "${clock(data.optDouble("remaining"))} 후 종료")
        if (data.optBoolean("timerFinished")) details.add("시청 종료")
        if (data.optInt("clipLimit") > 0) details.add("${data.optInt("completedClips")}/${data.optInt("clipLimit")}개 시청")
        // Keep the WebView height stable within a feed. Resizing can move YouTube's active reel offscreen.
        status.visibility = if (landscape) View.GONE else View.VISIBLE
        val reason = data.optString("reason", "")
        val important = !active || data.optBoolean("blocked") || data.optBoolean("timerFinished")
        status.visibility = if (landscape) View.GONE else View.VISIBLE
        val glassClip = data.optString("clipURL")
        val glassTime = data.optDouble("currentTime", 0.0)
        if (active && (!paused || glassClip != lastGlassClip || glassTime != lastGlassTime)) viewport.refreshAmbient()
        lastGlassClip = glassClip; lastGlassTime = glassTime
        status.text = if (important) data.optString("status").take(100) else (listOf(data.optString("status")) + details).filter { it.isNotBlank() }.joinToString("  ·  ")
        timeline.visibility = if (playbackPage) View.VISIBLE else View.GONE
        val timelineHeight = dp(if (playbackPage) 44 else PlayerDesign.STATUS_LINE_HEIGHT)
        if (timelinePanel.parent === dock && timelinePanel.layoutParams.height != timelineHeight)
            timelinePanel.layoutParams = LinearLayout.LayoutParams(-1, timelineHeight)
        transport.visibility = if (playbackPage) View.VISIBLE else View.GONE
        progress.isEnabled = canSeek
        play.isEnabled = active; play.alpha = if (active) 1f else .35f
        next.visibility = if (feed) View.VISIBLE else View.GONE
        next.isEnabled = data.optBoolean("canAuto") && !data.optBoolean("blocked")
        next.alpha = if (next.isEnabled) 1f else .35f
        primary.isEnabled = automated || (feed && data.optBoolean("canAuto")); primary.alpha = if (primary.isEnabled) 1f else .4f
        val playKey = if (paused) "play" else "pause"
        if (playKey != lastPlay) {
            lastPlay = playKey; play.setImageDrawable(LineIcon(playKey, ink))
            play.contentDescription = if (paused) "재생" else "일시정지"
        }
        val sub = if (!feed) "쇼츠·릴스 전용" else if (!active) "영상 준비 중" else if (!automated) "시작" else if (data.optString("autoState") == "waiting") "켜짐 · 대기" else "작동 중"
        val title = "자동 스크롤\n$sub"
        val primaryKey = "$title-$automated-$feed"
        if (primaryKey != lastPrimary) {
            lastPrimary = primaryKey; primaryState.text = sub; primary.contentDescription = "자동 스크롤, $sub"
            val selected = feed && automated
            primary.isSelected = selected
            stylePrimary(selected)
        }
        if (!scrubbing) {
            length = data.optDouble("duration", 0.0)
            progress.progress = (data.optDouble("progress", 0.0).coerceIn(0.0, 1.0) * 1000).toInt()
            elapsed.text = clock(data.optDouble("currentTime", 0.0))
            duration.text = if (length > 0) clock(length) else "--:--"
        }
        val interaction = data.optInt("interactionSerial")
        if (interaction != lastInteraction) { lastInteraction = interaction; if (focused) revealFocusControls() }
    }
    private fun dispatch(value: String) { if (focused) revealFocusControls(); action(value) }
    fun revealFocusControls() {
        if (!focused) return
        focusHandler.removeCallbacks(hideFocus); focusContainer.visibility = View.VISIBLE
        if (!(activity.getSystemService(Activity.ACCESSIBILITY_SERVICE) as AccessibilityManager).isTouchExplorationEnabled) focusHandler.postDelayed(hideFocus, 5000)
    }
    fun setFocus(value: Boolean) {
        focused = value
        viewport.focused = value
        header.visibility = if (value) View.GONE else View.VISIBLE
        navigation.visibility = if (value) View.GONE else View.VISIBLE
        dockContainer.visibility = if (value) View.GONE else View.VISIBLE
        loading.visibility = View.GONE
        restore.visibility = if (value) View.VISIBLE else View.GONE
        (transport.parent as? android.view.ViewGroup)?.removeView(transport)
        if (value) {
            focusBar.addView(transport, LinearLayout.LayoutParams(-1, dp(48))); options.visibility = View.GONE
            focusContainer.layoutParams = FrameLayout.LayoutParams(minOf(root.width - dp(24), dp(360)), dp(64), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(12) }
            revealFocusControls()
        } else {
            focusHandler.removeCallbacks(hideFocus); focusContainer.visibility = View.GONE; options.visibility = View.VISIBLE
            dock.addView(transport, LinearLayout.LayoutParams(-1, dp(44)))
        }
        arrangeTransport()
        if (value) restore.announceForAccessibility("몰입 모드. 돌아가기 버튼으로 조작창을 다시 표시합니다.")
    }
    fun showFullscreen(view: View) {
        fullscreen = view; layout.visibility = View.GONE; restore.visibility = View.GONE
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
    }
    fun hideFullscreen() {
        fullscreen?.let { root.removeView(it) }; fullscreen = null
        layout.visibility = View.VISIBLE; restore.visibility = if (focused) View.VISIBLE else View.GONE
    }
    fun dismissSheet() { sheet?.dismiss() }
    fun dispose() { focusHandler.removeCallbacksAndMessages(null); dismissSheet(); glassViews.forEach { it.disposeComposition() }; viewport.release() }
    fun showSheet(title: String, subtitle: String? = null, build: (LinearLayout, Dialog) -> Unit) {
        // Replace a settings page without briefly releasing the automatic-scroll hold.
        sheet?.setOnDismissListener(null); sheet?.dismiss(); sheet = null
        val dialog = Dialog(activity)
        val body = column().apply {
            setPadding(dp(20), dp(8), dp(20), dp(24))
            background = GradientDrawable().apply {
                setColor(panel); cornerRadii = floatArrayOf(dp(28).toFloat(), dp(28).toFloat(), dp(28).toFloat(), dp(28).toFloat(), 0f, 0f, 0f, 0f)
            }
        }
        val handle = object : FrameLayout(activity) {
            override fun performClick(): Boolean { super.performClick(); dialog.dismiss(); return true }
        }.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        handle.addView(View(activity).apply { background = shape(Color.rgb(78, 82, 92), 2f) },
            FrameLayout.LayoutParams(dp(32), dp(4), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(4) })
        body.addView(handle, LinearLayout.LayoutParams(-1, dp(20)))
        val heading = row()
        heading.addView(label(title, 21f, ink, true).apply { letterSpacing = -.02f }, LinearLayout.LayoutParams(0, -2, 1f))
        heading.addView(icon("close", "닫기") { dialog.dismiss() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        body.addView(heading)
        if (subtitle != null) body.addView(label(subtitle, 12f, muted).apply { setPadding(0, 0, 0, dp(16)); maxLines = 3 })
        build(body, dialog)
        val scroll = object : ScrollView(activity) {
            override fun onMeasure(w: Int, h: Int) {
                val limit = (activity.resources.displayMetrics.heightPixels * .8f).toInt()
                super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(minOf(limit, View.MeasureSpec.getSize(h)), View.MeasureSpec.AT_MOST))
            }
        }.apply { isFillViewport = false; clipToPadding = false; addView(body); isVerticalScrollBarEnabled = false }
        var downY = 0f
        handle.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downY = event.rawY; true }
                MotionEvent.ACTION_MOVE -> { scroll.translationY = (event.rawY - downY).coerceAtLeast(0f); true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (event.actionMasked == MotionEvent.ACTION_UP && kotlin.math.abs(event.rawY - downY) < dp(8)) view.performClick()
                    else if (event.actionMasked == MotionEvent.ACTION_UP && scroll.translationY > dp(72)) dialog.dismiss()
                    else scroll.animate().translationY(0f).setDuration(180).start()
                    true
                }
                else -> false
            }
        }
        dialog.setContentView(scroll)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(.55f); setGravity(Gravity.BOTTOM)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            attributes = attributes.apply { windowAnimations = R.style.QuietSheetAnimation }
            systemBars(this)
        }
        dialog.setOnDismissListener { if (sheet === dialog) { sheet = null; sheetVisibility(false) } }
        sheet = dialog; sheetVisibility(true)
        dialog.show()
        dialog.window?.setLayout(minOf(activity.resources.displayMetrics.widthPixels, dp(560)), -2)
    }
    fun sheetRow(parent: LinearLayout, glyph: String, title: String, detail: String? = null,
        selected: Boolean = false, enabled: Boolean = true, click: () -> Unit) {
        val item = row().apply {
            minimumHeight = dp(64); setPadding(dp(12), dp(10), dp(12), dp(10))
            background = ripple(if (selected) raised else Color.TRANSPARENT, 16f)
            isClickable = enabled; isFocusable = enabled; isEnabled = enabled; alpha = if (enabled) 1f else .4f
            setOnClickListener { if (enabled) click() }
            contentDescription = listOfNotNull(title, detail).joinToString(", ")
        }
        item.addView(ImageView(activity).apply { setImageDrawable(LineIcon(glyph, muted)); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LinearLayout.LayoutParams(dp(20), dp(20)))
        val words = column().apply { setPadding(dp(16), 0, dp(8), 0); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        words.addView(label(title, 15f, ink, true))
        if (detail != null) words.addView(label(detail, 12f, if (selected) ink else muted).apply { setPadding(0, dp(4), 0, 0) })
        item.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        item.addView(ImageView(activity).apply { setImageDrawable(LineIcon(if (selected) "check" else "chevron", if (selected) ink else muted)); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LinearLayout.LayoutParams(dp(20), dp(20)))
        parent.addView(item, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
    }
    fun settingsGroup(parent: LinearLayout, title: String, build: (LinearLayout) -> Unit) {
        parent.addView(label(title, 12f, muted, true).apply { setPadding(dp(14), dp(14), 0, dp(8)) })
        val group = column().apply { background = shape(raised, 12f); setPadding(dp(16), 0, dp(16), 0) }
        parent.addView(group, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        build(group)
    }
    fun setting(parent: LinearLayout, title: String, value: String, selected: Boolean = false, enabled: Boolean = true, click: () -> Unit) {
        if (parent.childCount > 0) parent.addView(View(activity).apply { setBackgroundColor(separator) }, LinearLayout.LayoutParams(-1, 1))
        val item = row().apply {
            minimumHeight = dp(56); setPadding(0, dp(6), 0, dp(6)); background = ripple(Color.TRANSPARENT, 0f)
            isClickable = enabled; isFocusable = enabled; isEnabled = enabled; alpha = if (enabled) 1f else .4f
            contentDescription = "$title, $value"; setOnClickListener { if (enabled) click() }
        }
        item.addView(label(title, 15f, ink).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LinearLayout.LayoutParams(0, -2, 1f))
        if (selected) item.addView(View(activity).apply { background = shape(ink, 3f); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LinearLayout.LayoutParams(dp(5), dp(5)).apply { marginEnd = dp(6) })
        item.addView(label(value, 13f, if (selected) ink else muted).apply { gravity = Gravity.END; maxWidth = dp(145); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO })
        item.addView(ImageView(activity).apply { setImageDrawable(LineIcon("chevron", Color.rgb(110, 110, 116))); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginStart = dp(8) })
        parent.addView(item, LinearLayout.LayoutParams(-1, -2))
    }
    fun appearanceSheet(theme: ThemeMode, change: (ThemeMode) -> Unit) {
        showSheet("화면 설정", "음악과 동영상에 같은 화면 설정을 적용해요.") { body, dialog ->
            listOf(ThemeMode.SYSTEM to "시스템", ThemeMode.DARK to "다크", ThemeMode.LIGHT to "라이트").forEach { (mode, title) ->
                sheetRow(body, "check", title, selected = theme == mode) { dialog.dismiss(); change(mode) }
            }
        }
    }
    fun linkEntry(submit: (String) -> Boolean) {
        showSheet("링크로 바로 보기", "유튜브 영상·쇼츠 또는 인스타 릴스 링크를 붙여넣으세요.") { body, dialog ->
            val input = EditText(activity).apply {
                hint = "https://…"; setTextColor(ink); setHintTextColor(muted); textSize = 15f
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
                maxLines = 3; minimumHeight = dp(56); setPadding(dp(16), dp(12), dp(16), dp(12)); background = shape(raised, 16f)
                contentDescription = "영상 링크"; imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
            }
            body.addView(input, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(16) })
            val open = button("영상 열기", "play") {
                if (submit(input.text.toString().trim())) dialog.dismiss() else input.error = "유튜브 또는 인스타 릴스 링크를 확인해 주세요"
            }
            open.setTextColor(foreground(accent)); open.setCompoundDrawablesWithIntrinsicBounds(LineIcon("play", foreground(accent), dp(18)), null, null, null)
            open.background = ripple(accent, 24f)
            body.addView(open, LinearLayout.LayoutParams(-1, dp(52)))
            input.setOnEditorActionListener { _, id, _ -> if (id == android.view.inputmethod.EditorInfo.IME_ACTION_GO) { open.performClick(); true } else false }
        }
    }
    fun note(parent: LinearLayout, text: String) {
        parent.addView(label(text, 14f, muted).apply { setLineSpacing(dp(5).toFloat(), 1f); setPadding(0, dp(8), 0, dp(16)) })
    }
    private fun label(value: String, size: Float, color: Int, medium: Boolean = false) = TextView(activity).apply {
        text = value; textSize = size; setTextColor(color); includeFontPadding = false
        typeface = activity.resources.getFont(if (medium) R.font.sf_pro_display_semibold else R.font.sf_pro_display_regular)
    }
    private fun button(title: String, glyph: String? = null, click: () -> Unit) = label(title, 13f, ink, true).apply {
        gravity = Gravity.CENTER; isClickable = true; isFocusable = true; minimumHeight = dp(48)
        setPadding(dp(16), 0, dp(16), 0); background = ripple(Color.TRANSPARENT, 24f)
        if (glyph != null) { setCompoundDrawablesWithIntrinsicBounds(LineIcon(glyph, ink, dp(18)), null, null, null); compoundDrawablePadding = dp(8) }
        setOnClickListener { click() }
    }
    private fun icon(glyph: String, title: String, click: () -> Unit) = ImageButton(activity).apply {
        setImageDrawable(LineIcon(glyph, ink)); contentDescription = title; tooltipText = title
        background = ripple(Color.TRANSPARENT, 24f); scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(12), dp(12), dp(12), dp(12)); minimumWidth = dp(48); minimumHeight = dp(48)
        setOnClickListener { click() }
    }
    private fun dockLayout(wide: Boolean) = LinearLayout.LayoutParams(
        if (wide) minOf((root.width - dp(24)).coerceAtLeast(dp(280)), dp(760)) else -1, -2
    ).apply { marginStart = dp(10); marginEnd = dp(10); topMargin = dp(8); bottomMargin = dp(10) }

    private fun glassShell(content: View, radius: Float): FrameLayout {
        val glass = videoGlassView(activity, viewport, lightState, radius)
        glassViews.add(glass)
        return object : FrameLayout(activity) {
            init {
                clipChildren = false
                addView(glass, FrameLayout.LayoutParams(-1, -1))
                addView(content, FrameLayout.LayoutParams(-1, -2))
            }
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                measureChild(content, widthSpec, heightSpec)
                setMeasuredDimension(resolveSize(content.measuredWidth, widthSpec),
                    resolveSize(content.measuredHeight, heightSpec))
                glass.measure(MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY))
            }
        }
    }
    private fun shape(color: Int, radius: Float) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    private fun ripple(color: Int, radius: Float) = RippleDrawable(ColorStateList.valueOf(if (light) 0x18000000 else 0x25FFFFFF), shape(color, radius), shape(Color.WHITE, radius))
    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun dp(value: Int) = dp(value.toFloat())
    private fun dp(value: Float) = (value * activity.resources.displayMetrics.density).toInt()
    companion object {
        fun speedText(value: Double) = "${value.toString().removeSuffix(".0")}×"
        fun clock(value: Double): String {
            val seconds = if (value.isFinite()) value.toInt().coerceAtLeast(0) else 0
            return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
            else "%d:%02d".format(seconds / 60, seconds % 60)
        }
    }
}

/** Small original line icons, drawn at 24 units so they stay crisp at every density. */
private class LineIcon(private val name: String, color: Int, private val size: Int = 66) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; strokeWidth = 1.8f; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    override fun draw(c: Canvas) {
        c.save(); c.translate(bounds.left.toFloat(), bounds.top.toFloat()); c.scale(bounds.width() / 24f, bounds.height() / 24f)
        fun line(vararg points: Float) { val p = Path(); p.moveTo(points[0], points[1]); for (i in 2 until points.size step 2) p.lineTo(points[i], points[i + 1]); c.drawPath(p, paint) }
        when (name) {
            "play" -> { paint.style = Paint.Style.FILL; line(8f, 5f, 19f, 12f, 8f, 19f, 8f, 5f) }
            "pause" -> { c.drawLine(9f, 6f, 9f, 18f, paint); c.drawLine(15f, 6f, 15f, 18f, paint) }
            "next", "previous" -> { if (name == "previous") { c.translate(24f, 0f); c.scale(-1f, 1f) }; line(6f, 5f, 15f, 12f, 6f, 19f, 6f, 5f); line(19f, 5f, 19f, 19f) }
            "auto" -> { line(12f, 3f, 12f, 16f); line(7f, 11f, 12f, 16f, 17f, 11f); line(5f, 21f, 19f, 21f) }
            "more" -> { paint.style = Paint.Style.FILL; listOf(5f, 12f, 19f).forEach { c.drawCircle(it, 12f, 1.4f, paint) } }
            "sliders" -> { line(4f, 7f, 8f, 7f); line(12f, 7f, 20f, 7f); c.drawCircle(10f, 7f, 2f, paint); line(4f, 17f, 12f, 17f); line(16f, 17f, 20f, 17f); c.drawCircle(14f, 17f, 2f, paint) }
            "clock" -> { c.drawCircle(12f, 12f, 9f, paint); line(12f, 7f, 12f, 12f, 16f, 14f) }
            "repeat" -> { line(18f, 4f, 21f, 7f, 18f, 10f); line(21f, 7f, 7f, 7f, 4f, 10f); line(6f, 20f, 3f, 17f, 6f, 14f); line(3f, 17f, 17f, 17f, 20f, 14f) }
            "speed" -> { c.drawArc(3f, 4f, 21f, 22f, 160f, 220f, false, paint); line(12f, 13f, 17f, 8f); c.drawCircle(12f, 13f, 1f, paint) }
            "focus" -> { line(4f, 9f, 4f, 4f, 9f, 4f); line(15f, 4f, 20f, 4f, 20f, 9f); line(20f, 15f, 20f, 20f, 15f, 20f); line(9f, 20f, 4f, 20f, 4f, 15f) }
            "collapse" -> { line(4f, 9f, 9f, 9f, 9f, 4f); line(15f, 4f, 15f, 9f, 20f, 9f); line(20f, 15f, 15f, 15f, 15f, 20f); line(9f, 20f, 9f, 15f, 4f, 15f) }
            "close" -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
            "check" -> line(5f, 12f, 10f, 17f, 19f, 7f)
            "chevron" -> line(9f, 6f, 15f, 12f, 9f, 18f)
            "link" -> { c.drawArc(3f, 8f, 14f, 19f, 45f, 270f, false, paint); c.drawArc(10f, 3f, 21f, 14f, 225f, 270f, false, paint); line(8f, 16f, 16f, 8f) }
            "shield" -> { line(12f, 3f, 20f, 6f, 19f, 15f, 16f, 19f, 12f, 22f, 8f, 19f, 5f, 15f, 4f, 6f, 12f, 3f); line(8f, 12f, 11f, 15f, 16f, 9f) }
            "refresh" -> { c.drawArc(4f, 4f, 20f, 20f, 30f, 300f, false, paint); line(20f, 4f, 20f, 9f, 15f, 9f) }
            "youtube" -> { c.drawRoundRect(2f, 5f, 22f, 19f, 5f, 5f, paint); line(10f, 9f, 16f, 12f, 10f, 15f, 10f, 9f) }
            "shorts" -> { line(8f, 3f, 18f, 3f, 15f, 8f, 20f, 10f, 16f, 21f, 6f, 21f, 9f, 16f, 4f, 14f, 8f, 3f); line(10f, 9f, 15f, 12f, 10f, 15f) }
            "instagram" -> { c.drawRoundRect(3f, 3f, 21f, 21f, 5f, 5f, paint); line(3f, 9f, 21f, 9f); line(8f, 3f, 12f, 9f); line(14f, 3f, 18f, 9f); line(10f, 12f, 16f, 15f, 10f, 18f, 10f, 12f) }
            "music" -> { line(9f, 18f, 9f, 5f, 20f, 3f, 20f, 16f); line(9f, 8f, 20f, 6f); c.drawOval(3f, 17f, 9f, 21f, paint); c.drawOval(14f, 15f, 20f, 19f, paint) }
            "mark" -> { c.drawRoundRect(4f, 3f, 20f, 21f, 6f, 6f, paint); line(9f, 8f, 15f, 12f, 9f, 16f); line(16f, 18f, 21f, 23f) }
        }
        c.restore()
    }
}
