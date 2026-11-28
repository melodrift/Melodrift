package app.aether.player

import app.aether.automix.TrackAnalysis
import app.aether.core.model.AlbumRef
import app.aether.core.model.ArtistRef
import app.aether.core.model.MediaId
import app.aether.core.model.MediaKind
import app.aether.core.model.Track
import org.junit.Test
import kotlin.test.assertEquals

class StationAiDjTest {

    private fun song(id: String, title: String, artist: String, album: String? = "Album") = Track(
        id = MediaId("ytm:$id"),
        title = title,
        artists = listOf(ArtistRef(artist)),
        album = album?.let { AlbumRef(it) },
        kind = MediaKind.SONG,
    )

    private fun analysis(id: String, bpm: Double, key: String, vocal: Double = 0.3) = TrackAnalysis(
        status = TrackAnalysis.STATUS_READY,
        trackId = id,
        duration = 200.0,
        bpm = bpm,
        key = key,
        vocalProbability = vocal,
    )

    @Test
    fun `consensus and studio cleanliness rank recommendations accurately`() {
        val seed = song("seed", "Midnight City", "M83")
        val slowed = Station.RecommendationCandidate(
            track = song("slowed", "Night Drive (Slowed + Reverb)", "Producer X"),
            fromUpNext = true,
            similarityRank = 0,
        )
        val regular = Station.RecommendationCandidate(
            track = song("reg", "Electric Feel", "MGMT"),
            fromUpNext = true,
            similarityRank = 1,
        )
        val consensus = Station.RecommendationCandidate(
            track = song("cons", "Intro", "The xx"),
            fromUpNext = true,
            fromRelated = true,
            similarityRank = 2,
        )

        val picked = Station.extendSmart(
            existing = listOf(seed),
            candidates = listOf(slowed, regular, consensus),
            limit = 3,
            seed = seed,
            aiDjActive = false,
        )

        assertEquals(listOf("ytm:cons", "ytm:reg", "ytm:slowed"), picked.map { it.id.value })
    }

    @Test
    fun `taste affinity and harmonic bpm analysis guide smart extension and chaining`() {
        val seed = song("seed", "Deep Pulse", "Artist A")
        val clash = song("clash", "Slow Ballad", "Artist B")
        val doubleTimeMatch = song("dbl", "Half Time Groove", "Artist C")
        val harmonicMatch = song("harm", "Velvet Floor", "Artist D")

        val analyses = mapOf(
            "ytm:seed" to analysis("ytm:seed", bpm = 126.0, key = "A minor"),
            "ytm:clash" to analysis("ytm:clash", bpm = 91.0, key = "E♭ minor"),
            "ytm:dbl" to analysis("ytm:dbl", bpm = 64.0, key = "C major"), // half-time 128 BPM, relative 8B
            "ytm:harm" to analysis("ytm:harm", bpm = 125.0, key = "A minor"), // +1 BPM, Camelot 8A match
        )

        val result = Station.extendSmart(
            existing = listOf(seed),
            candidates = listOf(
                Station.RecommendationCandidate(clash, fromUpNext = true, similarityRank = 0),
                Station.RecommendationCandidate(doubleTimeMatch, fromUpNext = true, similarityRank = 1),
                Station.RecommendationCandidate(harmonicMatch, fromUpNext = true, similarityRank = 2),
            ),
            limit = 2,
            seed = seed,
            taste = Station.TasteHints(likedArtists = setOf("Artist D")),
            analysisOf = { analyses[it] },
            aiDjActive = true,
            preferHarmonic = true,
        )

        assertEquals(listOf("ytm:harm", "ytm:dbl"), result.map { it.id.value })

        val neutralPick = Station.extendSmart(
            existing = listOf(seed),
            candidates = listOf(
                Station.RecommendationCandidate(song("other", "Neutral Track", "Neutral Artist"), fromUpNext = true, similarityRank = 0),
                Station.RecommendationCandidate(harmonicMatch, fromUpNext = true, similarityRank = 1),
            ),
            limit = 1,
            seed = seed,
            taste = Station.TasteHints(likedArtists = setOf("Artist D")),
            aiDjActive = false,
        )
        assertEquals(listOf("ytm:harm"), neutralPick.map { it.id.value })
    }

    @Test
    fun `reorderQueueForDj locks armed incoming track and sequences remaining smoothly`() {
        val current = song("now", "Deck A", "Artist A")
        val armedNext = song("locked", "Deck B Armed", "Artist B")
        val badJump = song("bad", "Jarring 90BPM", "Artist C")
        val smoothNext = song("smooth", "Compatible 124BPM", "Artist D")

        val analyses = mapOf(
            "ytm:now" to analysis("ytm:now", bpm = 128.0, key = "A minor"),
            "ytm:locked" to analysis("ytm:locked", bpm = 126.0, key = "E minor"),
            "ytm:bad" to analysis("ytm:bad", bpm = 90.0, key = "F♯ major"),
            "ytm:smooth" to analysis("ytm:smooth", bpm = 124.0, key = "C major"),
        )

        val ordered = Station.reorderQueueForDj(
            current = current,
            upcoming = listOf(badJump, armedNext, smoothNext),
            lockedFirstId = "ytm:locked",
            analysisOf = { analyses[it] },
            preferHarmonic = true,
        )

        assertEquals(listOf("ytm:locked", "ytm:smooth", "ytm:bad"), ordered.map { it.id.value })
    }
}
