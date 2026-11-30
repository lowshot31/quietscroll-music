package com.music.laya.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** A video-only process is started on demand and exits before music takes audio ownership. */
internal object DesktopVideoMode {
    @Volatile var pauseMusic: (() -> Unit)? = null
    @Volatile private var process: Process? = null
    private val lock = Any()

    fun open(): Unit = synchronized(lock) {
        if (process?.isAlive == true) return@synchronized
        val resources = System.getProperty("compose.application.resources.dir")
        val packaged = resources?.let { Path.of(it, "video-helper", "QuietScrollVideo.exe") }
        val local = Path.of("build", "video-helper", "win-unpacked", "QuietScrollVideo.exe")
        val helper = listOfNotNull(packaged, local).firstOrNull { Files.isRegularFile(it) }
        if (helper == null) {
            DesktopPlayerHost.showMessage("동영상 구성 요소가 포함된 QuietScroll 설치 파일을 사용해 주세요.")
            return@synchronized
        }
        pauseMusic?.invoke()
        val child = runCatching { ProcessBuilder(helper.toAbsolutePath().toString())
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .apply { environment()["QUIETSCROLL_VIDEO_MANAGED"] = "1" }
            .start() }.getOrElse {
                DesktopPlayerHost.showMessage("동영상 화면을 시작하지 못했어요. 설치 파일을 확인해 주세요.")
                return@synchronized
            }
        process = child
        DesktopWindowVisibility.hide()
        Thread({
            child.waitFor()
            synchronized(lock) { if (process === child) process = null }
            java.awt.EventQueue.invokeLater { DesktopWindowVisibility.show() }
        }, "QuietScroll-Video-Exit").apply { isDaemon = true; start() }
    }

    fun closeForMusic(): Unit = synchronized(lock) {
        val child = process ?: return@synchronized
        process = null
        if (child.isAlive) {
            runCatching { child.outputStream.write("mute\nclose\n".toByteArray()); child.outputStream.flush() }
            if (!child.waitFor(350, TimeUnit.MILLISECONDS)) {
                child.destroyForcibly()
                child.waitFor(350, TimeUnit.MILLISECONDS)
            }
        }
    }
}
