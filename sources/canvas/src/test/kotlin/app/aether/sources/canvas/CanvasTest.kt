package app.aether.sources.canvas

import app.aether.core.model.CanvasSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CanvasTest {

    // --- Which song a cover is of (held to AURA's script-preserving rules) ---

    @Test fun `the same song, packaged differently, is the same song`() {
        assertTrue(SameSong.matches("Crazy in Love", "Beyonce", "Dangerously In Love", "Crazy In Love", "Beyoncé ft. Jay-Z", "Dangerously in Love"))
        assertTrue(SameSong.matches("Crazy In Love (Remastered 2011)", "Beyonce", null, "Crazy In Love", "Beyoncé", null))
        assertTrue(SameSong.matches("Crazy In Love (feat. Jay-Z)", "Beyoncé", null, "Crazy In Love", "Beyoncé", null))
    }

    @Test fun `another song, another artist, another take or another album is not`() {
        assertFalse(SameSong.matches("Halo", "Beyonce", null, "Crazy In Love", "Beyoncé", null))
        assertFalse(SameSong.matches("Crazy In Love", "Adele", null, "Crazy In Love", "Beyoncé", null))
        assertFalse(SameSong.matches("Love Story", "Someone", null, "Love", "Someone", null))
        assertFalse(SameSong.matches("Dracula (Live)", "Tame Impala", null, "Dracula", "Tame Impala", null))
        assertFalse(SameSong.matches("Dracula", "Tame Impala", "Something Else", "Dracula", "Tame Impala", "Deadbeat"))
    }

    @Test fun `titles in another script keep it, and two of them aren't one song for having no Latin letters`() {
        assertFalse(SameSong.matches("봄날", "BTS", null, "피 땀 눈물", "BTS", null))
        assertFalse(SameSong.matches("तुम ही हो", "Arijit Singh", null, "चन्ना मेरेया", "Arijit Singh", null))
        assertTrue(SameSong.matches("봄날", "BTS", null, "봄날", "BTS", null))
    }

    // --- The community's index ---

    private val index = """{"items":[
        {"song":"Dracula","artist":"Tame Impala","album":"Deadbeat","url":"https://canvas.example/Song/1.mp4"},
        {"song":"No film","artist":"Someone","url":"http://canvas.example/plain.mp4"},
        {"song":"","artist":"Nobody","url":"https://canvas.example/2.mp4"},
        {"song":"Espresso","artist":"Sabrina Carpenter","album":"","url":"https://canvas.example/Song/3.mp4"}
    ]}"""

    private class Clock(var t: Long = 1_000_000L)

    private class Index(var body: String?) : CanvasHttp {
        var asked = 0
        override suspend fun get(url: String): String? {
            asked++
            return body
        }
    }

    @Test fun `entries without a song, an artist or an https film are passed over`() {
        val entries = CommunityCanvas.parse(index)
        assertEquals(listOf("Dracula", "Espresso"), entries.map { it.song })
        assertEquals(emptyList(), CommunityCanvas.parse("not json"))
    }

    @Test fun `the index is fetched once, held, and matched on the phone`() = runTest {
        val http = Index(index)
        val clock = Clock()
        val community = CommunityCanvas(http) { clock.t }
        assertEquals("https://canvas.example/Song/1.mp4", community.find("Dracula", "Tame Impala", "Deadbeat"))
        assertEquals("https://canvas.example/Song/3.mp4", community.find("Espresso", "Sabrina Carpenter", "Short n' Sweet"))
        assertNull(community.find("Espresso", "Pennyy", null))
        assertEquals(1, http.asked)
        clock.t += 31 * 60 * 1000L
        community.find("Dracula", "Tame Impala", null)
        assertEquals(2, http.asked, "fetched again after half an hour")
    }

    @Test fun `an index that didn't come is asked again soon, and what was had is kept meanwhile`() = runTest {
        val http = Index(null)
        val clock = Clock()
        val community = CommunityCanvas(http) { clock.t }
        assertNull(community.find("Dracula", "Tame Impala", null))
        community.find("Dracula", "Tame Impala", null)
        assertEquals(1, http.asked, "not asked again at once")
        clock.t += 3 * 60 * 1000L
        http.body = index
        assertEquals("https://canvas.example/Song/1.mp4", community.find("Dracula", "Tame Impala", null))
    }

    // --- Tidal & Spotify Canvas ---

    @Test fun `tidal coverUrl expands valid 5-segment uuid and rejects malformed ids`() {
        assertEquals(
            "https://resources.tidal.com/videos/aa/bb/cc/dd/ee/1280x1280.mp4",
            TidalCanvas.coverUrl("aa-bb-cc-dd-ee"),
        )
        assertNull(TidalCanvas.coverUrl("only-three-parts"))
        assertNull(TidalCanvas.coverUrl("aa-bb-cc-dd-../evil"))
    }

    @Test fun `tidal search matches track and returns 1280px mp4`() = runTest {
        val web = object : CanvasWebClient {
            override suspend fun get(url: String, headers: Map<String, String>): CanvasWebReply =
                CanvasWebReply(
                    200,
                    """{"tracks":{"items":[{"title":"Midnight","artists":[{"name":"AURA"}],"album":{"title":"Night","videoCover":"11-22-33-44-55"}}]}}""",
                )
            override suspend fun postJson(url: String, body: String, headers: Map<String, String>) = CanvasWebReply(404, null)
            override suspend fun postProto(url: String, body: ByteArray, headers: Map<String, String>) = null
        }
        val tidal = TidalCanvas(web) { "US" }
        assertEquals("https://resources.tidal.com/videos/11/22/33/44/55/1280x1280.mp4", tidal.find("Midnight", "AURA", "Night"))
    }

    @Test fun `spotify canvas query parser handles mp4, still image, and stale persisted hash`() {
        val ok = SpotifyCanvasQuery.parse("""{"data":{"trackUnion":{"canvas":{"type":"VIDEO","url":"https://canvaz.scdn.co/upload/artist/video.cnvs.mp4"}}}}""")
        assertEquals(SpotifyCanvasQuery.Answer.Found("https://canvaz.scdn.co/upload/artist/video.cnvs.mp4", "VIDEO"), ok)

        val image = SpotifyCanvasQuery.parse("""{"data":{"trackUnion":{"canvas":{"type":"IMAGE","url":"https://i.scdn.co/cover.jpg"}}}}""")
        assertTrue(image is SpotifyCanvasQuery.Answer.NoCanvas)

        val stale = SpotifyCanvasQuery.parse("""{"errors":[{"message":"PersistedQueryNotFound"}]}""")
        assertTrue(stale is SpotifyCanvasQuery.Answer.Failed && stale.staleHash)

        assertEquals(
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            SpotifyCanvasQuery.findQueryHash("""("canvas","query","0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef")"""),
        )
    }

    @Test fun `spotify protobuf request and response codec round-trips wire fields`() {
        val req = SpotifyCanvas.encodeCanvasRequest("spotify:track:abc123")
        assertTrue(req.isNotEmpty())
        val trackUri = "spotify:track:abc123"
        val canvasUrl = "https://canvaz.scdn.co/upload/licensor/x.cnvs.mp4"
        val inner = buildProtoField(1, "cid") + buildProtoField(2, canvasUrl) + buildProtoField(5, trackUri)
        val response = buildProtoField(1, inner)
        val hits = SpotifyCanvas.decodeCanvasResponse(response)
        assertEquals(1, hits.size)
        assertEquals(canvasUrl, hits.single().url)
        assertEquals(trackUri, hits.single().trackUri)
    }

    private fun buildProtoField(field: Int, value: String): ByteArray = buildProtoField(field, value.toByteArray(Charsets.UTF_8))

    private fun buildProtoField(field: Int, bytes: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write((field shl 3) or 2)
        var v = bytes.size
        while (v >= 0x80) {
            out.write((v and 0x7F) or 0x80)
            v = v ushr 7
        }
        out.write(v)
        out.write(bytes)
        return out.toByteArray()
    }

    // --- The chain & format flags ---

    private class Apple(var film: String? = null, var fails: Boolean = false) {
        val asked = mutableListOf<String>()
        suspend fun find(id: String, title: String, artist: String, album: String?): String? {
            asked += id
            if (fails) throw IllegalStateException("no answer")
            return film
        }
    }

    private fun chain(
        apple: Apple,
        community: CommunityCanvas,
        clock: Clock = Clock(),
        tidal: TidalCanvas? = null,
        spotify: SpotifyCanvas? = null,
        preferSpotify: Boolean = false,
    ) = CanvasChain(
        appleCached = { null },
        apple = apple::find,
        community = community,
        tidal = tidal,
        spotify = spotify,
        preferSpotify = { preferSpotify },
        now = { clock.t },
    )

    @Test fun `canvas source hls flag distinguishes apple motion art from mp4 videos`() {
        assertTrue(CanvasSource.APPLE.isHls)
        assertFalse(CanvasSource.SPOTIFY.isHls)
        assertFalse(CanvasSource.TIDAL.isHls)
        assertFalse(CanvasSource.COMMUNITY.isHls)
    }

    @Test fun `Apple's own first, Spotify when prioritized, and Apple only with consent`() = runTest {
        val community = CommunityCanvas(Index(index))
        val withFilm = chain(Apple("https://apple.example/film.m3u8"), community)
        assertEquals(CanvasSource.APPLE, withFilm.find("a", "Dracula", "Tame Impala", "Deadbeat", apple = true)?.from)

        val spotWeb = object : CanvasWebClient {
            override suspend fun get(url: String, headers: Map<String, String>) = CanvasWebReply(
                200,
                """{"tracks":{"items":[{"name":"Dracula","uri":"spotify:track:t1","artists":[{"name":"Tame Impala"}],"album":{"name":"Deadbeat"}}]}}""",
            )
            override suspend fun postJson(url: String, body: String, headers: Map<String, String>) = CanvasWebReply(
                200,
                """{"data":{"trackUnion":{"canvas":{"type":"VIDEO","url":"https://canvaz.scdn.co/dracula.cnvs.mp4"}}}}""",
            )
            override suspend fun postProto(url: String, body: ByteArray, headers: Map<String, String>) = null
        }
        val spotify = SpotifyCanvas(spotWeb, tokens = { SpotifySessionTokens("bearer", null) })
        val prioritized = chain(Apple("https://apple.example/film.m3u8"), community, spotify = spotify, preferSpotify = true)
        assertEquals(CanvasSource.SPOTIFY, prioritized.find("a", "Dracula", "Tame Impala", "Deadbeat", apple = true)?.from)

        val without = Apple(null)
        assertEquals(CanvasSource.COMMUNITY, chain(without, community).find("a", "Dracula", "Tame Impala", "Deadbeat", apple = true)?.from)
        val noConsent = Apple("https://apple.example/film.m3u8")
        assertEquals(CanvasSource.COMMUNITY, chain(noConsent, community).find("a", "Dracula", "Tame Impala", "Deadbeat", apple = false)?.from)
        assertTrue(noConsent.asked.isEmpty(), "Apple isn't asked without consent")
    }

    @Test fun `a source that fails is nothing found, and a miss is asked again later`() = runTest {
        val apple = Apple(fails = true)
        val clock = Clock()
        val chain = chain(apple, CommunityCanvas(Index(index)), clock)
        assertNull(chain.find("x", "Unknown Song", "Nobody", null, apple = true))
        chain.find("x", "Unknown Song", "Nobody", null, apple = true)
        assertEquals(1, apple.asked.size, "the miss is remembered")
        clock.t += 11 * 60 * 1000L
        chain.find("x", "Unknown Song", "Nobody", null, apple = true)
        assertEquals(2, apple.asked.size, "and asked again after a while")
    }

    @Test fun `a miss without the album is asked again once the album is known`() = runTest {
        val apple = Apple(null)
        val chain = chain(apple, CommunityCanvas(Index(index)))
        chain.find("y", "Song", "Someone", null, apple = true)
        chain.find("y", "Song", "Someone", "Album", apple = true)
        assertEquals(2, apple.asked.size)
    }

    @Test fun `a lookup cancelled stays cancelled`() = runTest {
        val chain = CanvasChain({ null }, { _, _, _, _ -> throw CancellationException("gone") }, CommunityCanvas(Index(index)))
        assertFailsWith<CancellationException> { chain.find("z", "Dracula", "Tame Impala", null, apple = true) }
    }
}
