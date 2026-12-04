package com.personal.quietscroll

import android.content.Intent
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.assertTrue
import org.json.JSONTokener
import org.json.JSONObject

/** Opt-in integration check. Never reads cookies or signs into an account. */
@RunWith(AndroidJUnit4::class)
class VideoConnectionInstrumentedTest {
    @Test fun liveVideoPublishesPlaybackStateAndUsesBottomNavigation() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("live_video_qa") == "1")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(instrumentation.targetContext, QuietScrollVideoActivity::class.java)
            .putExtra("quietscroll_test_muted", true)
        ActivityScenario.launch<QuietScrollVideoActivity>(intent).use { scenario ->
            lateinit var currentActivity: QuietScrollVideoActivity
            scenario.onActivity { currentActivity = it }
            fun onMain(block: (QuietScrollVideoActivity) -> Unit) {
                val done = CountDownLatch(1)
                val failure = java.util.concurrent.atomic.AtomicReference<Throwable?>()
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    try { block(currentActivity) } catch (error: Throwable) { failure.set(error) }
                    finally { done.countDown() }
                }
                assertTrue("Main thread did not respond within five seconds", done.await(5, TimeUnit.SECONDS))
                failure.get()?.let { throw it }
            }
            try {
            onMain { activity ->
                val action = QuietScrollVideoActivity::class.java.getDeclaredMethod("action", String::class.java).apply { isAccessible = true }
                action.invoke(activity, "youtube")
                action.invoke(activity, "shorts")
            }
            var last = ""
            val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(25)
            do {
                val latch = CountDownLatch(1)
                onMain { activity ->
                    val field = QuietScrollVideoActivity::class.java.getDeclaredField("web").apply { isAccessible = true }
                    val web = field.get(activity) as WebView
                    web.evaluateJavascript("""JSON.stringify({
                      bridge:!!globalThis.QuietScrollPlayer,
                      stateType:globalThis.__quietState?.type,
                      active:globalThis.__quietState?.active,
                      paused:globalThis.__quietState?.paused,
                      time:globalThis.__quietState?.currentTime,
                      duration:globalThis.__quietState?.duration,
                      videos:document.querySelectorAll('video').length,
                      ready:document.readyState,
                      host:location.hostname
                    })""") { encoded ->
                        val decoded = (JSONTokener(encoded).nextValue() as? String).orEmpty()
                        val chrome = QuietScrollVideoActivity::class.java.getDeclaredField("chrome").apply { isAccessible = true }.get(activity)
                        val durationView = PlayerChrome::class.java.getDeclaredField("duration").apply { isAccessible = true }.get(chrome) as android.widget.TextView
                        val backdrop = PlayerChrome::class.java.getDeclaredField("viewport").apply { isAccessible = true }.get(chrome) as VideoBackdropViewport
                        last = JSONObject(decoded).put("nativeDuration", durationView.text.toString()).put("glassFrames", backdrop.recordedFrames).toString()
                        latch.countDown()
                    }
                }
                assertTrue("WebView diagnostic callback timed out", latch.await(5, TimeUnit.SECONDS))
                if (runCatching { JSONObject(last).optString("stateType") == "state" && JSONObject(last).optBoolean("active") && JSONObject(last).optDouble("duration") > 0 && JSONObject(last).optDouble("time") > 0.5 && JSONObject(last).optString("nativeDuration") != "--:--" && JSONObject(last).optInt("glassFrames") > 0 }.getOrDefault(false)) break
                Thread.sleep(500)
            } while (System.nanoTime() < until)
            println("VORYVE_VIDEO_DIAGNOSTIC " + last)
            assertTrue("Visible Shorts playback never reached native controls: $last", JSONObject(last).optBoolean("active") && JSONObject(last).optDouble("duration") > 0 && JSONObject(last).optDouble("time") > 0.5 && JSONObject(last).optString("nativeDuration") != "--:--" && JSONObject(last).optInt("glassFrames") > 0)
            if (InstrumentationRegistry.getArguments().getString("capture_video_qa") == "1") {
                val bitmap = instrumentation.uiAutomation.takeScreenshot()
                val output = java.io.File(instrumentation.targetContext.cacheDir, "video-player-dark.png")
                output.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
            onMain { activity ->
                val chrome = QuietScrollVideoActivity::class.java.getDeclaredField("chrome").apply { isAccessible = true }.get(activity) as PlayerChrome
                val navigation = PlayerChrome::class.java.getDeclaredField("navigation").apply { isAccessible = true }.get(chrome) as android.view.View
                val dock = PlayerChrome::class.java.getDeclaredField("dock").apply { isAccessible = true }.get(chrome) as android.view.ViewGroup
                val navPosition = IntArray(2); val dockPosition = IntArray(2)
                navigation.getLocationInWindow(navPosition); dock.getLocationInWindow(dockPosition)
                assertTrue("Service navigation must sit below the transport, matching Music", navPosition[1] >= dockPosition[1] + dock.height)
                val density = activity.resources.displayMetrics.density
                println("VORYVE_DOCK_DP " + dock.height / density + " children=" + (0 until dock.childCount).map { dock.getChildAt(it).height / density })
                assertTrue("Video dock must stay within 96dp including status and seek: " + dock.height / density, dock.height / density <= 97)
                val music = PlayerChrome::class.java.getDeclaredField("musicReturn").apply { isAccessible = true }.get(chrome) as android.widget.ImageButton
                assertTrue("Music shortcut glyph must match Music's 25dp", music.drawable.intrinsicWidth / density in 24f..26f)
                if (!JSONObject(last).optBoolean("paused")) {
                    QuietScrollVideoActivity::class.java.getDeclaredMethod("action", String::class.java).apply { isAccessible = true }.invoke(activity, "playPause")
                }
            }
            Thread.sleep(1000)
            var recordedBefore = 0
            onMain { activity ->
                val chrome = QuietScrollVideoActivity::class.java.getDeclaredField("chrome").apply { isAccessible = true }.get(activity) as PlayerChrome
                val viewport = PlayerChrome::class.java.getDeclaredField("viewport").apply { isAccessible = true }.get(chrome) as VideoBackdropViewport
                recordedBefore = viewport.recordedFrames
                assertTrue("Live page must supply the shared glass backdrop", recordedBefore > 0)
            }
            Thread.sleep(1200)
            onMain { activity ->
                val chrome = QuietScrollVideoActivity::class.java.getDeclaredField("chrome").apply { isAccessible = true }.get(activity) as PlayerChrome
                val viewport = PlayerChrome::class.java.getDeclaredField("viewport").apply { isAccessible = true }.get(chrome) as VideoBackdropViewport
                val extra = viewport.recordedFrames - recordedBefore
                println("VORYVE_GLASS_PAUSED_CAPTURE_DELTA " + extra)
                assertTrue("Paused glass must not run its own capture loop", extra <= 3)
                chrome.setAppearance(true)
            }
            Thread.sleep(500)
            if (InstrumentationRegistry.getArguments().getString("capture_video_qa") == "1") {
                val bitmap = instrumentation.uiAutomation.takeScreenshot()
                java.io.File(instrumentation.targetContext.cacheDir, "video-player-light.png").outputStream().use {
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
                bitmap.recycle()
            }
            onMain { activity ->
                activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
            val rotateUntil = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
            var wide = false
            do {
                onMain { activity -> wide = activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE }
                if (!wide) Thread.sleep(250)
            } while (!wide && System.nanoTime() < rotateUntil)
            assertTrue("Video must adapt to landscape", wide)
            onMain { activity ->
                val chrome = QuietScrollVideoActivity::class.java.getDeclaredField("chrome").apply { isAccessible = true }.get(activity) as PlayerChrome
                chrome.setFocus(true); chrome.setFocus(false)
                assertTrue("Focus mode must restore its controls", !chrome.focused)
            }
            } finally {
                onMain { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT; it.finish() }
            }
        }
    }
}
