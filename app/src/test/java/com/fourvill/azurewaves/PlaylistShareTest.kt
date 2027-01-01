package com.fourvill.azurewaves

import com.fourvill.azurewaves.data.PlaylistShare
import com.fourvill.azurewaves.data.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPOutputStream

/**
 * Share code format checks (docs/playlist-share-code.md). Robolectric gives a real org.json.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaylistShareTest {

    // The fixed vector from docs/playlist-share-code.md (made with Python gzip + base64url).
    private val docVector =
        "AWPL1.H4sIAAAAAAACA6tWKlOyMtRRKlWyUnIM1zX3NvZV0lHKA_JCijILgMwSJavoaCXv1OLEoszKRKCAY1FmVmaJQnBmXnoGkFsRUlZZme8W7xMVqRSrE60UnJFYkKqQn6YQmV8KlHZNUQjOSE0tSswDcrzcy8P93L1SyioslGJjawHc436KfAAAAA"

    private val yt1 = Track("xTvyyoF_LZY", "Kesariya", "Arijit Singh", "Brahmastra", 269_000, "https://lh3.googleusercontent.com/abc=w120-h120-l90-rj")
    private val yt2 = Track("JGwWNGJdvx8", "Shape of You", "Ed Sheeran", "Divide", 263_000, "")
    private val local = Track("local:42", "My Recording", "Me", "Demos", 100_000, "", source = "local", uri = "content://media/external/audio/media/42", albumId = 7L)

    private fun gzip(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        return out.toByteArray()
    }

    private fun wrap(json: String): String =
        "AWPL1." + Base64.getUrlEncoder().withoutPadding().encodeToString(gzip(json))

    @Test
    fun docVectorDecodes() {
        val r = PlaylistShare.decode(docVector)
        assertTrue("vector must decode, got $r", r is PlaylistShare.Result.Ok)
        r as PlaylistShare.Result.Ok
        assertEquals("Trip", r.name)
        assertEquals("AW-7K3M", r.senderUid)
        assertEquals(2, r.tracks.size)
        assertEquals("Kesariya", r.tracks[0].title)
        assertEquals("Arijit Singh", r.tracks[0].artist)
        assertEquals("xTvyyoF_LZY", r.tracks[0].id)
        assertEquals("Shape of You", r.tracks[1].title)
        assertEquals("Ed Sheeran", r.tracks[1].artist)
        assertEquals("JGwWNGJdvx8", r.tracks[1].id)
    }

    @Test
    fun roundTripKeepsNameUidAndSongs() {
        val code = PlaylistShare.encode("Chill Mix", "AW-7K3M", listOf(yt1, yt2))
        println("SAMPLE_CODE=$code")
        assertTrue(code.startsWith("AWPL1."))
        assertTrue("url-safe base64 only: $code", code.substring(6).all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' })
        val r = PlaylistShare.decode(code)
        assertTrue(r is PlaylistShare.Result.Ok)
        r as PlaylistShare.Result.Ok
        assertEquals("Chill Mix", r.name)
        assertEquals("AW-7K3M", r.senderUid)
        assertEquals(2, r.tracks.size)
        assertEquals("Kesariya", r.tracks[0].title)
        assertEquals("Arijit Singh", r.tracks[0].artist)
        assertEquals("xTvyyoF_LZY", r.tracks[0].id)
        assertEquals("Shape of You", r.tracks[1].title)
        assertEquals("Ed Sheeran", r.tracks[1].artist)
        assertEquals("JGwWNGJdvx8", r.tracks[1].id)
    }

    @Test
    fun importedTracksLookLikeNormalYouTubeTracks() {
        val code = PlaylistShare.encode("Chill Mix", "AW-7K3M", listOf(yt1))
        val r = PlaylistShare.decode(code) as PlaylistShare.Result.Ok
        val t = r.tracks[0]
        assertEquals("yt", t.source)
        assertFalse(t.isLocal)
        assertEquals("xTvyyoF_LZY", t.id) // the player resolves azurewaves://yt/<id>
        assertEquals("https://i.ytimg.com/vi/xTvyyoF_LZY/mqdefault.jpg", t.thumbnail)
        assertEquals("https://i.ytimg.com/vi/xTvyyoF_LZY/hq720.jpg", t.bigArtwork())
    }

    @Test
    fun localSongsAreLeftOutOfTheCode() {
        val tracks = listOf(yt1, local, yt2)
        assertEquals(2, PlaylistShare.shareableCount(tracks))
        val code = PlaylistShare.encode("Mixed", "AW-7K3M", tracks)
        val r = PlaylistShare.decode(code) as PlaylistShare.Result.Ok
        assertEquals(2, r.tracks.size)
        assertTrue(r.tracks.none { it.isLocal || it.id.startsWith("local:") })
    }

    @Test
    fun playlistWithOnlyLocalSongsMakesNoUsableCode() {
        val code = PlaylistShare.encode("Local only", "AW-7K3M", listOf(local))
        val r = PlaylistShare.decode(code)
        assertEquals(PlaylistShare.Result.Error(PlaylistShare.ERR_NO_SONGS), r)
    }

    @Test
    fun duplicateVideoIdsAreDropped() {
        val code = PlaylistShare.encode("Dup", "AW-7K3M", listOf(yt1, yt1.copy(title = "Copy"), yt2))
        val r = PlaylistShare.decode(code) as PlaylistShare.Result.Ok
        assertEquals(2, r.tracks.size)
        assertEquals("Kesariya", r.tracks[0].title)
    }

    @Test
    fun whitespaceAndLineBreaksInPastedCodeAreIgnored() {
        val code = PlaylistShare.encode("Trip", "AW-7K3M", listOf(yt1))
        val broken = "  " + code.chunked(20).joinToString("\n ") + "\n"
        val r = PlaylistShare.decode(broken)
        assertTrue(r is PlaylistShare.Result.Ok)
        assertEquals("Trip", (r as PlaylistShare.Result.Ok).name)
    }

    @Test
    fun friendlyErrorsForBadInput() {
        assertEquals(PlaylistShare.Result.Error(PlaylistShare.ERR_EMPTY), PlaylistShare.decode(""))
        assertEquals(PlaylistShare.Result.Error(PlaylistShare.ERR_EMPTY), PlaylistShare.decode("   \n\t "))
        assertEquals(PlaylistShare.Result.Error(PlaylistShare.ERR_NOT_A_CODE), PlaylistShare.decode("hello world"))
        assertEquals(PlaylistShare.Result.Error(PlaylistShare.ERR_NOT_A_CODE), PlaylistShare.decode("https://music.youtube.com/playlist?list=PL123"))
        assertEquals(PlaylistShare.Result.Error(PlaylistShare.ERR_NOT_A_CODE), PlaylistShare.decode("AWPLX.abc"))
        // Older / newer format versions
        assertEquals(PlaylistShare.Result.Error(PlaylistShare.ERR_OTHER_VERSION), PlaylistShare.decode("AWPL0.AAAA"))
        assertEquals(PlaylistShare.Result.Error(PlaylistShare.ERR_OTHER_VERSION), PlaylistShare.decode("AWPL2.AAAA"))
        // Cut off or damaged
        assertEquals(PlaylistShare.Result.Error(PlaylistShare.ERR_DAMAGED), PlaylistShare.decode("AWPL1"))
        assertEquals(PlaylistShare.Result.Error(PlaylistShare.ERR_DAMAGED), PlaylistShare.decode("AWPL1."))
        assertEquals(PlaylistShare.Result.Error(PlaylistShare.ERR_DAMAGED), PlaylistShare.decode("AWPL1.!!!!"))
        assertEquals(PlaylistShare.Result.Error(PlaylistShare.ERR_DAMAGED), PlaylistShare.decode("AWPL1.AAAA"))
        assertEquals(PlaylistShare.Result.Error(PlaylistShare.ERR_DAMAGED), PlaylistShare.decode(docVector.dropLast(20)))
        assertEquals(PlaylistShare.Result.Error(PlaylistShare.ERR_DAMAGED), PlaylistShare.decode(wrap("not json at all")))
        assertEquals(PlaylistShare.Result.Error(PlaylistShare.ERR_DAMAGED), PlaylistShare.decode(wrap("{\"v\":1,\"u\":\"AW-7K3M\",\"n\":\"x\"}")))
        // Payload version mismatch
        assertEquals(PlaylistShare.Result.Error(PlaylistShare.ERR_OTHER_VERSION), PlaylistShare.decode(wrap("{\"v\":2,\"u\":\"AW-7K3M\",\"n\":\"x\",\"t\":[[\"A\",\"B\",\"xTvyyoF_LZY\"]]}")))
        // No name
        assertEquals(PlaylistShare.Result.Error(PlaylistShare.ERR_NO_NAME), PlaylistShare.decode(wrap("{\"v\":1,\"u\":\"AW-7K3M\",\"n\":\"  \",\"t\":[[\"A\",\"B\",\"xTvyyoF_LZY\"]]}")))
        // No playable songs
        assertEquals(PlaylistShare.Result.Error(PlaylistShare.ERR_NO_SONGS), PlaylistShare.decode(wrap("{\"v\":1,\"u\":\"AW-7K3M\",\"n\":\"x\",\"t\":[]}")))
        assertEquals(PlaylistShare.Result.Error(PlaylistShare.ERR_NO_SONGS), PlaylistShare.decode(wrap("{\"v\":1,\"u\":\"AW-7K3M\",\"n\":\"x\",\"t\":[[\"A\",\"B\",\"bad id\"],[\"\",\"B\",\"xTvyyoF_LZY\"]]}")))
        // Too long
        assertEquals(PlaylistShare.Result.Error(PlaylistShare.ERR_TOO_LONG), PlaylistShare.decode("AWPL1." + "A".repeat(PlaylistShare.MAX_CODE_CHARS)))
    }

    @Test
    fun randomGarbageNeverCrashes() {
        val rnd = java.util.Random(7)
        val chars = "AWPL1.abcXYZ019_-+/=\n {}[]:,\"\\%"
        repeat(300) {
            val s = buildString { repeat(rnd.nextInt(120)) { append(chars[rnd.nextInt(chars.length)]) } }
            val r = PlaylistShare.decode(s)
            assertTrue(r is PlaylistShare.Result.Ok || r is PlaylistShare.Result.Error)
        }
        // Random bytes after a valid prefix must only give Error.
        repeat(200) {
            val bytes = ByteArray(rnd.nextInt(80))
            rnd.nextBytes(bytes)
            val s = "AWPL1." + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            assertTrue(PlaylistShare.decode(s) is PlaylistShare.Result.Error)
        }
    }

    @Test
    fun defaultArtistAndLongValues() {
        val longTitle = "T".repeat(400)
        val code = wrap("{\"v\":1,\"u\":\"AW-7K3M\",\"n\":\"N".replace("N", "N".repeat(300)) + "\",\"t\":[[\"$longTitle\",\"\",\"xTvyyoF_LZY\"]]}")
        val r = PlaylistShare.decode(code) as PlaylistShare.Result.Ok
        assertEquals(120, r.name.length)
        assertEquals(200, r.tracks[0].title.length)
        assertEquals("Unknown artist", r.tracks[0].artist)
    }

    @Test
    fun uidFormat() {
        val uid = Prefs.uid()
        assertTrue("uid=$uid", Prefs.isUid(uid))
        assertEquals(uid, Prefs.uid()) // stays the same
        assertFalse(Prefs.isUid("AW-7K3"))
        assertFalse(Prefs.isUid("AW-7K3O")) // no O, 0, 1, I, L in the alphabet
        assertFalse(Prefs.isUid("XX-7K3M"))
    }
}
