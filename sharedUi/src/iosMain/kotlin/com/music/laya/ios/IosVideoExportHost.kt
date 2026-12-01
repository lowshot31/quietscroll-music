@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.music.laya.ios

import com.music.laya.data.innertube.InnerTubeXResolver
import com.music.laya.data.settings.AppSettings
import com.music.laya.download.VideoExportHost
import com.music.laya.download.VideoTransfer
import kotlinx.coroutines.suspendCancellableCoroutine
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import platform.AVFoundation.*
import platform.CoreMedia.*
import platform.Foundation.*
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal object IosVideoExportHost : VideoExportHost {
    override suspend fun save(plan: InnerTubeXResolver.VideoDownloadPlan, title: String,
        onProgress: (String, Float) -> Unit): String {
        check(AppSettings.downloadsAllowedNow) { "Download network policy" }
        val fs = FileSystem.SYSTEM
        val work = NSTemporaryDirectory().toPath() / ("voryve-video-" + kotlin.random.Random.nextLong().toString(16))
        fs.createDirectories(work)
        val video = work / "video.mp4"; val audio = work / "audio.m4a"; val output = work / "output.mp4"
        try {
            VideoTransfer.fetch(plan.videoUrl, plan.headers, fs, video) { n, total ->
                onProgress("downloading", (n.toDouble() / (total ?: (n + 1))).toFloat() * .65f)
            }
            VideoTransfer.fetch(plan.audioUrl, plan.headers, fs, audio) { n, total ->
                onProgress("downloading", .65f + (n.toDouble() / (total ?: (n + 1))).toFloat() * .2f)
            }
            onProgress("muxing", .85f)
            mux(video, audio, output)
            val documents = (NSFileManager.defaultManager.URLsForDirectory(NSDocumentDirectory, NSUserDomainMask).first() as NSURL).path!!.toPath()
            val directory = documents / "Voryve Videos"
            fs.createDirectories(directory)
            val name = title.replace(Regex("[/\\\\:\\x00-\\x1f]"), "_").take(100).ifBlank { plan.videoId }
            val target = directory / (name + "-" + plan.videoId + "-" + kotlin.random.Random.nextLong().toString(16) + ".mp4")
            fs.atomicMove(output, target)
            return target.toString()
        } finally { listOf(video, audio, output).forEach { fs.delete(it, mustExist = false) }; fs.delete(work, mustExist = false) }
    }

    private suspend fun mux(video: Path, audio: Path, output: Path) {
        val picture = AVURLAsset.URLAssetWithURL(NSURL.fileURLWithPath(video.toString()), null)
        val sound = AVURLAsset.URLAssetWithURL(NSURL.fileURLWithPath(audio.toString()), null)
        val pictureTrack = picture.tracksWithMediaType(AVMediaTypeVideo).firstOrNull() as? AVAssetTrack ?: error("Missing video")
        val soundTrack = sound.tracksWithMediaType(AVMediaTypeAudio).firstOrNull() as? AVAssetTrack ?: error("Missing audio")
        val composition = AVMutableComposition.composition()
        val v = composition.addMutableTrackWithMediaType(AVMediaTypeVideo, kCMPersistentTrackID_Invalid) ?: error("No video track")
        val a = composition.addMutableTrackWithMediaType(AVMediaTypeAudio, kCMPersistentTrackID_Invalid) ?: error("No audio track")
        val zero = CMTimeMake(0, 1)
        check(v.insertTimeRange(CMTimeRangeMake(zero, picture.duration), pictureTrack, zero, null))
        v.preferredTransform = pictureTrack.preferredTransform
        val audioDuration = if (CMTimeCompare(sound.duration, picture.duration) < 0) sound.duration else picture.duration
        check(a.insertTimeRange(CMTimeRangeMake(zero, audioDuration), soundTrack, zero, null))
        val exporter = AVAssetExportSession.exportSessionWithAsset(composition, AVAssetExportPresetPassthrough)
            ?: error("No MP4 exporter")
        exporter.outputURL = NSURL.fileURLWithPath(output.toString())
        exporter.outputFileType = AVFileTypeMPEG4
        exporter.shouldOptimizeForNetworkUse = true
        suspendCancellableCoroutine<Unit> { continuation ->
            exporter.exportAsynchronouslyWithCompletionHandler {
                if (continuation.isActive) {
                    if (exporter.status == AVAssetExportSessionStatusCompleted) continuation.resume(Unit)
                    else continuation.resumeWithException(IllegalStateException("MP4 export failed"))
                }
            }
            continuation.invokeOnCancellation { exporter.cancelExport() }
        }
    }
}
