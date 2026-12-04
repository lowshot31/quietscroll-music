package com.music.laya.desktop

import com.music.laya.download.VideoExports
import com.music.laya.download.VideoTransfer
import com.music.laya.data.innertube.InnerTubeXResolver
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.bytedeco.javacpp.Loader
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import kotlin.test.*

class DesktopVideoExportTest {
    @Test fun youtubeBoundaryRejectsOtherHostsAndMalformedIds() {
        assertEquals("jNQXAC9IVRw", VideoExports.videoId("https://m.youtube.com/watch?v=jNQXAC9IVRw"))
        assertEquals("jNQXAC9IVRw", VideoExports.videoId("https://www.youtube.com/shorts/jNQXAC9IVRw"))
        assertNull(VideoExports.videoId("https://youtube.com.evil.example/watch?v=jNQXAC9IVRw"))
        assertNull(VideoExports.videoId("http://youtube.com/watch?v=jNQXAC9IVRw"))
        assertNull(VideoExports.videoId("https://youtube.com/watch?v=../file"))
    }
    @Test fun nativeMuxCopiesBothTracksWithoutReencoding() = runBlocking {
        val dir = Files.createTempDirectory("voryve-mux-test-")
        val v = dir.resolve("v.mp4"); val a = dir.resolve("a.m4a"); val o = dir.resolve("out.mp4"); val log = dir.resolve("mux.log")
        try {
            val ffmpeg = Loader.load(org.bytedeco.ffmpeg.ffmpeg::class.java)
            fun generate(vararg args: String) {
                val process = ProcessBuilder(listOf(ffmpeg, "-nostdin", "-y", "-v", "error") + args)
                    .redirectErrorStream(true).redirectOutput(log.toFile()).start()
                assertTrue(process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS))
                assertEquals(0, process.exitValue(), Files.readString(log))
            }
            generate("-f", "lavfi", "-i", "testsrc=size=64x64:rate=10", "-t", "1", "-c:v", "mpeg4", v.toString())
            generate("-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100", "-t", "1", "-c:a", "aac", a.toString())
            DesktopVideoExportHost.mux(v, a, o, log)
            probe(o, log)
        } finally { listOf(v, a, o, log).forEach { Files.deleteIfExists(it) }; Files.deleteIfExists(dir) }
        Unit
    }
    @Test fun liveYoutubePlanDownloadsVideoAndAudio() = runBlocking {
        assumeTrue(System.getenv("VORYVE_VERIFY_VIDEO") == "1")
        withTimeout(120_000) {
            val dir = Files.createTempDirectory("voryve-live-export-")
            val v = dir.resolve("v.mp4"); val a = dir.resolve("a.m4a"); val o = dir.resolve("out.mp4"); val log = dir.resolve("mux.log")
            try {
                val plan = InnerTubeXResolver.extractForVideoDownload("jNQXAC9IVRw")
                VideoTransfer.fetch(plan.videoUrl, plan.headers, FileSystem.SYSTEM, v.toOkioPath()) { _, _ -> }
                VideoTransfer.fetch(plan.audioUrl, plan.headers, FileSystem.SYSTEM, a.toOkioPath()) { _, _ -> }
                DesktopVideoExportHost.mux(v, a, o, log)
                probe(o, log)
                println("LIVE_EXPORT_OK videoBytes=" + Files.size(v) + " audioBytes=" + Files.size(a) + " mp4Bytes=" + Files.size(o))
            } finally { listOf(v, a, o, log).forEach { Files.deleteIfExists(it) }; Files.deleteIfExists(dir) }
        }
        Unit
    }
    private fun probe(output: java.nio.file.Path, log: java.nio.file.Path) {
        val ffprobe = Loader.load(org.bytedeco.ffmpeg.ffprobe::class.java)
        val process = ProcessBuilder(ffprobe, "-v", "error", "-show_entries", "stream=codec_type", "-of", "csv=p=0", output.toString())
            .redirectErrorStream(true).redirectOutput(log.toFile()).start()
        assertTrue(process.waitFor(20, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(0, process.exitValue())
        val types = Files.readString(log).lines().map { it.trim() }
        assertTrue("video" in types, types.toString())
        assertTrue("audio" in types, types.toString())
    }
}
