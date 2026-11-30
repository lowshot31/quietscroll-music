package com.personal.quietscroll

import com.music.laya.R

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
    private var light = false
    private var customAccent: Int? = null
    private val bg get() = if (light) 0xfffafafb.toInt() else 0xff0f0f10.toInt()
    private val panel get() = if (light) Color.WHITE else 0xff18181a.toInt()
    private val raised get() = if (light) 0xffeeeff1.toInt() else 0xff232326.toInt()
    private val ink get() = if (light) 0xff202126.toInt() else 0xfff5f6f8.toInt()
    private val muted get() = if (light) 0xff5d606a.toInt() else 0xffa8adb8.toInt()
    private val separator get() = if (light) 0xffd9dade.toInt() else 0xff333336.toInt()
    private val accent get() = customAccent ?: if (light) 0xff303136.toInt() else 0xffeeeff1.toInt()
    private fun foreground(color: Int) = if (Color.luminance(color) > .179f) Color.BLACK else Color.WHITE
    private val headerInk get() = ink
    private val serviceTabs = row()
    val root = FrameLayout(activity)
    private val layout = column()
    private val header = row()
    private val viewport = FrameLayout(activity)
    private val dock = column()
    private val timeline = row()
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
    private val focusHandler = Handler(Looper.getMainLooper())
    private val hideFocus = Runnable { focusBar.visibility = View.GONE }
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
    private var sheet: Dialog? = null
    private var fullscreen: View? = null

    init {
        root.setBackgroundColor(bg)
        layout.gravity = Gravity.CENTER_HORIZONTAL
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
        val music = icon("music", "음악으로 돌아가기") { action("music") }
        header.addView(music, LinearLayout.LayoutParams(dp(48), dp(48)))
        serviceTabs.setPadding(dp(4), dp(4), dp(4), dp(4))
        listOf("youtube" to "YouTube", "shorts" to "Shorts", "instagram" to "Reels").forEach { (key, title) ->
            val tab = button(title) { action(key) }.apply { textSize = 12f; setPadding(0, 0, 0, 0) }
            tabs[key] = tab
            serviceTabs.addView(tab, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        header.addView(serviceTabs, LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginStart = dp(4); marginEnd = dp(4) })
        header.addView(icon("more", "앱 메뉴") { action("menu") }, LinearLayout.LayoutParams(dp(48), dp(48)))
        layout.addView(header, LinearLayout.LayoutParams(-1, dp(72)))
        loading.progressTintList = ColorStateList.valueOf(accent)
        loading.indeterminateTintList = ColorStateList.valueOf(accent)
        loading.isIndeterminate = true
        layout.addView(loading, LinearLayout.LayoutParams(-1, dp(2)))
        layout.addView(viewport, LinearLayout.LayoutParams(-1, 0, 1f))
        dock.setPadding(dp(16), dp(10), dp(16), dp(12))
        dock.background = chromeSurface(30f)
        dock.elevation = dp(5).toFloat()
        dock.outlineProvider = ViewOutlineProvider.BACKGROUND
        status.setPadding(dp(2), 0, dp(2), 0); status.setSingleLine(true)
        status.ellipsize = TextUtils.TruncateAt.END; status.minHeight = dp(20)
        dock.addView(status, LinearLayout.LayoutParams(-1, -2))
        elapsed.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        duration.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        elapsed.fontFeatureSettings = "tnum"; duration.fontFeatureSettings = "tnum"
        timeline.addView(elapsed, LinearLayout.LayoutParams(dp(42), -1))
        progress.apply {
            max = 1000; isEnabled = false; contentDescription = "영상 재생 위치"
            progressTintList = ColorStateList.valueOf(accent)
            progressBackgroundTintList = ColorStateList.valueOf(Color.rgb(60, 65, 74))
            thumb = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(accent); setSize(dp(10), dp(10)) }
            setPadding(dp(8), 0, dp(8), 0); splitTrack = false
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
        timeline.addView(progress, LinearLayout.LayoutParams(0, dp(48), 1f))
        timeline.addView(duration, LinearLayout.LayoutParams(dp(42), -1))
        dock.addView(timeline, LinearLayout.LayoutParams(-1, dp(48)))
        play.background = ripple(raised, 24f); play.imageTintList = ColorStateList.valueOf(ink)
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
        leadingActions.addView(play, LinearLayout.LayoutParams(dp(48), dp(48)))
        trailingActions.addView(next, LinearLayout.LayoutParams(dp(48), dp(48)))
        trailingActions.addView(options, LinearLayout.LayoutParams(dp(48), dp(48)))
        transport.addView(leadingActions); transport.addView(primary); transport.addView(trailingActions)
        arrangeTransport()
        dock.addView(transport, LinearLayout.LayoutParams(-1, dp(48)))
        layout.addView(dock, dockLayout(false))
        restore.visibility = View.GONE; restore.background = ripple(panel, 24f)
        focusBar.setPadding(dp(8), dp(8), dp(8), dp(8)); focusBar.background = shape(panel, 28f)
        focusBar.visibility = View.GONE
        root.addView(focusBar, FrameLayout.LayoutParams(dp(360), dp(64), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(12) })
        root.addView(restore, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(8); marginEnd = dp(12)
        })
        serviceTabs.background = chromeSurface(28f)
        selectTab("shorts")
        loading()
    }

    fun setAppearance(useLight: Boolean, color: Int?) {
        light = useLight
        customAccent = color
        root.setBackgroundColor(bg)
        header.setBackgroundColor(Color.TRANSPARENT)
        serviceTabs.background = chromeSurface(28f)
        (header.getChildAt(0) as ImageButton).setImageDrawable(LineIcon("music", headerInk))
        (header.getChildAt(header.childCount - 1) as ImageButton).setImageDrawable(LineIcon("more", headerInk))
        val current = tabs.entries.firstOrNull { it.value.isSelected }?.key ?: "shorts"
        tabs.values.forEach { it.tag = null }
        selectTab(current)
        dock.background = chromeSurface(30f)
        play.background = ripple(raised, 24f)
        listOf(status, elapsed, duration).forEach { it.setTextColor(muted) }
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
        focusBar.background = shape(panel, 28f)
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
        primary.background = ripple(if (selected) accent else raised, 24f)
        val textColor = if (selected) foreground(accent) else ink
        primaryTitle.setTextColor(textColor)
        primaryState.setTextColor(if (selected) textColor else muted)
        primaryGlyph.setImageDrawable(LineIcon("auto", textColor, dp(18)))
        primaryDot.background = shape(textColor, 3f)
        primaryDot.visibility = if (selected) View.VISIBLE else View.GONE
    }

    fun attach(view: View) { viewport.addView(view, FrameLayout.LayoutParams(-1, -1)) }
    private fun arrangeTransport() {
        val wide = landscape && !focused
        val timelineParent = if (wide) leadingActions else dock
        if (timeline.parent !== timelineParent) {
            (timeline.parent as? ViewGroup)?.removeView(timeline)
            if (wide) leadingActions.addView(timeline, 0, LinearLayout.LayoutParams(0, dp(48), 1f))
            else dock.addView(timeline, 1, LinearLayout.LayoutParams(-1, dp(48)))
        }
        val sideWidth = if (feed && !focused) dp(96) else dp(48)
        for (side in listOf(leadingActions, trailingActions)) {
            side.layoutParams = if (wide) LinearLayout.LayoutParams(0, dp(48), 1f)
                else LinearLayout.LayoutParams(sideWidth, dp(48))
        }
        primary.layoutParams = LinearLayout.LayoutParams(if (wide) dp(148) else 0, dp(48), if (wide) 0f else 1f).apply {
            marginStart = dp(4); marginEnd = dp(4)
        }
    }
    private fun adaptOrientation(wide: Boolean) {
        landscape = wide
        header.layoutParams = LinearLayout.LayoutParams(if (wide) minOf(root.width, dp(600)) else -1, dp(72))
        dock.gravity = Gravity.CENTER_VERTICAL
        dock.layoutParams = dockLayout(wide)
        arrangeTransport()
        focusBar.layoutParams = FrameLayout.LayoutParams(minOf(root.width - dp(24), dp(360)), dp(64), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(12) }
        status.visibility = if (wide) View.GONE else View.VISIBLE
        sheet?.window?.setLayout(minOf(activity.resources.displayMetrics.widthPixels, dp(560)), -2)
    }
    fun selectTab(key: String) {
        tabs.forEach { (name, view) ->
            val selected = name == key
            if (view.tag == selected) return@forEach
            view.tag = selected; view.isSelected = selected
            view.setTextColor(if (selected) foreground(accent) else muted)
            view.typeface = Typeface.create(if (selected) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
            view.background = ripple(if (selected) accent else Color.TRANSPARENT, 24f)

        }
    }
    fun loading(displayPlayer: Boolean = true) {
        playbackPage = displayPlayer
        loading.visibility = if (focused) View.GONE else View.VISIBLE
        scrubbing = false; progress.isEnabled = false; progress.progress = 0
        elapsed.text = "0:00"; duration.text = "--:--"; length = 0.0
        status.text = "영상을 불러오는 중"; status.visibility = if (landscape) View.GONE else View.VISIBLE
        timeline.visibility = if (playbackPage) View.VISIBLE else View.GONE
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
        val important = !active || reason !in listOf("", "null") || data.optBoolean("timerFinished")
        status.text = if (important) data.optString("status").take(100) else (listOf(data.optString("status")) + details).filter { it.isNotBlank() }.joinToString("  ·  ")
        timeline.visibility = if (playbackPage) View.VISIBLE else View.GONE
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
        focusHandler.removeCallbacks(hideFocus); focusBar.visibility = View.VISIBLE
        if (!(activity.getSystemService(Activity.ACCESSIBILITY_SERVICE) as AccessibilityManager).isTouchExplorationEnabled) focusHandler.postDelayed(hideFocus, 5000)
    }
    fun setFocus(value: Boolean) {
        focused = value
        header.visibility = if (value) View.GONE else View.VISIBLE
        dock.visibility = if (value) View.GONE else View.VISIBLE
        loading.visibility = View.GONE
        restore.visibility = if (value) View.VISIBLE else View.GONE
        (transport.parent as? android.view.ViewGroup)?.removeView(transport)
        if (value) {
            focusBar.addView(transport, LinearLayout.LayoutParams(-1, dp(48))); options.visibility = View.GONE
            focusBar.layoutParams = FrameLayout.LayoutParams(minOf(root.width - dp(24), dp(360)), dp(64), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(12) }
            revealFocusControls()
        } else {
            focusHandler.removeCallbacks(hideFocus); focusBar.visibility = View.GONE; options.visibility = View.VISIBLE
            dock.addView(transport, LinearLayout.LayoutParams(-1, dp(48)))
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
    fun dispose() { focusHandler.removeCallbacksAndMessages(null); dismissSheet() }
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
    fun appearanceSheet(hex: String, change: (Boolean, String) -> Unit) {
        showSheet("화면 설정") { body, _ ->
            body.isFocusableInTouchMode = true
            val modes = row().apply { background = shape(raised, 14f); setPadding(dp(4), dp(4), dp(4), dp(4)) }
            listOf(false to "다크", true to "라이트").forEach { (value, title) ->
                val choice = button(title) { change(value, hex) }.apply {
                    isSelected = light == value
                    background = ripple(if (isSelected) panel else Color.TRANSPARENT, 10f)
                    setTextColor(if (isSelected) ink else muted)
                }
                modes.addView(choice, LinearLayout.LayoutParams(0, dp(44), 1f))
            }
            body.addView(modes)
            body.addView(label("강조색", 14f, ink, true).apply { setPadding(dp(4), dp(24), 0, dp(4)) })
            val swatches = row()
            listOf("#FF8274", "#B1F5CB", "#8EBBFF", "#BB9EFB", "#FFD079").forEach { value ->
                val sample = Color.parseColor(value)
                val choice = FrameLayout(activity).apply {
                    contentDescription = value; isSelected = value.equals(hex, ignoreCase = true)
                    isFocusable = true; setOnClickListener { change(light, value) }
                    addView(ImageView(activity).apply {
                        background = shape(sample, 16f).apply { setStroke(dp(1), separator) }
                        if (value.equals(hex, ignoreCase = true)) setImageDrawable(LineIcon("check", foreground(sample)))
                        setPadding(dp(6), dp(6), dp(6), dp(6))
                    }, FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER))
                }
                swatches.addView(choice, LinearLayout.LayoutParams(0, dp(48), 1f))
            }
            body.addView(swatches)
            val field = row().apply { background = shape(raised, 12f); setPadding(dp(12), 0, 0, 0) }
            val input = EditText(activity).apply {
                setSingleLine(); setText(hex); hint = "#RRGGBB"; contentDescription = "강조색 HEX"
                setTextColor(ink); setHintTextColor(muted); background = null
                typeface = Typeface.MONOSPACE; textSize = 16f
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            }
            val apply = button("적용") {
                val digits = input.text.toString().trim().removePrefix("#")
                if (digits.matches(Regex("[0-9a-fA-F]{6}"))) change(light, "#" + digits.uppercase())
                else input.error = "여섯 자리 HEX 색상을 입력하세요."
            }
            input.setOnEditorActionListener { _, id, _ ->
                if (id == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) { apply.performClick(); true } else false
            }
            field.addView(input, LinearLayout.LayoutParams(0, dp(48), 1f))
            field.addView(apply)
            body.addView(field, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            body.addView(button("기본색 복원") { change(light, "") })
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
        typeface = Typeface.create(if (medium) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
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

    private fun chromeSurface(radius: Float): GradientDrawable {
        fun mix(base: Int, tint: Int, amount: Float): Int = Color.rgb(
            (Color.red(base) * (1 - amount) + Color.red(tint) * amount).toInt(),
            (Color.green(base) * (1 - amount) + Color.green(tint) * amount).toInt(),
            (Color.blue(base) * (1 - amount) + Color.blue(tint) * amount).toInt()
        )
        return GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(mix(raised, accent, .07f), panel)).apply {
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(1).coerceAtLeast(1), if (light) 0x16000000 else 0x28ffffff)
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
            "music" -> { line(9f, 18f, 9f, 5f, 20f, 3f, 20f, 16f); line(9f, 8f, 20f, 6f); c.drawOval(3f, 17f, 9f, 21f, paint); c.drawOval(14f, 15f, 20f, 19f, paint) }
            "mark" -> { c.drawRoundRect(4f, 3f, 20f, 21f, 6f, 6f, paint); line(9f, 8f, 15f, 12f, 9f, 16f); line(16f, 18f, 21f, 23f) }
        }
        c.restore()
    }
}
