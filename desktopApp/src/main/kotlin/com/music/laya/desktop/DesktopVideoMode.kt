package com.music.laya.desktop

import java.io.FileOutputStream
import java.util.UUID
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** A video-only process is started on demand and exits before music takes audio ownership. */
internal object DesktopVideoMode {
    @Volatile var pauseMusic: (() -> Unit)? = null
    private data class Running(val process: Process, val pipe: String)
    @Volatile private var running: Running? = null
    private val lock = Any()

    fun open(): Unit = synchronized(lock) {
        if (running?.process?.isAlive == true) return@synchronized
        val resources = System.getProperty("compose.application.resources.dir")
        val packaged = resources?.let { Path.of(it, "video-helper", "QuietScrollVideo.exe") }
        val local = Path.of("build", "video-helper", "win-unpacked", "QuietScrollVideo.exe")
        val helper = listOfNotNull(packaged, local).firstOrNull { Files.isRegularFile(it) }
        if (helper == null) {
            DesktopPlayerHost.showMessage("동영상 구성 요소가 포함된 QuietScroll 설치 파일을 사용해 주세요.")
            return@synchronized
        }
        pauseMusic?.invoke()
        val pipe = "\\\\.\\pipe\\QuietScrollVideo-" + UUID.randomUUID()
        val child = runCatching { ProcessBuilder(helper.toAbsolutePath().toString())
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .apply { environment()["QUIETSCROLL_VIDEO_MANAGED"] = "1"
                environment()["QUIETSCROLL_VIDEO_PIPE"] = pipe
                environment()["QUIETSCROLL_PARENT_PID"] = ProcessHandle.current().pid().toString() }
            .start() }.getOrElse {
                DesktopPlayerHost.showMessage("동영상 화면을 시작하지 못했어요. 설치 파일을 확인해 주세요.")
                return@synchronized
            }
        running = Running(child, pipe)
        DesktopWindowVisibility.hide()
        Thread({
            child.waitFor()
            synchronized(lock) { if (running?.process === child) running = null }
            java.awt.EventQueue.invokeLater { DesktopWindowVisibility.show() }
        }, "QuietScroll-Video-Exit").apply { isDaemon = true; start() }
    }

    fun closeForMusic(): Unit = synchronized(lock) {
        val active = running ?: return@synchronized
        val child = active.process
        running = null
        if (child.isAlive) {
            runCatching { FileOutputStream(active.pipe).use { it.write("mute\nclose\n".toByteArray()); it.flush() } }
            if (!child.waitFor(350, TimeUnit.MILLISECONDS)) {
                child.destroyForcibly()
                child.waitFor(350, TimeUnit.MILLISECONDS)
            }
        }
    }
}
