package com.music.laya.data.sources

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails

class AudioFileValidationTest {
    private fun flac() = ByteArray(64).also { h ->
        "fLaC".encodeToByteArray().copyInto(h)
        h[4] = 0x80.toByte(); h[7] = 34
        val info = (44100L shl 44) or (1L shl 41) or (15L shl 36) or 44100L
        repeat(8) { h[18 + it] = (info ushr (56 - it * 8)).toByte() }
    }

    @Test fun genuineFlacHeaderIsAccepted() {
        assertEquals(AudioFileValidation.Container.FLAC, AudioFileValidation.requireComplete(flac(), 1000, 1000, "flac"))
    }
    @Test fun advertisedFlacCannotBeHtmlJsonOrAPlaylist() {
        for (body in listOf("<html>Access denied</html>", "{\"error\":\"expired\"}", "#EXTM3U\nhttps://example.test/song")) {
            assertFails { AudioFileValidation.requireComplete(body.encodeToByteArray(), body.length.toLong(), codec = "flac") }
        }
    }
    @Test fun interruptedAndOverlongTransfersCannotBeCommitted() {
        assertFails { AudioFileValidation.requireComplete(flac(), 900, 1000, "flac") }
        assertFails { AudioFileValidation.requireComplete(flac(), 1100, 1000, "flac") }
    }
    @Test fun shortFlacAndHeaderOnlyFilesAreRejected() {
        assertFails { AudioFileValidation.requireComplete("fLaC".encodeToByteArray(), 4, codec = "flac") }
        assertFails { AudioFileValidation.requireComplete(flac(), 42, codec = "flac") }
    }
    @Test fun renamedMp4CannotClaimToBeFlac() {
        val mp4 = byteArrayOf(0, 0, 0, 24) + "ftypM4A ".encodeToByteArray()
        assertFails { AudioFileValidation.requireComplete(mp4, 100, codec = "flac") }
        assertEquals(AudioFileValidation.Container.MP4, AudioFileValidation.requireComplete(mp4, 100, codec = "alac"))
    }
    @Test fun opusCanBeCarriedInOggOrWebm() {
        val webm = byteArrayOf(0x1a, 0x45, 0xdf.toByte(), 0xa3.toByte()) + ByteArray(60)
        assertEquals(AudioFileValidation.Container.WEBM, AudioFileValidation.requireComplete(webm, 1000, codec = "opus"))
        assertEquals(AudioFileValidation.Container.OGG, AudioFileValidation.requireComplete("OggS".encodeToByteArray(), 1000, codec = "opus"))
        assertFails { AudioFileValidation.requireComplete(webm, 1000, codec = "flac") }
    }
    @Test fun invalidStreamInfoAndEmptyFilesAreRejected() {
        assertFails { AudioFileValidation.requireComplete(flac().also { it[7] = 0 }, 1000, codec = "flac") }
        assertFails { AudioFileValidation.requireComplete(flac().also { it[18] = 0; it[19] = 0; it[20] = 0 }, 1000, codec = "flac") }
        assertFails { AudioFileValidation.requireComplete(flac(), 0, codec = "flac") }
    }
}
