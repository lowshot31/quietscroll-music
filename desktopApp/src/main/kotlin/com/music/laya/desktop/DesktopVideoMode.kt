package com.music.laya.desktop

import com.music.laya.download.VideoExports
import kotlinx.serialization.json.*
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal enum class VideoDestination(val key: String) { YOUTUBE("youtube"), SHORTS("shorts"), REELS("reels") }

internal sealed interface VideoLaunchState {
    data object Idle : VideoLaunchState
    data class Starting(val destination: VideoDestination) : VideoLaunchState
    data object Ready : VideoLaunchState
    data class Failed(val message: String) : VideoLaunchState
}

/** Resolve the complete bundle, never a different development executable in a packaged app. */
internal fun videoExecutable(resources: String?, workingDirectory: Path = Path.of("")): Path? {
    val base = resources?.let(Path::of) ?: workingDirectory.resolve("build/video-helper/win-unpacked")
    val helper = if (resources != null) base.resolve("video-helper") else base
    return helper.resolve("QuietScrollVideo.exe").takeIf {
        Files.isRegularFile(it) && Files.isRegularFile(helper.resolve("resources/ui/index.html")) &&
            Files.isRegularFile(helper.resolve("resources/video/player-core.js"))
    }
}

/** Keep music visible until the child has shown its own controls. */
internal object DesktopVideoMode {
    @Volatile var pauseMusic: (() -> Unit)? = null
    private data class Running(val process: Process, val pipe: String)
    @Volatile private var running: Running? = null
    private val lock = Any()
    private var epoch = 0L
    private val mutableState = MutableStateFlow<VideoLaunchState>(VideoLaunchState.Idle)
    val state: StateFlow<VideoLaunchState> = mutableState

    fun open(destination: VideoDestination = VideoDestination.SHORTS): Unit = synchronized(lock) {
        running?.takeIf { it.process.isAlive }?.let {
            runCatching { FileOutputStream(it.pipe).use { stream ->
                stream.write(("destination:" + destination.key + "\nfocus\n").toByteArray())
            } }
            return@synchronized
        }
        if (mutableState.value is VideoLaunchState.Starting) return@synchronized
        val helper = videoExecutable(System.getProperty("compose.application.resources.dir"))
        if (helper == null) {
            mutableState.value = VideoLaunchState.Failed(
                "동영상 구성 요소가 빠져 있어요. ZIP 안에서 실행했다면 전체 압축을 푼 폴더의 Voryve.exe를 실행해 주세요. app·runtime 폴더도 함께 있어야 해요."
            )
            return@synchronized
        }
        val generation = ++epoch
        mutableState.value = VideoLaunchState.Starting(destination)
        pauseMusic?.invoke()
        Thread({ launch(helper, destination, generation) }, "Voryve-Video-Start").apply { isDaemon = true; start() }
    }

    private fun launch(helper: Path, destination: VideoDestination, generation: Long) {
        val pipe = "\\\\.\\pipe\\QuietScrollVideo-" + UUID.randomUUID()
        val child = runCatching {
            ProcessBuilder(helper.toAbsolutePath().toString())
                .directory(helper.toAbsolutePath().parent.toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .apply {
                    environment()["QUIETSCROLL_VIDEO_MANAGED"] = "1"
                    environment()["QUIETSCROLL_VIDEO_PIPE"] = pipe
                    environment()["QUIETSCROLL_PARENT_PID"] = ProcessHandle.current().pid().toString()
                    environment()["QUIETSCROLL_VIDEO_START"] = destination.key
                    environment()["QUIETSCROLL_UI_LANGUAGE"] = DesktopStrings.resolvedTag()
                }.start()
        }.getOrElse { fail(generation, "동영상 화면을 실행하지 못했어요. 설치 파일을 확인해 주세요."); return }
        val active = Running(child, pipe)
        synchronized(lock) {
            if (epoch != generation) { child.destroyForcibly(); return }
            running = active
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        var ready = false
        while (child.isAlive && System.nanoTime() < deadline) {
            if (synchronized(lock) { epoch != generation }) { child.destroyForcibly(); return }
            ready = runCatching {
                RandomAccessFile(pipe, "rw").use { it.readLine() == "ready" }
            }.getOrDefault(false)
            if (ready) break
            Thread.sleep(100)
        }
        if (!ready) {
            child.destroyForcibly()
            synchronized(lock) { if (running === active) running = null }
            fail(generation, "동영상 창이 준비되지 않았어요. 전체 압축을 풀었는지 확인한 뒤 다시 시도해 주세요.")
            return
        }
        java.awt.EventQueue.invokeLater {
            synchronized(lock) {
                if (epoch == generation && running === active && child.isAlive) {
                    mutableState.value = VideoLaunchState.Ready
                    DesktopWindowVisibility.hide()
                }
            }
        }
        val watcher = VideoExports.watch { snapshot ->
            if (child.isAlive) runCatching { FileOutputStream(pipe).use {
                it.write(("download-state:" + snapshot + "\n").toByteArray(Charsets.UTF_8))
            } }
        }
        Thread({
            runCatching {
                RandomAccessFile(pipe, "rw").use { channel ->
                    channel.readLine()
                    channel.write("listen\n".toByteArray())
                    while (child.isAlive) {
                        val line = channel.readLine() ?: break
                        // readLine is byte-oriented; decode UTF-8 titles explicitly.
                        val decoded = String(line.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)
                        if (!decoded.startsWith("request:") || decoded.length > 8192) continue
                        val request = runCatching { Json.parseToJsonElement(decoded.removePrefix("request:")).jsonObject }.getOrNull() ?: continue
                        when (request["type"]?.jsonPrimitive?.contentOrNull) {
                            "download" -> VideoExports.start(request["videoId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                                request["title"]?.jsonPrimitive?.contentOrNull.orEmpty())
                            "cancel" -> VideoExports.cancel()
                            "open" -> openDownloads()
                        }
                    }
                }
            }
        }, "Voryve-Video-Exports").apply { isDaemon = true; start() }
        child.waitFor()
        watcher.close()
        synchronized(lock) {
            if (running !== active) return
            running = null
            mutableState.value = VideoLaunchState.Idle
        }
        java.awt.EventQueue.invokeLater { DesktopWindowVisibility.show() }
    }

    fun openDownloads() {
        val directory = Path.of(System.getProperty("user.home"), "Videos", "Voryve")
        runCatching { Files.createDirectories(directory); java.awt.Desktop.getDesktop().open(directory.toFile()) }
    }

    private fun fail(generation: Long, message: String) {
        synchronized(lock) {
            if (epoch != generation) return
            mutableState.value = VideoLaunchState.Failed(message)
        }
        java.awt.EventQueue.invokeLater { DesktopWindowVisibility.show() }
    }

    fun closeForMusic(): Unit = synchronized(lock) {
        epoch++
        mutableState.value = VideoLaunchState.Idle
        val active = running ?: return@synchronized
        running = null
        if (active.process.isAlive) {
            runCatching { FileOutputStream(active.pipe).use { it.write("mute\nclose\n".toByteArray()); it.flush() } }
            if (!active.process.waitFor(350, TimeUnit.MILLISECONDS)) active.process.destroyForcibly()
        }
        java.awt.EventQueue.invokeLater { DesktopWindowVisibility.show() }
    }
}
