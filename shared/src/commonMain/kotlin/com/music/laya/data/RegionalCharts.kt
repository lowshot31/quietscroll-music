package com.music.laya.data

import com.music.laya.platform.HttpRequest
import com.music.laya.platform.NetHttp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

data class ChartTrack(val id: String, val title: String, val artist: String, val artwork: String?, val rank: Int)
data class RegionalChart(val country: String, val updated: String, val tracks: List<ChartTrack>)

/** Public Apple Music chart metadata, never audio URLs or a subscription session. */
object RegionalCharts {
    val countries = linkedMapOf("kr" to ("대한민국" to "South Korea"), "us" to ("미국" to "United States"),
        "jp" to ("일본" to "Japan"), "gb" to ("영국" to "United Kingdom"), "de" to ("독일" to "Germany"),
        "fr" to ("프랑스" to "France"), "ca" to ("캐나다" to "Canada"), "au" to ("호주" to "Australia"))
    private val json = Json { ignoreUnknownKeys = true }
    private data class Cached(val at: Long, val chart: RegionalChart)
    private val cache = mutableMapOf<String, Cached>()
    private val lock = kotlinx.coroutines.sync.Mutex()

    @OptIn(ExperimentalTime::class)
    suspend fun load(country: String): Result<RegionalChart> {
        require(country in countries) { "Unsupported chart region" }
        val now = Clock.System.now().toEpochMilliseconds()
        lock.lock()
        val cached = try { cache[country] } finally { lock.unlock() }
        if (cached != null && now - cached.at < 3 * 60 * 60 * 1000L) return Result.success(cached.chart)
        return try {
            val result = withContext(com.music.laya.platform.ioDispatcher) {
                // The KR RSS storefront does not reliably answer. This public playlist is
                // explicitly South Korea even when its metadata is served from the US store.
                if (country == "kr") {
                    val page = NetHttp.execute(HttpRequest(KOREA_PLAYLIST, callTimeoutMs = 10_000, connectTimeoutMs = 4_000))
                    check(page.isSuccessful && page.body.size <= 2_000_000) { "Korean chart unavailable" }
                    return@withContext parseKoreanPlaylist(page.text())
                }
                val urls = listOf(
                    "https://rss.marketingtools.apple.com/api/v2/" + country + "/music/most-played/50/songs.json",
                    "https://itunes.apple.com/" + country + "/rss/topsongs/limit=50/json")
                var failure: Throwable? = null
                for (url in urls) try {
                    val response = NetHttp.execute(HttpRequest(url, callTimeoutMs = 8_000, connectTimeoutMs = 4_000))
                    check(response.isSuccessful && response.body.size <= 2_000_000) { "Chart feed unavailable" }
                    return@withContext parse(country, response.text())
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { failure = error }
                throw failure ?: IllegalStateException("Chart feed unavailable")
            }
            lock.lock()
            try { cache[country] = Cached(now, result) } finally { lock.unlock() }
            Result.success(result)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { Result.failure(error) }
    }

    private const val KOREA_PLAYLIST =
        "https://music.apple.com/us/playlist/top-100-south-korea/pl.d3d10c32fbc540b38e266367dc8cb00c"

    internal fun parseKoreanPlaylist(html: String): RegionalChart {
        val script = Regex("""<script\b[^>]*\bid=["']serialized-server-data["'][^>]*>(.*?)</script>""",
            RegexOption.DOT_MATCHES_ALL).find(html)?.groupValues?.get(1) ?: error("Missing public chart data")
        val root = json.parseToJsonElement(script)
        val rows = mutableListOf<JsonObject>()
        fun visit(value: JsonElement) {
            when (value) {
                is JsonObject -> {
                    if ("artistName" in value && "title" in value && "trackNumber" in value) rows.add(value)
                    else value.values.forEach(::visit)
                }
                is JsonArray -> value.forEach(::visit)
                else -> Unit
            }
        }
        visit(root)
        val tracks = rows.mapNotNull { row ->
            fun string(key: String) = row[key]?.jsonPrimitive?.contentOrNull.orEmpty()
            val title = string("title"); val artist = string("artistName")
            if (title.isBlank() || artist.isBlank()) return@mapNotNull null
            val art = (row["artwork"] as? JsonObject)?.get("dictionary")?.jsonObject
                ?.get("url")?.jsonPrimitive?.contentOrNull
                ?.replace("{w}", "120")?.replace("{h}", "120")?.replace("{f}", "jpg")
            ChartTrack(string("id").substringAfterLast(" - "), title, artist,
                art?.takeIf { it.startsWith("https://") }, 0)
        }.distinctBy { it.id }.take(50).mapIndexed { i, track -> track.copy(rank = i + 1) }
        check(tracks.isNotEmpty()) { "Empty Korean chart" }
        return RegionalChart("kr", "", tracks)
    }

    internal fun parse(country: String, body: String): RegionalChart {
        val feed = json.parseToJsonElement(body).jsonObject["feed"]?.jsonObject ?: error("Missing chart feed")
        fun JsonObject.string(key: String) = get(key)?.jsonPrimitive?.contentOrNull.orEmpty()
        fun JsonObject.label(key: String) = (get(key) as? JsonObject)?.string("label").orEmpty()
        val modern = feed["results"] as? JsonArray
        val entries = modern ?: feed["entry"] as? JsonArray ?: error("Missing chart tracks")
        val tracks = entries.mapNotNull { raw ->
            val row = raw as? JsonObject ?: return@mapNotNull null
            val title = if (modern != null) row.string("name") else row.label("im:name")
            val artist = if (modern != null) row.string("artistName") else row.label("im:artist")
            val id = if (modern != null) row.string("id") else
                (row["id"] as? JsonObject)?.get("attributes")?.jsonObject?.get("im:id")?.jsonPrimitive?.contentOrNull.orEmpty()
            val art = if (modern != null) row.string("artworkUrl100") else
                (row["im:image"] as? JsonArray)?.lastOrNull()?.jsonObject?.string("label").orEmpty()
            if (title.isBlank() || artist.isBlank() || id.isBlank()) null
            else ChartTrack(id, title, artist, art.takeIf { it.startsWith("https://") }, 0)
        }.distinctBy { it.id }.take(50).mapIndexed { index, track -> track.copy(rank = index + 1) }
        check(tracks.isNotEmpty()) { "Empty chart feed" }
        val updated = if (modern != null) feed.string("updated") else feed.label("updated")
        return RegionalChart(country, updated, tracks)
    }
}
