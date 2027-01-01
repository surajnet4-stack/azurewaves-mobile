package com.fourvill.azurewaves.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Playlist share codes. No server: the whole playlist travels inside the code text.
 *
 * Format (see docs/playlist-share-code.md):
 *   code   = "AWPL1." + base64url_nopad( gzip( utf8( json ) ) )
 *   json   = {"v":1,"u":"AW-7K3M","n":"Playlist name","t":[["Title","Artist","videoId"], ...]}
 *
 * The same format is used by the desktop app.
 */
object PlaylistShare {
    const val PREFIX = "AWPL1."
    const val VERSION = 1
    const val MAX_CODE_CHARS = 100_000
    private const val MAX_JSON_BYTES = 2 * 1024 * 1024
    private const val MAX_SONGS = 1000

    const val ERR_EMPTY = "Paste a playlist code first."
    const val ERR_NOT_A_CODE = "This is not an AzureWaves playlist code. AzureWaves codes start with AWPL1."
    const val ERR_OTHER_VERSION = "This code was made by another version of AzureWaves. Update the app, then try again."
    const val ERR_DAMAGED = "This code is damaged or incomplete. Copy the whole code again and paste it."
    const val ERR_NO_NAME = "This code has no playlist name."
    const val ERR_NO_SONGS = "This code has no songs that AzureWaves can play."
    const val ERR_TOO_LONG = "This is too long to be a playlist code. Check what you pasted."

    /** Result of reading a code. */
    sealed class Result {
        data class Ok(val name: String, val senderUid: String, val tracks: List<Track>) : Result()
        data class Error(val message: String) : Result()
    }

    /** A YouTube video id: 11 characters from A-Z, a-z, 0-9, '-' and '_'. */
    fun isValidVideoId(id: String): Boolean =
        id.length == 11 && id.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }

    /** Only YouTube tracks can travel in a code. Local files stay on the phone. */
    fun isShareable(t: Track): Boolean = !t.isLocal && isValidVideoId(t.id)

    fun shareableCount(tracks: List<Track>): Int = tracks.count { isShareable(it) }

    /** Cover for a shared YouTube song, built from its video id. */
    fun coverFor(videoId: String): String = "https://i.ytimg.com/vi/$videoId/mqdefault.jpg"

    /** Makes a share code. Local tracks and tracks without a valid video id are left out. */
    fun encode(name: String, senderUid: String, tracks: List<Track>): String {
        val arr = JSONArray()
        tracks.filter { isShareable(it) }.take(MAX_SONGS).forEach { t ->
            arr.put(
                JSONArray().apply {
                    put(t.title.trim().ifEmpty { "Unknown title" })
                    put(t.artist.trim().ifEmpty { "Unknown artist" })
                    put(t.id)
                }
            )
        }
        val json = JSONObject().apply {
            put("v", VERSION)
            put("u", senderUid.trim())
            put("n", name.trim().ifEmpty { "Shared playlist" })
            put("t", arr)
        }.toString()
        val gz = ByteArrayOutputStream()
        GZIPOutputStream(gz).use { it.write(json.toByteArray(Charsets.UTF_8)) }
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(gz.toByteArray())
        return PREFIX + b64
    }

    /** Reads a code. Never throws: every bad input comes back as [Result.Error] with a friendly text. */
    fun decode(raw: String): Result {
        return try {
            decodeInner(raw)
        } catch (_: Throwable) {
            Result.Error(ERR_DAMAGED)
        }
    }

    private fun decodeInner(raw: String): Result {
        // People often paste codes with line breaks or spaces from a chat app.
        val text = raw.filterNot { it.isWhitespace() }
        if (text.isEmpty()) return Result.Error(ERR_EMPTY)
        if (text.length > MAX_CODE_CHARS) return Result.Error(ERR_TOO_LONG)
        if (!text.startsWith("AWPL")) return Result.Error(ERR_NOT_A_CODE)
        val dot = text.indexOf('.')
        if (dot < 0) return Result.Error(ERR_DAMAGED)
        val version = text.substring(0, dot).removePrefix("AWPL").toIntOrNull() ?: return Result.Error(ERR_NOT_A_CODE)
        if (version != VERSION) return Result.Error(ERR_OTHER_VERSION)
        val body = text.substring(dot + 1)
        if (body.isEmpty()) return Result.Error(ERR_DAMAGED)

        val gzBytes = try {
            Base64.getUrlDecoder().decode(body)
        } catch (_: IllegalArgumentException) {
            return Result.Error(ERR_DAMAGED)
        }
        val jsonBytes = gunzip(gzBytes) ?: return Result.Error(ERR_DAMAGED)
        val json = String(jsonBytes, Charsets.UTF_8)
        val o = try {
            JSONObject(json)
        } catch (_: Throwable) {
            return Result.Error(ERR_DAMAGED)
        }
        val v = o.optInt("v", -1)
        if (v != VERSION) return Result.Error(ERR_OTHER_VERSION)

        val name = clean(o.optString("n")).take(120)
        if (name.isEmpty()) return Result.Error(ERR_NO_NAME)
        val uid = clean(o.optString("u")).take(40)
        val arr = o.optJSONArray("t") ?: return Result.Error(ERR_DAMAGED)

        val tracks = ArrayList<Track>()
        val seen = HashSet<String>()
        val n = minOf(arr.length(), MAX_SONGS)
        for (i in 0 until n) {
            val e = arr.optJSONArray(i) ?: continue
            val title = clean(e.optString(0)).take(200)
            val artist = clean(e.optString(1)).take(200).ifEmpty { "Unknown artist" }
            val id = clean(e.optString(2))
            if (title.isEmpty() || !isValidVideoId(id)) continue
            if (!seen.add(id)) continue
            tracks.add(
                Track(
                    id = id,
                    title = title,
                    artist = artist,
                    album = "",
                    durationMs = 0L,
                    thumbnail = coverFor(id),
                    source = "yt"
                )
            )
        }
        if (tracks.isEmpty()) return Result.Error(ERR_NO_SONGS)
        return Result.Ok(name, uid, tracks)
    }

    /** Removes control characters and trims. */
    private fun clean(s: String): String = s.filter { it >= ' ' || it == '\t' }.trim()

    private fun gunzip(data: ByteArray): ByteArray? =
        try {
            GZIPInputStream(ByteArrayInputStream(data)).use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_JSON_BYTES) return null
                }
                out.toByteArray()
            }
        } catch (_: Throwable) {
            null
        }
}
