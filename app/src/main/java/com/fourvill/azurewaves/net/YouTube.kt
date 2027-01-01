package com.fourvill.azurewaves.net

import com.fourvill.azurewaves.App
import com.fourvill.azurewaves.Prefs
import com.fourvill.azurewaves.data.ResultItem
import com.fourvill.azurewaves.data.Track
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

data class HomeShelf(val id: String, val title: String, val subtitle: String, val tracks: List<Track>)

/**
 * YouTube Music (InnerTube) search and browse, ported from the AzureWaves desktop app
 * (src-tauri/src/ytmusic.rs). Same endpoint, same client, same JSON parsing helpers.
 */
object YouTube {
    private const val KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"
    private const val SEARCH_URL = "https://music.youtube.com/youtubei/v1/search"
    private const val BROWSE_URL = "https://music.youtube.com/youtubei/v1/browse"
    private const val CLIENT_VERSION = "1.20250101.01.00"
    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    // Search filters used by YouTube Music (songs, albums, playlists).
    const val SONGS_FILTER = "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"
    const val ALBUMS_FILTER = "EgWKAQIYAWoKEAkQBRAKEAMQBA%3D%3D"
    const val PLAYLISTS_FILTER = "EgWKAQIoAWoKEAkQBRAKEAMQBA%3D%3D"

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    // ---- low level ----

    private fun innertubeContext(): JSONObject = JSONObject().apply {
        put(
            "client", JSONObject().apply {
                put("clientName", "WEB_REMIX")
                put("clientVersion", CLIENT_VERSION)
                put("hl", "en")
                put("gl", "US")
            }
        )
    }

