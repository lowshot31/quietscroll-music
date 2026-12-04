package com.music.laya.download

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.music.laya.data.innertube.InnerTubeXResolver
import com.music.laya.data.settings.AppSettings
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.nio.ByteBuffer

class AndroidVideoExportHost(private val context: Context) : VideoExportHost {
    override suspend fun save(plan: InnerTubeXResolver.VideoDownloadPlan, title: String,
        onProgress: (String, Float) -> Unit): String {
        check(AppSettings.downloadsAllowedNow) { "Download network policy" }
        val work = File(context.cacheDir, "video-export-" + java.util.UUID.randomUUID()).apply { mkdirs() }
        val video = File(work, "video.mp4"); val audio = File(work, "audio.m4a"); val output = File(work, "output.mp4")
        try {
            VideoTransfer.fetch(plan.videoUrl, plan.headers, FileSystem.SYSTEM, video.toOkioPath()) { n, total ->
                onProgress("downloading", (n.toDouble() / (total ?: (n + 1))).toFloat() * .65f)
            }
            VideoTransfer.fetch(plan.audioUrl, plan.headers, FileSystem.SYSTEM, audio.toOkioPath()) { n, total ->
                onProgress("downloading", .65f + (n.toDouble() / (total ?: (n + 1))).toFloat() * .2f)
            }
            onProgress("muxing", .85f)
            mux(video, audio, output)
            val name = title.replace(Regex("[<>:\"/\\\\|?*\\x00-\\x1f]"), "_").take(100)
                .ifBlank { plan.videoId } + "-" + plan.videoId + "-" + System.currentTimeMillis() + ".mp4"
            if (Build.VERSION.SDK_INT >= 29) {
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Voryve")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }) ?: error("No video destination")
                try {
                    resolver.openOutputStream(uri)?.use { sink ->
                        output.inputStream().use { source ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = source.read(buffer); if (n < 0) break
                                sink.write(buffer, 0, n)
                            }
                        }
                    } ?: error("No video output")
                    resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                    return uri.toString()
                } catch (error: Throwable) { resolver.delete(uri, null, null); throw error }
            }
            val directory = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "Voryve").apply { mkdirs() }
            val target = File(directory, name); output.copyTo(target)
            return FileProvider.getUriForFile(context, context.packageName + ".videoexports", target).toString()
        } finally { listOf(video, audio, output).forEach { it.delete() }; work.delete() }
    }
    private suspend fun mux(video: File, audio: File, output: File) {
        val inputs = arrayOf(MediaExtractor(), MediaExtractor())
        var muxer: MediaMuxer? = null
        var started = false
        try {
            inputs[0].setDataSource(video.absolutePath); inputs[1].setDataSource(audio.absolutePath)
            val indices = inputs.mapIndexed { at, extractor ->
                (0 until extractor.trackCount).firstOrNull {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(if (at == 0) "video/" else "audio/") == true
                } ?: error("Missing media track")
            }
            val writer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = writer
            val formats = inputs.mapIndexed { at, extractor -> extractor.getTrackFormat(indices[at]) }
            if (formats[0].containsKey(MediaFormat.KEY_ROTATION)) {
                val rotation = formats[0].getInteger(MediaFormat.KEY_ROTATION)
                if (rotation in listOf(0, 90, 180, 270)) writer.setOrientationHint(rotation)
            }
            val destinations = formats.map(writer::addTrack)
            inputs.forEachIndexed { at, extractor -> extractor.selectTrack(indices[at]) }
            writer.start(); started = true
            val bufferSize = formats.maxOf { if (it.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) it.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 1024 * 1024 }
                .coerceIn(1024 * 1024, 16 * 1024 * 1024)
            val buffer = ByteBuffer.allocateDirect(bufferSize)
            val info = MediaCodec.BufferInfo()
            while (inputs.any { it.sampleTime >= 0 }) {
                currentCoroutineContext().ensureActive()
                val at = if (inputs[0].sampleTime < 0) 1 else if (inputs[1].sampleTime < 0) 0
                    else if (inputs[0].sampleTime <= inputs[1].sampleTime) 0 else 1
                val source = inputs[at]
                check(source.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED == 0)
                buffer.clear()
                val size = source.readSampleData(buffer, 0)
                if (size < 0) { source.advance(); continue }
                info.set(0, size, source.sampleTime,
                    if (source.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                writer.writeSampleData(destinations[at], buffer, info)
                source.advance()
            }
            writer.stop(); started = false
        } finally {
            if (started) runCatching { muxer?.stop() }
            muxer?.release(); inputs.forEach { it.release() }
        }
    }
}
