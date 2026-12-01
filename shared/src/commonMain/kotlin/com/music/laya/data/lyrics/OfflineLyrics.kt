package com.music.laya.data.lyrics

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Choose the requested language without making a successful audio transfer depend on translation. */
object OfflineLyrics {
    suspend fun preferred(
        trackId: String, original: List<LyricLine>, language: String,
        translate: suspend (String, List<LyricLine>, String) -> LyricsTranslation.Result = LyricsTranslation::translate,
    ): List<LyricLine> {
        if (language == "original" || language.isBlank() || original.none { it.text.isNotBlank() }) return original
        return try {
            val result = withTimeoutOrNull(8_000) { translate(trackId, original, language) }
            (result as? LyricsTranslation.Result.Translated)?.lines
                ?.takeIf { lines -> lines.size == original.size && lines.any { it.text.isNotBlank() } }
                ?: original
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { original }
    }

    fun document(lines: List<LyricLine>): String? = lines.toLrc()
        .takeIf { it.isNotBlank() && it.length <= 128_000 }

    fun parse(document: String): List<LyricLine> {
        if (document.length > 128_000) return emptyList()
        return LrcLib.parseLrc(document).ifEmpty {
            document.lineSequence().filter { it.isNotBlank() && !it.startsWith("[") }
                .map { LyricLine(timeMs = 0, text = it) }.toList()
        }
    }
}
