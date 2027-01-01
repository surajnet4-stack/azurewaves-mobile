package com.fourvill.azurewaves

import com.fourvill.azurewaves.data.Track
import com.fourvill.azurewaves.net.StreamResolver
import com.fourvill.azurewaves.net.YouTube
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Hits the real YouTube Music endpoints through the app's own Kotlin code. Needs internet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveApiTest {
    @Test
    fun searchBrowseResolve() {
        val app = RuntimeEnvironment.getApplication()
        Prefs.init(app)
        val songs = YouTube.searchSongs("kesariya arijit singh", 8)
        println("LIVE songs=${songs.size} first=${songs.firstOrNull()?.title} / ${songs.firstOrNull()?.artist} / ${songs.firstOrNull()?.durationMs}")
        assertTrue("search returned no songs", songs.isNotEmpty())
        assertTrue("song title empty", songs[0].title.isNotBlank())
        assertTrue("song videoId empty", songs[0].id.isNotBlank())

        val albums = YouTube.searchCollections("arijit singh hits", "Album", 5)
        println("LIVE albums=${albums.size} first=${albums.firstOrNull()?.title} browse=${albums.firstOrNull()?.browseId}")
        assertTrue(albums.isNotEmpty())

        val lists = YouTube.searchCollections("chill hindi", "Playlist", 5)
        println("LIVE playlists=${lists.size} first=${lists.firstOrNull()?.title} browse=${lists.firstOrNull()?.browseId}")
        assertTrue(lists.isNotEmpty())

        val coll = albums.firstOrNull() ?: lists.first()
        val tracks = YouTube.browse(coll.browseId, 30, "Arijit Singh")
        println("LIVE browse ${coll.browseId} tracks=${tracks.size} first=${tracks.firstOrNull()?.title} / ${tracks.firstOrNull()?.artist}")
        assertTrue("browse returned no tracks", tracks.isNotEmpty())

        val home = YouTube.fetchHome()
        println("LIVE home shelves=${home.size} " + home.joinToString { "${it.title}(${it.tracks.size})" })
        assertTrue("home returned no shelves", home.isNotEmpty())

        // Resolve one real stream URL through the same code path the player uses.
        for (vid in listOf(songs.first().id, "dQw4w9WgXcQ")) {
            val res = runCatching { StreamResolver.resolve(vid) }
            println("LIVE stream $vid -> " + (res.getOrNull()?.let { it.url.take(90) + " ua=" + it.userAgent.take(30) } ?: res.exceptionOrNull()?.message))
        }
        val res = StreamResolver.resolve("dQw4w9WgXcQ")
        assertTrue(res.url.startsWith("http"))
        assertTrue(res.userAgent.isNotBlank())
    }
}
