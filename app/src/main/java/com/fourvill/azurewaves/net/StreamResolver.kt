package com.fourvill.azurewaves.net

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import com.fourvill.azurewaves.App
import com.fourvill.azurewaves.Prefs
import com.fourvill.azurewaves.data.LibraryRepo
import com.fourvill.azurewaves.data.Track
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Builds the MediaItem that ExoPlayer plays: YouTube tracks get an "azurewaves://yt/<id>" link. */
fun Track.toMediaItem(): MediaItem {
    val extras = Bundle().apply {
        putString("track_json", toJson().toString())
        putLong("albumId", albumId)
    }
    val uri = if (isLocal) Uri.parse(this.uri) else Uri.parse("azurewaves://yt/$id")
    val artwork: Uri? = when {
        isLocal && albumId > 0L -> LibraryRepo.artUri(albumId)
        !isLocal && thumbnail.isNotEmpty() -> Uri.parse(bigArtwork())
        else -> null
    }
    val metadata = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(artist)
        .setAlbumTitle(album)
        .setArtworkUri(artwork)
        .setExtras(extras)
        .build()
    return MediaItem.Builder()
        .setMediaId(id)
        .setUri(uri)
        .setMediaMetadata(metadata)
        .build()
}

/** Reads back the Track stored in a MediaItem's extras. */
fun MediaItem.toTrack(): Track? {
    val json = mediaMetadata.extras?.getString("track_json") ?: return null
    return runCatching { Track.fromJson(JSONObject(json)) }.getOrNull()
}

/**
 * Turns a YouTube video id into a playable audio URL with a plain InnerTube `player` call.
 * The current anonymous clients are tried in order (IOS_PRODUCER, VISIONOS, ANDROID_VR, IOS,
 * ANDROID) until one answers with a direct URL. Results are cached in memory.
 */
object StreamResolver {
    private const val KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"
    private const val SCHEME = "azurewaves"
    private const val PLAYER_URL = "https://www.youtube.com/youtubei/v1/player"
    private const val PLAYER_URL_KEYED = "https://youtubei.googleapis.com/youtubei/v1/player"
    private const val BROWSER_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    class Resolved(val url: String, val userAgent: String, val expireAt: Long)

    private class Client(
        val name: String,
        val version: String,
        val clientId: String,
        val userAgent: String,
        val endpoint: String,
        val useKey: Boolean,
        val fields: JSONObject
    )

    private fun fields(vararg pairs: Pair<String, Any>): JSONObject = JSONObject().apply {
        pairs.forEach { (k, v) -> put(k, v) }
    }

    // Versions checked against the live endpoint in December 2026. Order matters.
    private val clients = listOf(
        Client(
            "IOS_PRODUCER", "0.147.945", "92",
            "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            PLAYER_URL, false,
            fields(
                "deviceMake" to "Apple", "deviceModel" to "iPhone16,2",
                "osName" to "iPhone", "osVersion" to "18.3.2.22D82"
            )
        ),
        Client(
            "VISIONOS", "1.02", "101",
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
            PLAYER_URL, false,
            fields(
                "deviceMake" to "Apple", "deviceModel" to "RealityDevice17,1",
                "osName" to "visionOS", "osVersion" to "26.5.23O471"
            )
        ),
        Client(
            "ANDROID_VR", "1.65.10", "28",
            "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            PLAYER_URL, false,
            fields(
                "deviceMake" to "Oculus", "deviceModel" to "Quest 3",
                "osName" to "Android", "osVersion" to "12L", "androidSdkVersion" to 32
            )
        ),
        Client(
            "IOS", "21.26.4", "5",
            "com.google.ios.youtube/21.26.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            PLAYER_URL, false,
            fields(
                "deviceMake" to "Apple", "deviceModel" to "iPhone16,2",
                "osName" to "iPhone", "osVersion" to "18.3.2.22D82"
            )
        ),
        Client(
            "ANDROID", "21.26.364", "3",
            "com.google.android.youtube/21.26.364 (Linux; U; Android 15; en_US; Pixel 9 Pro; Build/AP4A.250205.002; Cronet/132.0.6834.79) gzip",
            PLAYER_URL_KEYED, true,
            fields(
                "deviceMake" to "Google", "deviceModel" to "Pixel 9 Pro",
                "osName" to "Android", "osVersion" to "15", "androidSdkVersion" to 35
            )
        )
    )

    private val cache = ConcurrentHashMap<String, Resolved>()

    fun invalidate(videoId: String) {
        cache.remove(videoId)
    }

