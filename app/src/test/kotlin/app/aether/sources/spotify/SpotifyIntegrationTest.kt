package app.aether.sources.spotify

import app.aether.core.data.SpotifyAccount
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpotifyIntegrationTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `token webview guard allows only https spotify origins`() {
        assertTrue(isAllowedSpotifyWebUrl("https://open.spotify.com/"))
        assertTrue(isAllowedSpotifyWebUrl("https://accounts.spotify.com/login"))
        assertTrue(isAllowedSpotifyWebUrl("https://sub.spotify.com/path"))
        assertFalse(isAllowedSpotifyWebUrl("http://open.spotify.com/"))
        assertFalse(isAllowedSpotifyWebUrl("https://open.spotify.com.evil.example/"))
        assertFalse(isAllowedSpotifyWebUrl("https://example.com/"))
        assertFalse(isAllowedSpotifyWebUrl("javascript:alert(1)"))
        assertFalse(isAllowedSpotifyWebUrl(null))
    }

    @Test
    fun `sp_dc extractor normalizes cookie headers and bare tokens`() {
        assertEquals("abc123", SpotifyAccount.cleanSpDc("  abc123  "))
        assertEquals("abc123", SpotifyAccount.cleanSpDc("foo=1; sp_dc=abc123; Path=/"))
        assertEquals("abc123", SpotifyAccount.cleanSpDc("abc123; HttpOnly"))
        assertNull(SpotifyAccount.cleanSpDc("   "))
    }

    @Test
    fun `playlist parser reads libraryV3 items and highest resolution image`() {
        val root = json.parseToJsonElement(
            """
            {"data":{"me":{"libraryV3":{"totalCount":1,"items":[
              {"item":{"__typename":"PlaylistResponseWrapper","_uri":"spotify:playlist:abc","data":{
                "__typename":"Playlist","name":"Night Drive","ownerV2":{"data":{"name":"Munni"}},
                "images":{"items":[{"sources":[
                  {"url":"https://i.scdn.co/small","width":60},
                  {"url":"https://i.scdn.co/large","width":640}
                ]}]}
              }}}
            ]}}}}
            """.trimIndent(),
        ).jsonObject
        val (items, total, raw) = parsePlaylistPage(root)
        assertEquals(1, total)
        assertEquals(1, raw)
        assertEquals("abc", items.single().id)
        assertEquals("Night Drive", items.single().name)
        assertEquals("Munni", items.single().owner)
        assertEquals("https://i.scdn.co/large", items.single().imageUrl)
    }

    @Test
    fun `track parser reads playlistV2 tracks and maps ImportItem`() {
        val root = json.parseToJsonElement(
            """
            {"data":{"playlistV2":{"content":{"totalCount":1,"items":[
              {"itemV2":{"data":{
                "name":"Midnight","uri":"spotify:track:t1",
                "artists":{"items":[{"uri":"spotify:artist:a1","profile":{"name":"Artist A"}},{"uri":"spotify:artist:a2","profile":{"name":"Artist B"}}]},
                "albumOfTrack":{"name":"After Hours","coverArt":{"sources":[{"url":"https://img"}]}},
                "duration":{"totalMilliseconds":185000}
              }}}
            ]}}}}
            """.trimIndent(),
        ).jsonObject
        val track = parseTrackPage(root).first.single()
        assertEquals("t1", track.id)
        assertEquals("Midnight", track.title)
        assertEquals("Artist A, Artist B", track.artist)
        assertEquals("After Hours", track.album)
        assertEquals(185000, track.durationMs)
        assertEquals("https://img", track.imageUrl)

        val item = track.toImportItem()
        assertEquals("Midnight", item.title)
        assertEquals(listOf("Artist A", "Artist B"), item.artists)
        assertEquals("After Hours", item.album)
        assertEquals(185000L, item.durationMs)
        assertEquals("spotify:track:t1", item.reference)
    }

    @Test
    fun `liked tracks parser reads fetchLibraryTracks payload`() {
        val root = json.parseToJsonElement(
            """
            {"data":{"me":{"library":{"tracks":{"totalCount":1,"items":[
              {"track":{"_uri":"spotify:track:l1","data":{
                "name":"Starlight",
                "artists":{"items":[{"profile":{"name":"Muse"}}]},
                "albumOfTrack":{"name":"Black Holes","coverArt":{"sources":[{"url":"https://liked-img"}]}},
                "trackDuration":{"totalMilliseconds":240000}
              }}}
            ]}}}}}
            """.trimIndent(),
        ).jsonObject
        val track = parseLikedPage(root).first.single()
        assertEquals("l1", track.id)
        assertEquals("Starlight", track.title)
        assertEquals("Muse", track.artist)
        assertEquals("Black Holes", track.album)
        assertEquals(240000, track.durationMs)
        assertEquals("https://liked-img", track.imageUrl)
    }
}
