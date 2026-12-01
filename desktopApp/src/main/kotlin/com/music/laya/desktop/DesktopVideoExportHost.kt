package com.music.laya.desktop

import com.music.laya.data.innertube.InnerTubeXResolver
import com.music.laya.download.VideoExportHost
import com.music.laya.download.VideoTransfer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.bytedeco.javacpp.Loader
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

internal object DesktopVideoExportHost : VideoExportHost {
    override suspend fun save(plan: InnerTubeXResolver.VideoDownloadPlan, title: String,
        onProgress: (String, Float) -> Unit): String {
        val work = Files.createTempDirectory("voryve-video-")
        val video = work.resolve("video.mp4"); val audio = work.resolve("audio.m4a")
        val output = work.resolve("output.mp4"); val log = work.resolve("mux.log")
        try {
            VideoTransfer.fetch(plan.videoUrl, plan.headers, FileSystem.SYSTEM, video.toOkioPath()) { n, total ->
                onProgress("downloading", (n.toDouble() / (total ?: (n + 1))).toFloat() * .65f)
            }
            VideoTransfer.fetch(plan.audioUrl, plan.headers, FileSystem.SYSTEM, audio.toOkioPath()) { n, total ->
                onProgress("downloading", .65f + (n.toDouble() / (total ?: (n + 1))).toFloat() * .2f)
            }
            currentCoroutineContext().ensureActive()
            onProgress("muxing", .85f)
            mux(video, audio, output, log)
            val directory = Path.of(System.getProperty("user.home"), "Videos", "Voryve")
            Files.createDirectories(directory)
            val name = title.replace(Regex("[<>:\"/\\\\|?*\\x00-\\x1f]"), "_").trim().take(120).ifBlank { plan.videoId }
            val target = directory.resolve(name + "-" + plan.videoId + "-" + System.currentTimeMillis() + ".mp4")
            Files.move(output, target)
            return target.toString()
        } finally {
            listOf(video, audio, output, log).forEach { Files.deleteIfExists(it) }
            Files.deleteIfExists(work)
        }
    }
    internal suspend fun mux(video: Path, audio: Path, output: Path, log: Path) {
        val executable = Loader.load(org.bytedeco.ffmpeg.ffmpeg::class.java)
        val process = ProcessBuilder(executable, "-nostdin", "-y", "-v", "error",
            "-i", video.toString(), "-i", audio.toString(),
            "-map", "0:v:0", "-map", "1:a:0", "-c", "copy",
            "-movflags", "+faststart", output.toString())
            .redirectErrorStream(true).redirectOutput(log.toFile()).start()
        try {
            while (!process.waitFor(100, TimeUnit.MILLISECONDS)) currentCoroutineContext().ensureActive()
            check(process.exitValue() == 0 && Files.size(output) > 1024) { "MP4 mux failed" }
        } finally { if (process.isAlive) process.destroyForcibly() }
    }
}
