package com.music.laya.data

import com.music.laya.download.VideoTransfer
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.*

class VideoTransferTest {
    @Test fun rangedTransferRetainsAllBytesAndRejectsText() = runBlocking {
        val bytes = ByteArray(1_200_321) { (it % 251).toByte() }
        var requests = 0
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/video") { exchange ->
            val range = Regex("bytes=(\\d+)-(\\d+)").matchEntire(exchange.requestHeaders.getFirst("Range"))!!
            val start = range.groupValues[1].toInt(); val end = minOf(range.groupValues[2].toInt(), bytes.lastIndex)
            requests++
            exchange.responseHeaders.add("Content-Range", "bytes " + start + "-" + end + "/" + bytes.size)
            exchange.responseHeaders.add("Content-Type", "video/mp4")
            exchange.sendResponseHeaders(206, (end - start + 1).toLong())
            exchange.responseBody.use { it.write(bytes, start, end - start + 1) }
        }
        server.createContext("/blocked") { exchange ->
            exchange.responseHeaders.add("Content-Type", "text/html")
            exchange.sendResponseHeaders(200, 5)
            exchange.responseBody.use { it.write("error".toByteArray()) }
        }
        server.start()
        val file = Files.createTempFile("video-transfer-", ".part")
        try {
            val base = "http://127.0.0.1:" + server.address.port
            VideoTransfer.fetch(base + "/video", emptyMap(), FileSystem.SYSTEM, file.toOkioPath()) { _, _ -> }
            assertContentEquals(bytes, Files.readAllBytes(file)); assertEquals(2, requests)
            assertFails { VideoTransfer.fetch(base + "/blocked", emptyMap(), FileSystem.SYSTEM, file.toOkioPath()) { _, _ -> } }
        } finally { server.stop(0); Files.deleteIfExists(file) }
        Unit
    }
}
