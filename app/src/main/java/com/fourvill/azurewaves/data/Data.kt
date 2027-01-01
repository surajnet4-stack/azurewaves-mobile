package com.fourvill.azurewaves.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.fourvill.azurewaves.App
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

// ---------------------------------------------------------------------------
// Models
// ---------------------------------------------------------------------------

/**
 * One song. `source` is "yt" (YouTube Music) or "local" (a file on the phone).
 * YouTube tracks play through the stream resolver; local tracks play from their content URI.
 */
data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val thumbnail: String = "",   // YouTube cover URL (120 px). Empty for local tracks.
    val source: String = "yt",
    val uri: String = "",         // local content URI
    val albumId: Long = -1L,      // local album id (cover art)
    val folder: String = ""
) {
    val isLocal: Boolean get() = source == "local"

    /** Bigger cover for the now playing screen and widgets. */
    fun bigArtwork(): String =
        if (isLocal) {
            if (albumId > 0) LibraryRepo.artUri(albumId).toString() else ""
        } else thumbnail
            .replace("/mqdefault.jpg", "/hq720.jpg")
            .replace("=w120-h120-l90-rj", "=w544-h544-l90-rj")

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("durationMs", durationMs)
        put("thumbnail", thumbnail)
        put("source", source)
        put("uri", uri)
        put("albumId", albumId)
        put("folder", folder)
    }

    companion object {
        fun fromJson(o: JSONObject): Track = Track(
            id = o.optString("id"),
            title = o.optString("title"),
            artist = o.optString("artist"),
            album = o.optString("album"),
            durationMs = o.optLong("durationMs", 0L),
            thumbnail = o.optString("thumbnail"),
            source = o.optString("source", "yt"),
            uri = o.optString("uri"),
            albumId = o.optLong("albumId", -1L),
            folder = o.optString("folder")
        )

        fun listToJson(list: List<Track>): String {
            val a = JSONArray()
            list.forEach { a.put(it.toJson()) }
            return a.toString()
        }

        fun listFromJson(text: String?): List<Track> {
            if (text.isNullOrBlank()) return emptyList()
            return try {
                val a = JSONArray(text)
                (0 until a.length()).mapNotNull { runCatching { fromJson(a.getJSONObject(it)) }.getOrNull() }
            } catch (_: Throwable) {
                emptyList()
            }
        }
    }
}

data class Playlist(val id: String, val name: String, val tracks: List<Track>)

/** An album or playlist from YouTube Music that the user saved. */
data class Collection(
    val id: String,
    val name: String,
    val subtitle: String,
    val thumbnail: String,
    val browseId: String,
    val tracks: List<Track>
)

data class SavedQueue(val tracks: List<Track>, val index: Int, val positionMs: Long)

data class Album(val id: Long, val name: String, val artist: String, val count: Int)
data class Artist(val name: String, val count: Int)
data class Folder(val path: String, val name: String, val count: Int)

/** A search result for an album or a playlist on YouTube Music. */
data class ResultItem(
    val browseId: String,
    val title: String,
    val subtitle: String,
    val thumbnail: String,
    val kind: String // "Album" or "Playlist"
)

// ---------------------------------------------------------------------------
// DataStore: playlists, saved albums/playlists, favorites, recently played, queue
// ---------------------------------------------------------------------------

