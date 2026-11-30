package com.music.laya.desktop

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DesktopDownloadedFileTest {
    private fun wav(): ByteArray {
        val pcm = ByteArray(1024) { (it % 127).toByte() }
        return ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + pcm.size); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(2); putInt(44100); putInt(176400)
            putShort(4); putShort(16); put("data".toByteArray()); putInt(pcm.size); put(pcm)
        }.array()
    }

    @Test fun downloadedFileCanBeVerifiedAndDecodedWithoutNetworkOrAudioOutput() {
        val file = Files.createTempFile("quietscroll-offline-", ".wav")
        val decoder = DesktopAudioDecoder()
        try {
            val bytes = wav()
            Files.write(file, bytes)
            DesktopDownloadManager.verifyFile(file, "wav", bytes.size.toLong())
            decoder.open(file.toString(), requested = DesktopPcmFormat(44100, 2, 2)).getOrThrow()
            assertEquals(44100, decoder.outputFormat.sampleRate)
            assertTrue(assertNotNull(decoder.read()).isNotEmpty())
        } finally {
            decoder.close()
            Files.deleteIfExists(file)
        }
    }

    @Test fun savedErrorPageCannotBecomeAnOfflineFlac() {
        val file = Files.createTempFile("quietscroll-error-", ".flac")
        try {
            Files.writeString(file, "<html>Please verify your browser</html>")
            assertFails { DesktopDownloadManager.verifyFile(file, "flac") }
        } finally { Files.deleteIfExists(file) }
    }

    @Test fun interruptedFileFailsEvenWithAValidContainerHeader() {
        val file = Files.createTempFile("quietscroll-partial-", ".wav")
        try {
            val bytes = wav()
            Files.write(file, bytes.copyOf(bytes.size - 64))
            assertFails { DesktopDownloadManager.verifyFile(file, "wav", bytes.size.toLong()) }
            Files.write(file, bytes)
            assertFails { DesktopDownloadManager.verifyFile(file, "flac", bytes.size.toLong()) }
        } finally { Files.deleteIfExists(file) }
    }
}
