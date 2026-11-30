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
            scenario.onActivity { activity ->
                val action = QuietScrollVideoActivity::class.java.getDeclaredMethod("action", String::class.java).apply { isAccessible = true }
                action.invoke(activity, "youtube")
                action.invoke(activity, "shorts")
            }
            var last = ""
            val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(25)
            do {
                val latch = CountDownLatch(1)
                scenario.onActivity { activity ->
                    val field = QuietScrollVideoActivity::class.java.getDeclaredField("web").apply { isAccessible = true }
                    val web = field.get(activity) as WebView
                    web.evaluateJavascript("""JSON.stringify({
                      bridge:!!globalThis.QuietScrollPlayer,
                      stateType:globalThis.__quietState?.type,
                      active:globalThis.__quietState?.active,
                      time:globalThis.__quietState?.currentTime,
                      duration:globalThis.__quietState?.duration,
                      videos:document.querySelectorAll('video').length,
                      ready:document.readyState,
                      host:location.hostname
                    })""") { encoded ->
                        val decoded = (JSONTokener(encoded).nextValue() as? String).orEmpty()
                        val chrome = QuietScrollVideoActivity::class.java.getDeclaredField("chrome").apply { isAccessible = true }.get(activity)
                        val durationView = PlayerChrome::class.java.getDeclaredField("duration").apply { isAccessible = true }.get(chrome) as android.widget.TextView
                        last = JSONObject(decoded).put("nativeDuration", durationView.text.toString()).toString()
                        latch.countDown()
                    }
                }
                assertTrue("WebView diagnostic callback timed out", latch.await(5, TimeUnit.SECONDS))
                if (runCatching { JSONObject(last).optString("stateType") == "state" && JSONObject(last).optBoolean("active") && JSONObject(last).optDouble("duration") > 0 && JSONObject(last).optDouble("time") > 0.5 && JSONObject(last).optString("nativeDuration") != "--:--" }.getOrDefault(false)) break
                Thread.sleep(500)
            } while (System.nanoTime() < until)
            println("VORYVE_VIDEO_DIAGNOSTIC " + last)
            assertTrue("Visible Shorts playback never reached native controls: $last", JSONObject(last).optBoolean("active") && JSONObject(last).optDouble("duration") > 0 && JSONObject(last).optDouble("time") > 0.5 && JSONObject(last).optString("nativeDuration") != "--:--")
            if (InstrumentationRegistry.getArguments().getString("capture_video_qa") == "1") {
                val bitmap = instrumentation.uiAutomation.takeScreenshot()
                val output = java.io.File(instrumentation.targetContext.cacheDir, "video-player-dark.png")
                output.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
            scenario.onActivity { activity ->
                val chrome = QuietScrollVideoActivity::class.java.getDeclaredField("chrome").apply { isAccessible = true }.get(activity) as PlayerChrome
                val navigation = PlayerChrome::class.java.getDeclaredField("navigation").apply { isAccessible = true }.get(chrome) as android.view.View
                val dock = PlayerChrome::class.java.getDeclaredField("dock").apply { isAccessible = true }.get(chrome) as android.view.View
                val navPosition = IntArray(2); val dockPosition = IntArray(2)
                navigation.getLocationInWindow(navPosition); dock.getLocationInWindow(dockPosition)
                assertTrue("Service navigation must sit below the transport, matching Music", navPosition[1] >= dockPosition[1] + dock.height)
            }
        }
    }
}
