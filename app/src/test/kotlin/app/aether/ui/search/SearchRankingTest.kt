package app.aether.ui.search

import app.aether.core.model.AlbumRef
import app.aether.core.model.Artist
import app.aether.core.model.ArtistRef
import app.aether.core.model.MediaId
import app.aether.core.model.MediaKind
import app.aether.core.model.Track
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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

    @Test
    fun `popularity decisively orders same-title songs and pushes alternate versions below`() {
        val obscure = song("ytm:obscure", "Espresso", "midnight Berlin", plays = "14K plays")
        val altVersion = song("ytm:alt", "Espresso (Espressooooo Version)", "Sabrina Carpenter", plays = "1.6B plays", album = "Espresso EP")
        val bachata = song("ytm:bachata", "Espresso (Bachata Version)", "DJ Selphi", plays = "1.5K plays")
        val kizo = song("ytm:kizo", "Espresso", "Kizo", plays = "18M plays", explicit = true)
        val main = song("ytm:main", "Espresso", "Sabrina Carpenter", plays = "1.6B plays", album = "Short n' Sweet", explicit = true)

        val ranked = listedSongs(
            query = "espresso",
            mixed = listOf(main.copy(plays = null), obscure),
            alone = listOf(altVersion, bachata, kizo, main),
        )

        assertEquals(listOf("ytm:main", "ytm:kizo"), ranked.take(2).map { it.id.value })
        assertTrue(ranked.indexOfFirst { it.id.value == "ytm:alt" } < ranked.indexOfFirst { it.id.value == "ytm:bachata" })
    }

    @Test
    fun `artist plus title overrides global hit popularity when another artist is named`() {
        val globalHit = song("ytm:sabrina", "Espresso", "Sabrina Carpenter", plays = "1.6B plays")
        val target = song("ytm:kizo", "Espresso", "Kizo", plays = "18M plays")

        val ranked = SearchRanking.rankSongs("espresso kizo", listOf(globalHit, target))
        assertEquals("ytm:kizo", ranked.first().id.value)
    }

    @Test
    fun `artist query ranks iconic mega-hits first regardless of title word count`() {
        val artistCard = Artist(MediaId("ytm:UCpink"), "PinkPantheress")
        val shortLow = song("ytm:stars", "Stars", "PinkPantheress", plays = "7.1M plays", idArtist = "ytm:UCpink")
        val skit = Track(
            id = MediaId("ytm:skit"),
            title = "Intermission",
            artists = listOf(ArtistRef("PinkPantheress", MediaId("ytm:UCpink"))),
            album = AlbumRef("Fancy That"),
            durationMs = 25_000L,
            plays = "1.1M plays",
        )
        val unrelated = song("ytm:unrelated", "strangers", "proderics & melodybloom", plays = "15M plays", idArtist = "ytm:UCother")
        val multiWordHit = song("ytm:liar", "Boy's a liar Pt. 2", "PinkPantheress & Ice Spice", plays = "519M plays", idArtist = "ytm:UCpink", explicit = true)
        val midHit = song("ytm:illegal", "Illegal", "PinkPantheress", plays = "83M plays", idArtist = "ytm:UCpink")

        val ranked = listedSongs(
            query = "pinkpantheress",
            mixed = listOf(artistCard, shortLow.copy(plays = null)),
            alone = listOf(skit, unrelated, shortLow, midHit, multiWordHit),
        )

        assertEquals("ytm:liar", ranked.first().id.value)
        assertTrue(ranked.indexOfFirst { it.id.value == "ytm:illegal" } < ranked.indexOfFirst { it.id.value == "ytm:stars" })
        assertTrue(ranked.indexOfFirst { it.id.value == "ytm:stars" } < ranked.indexOfFirst { it.id.value == "ytm:skit" })
        assertTrue(ranked.indexOfFirst { it.id.value == "ytm:skit" } < ranked.indexOfFirst { it.id.value == "ytm:unrelated" })
        assertEquals("ytm:unrelated", ranked.last().id.value)
    }

    @Test
    fun `handles apostrophe contractions spacing typos and shared stopwords cleanly`() {
        val boys = song("ytm:boys", "Boy's a liar Pt. 2", "PinkPantheress & Ice Spice", plays = "519M plays")
        val dont = song("ytm:dont", "Don't Start Now", "Dua Lipa", plays = "2B plays")
        val otherBoys = song("ytm:other", "Liar", "Someone", plays = "10M plays")
        assertEquals("ytm:boys", SearchRanking.rankSongs("boys a liar", listOf(otherBoys, boys)).first().id.value)
        assertEquals("ytm:dont", SearchRanking.rankSongs("dont start now", listOf(otherBoys, dont)).first().id.value)

        val starboy = song("ytm:sb", "Starboy", "The Weeknd", plays = "3B plays")
        val decoy = song("ytm:decoy", "Star", "Someone", plays = "5M plays")
        assertEquals("ytm:sb", SearchRanking.rankSongs("star boy", listOf(decoy, starboy)).first().id.value)
        assertEquals("ytm:sb", SearchRanking.rankSongs("starbou the weeknd", listOf(decoy, starboy)).first().id.value)

        val theHills = song("ytm:hills", "The Hills", "The Weeknd", plays = "2B plays")
        val hillsRemix = song("ytm:hillsrmx", "The Hills (Remix)", "The Weeknd", plays = "900M plays")
        assertEquals("ytm:hills", SearchRanking.rankSongs("the weeknd the hills", listOf(hillsRemix, theHills)).first().id.value)
    }

    @Test
    fun `demotes parody lullaby novelty albums and keeps exact niche song above unrelated mega-hits`() {
        val official = song("ytm:official", "Not Like Us", "Kendrick Lamar", plays = "1.3B plays", explicit = true)
        val lullaby = song("ytm:lullaby", "Not Like Us", "Twinkle Twinkle Little Rock Star", album = "Lullaby Versions of Kendrick Lamar", plays = "40K plays")
        val salsa = song("ytm:salsa", "Not Like Us (Salsa Version)", "Marlon Caro", plays = "11K plays")
        val parody = song("ytm:parody", "Like Us They Not (Parody of \"Not Like Us\" by Kendrick Lamar)", "JD Charisma", plays = "642 plays")

        val ranked = SearchRanking.rankSongs("not like us", listOf(parody, salsa, lullaby, official))
        assertEquals("ytm:official", ranked.first().id.value)
        assertTrue(ranked.last().id.value in setOf("ytm:parody", "ytm:lullaby"))

        val nicheExact = song("ytm:niche", "Velvet Echo", "Small Band", plays = "20K plays")
        val unrelatedMegaHit = song("ytm:mega", "Completely Unrelated", "Superstar", plays = "2.5B plays")
        assertEquals("ytm:niche", SearchRanking.rankSongs("velvet echo", listOf(unrelatedMegaHit, nicheExact)).first().id.value)
    }

    @Test
    fun `collapses duplicate copies of the same recording behind distinct popular hits`() {
        val mainLiar = song("ytm:liar1", "Boy's a liar Pt. 2", "PinkPantheress, Ice Spice", album = "Boy's a liar Pt. 2", plays = "519M plays", explicit = true)
        val duplicateLiar = song("ytm:liar2", "Boy's a liar Pt. 2", "PinkPantheress", plays = "519M plays", explicit = true)
        val illegal = song("ytm:illegal", "Illegal", "PinkPantheress", album = "Fancy That", plays = "83M plays")

        val ranked = SearchRanking.rankSongs("pinkpantheress", listOf(duplicateLiar, illegal, mainLiar))
        assertEquals(listOf("ytm:liar1", "ytm:illegal", "ytm:liar2"), ranked.map { it.id.value })
    }

    private fun song(
        id: String,
        title: String,
        artist: String,
        album: String = "Single",
        plays: String? = null,
        available: Boolean = true,
        explicit: Boolean = false,
        idArtist: String? = null,
    ) = Track(
        id = MediaId(id),
        title = title,
        artists = listOf(ArtistRef(artist, idArtist?.let(::MediaId))),
        album = AlbumRef(album),
        durationMs = 200_000L,
        kind = MediaKind.SONG,
        plays = plays,
        available = available,
        explicit = explicit,
    )
}
