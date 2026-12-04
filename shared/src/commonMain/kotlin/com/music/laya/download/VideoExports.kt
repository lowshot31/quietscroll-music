package com.music.laya.download

import com.music.laya.data.MonotonicClock
import com.music.laya.data.innertube.InnerTubeXResolver
import com.music.laya.platform.ioDispatcher
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class VideoExportSnapshot(
    val phase: String = "idle", val title: String = "", val progress: Float = 0f,
    val path: String = "", val message: String = "",
) {
    val active: Boolean get() = phase in setOf("resolving", "downloading", "muxing")
}

interface VideoExportHost {
    suspend fun save(plan: InnerTubeXResolver.VideoDownloadPlan, title: String,
        onProgress: (String, Float) -> Unit): String
}

class VideoExportWatch internal constructor(private val job: Job) { fun close() = job.cancel() }

/** One explicitly requested video export at a time; URLs and headers never enter the UI channel. */
object VideoExports {
    private val codec = Json { encodeDefaults = true }
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val gate = Mutex()
    private val mutable = MutableStateFlow(VideoExportSnapshot())
    val state: StateFlow<VideoExportSnapshot> = mutable.asStateFlow()
    private var host: VideoExportHost? = null
    private var job: Job? = null
    fun install(value: VideoExportHost) { host = value }
    fun json(): String = codec.encodeToString(mutable.value)
    fun watch(callback: (String) -> Unit): VideoExportWatch =
        VideoExportWatch(scope.launch { state.collect { runCatching { callback(codec.encodeToString(it)) } } })

    fun start(videoId: String, title: String): Boolean {
        if (!Regex("[A-Za-z0-9_-]{11}").matches(videoId) || !gate.tryLock()) return false
        val name = title.take(180).ifBlank { videoId }
        mutable.value = VideoExportSnapshot("resolving", name)
        job = scope.launch {
            try {
                val owner = host ?: error("Video export not installed")
                val plan = withTimeout(45_000) { InnerTubeXResolver.extractForVideoDownload(videoId) }
                var last = 0L
                val path = owner.save(plan, name) { phase, progress ->
                    val now = MonotonicClock.nowMs()
                    if (phase != mutable.value.phase || now - last >= 250 || progress >= 1f) {
                        last = now
                        mutable.value = VideoExportSnapshot(phase, name, progress.coerceIn(0f, 1f))
                    }
                }
                mutable.value = VideoExportSnapshot("completed", name, 1f, path)
            } catch (cancelled: CancellationException) {
                mutable.value = VideoExportSnapshot("cancelled", name)
                if (cancelled is TimeoutCancellationException)
                    mutable.value = VideoExportSnapshot("failed", name, message = "영상 준비 시간이 초과됐어요. 잠시 후 다시 시도해 주세요.")
            } catch (_: Exception) {
                mutable.value = VideoExportSnapshot("failed", name,
                    message = "영상을 저장하지 못했어요. 연결 상태와 저장 공간을 확인하고 다시 시도해 주세요.")
            } finally { job = null; gate.unlock() }
        }
        return true
    }
    fun videoId(url: String): String? = runCatching {
        val parsed = io.ktor.http.Url(url)
        if (parsed.protocol.name != "https" || parsed.host !in setOf("youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be")) return@runCatching null
        val id = if (parsed.host == "youtu.be") parsed.encodedPath.trim('/') else
            if (parsed.encodedPath.startsWith("/shorts/")) parsed.encodedPath.removePrefix("/shorts/").substringBefore('/')
            else if (parsed.encodedPath == "/watch") parsed.parameters["v"] else null
        id?.takeIf { Regex("[A-Za-z0-9_-]{11}").matches(it) }
    }.getOrNull()
    fun cancel() { job?.cancel() }
}