object Store {
    private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "azurewaves_store")

    private val K_PLAYLISTS = stringPreferencesKey("playlists")
    private val K_COLLECTIONS = stringPreferencesKey("collections")
    private val K_FAVORITES = stringPreferencesKey("favorites")
    private val K_RECENT = stringPreferencesKey("recent")
    private val K_QUEUE = stringPreferencesKey("queue")

    private lateinit var ds: DataStore<Preferences>

    @Volatile private var playlists: List<Playlist> = emptyList()
    @Volatile private var collections: List<Collection> = emptyList()
    @Volatile private var favorites: List<Track> = emptyList()
    @Volatile private var recent: List<Track> = emptyList()
    @Volatile private var queue: SavedQueue? = null

    /** Loads everything once at app start so screens can read it synchronously. */
    fun init(context: Context) {
        ds = context.applicationContext.dataStore
        try {
            val p = runBlocking { ds.data.first() }
            playlists = decodePlaylists(p[K_PLAYLISTS])
            collections = decodeCollections(p[K_COLLECTIONS])
            favorites = Track.listFromJson(p[K_FAVORITES])
            recent = Track.listFromJson(p[K_RECENT])
            queue = decodeQueue(p[K_QUEUE])
        } catch (_: Throwable) {
            playlists = emptyList()
            collections = emptyList()
            favorites = emptyList()
            recent = emptyList()
            queue = null
        }
    }

    private fun persist(block: suspend (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        App.appScope.launch {
            try {
                ds.edit { block(it) }
            } catch (_: Throwable) {
            }
        }
    }

    // ---- codecs ----
    private fun decodePlaylists(text: String?): List<Playlist> {
        if (text.isNullOrBlank()) return emptyList()
        return try {
            val a = JSONArray(text)
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                Playlist(o.optString("id"), o.optString("name"), Track.listFromJson(o.optString("tracks")))
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun encodePlaylists(list: List<Playlist>): String {
        val a = JSONArray()
        list.forEach { p ->
            a.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("tracks", JSONArray(Track.listToJson(p.tracks)))
            })
        }
        return a.toString()
    }

    private fun decodeCollections(text: String?): List<Collection> {
        if (text.isNullOrBlank()) return emptyList()
        return try {
            val a = JSONArray(text)
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                Collection(
                    o.optString("id"), o.optString("name"), o.optString("subtitle"),
                    o.optString("thumbnail"), o.optString("browseId"),
                    Track.listFromJson(o.optString("tracks"))
                )
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun encodeCollections(list: List<Collection>): String {
        val a = JSONArray()
        list.forEach { c ->
            a.put(JSONObject().apply {
                put("id", c.id)
                put("name", c.name)
                put("subtitle", c.subtitle)
                put("thumbnail", c.thumbnail)
                put("browseId", c.browseId)
                put("tracks", JSONArray(Track.listToJson(c.tracks)))
            })
        }
        return a.toString()
    }

    private fun decodeQueue(text: String?): SavedQueue? {
        if (text.isNullOrBlank()) return null
        return try {
            val o = JSONObject(text)
            val tracks = Track.listFromJson(o.optString("tracks"))
            if (tracks.isEmpty()) null
            else SavedQueue(tracks, o.optInt("index", 0).coerceIn(0, tracks.size - 1), o.optLong("positionMs", 0L))
        } catch (_: Throwable) {
            null
        }
    }

    // ---- playlists ----
    fun playlists(): List<Playlist> = playlists

    fun playlist(id: String): Playlist? = playlists.firstOrNull { it.id == id }

    fun createPlaylist(name: String): Playlist {
        val p = Playlist(UUID.randomUUID().toString(), name.trim(), emptyList())
        playlists = playlists + p
        persist { it[K_PLAYLISTS] = encodePlaylists(playlists) }
        return p
    }

    /** Saves a playlist that came from a share code as a new playlist. */
    fun importPlaylist(name: String, tracks: List<Track>): Playlist {
        val p = Playlist(
            UUID.randomUUID().toString(),
            name.trim().ifEmpty { "Imported playlist" },
            tracks.distinctBy { it.id }
        )
        playlists = playlists + p
        persist { it[K_PLAYLISTS] = encodePlaylists(playlists) }
        return p
    }

    fun renamePlaylist(id: String, name: String) {
        playlists = playlists.map { if (it.id == id) it.copy(name = name.trim()) else it }
        persist { it[K_PLAYLISTS] = encodePlaylists(playlists) }
    }

    fun deletePlaylist(id: String) {
        playlists = playlists.filter { it.id != id }
        persist { it[K_PLAYLISTS] = encodePlaylists(playlists) }
    }

    fun addToPlaylist(id: String, track: Track): Boolean {
        val p = playlists.firstOrNull { it.id == id } ?: return false
        if (p.tracks.any { it.id == track.id }) return false
        playlists = playlists.map { if (it.id == id) it.copy(tracks = it.tracks + track) else it }
        persist { it[K_PLAYLISTS] = encodePlaylists(playlists) }
        return true
    }

    fun removeFromPlaylist(id: String, trackId: String) {
        playlists = playlists.map { if (it.id == id) it.copy(tracks = it.tracks.filter { t -> t.id != trackId }) else it }
        persist { it[K_PLAYLISTS] = encodePlaylists(playlists) }
    }

    fun moveInPlaylist(id: String, trackId: String, up: Boolean) {
        val p = playlists.firstOrNull { it.id == id } ?: return
        val list = p.tracks.toMutableList()
        val i = list.indexOfFirst { it.id == trackId }
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j < 0 || j >= list.size) return
        val tmp = list[i]
        list[i] = list[j]
        list[j] = tmp
        playlists = playlists.map { if (it.id == id) it.copy(tracks = list) else it }
        persist { it[K_PLAYLISTS] = encodePlaylists(playlists) }
    }

    // ---- saved albums / playlists from YouTube Music ----
    fun collections(): List<Collection> = collections
    fun collection(browseId: String): Collection? = collections.firstOrNull { it.browseId == browseId }

    fun saveCollection(c: Collection) {
        collections = collections.filter { it.browseId != c.browseId } + c
        persist { it[K_COLLECTIONS] = encodeCollections(collections) }
    }

    fun removeCollection(browseId: String) {
        collections = collections.filter { it.browseId != browseId }
        persist { it[K_COLLECTIONS] = encodeCollections(collections) }
    }

    // ---- favorites ("Liked Songs") ----
    fun favorites(): List<Track> = favorites
    fun isFavorite(trackId: String): Boolean = favorites.any { it.id == trackId }

    /** Returns true when the track is now a favorite. */
    fun toggleFavorite(track: Track): Boolean {
        val exists = isFavorite(track.id)
        favorites = if (exists) favorites.filter { it.id != track.id } else listOf(track) + favorites
        persist { it[K_FAVORITES] = Track.listToJson(favorites) }
        return !exists
    }

    // ---- recently played ----
    fun recent(): List<Track> = recent

    fun addRecent(track: Track) {
        val next = (listOf(track) + recent.filter { it.id != track.id }).take(30)
        recent = next
        persist { it[K_RECENT] = Track.listToJson(next) }
    }

    // ---- saved queue ----
    fun savedQueue(): SavedQueue? = queue

    fun saveQueue(tracks: List<Track>, index: Int, positionMs: Long) {
        if (tracks.isEmpty()) return
        val q = SavedQueue(tracks, index.coerceIn(0, tracks.size - 1), positionMs.coerceAtLeast(0L))
        queue = q
        val o = JSONObject().apply {
            put("index", q.index)
            put("positionMs", q.positionMs)
            put("tracks", JSONArray(Track.listToJson(q.tracks)))
        }
        persist { it[K_QUEUE] = o.toString() }
    }
}

// ---------------------------------------------------------------------------
// Local files on the phone (MediaStore)
// ---------------------------------------------------------------------------

object LibraryRepo {
    @Volatile
    var tracks: List<Track> = emptyList()
        private set

    fun artUri(albumId: Long): Uri =
        ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), albumId)

    fun rescan(context: Context): List<Track> {
        val app = context.applicationContext
        val result = ArrayList<Track>(256)
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATA
        )
        val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} >= 15000"
        } else {
            "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        }
        try {
            app.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection, selection, null,
                "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"
            )?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val iTitle = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val iArtist = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val iAlbum = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val iAlbumId = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val iDur = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val iData = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
                while (c.moveToNext()) {
                    val dur = c.getLong(iDur)
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && dur < 15000) continue
                    val path = c.getString(iData) ?: continue
                    val mediaId = c.getLong(iId)
                    val artist = (c.getString(iArtist) ?: "").let { if (it.isBlank() || it == "<unknown>") "Unknown artist" else it }
                    val album = (c.getString(iAlbum) ?: "").let { if (it.isBlank() || it == "<unknown>") "Unknown album" else it }
                    result.add(
                        Track(
                            id = "local:$mediaId",
                            title = c.getString(iTitle) ?: "Unknown title",
                            artist = artist,
                            album = album,
                            durationMs = dur,
                            thumbnail = "",
                            source = "local",
                            uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, mediaId).toString(),
                            albumId = c.getLong(iAlbumId),
                            folder = File(path).parent ?: ""
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
        tracks = result
        return result
    }

    fun albums(): List<Album> =
        tracks.groupBy { it.albumId to it.album }
            .map { (key, list) -> Album(key.first, key.second, list.first().artist, list.size) }
            .sortedBy { it.name.lowercase() }

    fun artists(): List<Artist> =
        tracks.groupBy { it.artist }
            .map { (name, list) -> Artist(name, list.size) }
            .sortedBy { it.name.lowercase() }

    fun folders(): List<Folder> =
        tracks.groupBy { it.folder }
            .map { (path, list) -> Folder(path, File(path).name.ifBlank { path }, list.size) }
            .sortedBy { it.name.lowercase() }

    fun byAlbum(albumId: Long): List<Track> =
        tracks.filter { it.albumId == albumId }.sortedBy { it.title.lowercase() }

    fun byArtist(name: String): List<Track> =
        tracks.filter { it.artist == name }.sortedWith(compareBy({ it.album.lowercase() }, { it.title.lowercase() }))

    fun byFolder(path: String): List<Track> =
        tracks.filter { it.folder == path }.sortedBy { it.title.lowercase() }
}
