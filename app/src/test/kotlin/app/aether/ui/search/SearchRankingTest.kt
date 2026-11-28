package app.aether.ui.search

import app.aether.core.model.AlbumRef
import app.aether.core.model.ArtistRef
import app.aether.core.model.MediaId
import app.aether.core.model.MediaKind
import app.aether.core.model.Track
import kotlin.test.Test
import kotlin.test.assertEquals

class SearchRankingTest {

    @Test
    fun `studio original beats slowed karaoke live and nightcore unless queried`() {
        val studio = song("ytm:studio", "Blinding Lights", "The Weeknd", plays = "1.8B plays")
        val slowed = song("ytm:slowed", "Blinding Lights (Slowed + Reverb)", "Unknown", plays = "4M views")
        val karaoke = song("ytm:karaoke", "Blinding Lights (Karaoke)", "Sing King")
        val live = song("ytm:live", "Blinding Lights (Live)", "The Weeknd")
        val nightcore = song("ytm:nightcore", "Blinding Lights (Nightcore)", "NC")

        val ranked = listedSongs(
            query = "blinding lights",
            mixed = listOf(slowed, karaoke),
            alone = listOf(live, nightcore, studio),
        )

        assertEquals("ytm:studio", ranked.first().id.value)
        assertEquals(5, ranked.size)
    }

    @Test
    fun `artist plus title query matches exact studio track`() {
        val exact = song("ytm:exact", "Kesariya", "Arijit Singh", plays = "500M plays")
        val remix = song("ytm:remix", "Kesariya (Dance Mix)", "Arijit Singh")
        val wrongArtist = song("ytm:other", "Kesariya", "Cover Artist", plays = "10K views")

        val ranked = listedSongs(
            query = "kesariya arijit singh",
            mixed = listOf(remix, wrongArtist),
            alone = listOf(exact),
        )

        assertEquals("ytm:exact", ranked.first().id.value)
    }

    @Test
    fun `explicit variant query promotes slowed or acoustic version`() {
        val studio = song("ytm:studio", "Blinding Lights", "The Weeknd", plays = "1.8B plays")
        val slowed = song("ytm:slowed", "Blinding Lights (Slowed + Reverb)", "The Weeknd")

        val rankedSlowed = SearchRanking.rankSongs("blinding lights slowed", listOf(studio, slowed))
        assertEquals("ytm:slowed", rankedSlowed.first().id.value)
    }

    @Test
    fun `unavailable tracks fall to bottom even with matching title`() {
        val dead = song("ytm:dead", "Starboy", "The Weeknd", available = false, plays = "2B plays")
        val alive = song("ytm:alive", "Starboy", "The Weeknd", available = true, plays = "1B plays")

        val ranked = SearchRanking.rankSongs("starboy", listOf(dead, alive))
        assertEquals("ytm:alive", ranked.first().id.value)
    }

    @Test
    fun `compact play counts parse cleanly`() {
        assertEquals(1_400_000_000.0, SearchRanking.parseCompactCount("1.4B plays"))
        assertEquals(82_000_000.0, SearchRanking.parseCompactCount("82M views"))
        assertEquals(120_000.0, SearchRanking.parseCompactCount("120K plays"))
    }

    private fun song(
        id: String,
        title: String,
        artist: String,
        plays: String? = null,
        available: Boolean = true,
    ) = Track(
        id = MediaId(id),
        title = title,
        artists = listOf(ArtistRef(artist)),
        album = AlbumRef("Single"),
        durationMs = 200_000L,
        kind = MediaKind.SONG,
        plays = plays,
        available = available,
    )
}
