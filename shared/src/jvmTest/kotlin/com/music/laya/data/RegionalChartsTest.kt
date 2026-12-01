package com.music.laya.data

import kotlin.test.*

class RegionalChartsTest {
    @Test fun preservesFeedOrderAndSkipsInvalidDuplicates() {
        val chart = RegionalCharts.parse("kr", """{"feed":{"updated":"2026-12-01","results":[
            {"id":"a","name":"Track A","artistName":"Artist","artworkUrl100":"https://example.com/a.jpg"},
            {"id":"a","name":"Duplicate","artistName":"Artist"},
            {"id":"b","name":"","artistName":"Artist"},
            {"id":"c","name":"Track C","artistName":"Other","artworkUrl100":"http://example.com/c.jpg"}
        ]}}""")
        assertEquals(listOf("a", "c"), chart.tracks.map { it.id })
        assertEquals(listOf(1, 2), chart.tracks.map { it.rank })
        assertNull(chart.tracks.last().artwork)
        assertEquals("2026-12-01", chart.updated)
    }
    @Test fun oldAppleFeedRetainsCountryAndRank() {
        val chart = RegionalCharts.parse("jp", """{"feed":{"updated":{"label":"2026-12-01"},"entry":[
          {"id":{"attributes":{"im:id":"123"}},"im:name":{"label":"Track"},"im:artist":{"label":"Artist"},
          "im:image":[{"label":"https://example.com/art.jpg"}]}
        ]}}""")
        assertEquals("jp", chart.country)
        assertEquals("123", chart.tracks.single().id)
    }
    @Test fun emptyResponseIsAnErrorNotFakePopularMusic() {
        assertFails { RegionalCharts.parse("kr", """{"feed":{"results":[]}}""") }
    }
    @Test fun koreanPlaylistUsesItsOwnOrderedTracks() {
        val html = """<script type="application/json" id="serialized-server-data">{"data":[{"data":{"sections":[{"items":[
          {"id":"track-lockup - korean-chart - 1","title":"First","artistName":"Artist A","trackNumber":1,
           "artwork":{"dictionary":{"url":"https://example.com/{w}x{h}.{f}"}}},
          {"id":"track-lockup - korean-chart - 2","title":"Second","artistName":"Artist B","trackNumber":2}
        ]}]}}]}</script>"""
        val chart = RegionalCharts.parseKoreanPlaylist(html)
        assertEquals("kr", chart.country)
        assertEquals(listOf("First", "Second"), chart.tracks.map { it.title })
        assertEquals("https://example.com/120x120.jpg", chart.tracks.first().artwork)
    }

}
