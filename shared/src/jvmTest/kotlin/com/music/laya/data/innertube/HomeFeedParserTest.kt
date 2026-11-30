package com.music.laya.data.innertube

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json

class HomeFeedParserTest {
    private val shelf = """{"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"For you"}]}}},"contents":[{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Example album"}]},"subtitle":{"runs":[{"text":"Artist"}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"MPREexample","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ALBUM"}}}}}}]}}"""
    @Test fun acceptsTheTwoColumnBrowseEnvelope() {
        val response = Json.parseToJsonElement("""{"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[$shelf]}}}}]}}}""") as kotlinx.serialization.json.JsonObject
        assertEquals(listOf("For you"), InnertubeParser.parseHome(response).map { it.title })
    }
    @Test fun preservesTheSingleColumnEnvelopeAndEmptyReply() {
        val response = Json.parseToJsonElement("""{"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[$shelf]}}}}]}}}""") as kotlinx.serialization.json.JsonObject
        assertEquals(1, InnertubeParser.parseHome(response).size)
        assertEquals(emptyList(), InnertubeParser.parseHome(Json.parseToJsonElement("{}") as kotlinx.serialization.json.JsonObject))
    }
}
