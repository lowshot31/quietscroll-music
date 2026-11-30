package com.music.laya.data.sources

/** Validates the received file, not the extension or a source's quality claim. */
object AudioFileValidation {
    const val PROBE_BYTES = 64

    enum class Container { FLAC, MP4, WAV, AIFF, MPEG, AAC, OGG, WEBM }

    fun requireComplete(
        head: ByteArray,
        written: Long,
        expected: Long? = null,
        codec: String? = null,
    ): Container {
        require(written > 0) { "Nothing was downloaded" }
        require(expected == null || written == expected) {
            "Incomplete download: received $written of $expected bytes"
        }
        val container = detect(head) ?: error("The server returned no supported audio file")
        val permitted = when (codec?.lowercase()?.substringAfterLast('/')?.substringBefore(';')) {
            "flac", "x-flac" -> setOf(Container.FLAC)
            "alac", "m4a", "mp4", "eac3-joc", "ec3-joc", "dolby-atmos" -> setOf(Container.MP4)
            "aac", "he-aac" -> setOf(Container.AAC, Container.MP4, Container.MPEG)
            "wav", "wave", "x-wav" -> setOf(Container.WAV)
            "aiff", "aif", "aifc" -> setOf(Container.AIFF)
            "mp3", "mpeg" -> setOf(Container.MPEG)
            "opus", "vorbis" -> setOf(Container.OGG, Container.WEBM)
            "ogg" -> setOf(Container.OGG)
            "webm" -> setOf(Container.WEBM)
            else -> Container.entries.toSet()
        }
        require(container in permitted) { "The downloaded file does not match its advertised format" }
        require(container != Container.FLAC || written > 42) { "FLAC contains no audio frames" }
        return container
    }

    private fun detect(h: ByteArray): Container? {
        fun word(offset: Int, text: String) = h.size >= offset + text.length &&
            text.indices.all { (h[offset + it].toInt() and 255) == text[it].code }
        fun byte(at: Int) = h[at].toInt() and 255
        if (word(0, "fLaC")) {
            // STREAMINFO is mandatory and first. Reject a short header or a disguised error response.
            if (h.size < 42 || (byte(4) and 127) != 0 || byte(5) != 0 || byte(6) != 0 || byte(7) != 34) return null
            val rate = (byte(18) shl 12) or (byte(19) shl 4) or (byte(20) ushr 4)
            val bits = (((byte(20) and 1) shl 4) or (byte(21) ushr 4)) + 1
            return Container.FLAC.takeIf { rate in 1..655350 && bits in 4..32 }
        }
        if (word(4, "ftyp") && h.size >= 12) return Container.MP4
        if ((word(0, "RIFF") || word(0, "RF64") || word(0, "BW64")) && word(8, "WAVE")) return Container.WAV
        if (word(0, "FORM") && (word(8, "AIFF") || word(8, "AIFC"))) return Container.AIFF
        if (word(0, "OggS")) return Container.OGG
        if (h.size >= 4 && byte(0) == 0x1a && byte(1) == 0x45 && byte(2) == 0xdf && byte(3) == 0xa3) return Container.WEBM
        if (word(0, "ID3") && h.size >= 10) return Container.MPEG
        if (h.size >= 7 && byte(0) == 255 && (byte(1) and 0xf6) == 0xf0) return Container.AAC
        if (h.size >= 4 && byte(0) == 255 && (byte(1) and 0xe0) == 0xe0) return Container.MPEG
        return null
    }
}
