package com.music.laya.data

import com.music.laya.data.lyrics.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class OfflineLyricsTest {
    private val original = listOf(LyricLine(timeMs = 1000, text = "Test original"))
    @Test fun preferredLanguageKeepsTimestamps() = runBlocking {
        val translated = original.map { it.copy(text = "테스트 번역") }
        val result = OfflineLyrics.preferred("test", original, "ko") { _, _, _ ->
            LyricsTranslation.Result.Translated(translated, "en", false)
        }
        assertEquals(translated, result)
        assertTrue(OfflineLyrics.document(result)!!.startsWith("[00:01.00]"))
    }
    @Test fun failedOrIncompleteTranslationFallsBackToOriginal() = runBlocking {
        assertEquals(original, OfflineLyrics.preferred("test", original, "ko") { _, _, _ -> error("Offline") })
        assertEquals(original, OfflineLyrics.preferred("test", original, "ko") { _, _, _ ->
            LyricsTranslation.Result.Translated(emptyList(), "en", false)
        })
    }
    @Test fun originalChoiceMakesNoTranslationRequest() = runBlocking {
        assertEquals(original, OfflineLyrics.preferred("test", original, "original") { _, _, _ -> error("Must not call") })
    }
    @Test fun cancellationIsNotTreatedAsTranslationFailure() = runBlocking {
        assertFailsWith<CancellationException> {
            OfflineLyrics.preferred("test", original, "ko") { _, _, _ -> throw CancellationException("Stop") }
        }
        Unit
    }
    @Test fun savedPlainAndTimedWordsCanBeReadOffline() {
        assertEquals("Plain words", OfflineLyrics.parse("Plain words").single().text)
        assertEquals(1000L, OfflineLyrics.parse("[00:01.00]Timed words").single().timeMs)
    }
}
