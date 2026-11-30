package com.music.laya.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue

class DesktopVideoModeSmokeTest {
    @Test fun nativeMusicOwnsVideoProcessAndClosesItBeforeResuming() {
        assumeTrue(System.getProperty("os.name").contains("Windows"))
        assumeTrue(System.getenv("QUIETSCROLL_QA_MUTE") == "1")
        val root = if (Files.exists(Path.of("video", "desktop"))) Path.of("") else Path.of("..")
        val resources = root.resolve("desktopApp/packaging/resources/common").toAbsolutePath()
        assumeTrue(Files.isRegularFile(resources.resolve("video-helper/QuietScrollVideo.exe")))
        val previousResources = System.getProperty("compose.application.resources.dir")
        val previousPause = DesktopVideoMode.pauseMusic
        val paused = AtomicBoolean(false)
        fun children(): List<ProcessHandle> = ProcessHandle.current().children().use { it.toList() }
        val existing = children().map { it.pid() }.toSet()
        try {
            System.setProperty("compose.application.resources.dir", resources.toString())
            DesktopVideoMode.pauseMusic = { paused.set(true) }
            DesktopVideoMode.open()
            assertTrue(paused.get(), "Entering video must pause native music")
            val child = children().firstOrNull { it.pid() !in existing }
            assertTrue(child != null && child.isAlive, "Native app must start the video process")
            Thread.sleep(1200)
            assertTrue(child!!.isAlive, "GUI stdin must not close the process during startup")
            DesktopVideoMode.closeForMusic()
            assertFalse(child.isAlive, "Video must exit before music takes audio ownership")
        } finally {
            DesktopVideoMode.closeForMusic()
            DesktopVideoMode.pauseMusic = previousPause
            if (previousResources == null) System.clearProperty("compose.application.resources.dir")
            else System.setProperty("compose.application.resources.dir", previousResources)
        }
    }
}