    private fun post(url: String, body: JSONObject): JSONObject {
        val request = Request.Builder()
            .url("$url?key=$KEY&prettyPrint=false")
            .header("Origin", "https://music.youtube.com")
            .header("Referer", "https://music.youtube.com/")
            .header("X-Goog-Api-Key", KEY)
            .header("User-Agent", UA)
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody(JSON_MEDIA))
            .build()
        App.http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("YouTube Music returned HTTP ${response.code}")
            val json = json(text)
            val visitor = json.optJSONObject("responseContext")?.optString("visitorData", "").orEmpty()
            if (visitor.isNotEmpty() && visitor != Prefs.visitorData()) Prefs.setVisitorData(visitor)
            return json
        }
    }

    /** Lenient JSON parse: okhttp's org.json is strict about trailing text, so trim to the last brace. */
    private fun json(text: String): JSONObject {
        return JSONObject(text)
    }

    /** Makes sure a visitor id exists (needed by the stream resolver). Returns "" when offline. */
    fun ensureVisitorData(): String {
        Prefs.visitorData()?.takeIf { it.isNotEmpty() }?.let { return it }
        return try {
            val body = JSONObject().apply {
                put("context", innertubeContext())
                put("query", "music")
            }
            post(SEARCH_URL, body)
            Prefs.visitorData().orEmpty()
        } catch (_: Throwable) {
            ""
        }
    }

    // ---- JSON helpers (same job as the Rust helpers in ytmusic.rs) ----

    private fun textValue(value: JSONObject?): String {
        if (value == null) return ""
        val simple = value.optString("simpleText", "")
        if (simple.isNotEmpty()) return simple
        val runs = value.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text", "").orEmpty())
        }
        return sb.toString()
    }

    private fun collectItems(value: Any?, out: MutableList<JSONObject>) {
        when (value) {
            is JSONObject -> {
                value.optJSONObject("musicResponsiveListItemRenderer")?.let { out.add(it) }
                val keys = value.keys()
                while (keys.hasNext()) collectItems(value.opt(keys.next()), out)
            }
            is JSONArray -> for (i in 0 until value.length()) collectItems(value.opt(i), out)
        }
    }

    private fun collectTwoRowItems(value: Any?, out: MutableList<Pair<String, String>>) {
        when (value) {
            is JSONObject -> {
                value.optJSONObject("musicTwoRowItemRenderer")?.let { item ->
                    val title = textValue(item.optJSONObject("title"))
                    val browseId = item.optJSONObject("navigationEndpoint")
                        ?.optJSONObject("browseEndpoint")?.optString("browseId", "").orEmpty()
                    if (title.isNotEmpty() && browseId.isNotEmpty()) out.add(title to browseId)
                }
                val keys = value.keys()
                while (keys.hasNext()) collectTwoRowItems(value.opt(keys.next()), out)
            }
            is JSONArray -> for (i in 0 until value.length()) collectTwoRowItems(value.opt(i), out)
        }
    }

    private fun findKey(value: Any?, key: String): Any? {
        when (value) {
            is JSONObject -> {
                if (value.has(key)) return value.opt(key)
                val keys = value.keys()
                while (keys.hasNext()) {
                    val found = findKey(value.opt(keys.next()), key)
                    if (found != null) return found
                }
            }
            is JSONArray -> for (i in 0 until value.length()) {
                val found = findKey(value.opt(i), key)
                if (found != null) return found
            }
        }
        return null
    }

    private fun collectStrings(value: Any?, key: String, out: MutableList<String>) {
        when (value) {
            is JSONObject -> {
                if (value.has(key)) value.optString(key, "").takeIf { it.isNotEmpty() }?.let { out.add(it) }
                val keys = value.keys()
                while (keys.hasNext()) collectStrings(value.opt(keys.next()), key, out)
            }
            is JSONArray -> for (i in 0 until value.length()) collectStrings(value.opt(i), key, out)
        }
    }

    private fun columnText(column: JSONObject?): String? {
        val renderer = column?.optJSONObject("musicResponsiveListItemFlexColumnRenderer") ?: return null
        val text = renderer.optJSONObject("text") ?: return null
        val simple = text.optString("simpleText", "")
        if (simple.isNotEmpty()) return simple
        val runs = text.optJSONArray("runs") ?: return null
        val sb = StringBuilder()
        for (i in 0 until runs.length()) sb.append(runs.optJSONObject(i)?.optString("text", "").orEmpty())
        return sb.toString()
    }

    private class Best {
        var width = -1L
        var url = ""
    }

    private fun collectThumbnails(value: Any?, best: Best) {
        when (value) {
            is JSONObject -> {
                value.optJSONArray("thumbnails")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val thumb = arr.optJSONObject(i) ?: continue
                        val url = thumb.optString("url", "")
                        if (url.isEmpty()) continue
                        val width = thumb.optLong("width", 0L)
                        if (width >= best.width) {
                            best.width = width
                            best.url = url
                        }
                    }
                }
                val keys = value.keys()
                while (keys.hasNext()) collectThumbnails(value.opt(keys.next()), best)
            }
            is JSONArray -> for (i in 0 until value.length()) collectThumbnails(value.opt(i), best)
        }
    }

    private fun findThumbnail(item: JSONObject): String {
        val best = Best()
        collectThumbnails(item, best)
        return best.url
    }

    /** Small cover (120 px) for list rows, same rule as the desktop app. Keeps RAM low. */
    fun thumbnailUrl(url: String): String {
        val pos = url.indexOf("=w")
        return if (pos >= 0) url.substring(0, pos) + "=w120-h120-l90-rj" else url
    }

    fun parseDuration(text: String): Long? {
        val parts = text.trim().split(':')
        if (parts.size !in 2..3) return null
        var total = 0L
        for (part in parts) {
            val v = part.trim().toLongOrNull() ?: return null
            total = total * 60 + v
        }
        return total
    }

    private fun findVideoId(item: JSONObject): String? {
        val direct = item.optJSONObject("playlistItemData")?.optString("videoId", "").orEmpty()
        if (direct.isNotEmpty()) return direct
        return findKey(item, "videoId") as? String
    }

    private fun parseItem(item: JSONObject, fallbackArtist: String = ""): Track? {
        val id = findVideoId(item) ?: return null
        val columns = item.optJSONArray("flexColumns") ?: JSONArray()
        val columnTexts = ArrayList<String>()
        for (i in 0 until columns.length()) columnTexts.add(columnText(columns.optJSONObject(i)).orEmpty())

        val title = columnTexts.firstOrNull()?.trim().orEmpty()
        if (title.isEmpty()) return null

        val secondary = columnTexts.getOrNull(1).orEmpty()
        val parts = secondary.split('•').map { it.trim() }.filter { it.isNotEmpty() }
        val artist = parts.firstOrNull() ?: fallbackArtist.ifBlank { "Unknown artist" }
        val album = parts.getOrNull(1) ?: ""

        var seconds: Long? = parts.firstNotNullOfOrNull { parseDuration(it) }
        if (seconds == null) seconds = columnTexts.firstNotNullOfOrNull { parseDuration(it) }
        if (seconds == null) {
            val fixed = item.optJSONArray("fixedColumns")
            if (fixed != null) {
                for (i in 0 until fixed.length()) {
                    val renderer = fixed.optJSONObject(i)?.optJSONObject("musicResponsiveListItemFixedColumnRenderer") ?: continue
                    val parsed = parseDuration(textValue(renderer.optJSONObject("text")))
                    if (parsed != null) {
                        seconds = parsed
                        break
                    }
                }
            }
        }
        if (seconds == null) {
            seconds = item.optJSONObject("lengthText")?.optString("simpleText")?.let { parseDuration(it) }
        }

        val thumb = findThumbnail(item).let { if (it.isNotEmpty()) thumbnailUrl(it) else "" }
        return Track(
            id = id,
            title = title,
            artist = artist,
            album = album,
            durationMs = (seconds ?: 0L) * 1000L,
            thumbnail = thumb,
            source = "yt"
        )
    }

    fun parseSearchResponse(value: JSONObject, limit: Int, fallbackArtist: String = ""): List<Track> {
        val items = ArrayList<JSONObject>()
        collectItems(value, items)
        val tracks = ArrayList<Track>()
        val seen = HashSet<String>()
        for (item in items) {
            val track = parseItem(item, fallbackArtist) ?: continue
            if (track.id.length == 11 && seen.add(track.id)) {
                tracks.add(track)
                if (tracks.size >= limit) break
            }
        }
        return tracks
    }

    // ---- search ----

    private fun searchOnce(query: String, params: String?, limit: Int): List<Track> {
        val body = JSONObject().apply {
            put("context", innertubeContext())
            put("query", query)
            if (params != null) put("params", params)
        }
        return parseSearchResponse(post(SEARCH_URL, body), limit)
    }

    fun searchSongs(query: String, limit: Int = 30): List<Track> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val lim = limit.coerceIn(1, 50)
        val first = searchOnce(q, SONGS_FILTER, lim)
        return if (first.isEmpty()) searchOnce(q, null, lim) else first
    }

    /** Search albums ("Album") or playlists ("Playlist"). */
    fun searchCollections(query: String, kind: String, limit: Int = 20): List<ResultItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val params = if (kind == "Album") ALBUMS_FILTER else PLAYLISTS_FILTER
        val body = JSONObject().apply {
            put("context", innertubeContext())
            put("query", q)
            put("params", params)
        }
        val json = post(SEARCH_URL, body)
        val items = ArrayList<JSONObject>()
        collectItems(json, items)
        val out = ArrayList<ResultItem>()
        val seen = HashSet<String>()
        for (item in items) {
            val columns = item.optJSONArray("flexColumns") ?: continue
            val columnTexts = ArrayList<String>()
            for (i in 0 until columns.length()) columnTexts.add(columnText(columns.optJSONObject(i)).orEmpty())
            val title = columnTexts.firstOrNull()?.trim().orEmpty()
            if (title.isEmpty()) continue
            val secondary = columnTexts.getOrNull(1).orEmpty()
            val parts = secondary.split('•').map { it.trim() }.filter { it.isNotEmpty() }
            val subtitle = if (kind == "Album" && parts.firstOrNull()?.equals("Album", true) == true) {
                parts.drop(1).joinToString(" · ")
            } else {
                parts.joinToString(" · ")
            }
            val browseIds = ArrayList<String>()
            collectStrings(item, "browseId", browseIds)
            val prefix = if (kind == "Album") "MPREb_" else "VLPL"
            val browseId = browseIds.firstOrNull { it.startsWith(prefix) } ?: continue
            if (!seen.add(browseId)) continue
            val thumb = findThumbnail(item).let { if (it.isNotEmpty()) thumbnailUrl(it) else "" }
            out.add(ResultItem(browseId, title, subtitle, thumb, kind))
            if (out.size >= limit) break
        }
        return out
    }

    /**
     * Loads all songs of an album (browseId MPREb_...) or a playlist (browseId VLPL...).
     * Album rows from YouTube Music do not repeat the artist, so the album artist is passed in.
     */
    fun browse(browseId: String, limit: Int = 100, fallbackArtist: String = ""): List<Track> {
        val body = JSONObject().apply {
            put("context", innertubeContext())
            put("browseId", browseId)
        }
        return parseSearchResponse(post(BROWSE_URL, body), limit, fallbackArtist)
    }

    // ---- home shelves: Latest, Today, Charts (same as the desktop app) ----

    private fun currentYear(): Long = 1970 + System.currentTimeMillis() / 1000 / 31_556_952

    private fun chartSongs(limit: Int): Pair<String, List<Track>> {
        val chartsBody = JSONObject().apply {
            put("context", innertubeContext())
            put("browseId", "FEmusic_charts")
        }
        val charts = post(BROWSE_URL, chartsBody)
        val items = ArrayList<Pair<String, String>>()
        collectTwoRowItems(charts, items)
        var bestScore = 0
        var bestTitle = ""
        var bestBrowseId = ""
        for ((title, browseId) in items) {
            if (!browseId.startsWith("VL")) continue
            val lower = title.lowercase()
            val score = when {
                lower.contains("trending") -> 3
                lower.contains("top") && !lower.contains("video") -> 2
                !lower.contains("video") -> 1
                else -> 0
            }
            if (score > bestScore) {
                bestScore = score
                bestTitle = title
                bestBrowseId = browseId
            }
        }
        if (bestScore == 0) throw IOException("No song chart found on YouTube Music")
        val body = JSONObject().apply {
            put("context", innertubeContext())
            put("browseId", bestBrowseId)
        }
        val tracks = parseSearchResponse(post(BROWSE_URL, body), limit)
        if (tracks.isEmpty()) throw IOException("Chart \"$bestTitle\" has no songs")
        return bestTitle to tracks
    }

    private fun pushShelf(out: MutableList<HomeShelf>, id: String, title: String, subtitle: String, tracks: List<Track>) {
        val clean = tracks.filter { it.durationMs == 0L || it.durationMs in 30_000L..900_000L }.take(12)
        if (clean.isNotEmpty()) out.add(HomeShelf(id, title, subtitle, clean))
    }

    fun fetchHome(): List<HomeShelf> {
        val year = currentYear()
        val shelves = ArrayList<HomeShelf>()
        val errors = ArrayList<String>()
        try {
            pushShelf(shelves, "latest", "Latest", "New songs this week ($year)", searchSongs("latest songs $year", 14))
        } catch (e: Throwable) {
            errors.add(e.message ?: "Latest failed")
        }
        try {
            pushShelf(shelves, "today", "Today", "Trending on YouTube Music today", searchSongs("trending songs", 14))
        } catch (e: Throwable) {
            errors.add(e.message ?: "Today failed")
        }
        try {
            val (chartTitle, tracks) = chartSongs(14)
            val subtitle = if (chartTitle.isEmpty()) "YouTube Music charts" else "$chartTitle · YouTube Music charts"
            pushShelf(shelves, "charts", "Charts", subtitle, tracks)
        } catch (e: Throwable) {
            errors.add(e.message ?: "Charts failed")
        }
        if (shelves.isEmpty()) {
            throw IOException(if (errors.isEmpty()) "Could not load the home feed" else errors.joinToString("; "))
        }
        return shelves
    }

    /** In-memory cache for the home shelves so tab switches do not refetch. */
    object HomeCache {
        @Volatile var shelves: List<HomeShelf>? = null
        @Volatile var loadedAt: Long = 0L
        val fresh: Boolean get() = shelves != null && System.currentTimeMillis() - loadedAt < 10 * 60_000L
    }
}
