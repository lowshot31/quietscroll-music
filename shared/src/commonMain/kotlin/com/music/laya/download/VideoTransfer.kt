package com.music.laya.download

import com.music.laya.platform.ktorClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.Url
import io.ktor.http.contentLength
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.use

/** Bounded HTTP ranges avoid YouTube's playback-paced full GET; file writes stay streamed. */
object VideoTransfer {
    private val client = ktorClient { install(HttpTimeout) { requestTimeoutMillis = 60_000; connectTimeoutMillis = 15_000; socketTimeoutMillis = 20_000 } }
    private const val RANGE = 1024 * 1024L
    private const val MAX_BYTES = 4L * 1024 * 1024 * 1024

    suspend fun fetch(url: String, headers: Map<String, String>, fs: FileSystem, target: Path,
        progress: (Long, Long?) -> Unit) {
        var position = 0L
        var total = Url(url).parameters["clen"]?.toLongOrNull()?.takeIf { it > 0 }
        fs.sink(target).buffer().use { sink ->
            do {
                currentCoroutineContext().ensureActive()
                var received = 0L
                var whole = false
                val end = minOf(position + RANGE - 1, (total ?: MAX_BYTES) - 1)
                client.prepareGet(url) {
                    headers.forEach { (key, value) -> header(key, value) }
                    header("Range", "bytes=" + position + "-" + end)
                }.execute { response ->
                    check(response.status.value == 206 || (response.status.value == 200 && position == 0L))
                    whole = response.status.value == 200
                    val contentType = response.headers["Content-Type"].orEmpty().lowercase()
                    check(!contentType.contains("text/") && !contentType.contains("json"))
                    if (!whole) {
                        val range = Regex("bytes (\\d+)-(\\d+)/(\\d+)").matchEntire(response.headers["Content-Range"].orEmpty())
                            ?: error("Missing byte range")
                        check(range.groupValues[1].toLong() == position)
                        val advertised = range.groupValues[3].toLong()
                        check(total == null || total == advertised)
                        total = advertised
                    } else total = response.contentLength()?.takeIf { it > 0 } ?: total
                    check(total == null || total!! in 1..MAX_BYTES)
                    val channel = response.bodyAsChannel()
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = channel.readAvailable(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        received += count
                        check(position + received <= MAX_BYTES && (whole || received <= RANGE))
                        sink.write(buffer, 0, count)
                        progress(position + received, total)
                    }
                }
                check(received > 0) { "Empty video response" }
                position += received
                if (whole) break
            } while (total != null && position < total!!)
        }
        check(total == null || position == total) { "Incomplete media file" }
    }
}
