package com.personal.quietscroll

import android.content.Context
import android.graphics.Canvas
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.laya.data.settings.AppSettings
import com.music.laya.ui.components.*
import com.music.laya.ui.components.backdrop.Backdrop
import com.music.laya.ui.theme.LayaTheme

/**
 * A bounded local GPU copy of the video's centre band feeds Music's glass.
 * At most one small copy is pending, at most two per second, and the existing
 * foreground playback poll drives it. It never captures the controls themselves,
 * encodes an image, reads cookies, or writes pixels to storage/network.
 */
internal class VideoBackdropViewport(context: Context) : FrameLayout(context), Backdrop {
    var ambientHost: View? = null
    var onRecorded: (() -> Unit)? = null
    var playbackActive = false
    var focused = false
    var glassEnabled = Build.VERSION.SDK_INT >= 31
        set(value) {
            if (field == value) return
            field = value
            if (!value) clearAmbient()
        }
    private val revision = mutableIntStateOf(0)
    private val callback = android.os.Handler(android.os.Looper.getMainLooper())
    private var front: android.graphics.Bitmap? = null
    private var spare: android.graphics.Bitmap? = null
    private var copying = false
    private var disposed = false
    private var epoch = 0
    private var lastRefresh = 0L
    private val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply { alpha = 180 }
    internal var recordedFrames = 0; private set
    override val isCoordinatesDependent = true

    fun refreshAmbient() {
        val host = ambientHost ?: return
        if (!glassEnabled || !playbackActive || copying || disposed || !isShown || !isAttachedToWindow || width <= 0 || height <= 0) return
        val now = SystemClock.uptimeMillis()
        if (now - lastRefresh < 500) return
        val source = IntArray(2); val root = IntArray(2)
        getLocationInWindow(source); host.getLocationInWindow(root)
        val band = (if (focused) (64 * resources.displayMetrics.density).toInt()
            else root[1] + host.height - host.paddingBottom - source[1] - height).coerceIn(1, height)
        val y = if (focused) source[1] + height - band - (12 * resources.displayMetrics.density).toInt()
            else source[1] + (height - band) / 2
        val inset = width / 10
        val rect = android.graphics.Rect(source[0] + inset, y, source[0] + width - inset, y + band)
        val bw = (rect.width() / 3).coerceIn(1, 360)
        val bh = (band.toFloat() * bw / rect.width()).toInt().coerceAtLeast(1)
        val destination = spare?.takeIf { it.width == bw && it.height == bh }
            ?: android.graphics.Bitmap.createBitmap(bw, bh, android.graphics.Bitmap.Config.ARGB_8888)
        spare = null
        copying = true
        lastRefresh = now
        val window = (context as android.app.Activity).window
        val expected = epoch
        try { android.view.PixelCopy.request(window, rect, destination, { result ->
            copying = false
            if (!disposed && expected == epoch && glassEnabled && result == android.view.PixelCopy.SUCCESS) {
                spare = front
                front = destination
                recordedFrames++
                revision.intValue++
                onRecorded?.invoke()
            } else if (!disposed) spare = destination
        }, callback) } catch (_: IllegalArgumentException) { copying = false; spare = destination }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        clearAmbient()
        post { refreshAmbient() }
    }

    fun clearAmbient() {
        epoch++
        front = null; spare = null
        revision.intValue++
        onRecorded?.invoke()
    }

    fun drawAmbient(canvas: Canvas) {
        val host = ambientHost ?: return
        val image = front ?: return
        if (!glassEnabled) return
        val root = IntArray(2); val source = IntArray(2)
        host.getLocationInWindow(root); getLocationInWindow(source)
        val bottom = host.height - host.paddingBottom - if (focused) (12 * resources.displayMetrics.density).toInt() else 0
        val top = if (focused) bottom - (64 * resources.displayMetrics.density).toInt() else source[1] - root[1] + height
        if (bottom <= top) return
        canvas.drawBitmap(image, null, android.graphics.Rect(0, top, host.width, bottom), paint)
    }

    override fun DrawScope.drawBackdrop(density: Density, coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?) {
        revision.intValue
        val host = ambientHost ?: return
        val position = coordinates?.positionInWindow() ?: return
        val root = IntArray(2); host.getLocationInWindow(root)
        drawIntoCanvas { composeCanvas ->
            val canvas = composeCanvas.nativeCanvas
            canvas.save()
            canvas.translate(root[0] - position.x, root[1] - position.y)
            drawAmbient(canvas)
            canvas.restore()
        }
    }

    fun release() { disposed = true; onRecorded = null; front = null; spare = null }
}

/** The same modifier, blur/lens shader and resolution as Music's GlassNavBar. */
internal fun videoGlassView(context: Context, source: VideoBackdropViewport,
    light: State<Boolean>, radius: Float) = ComposeView(context).apply {
    isClickable = false; isFocusable = false
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    setContent {
        val useGlass by AppSettings.liquidGlass.collectAsStateWithLifecycle()
        val reduceBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
        SideEffect { source.glassEnabled = useGlass && !reduceBlur && Build.VERSION.SDK_INT >= 31 }
        LayaTheme(darkTheme = !light.value) {
            val shape = RoundedCornerShape(radius.dp)
            CompositionLocalProvider(LocalAppBackdrop provides source) {
                val surface = if (useGlass && !reduceBlur && isGlassSupported()) {
                    Modifier.liquidGlass(shape, surfaceTint = glassBarTint())
                } else Modifier.background(MaterialTheme.colorScheme.surface, shape)
                    .border(GLASS_EDGE_WIDTH, GLASS_EDGE_COLOR, shape)
                Box(Modifier.fillMaxSize().then(surface))
            }
        }
    }
}