    /** Returns a playable stream for a video id or throws IOException. Safe to call from loader threads. */
    @Throws(IOException::class)
    fun resolve(videoId: String): Resolved {
        val cached = cache[videoId]
        if (cached != null && cached.expireAt > System.currentTimeMillis() + 60_000L) return cached

        val visitor = Prefs.visitorData()?.takeIf { it.isNotEmpty() } ?: YouTube.ensureVisitorData()
        val errors = ArrayList<String>()
        for (client in clients) {
            try {
                val resolved = tryClient(client, videoId, visitor) ?: continue
                cache[videoId] = resolved
                return resolved
            } catch (e: Throwable) {
                errors.add("${client.name}: ${e.message ?: e.javaClass.simpleName}")
            }
        }
        throw IOException(if (errors.isEmpty()) "No playable stream found" else "Stream error: " + errors.joinToString("; "))
    }

    private fun tryClient(client: Client, videoId: String, visitor: String): Resolved? {
        val clientJson = JSONObject().apply {
            put("clientName", client.name)
            put("clientVersion", client.version)
            put("hl", "en")
            put("gl", "US")
            if (visitor.isNotEmpty()) put("visitorData", visitor)
            val keys = client.fields.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                put(k, client.fields.get(k))
            }
        }
        val body = JSONObject().apply {
            put("context", JSONObject().apply { put("client", clientJson) })
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }
        val url = if (client.useKey) {
            "$PLAYER_URL_KEYED?key=$KEY&prettyPrint=false"
        } else {
            "$PLAYER_URL?prettyPrint=false"
        }
        val builder = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .header("User-Agent", client.userAgent)
            .header("X-YouTube-Client-Name", client.clientId)
            .header("X-YouTube-Client-Version", client.version)
            .post(body.toString().toRequestBody(JSON_MEDIA))
        if (client.useKey) builder.header("X-Goog-Api-Key", KEY)
        if (visitor.isNotEmpty()) builder.header("X-Goog-Visitor-Id", visitor)

        App.http.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("${client.name}: HTTP ${response.code}")
            val json = JSONObject(text)
            val status = json.optJSONObject("playabilityStatus")?.optString("status", "").orEmpty()
            if (status != "OK") {
                val reason = json.optJSONObject("playabilityStatus")?.optString("reason", status).orEmpty()
                throw IOException("${client.name}: $reason")
            }
            val streaming = json.optJSONObject("streamingData") ?: return null
            val picked = pickUrl(streaming) ?: return null
            val expireSec = Uri.parse(picked).getQueryParameter("expire")?.toLongOrNull()
            val expireAt = if (expireSec != null) expireSec * 1000L else System.currentTimeMillis() + 2 * 60 * 60_000L
            return Resolved(picked, client.userAgent, expireAt)
        }
    }

    /** Best audio-only format with a direct URL; falls back to a muxed format (audio is still played). */
    private fun pickUrl(streaming: JSONObject): String? {
        var best: String? = null
        var bestScore = Long.MIN_VALUE
        val audio = streaming.optJSONArray("adaptiveFormats")
        if (audio != null) {
            for (i in 0 until audio.length()) {
                val f = audio.optJSONObject(i) ?: continue
                val mime = f.optString("mimeType", "")
                if (!mime.startsWith("audio/")) continue
                val url = f.optString("url", "")
                if (url.isEmpty()) continue
                val itag = f.optInt("itag", 0)
                val bitrate = f.optLong("bitrate", 0L)
                val score = when {
                    itag == 140 -> 10_000_000L + bitrate
                    mime.startsWith("audio/mp4") -> 5_000_000L + bitrate
                    else -> bitrate
                }
                if (score > bestScore) {
                    bestScore = score
                    best = url
                }
            }
        }
        if (best != null) return best
        val muxed = streaming.optJSONArray("formats")
        if (muxed != null) {
            var fallback: String? = null
            for (i in 0 until muxed.length()) {
                val f = muxed.optJSONObject(i) ?: continue
                val url = f.optString("url", "")
                if (url.isEmpty()) continue
                if (f.optInt("itag", 0) == 18) return url
                if (fallback == null) fallback = url
            }
            return fallback
        }
        return null
    }

    /**
     * ExoPlayer data source. "azurewaves://yt/<id>" links are resolved to a real googlevideo URL
     * right before loading (on ExoPlayer's loader thread), local content:// links pass through.
     */
    @OptIn(UnstableApi::class)
    fun dataSourceFactory(context: Context): DataSource.Factory {
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(BROWSER_UA)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(25_000)
            .setAllowCrossProtocolRedirects(true)
        val upstream = DefaultDataSource.Factory(context.applicationContext, http)
        val resolver = ResolvingDataSource.Resolver { dataSpec ->
            val uri = dataSpec.uri
            if (uri.scheme == SCHEME) {
                val videoId = uri.lastPathSegment ?: throw IOException("Bad stream link")
                val resolved = resolve(videoId)
                dataSpec.buildUpon()
                    .setUri(Uri.parse(resolved.url))
                    .setHttpRequestHeaders(mapOf("User-Agent" to resolved.userAgent))
                    .build()
            } else {
                dataSpec
            }
        }
        return ResolvingDataSource.Factory(upstream, resolver)
    }
}
