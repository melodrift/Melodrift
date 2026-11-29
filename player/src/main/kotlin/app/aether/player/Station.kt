// AETHER: BitChord's station rules (shared/src/jvmSharedMain/kotlin/com/music/bitchord/playback/QueueBuilder.kt,
// github.com/kushagrasinghx/BitChord, Copyright (C) 2026 Kushagra Singh, GPL-3.0), over AETHER's tracks.
package app.aether.player

import app.aether.automix.HarmonicWheel
import app.aether.automix.TrackAnalysis
import app.aether.core.model.MediaId
import app.aether.core.model.MediaKind
import app.aether.core.model.Track
import java.util.Locale
import kotlin.math.abs

/**
 * Builds what plays on after the songs the listener chose: the songs a catalogue suggests after the
 * one playing, kept from turning into what was already heard or into one artist's discography.
 *
 * Two problems this exists to solve (BitChord's words):
 *
 *  - YouTube's watch queues routinely carry the same recording twice: the official audio and the
 *    music video are separate ids with near identical titles, so de-duplicating on id alone lets a
 *    song play, then play again as its video. Songs are matched on a normalised title plus a shared
 *    artist instead.
 *  - A radio leans hard on the seed's own artist. Capping how many songs any one artist contributes
 *    keeps a station from turning into a single artist's discography.
 */
object Station {

    /** No more than this many songs by one artist in a single batch. */
    const val PER_ARTIST_LIMIT = 2

    /** The artist the station was seeded on gets more room, but not the run of it. */
    const val SEED_ARTIST_LIMIT = 4

    /** Fewer videos than this in a radio and a video's station plays on with its songs too. */
    const val MIN_VIDEO_STATION = 3

    /**
     * What of [candidates] is worth adding after [existing] (the queue, its last song the seed's place):
     * nothing already queued, nothing heard twice, at most [limit]. Catalogue songs over videos, as a
     * music app wants (and Automix never mixes a video); [preferVideos] for a station playing on from a
     * music video, where the radio has enough of them to be one.
     */
    fun extend(existing: List<Track>, candidates: List<Track>, limit: Int, seed: Track? = existing.lastOrNull(), preferVideos: Boolean = false): List<Track> {
        if (limit <= 0) return emptyList()
        val taken = existing.toMutableList()
        val perArtist = mutableMapOf<String, Int>()
        val seedArtists = seed?.let(::artistSet).orEmpty()
        val out = mutableListOf<Track>()

        val songsOnly = candidates.filterNot { it.isVideoKind }
        val videosOnly = candidates.filter { it.isVideoKind }
        val ordered = when {
            preferVideos && videosOnly.size >= MIN_VIDEO_STATION -> videosOnly
            preferVideos -> candidates
            else -> songsOnly.ifEmpty { candidates }
        }

        for (candidate in ordered) {
            if (out.size >= limit) break
            if (!candidate.available) continue
            if (taken.any { sameRecording(it, candidate) }) continue

            val artists = artistSet(candidate)
            val key = artists.minOrNull()
            if (key != null) {
                val cap = if (artists.any { it in seedArtists }) SEED_ARTIST_LIMIT else PER_ARTIST_LIMIT
                val played = perArtist[key] ?: 0
                if (played >= cap) continue
                perArtist[key] = played + 1
            }
            taken += candidate
            out += candidate
        }
        return out
    }

    /** Whether two songs are the same recording: ids differ between a song's audio and its video. */
    fun sameRecording(a: Track, b: Track): Boolean {
        if (a.id == b.id) return true
        val title = normalisedTitle(a.title)
        if (title.isEmpty() || title != normalisedTitle(b.title)) return false
        // One shared name is enough: the two cuts of a song are billed in whatever order the upload used.
        val left = artistSet(a)
        val right = artistSet(b)
        return left.isEmpty() || right.isEmpty() || left.any { it in right }
    }

    /**
     * `Kesariya (From "Brahmastra") | Official Video` and `Kesariya` are one recording as far as a
     * queue is concerned. Remix and cover markers are deliberately left in: those really are other songs.
     */
    fun normalisedTitle(raw: String): String = raw.lowercase(Locale.ROOT)
        .substringBefore(" | ")
        .replace(NOISE, " ")
        .replace(PUNCTUATION, " ")
        .replace(SPACES, " ")
        .trim()

    /** Everyone credited on [track], split out so billing order stops mattering. */
    fun artistSet(track: Track): Set<String> = track.artists.flatMap { artistSet(it.name) }.toSet()

    fun artistSet(raw: String): Set<String> = raw.lowercase(Locale.ROOT)
        .replace(TOPIC, " ")
        .split(",", "&", "·", "•", ";", " feat", " ft.", " ft ", " x ", " with ")
        .map { it.replace(PUNCTUATION, " ").replace(SPACES, " ").trim() }
        .filter { it.isNotEmpty() }
        .toSet()

    /** Candidate recommendation merged from YTM Up Next radio and/or YTM Related shelves. */
    data class RecommendationCandidate(
        val track: Track,
        val fromRelated: Boolean = false,
        val fromUpNext: Boolean = true,
        val similarityRank: Int = 0,
    )

    /** Lightweight listener affinity signals used to personalize continuous play stations. */
    data class TasteHints(
        val likedIds: Set<MediaId> = emptySet(),
        val likedArtists: Set<String> = emptySet(),
        val recentArtists: Set<String> = emptySet(),
    )

    /**
     * Multi-signal radio extension combining YTM Up Next + Related consensus, listener taste,
     * studio quality filtering, and deterministic BPM/Camelot matching (followed by DJ flow ordering
     * when [harmonicOrdering] is true and analysis is available).
     */
    fun extendSmart(
        existing: List<Track>,
        candidates: List<RecommendationCandidate>,
        limit: Int,
        seed: Track? = existing.lastOrNull(),
        preferVideos: Boolean = false,
        taste: TasteHints = TasteHints(),
        analysisOf: (String) -> TrackAnalysis? = { null },
        harmonicOrdering: Boolean = true,
        preferHarmonic: Boolean = false,
    ): List<Track> {
        if (limit <= 0 || candidates.isEmpty()) return emptyList()

        // Merge duplicate candidates (preserving consensus when a song appears in both Up Next & Related).
        val merged = linkedMapOf<MediaId, RecommendationCandidate>()
        for (item in candidates) {
            val prev = merged[item.track.id]
            merged[item.track.id] = if (prev == null) {
                item
            } else {
                prev.copy(
                    fromRelated = prev.fromRelated || item.fromRelated,
                    fromUpNext = prev.fromUpNext || item.fromUpNext,
                    similarityRank = minOf(prev.similarityRank, item.similarityRank),
                )
            }
        }

        val available = merged.values.filter { it.track.available && existing.none { q -> sameRecording(q, it.track) } }
        if (available.isEmpty()) return emptyList()

        val videos = available.count { it.track.isVideoKind }
        val nonVideos = available.size - videos
        val pool = if (!preferVideos && nonVideos >= minOf(limit, MIN_VIDEO_STATION)) {
            available.filterNot { it.track.isVideoKind }
        } else {
            available
        }

        val seedArtists = seed?.let(::artistSet).orEmpty()
        val seedHasDerivative = seed?.title?.let { DERIVATIVE_NOISE.containsMatchIn(it) } == true
        val seedAnalysis = seed?.let { analysisOf(it.id.value) }?.takeIf { it.isUsable }
        val normLikedArtists = taste.likedArtists.flatMap { artistSet(it) }.toSet()
        val normRecentArtists = taste.recentArtists.flatMap { artistSet(it) }.toSet()

        fun scoreCandidate(cand: RecommendationCandidate): Double {
            val t = cand.track
            var s = 0.0
            if (cand.fromUpNext && cand.fromRelated) s += 32.0
            else if (cand.fromUpNext) s += 12.0
            else if (cand.fromRelated) s += 10.0

            s -= cand.similarityRank * 1.4
            if (t.album != null) s += 6.0

            if (!seedHasDerivative && DERIVATIVE_NOISE.containsMatchIn(t.title)) {
                s -= 45.0
            }

            val candArtists = artistSet(t)
            if (t.id in taste.likedIds) s += 8.0
            if (candArtists.any { it in normLikedArtists }) s += 18.0
            if (candArtists.any { it in normRecentArtists }) s += 10.0

            val candAnalysis = if (harmonicOrdering) analysisOf(t.id.value)?.takeIf { it.isUsable } else null
            if (harmonicOrdering && seedAnalysis != null) {
                if (candAnalysis != null) {
                    val bpmCompat = HarmonicWheel.bpmCompatibility(seedAnalysis.bpm, candAnalysis.bpm)
                    val keyCompat = HarmonicWheel.compatibility(seedAnalysis.key, candAnalysis.key)
                    val keyWeight = if (preferHarmonic) 40.0 else 28.0
                    s += bpmCompat * 38.0 + keyCompat * keyWeight
                    val vDiff = abs(seedAnalysis.vocalProbability - candAnalysis.vocalProbability)
                    s += (1.0 - vDiff) * 8.0
                } else {
                    // Keep fresh unanalyzed discoveries competitive against poor cached clashes.
                    s += 16.0
                }
            }
            return s
        }

        val orderedCandidates = pool.sortedByDescending(::scoreCandidate)
        val seen = existing.toMutableList()
        val perArtist = mutableMapOf<String, Int>()
        val selected = mutableListOf<Track>()

        for (cand in orderedCandidates) {
            if (selected.size >= limit) break
            val t = cand.track
            if (seen.any { sameRecording(it, t) }) continue
            val artists = artistSet(t)
            val capExceeded = artists.any { artist ->
                val cap = if (artist in seedArtists) SEED_ARTIST_LIMIT else PER_ARTIST_LIMIT
                (perArtist[artist] ?: 0) >= cap
            }
            if (capExceeded) continue
            selected += t
            seen += t
            artists.forEach { artist -> perArtist[artist] = (perArtist[artist] ?: 0) + 1 }
        }

        return if (harmonicOrdering && seed != null && selected.size > 1) {
            reorderQueueForDj(
                current = seed,
                upcoming = selected,
                lockedFirstId = null,
                analysisOf = analysisOf,
                preferHarmonic = preferHarmonic,
            )
        } else {
            selected
        }
    }

    /**
     * Greedily sequences [upcoming] from [current] to minimize BPM jumps and key clashes for smooth
     * DJ blending. When [lockedFirstId] is non-null (for example an already-armed incoming deck), that
     * track stays fixed at index 0.
     */
    fun reorderQueueForDj(
        current: Track?,
        upcoming: List<Track>,
        lockedFirstId: String? = null,
        analysisOf: (String) -> TrackAnalysis? = { null },
        preferHarmonic: Boolean = false,
    ): List<Track> {
        if (upcoming.size <= 1) return upcoming

        val remaining = upcoming.mapIndexed { idx, track -> idx to track }.toMutableList()
        val result = mutableListOf<Track>()

        var prev: Track? = current
        if (lockedFirstId != null) {
            val lockedIdx = remaining.indexOfFirst { it.second.id.value == lockedFirstId }
            if (lockedIdx >= 0) {
                val locked = remaining.removeAt(lockedIdx).second
                result += locked
                prev = locked
            }
        }

        while (remaining.isNotEmpty()) {
            val prevTrack = prev
            val prevAnalysis = prevTrack?.let { analysisOf(it.id.value) }?.takeIf { it.isUsable }
            val prevArtists = prevTrack?.let(::artistSet).orEmpty()

            val bestIdx = if (prevAnalysis == null) {
                0
            } else {
                var bestPos = 0
                var bestScore = Double.NEGATIVE_INFINITY
                for (i in remaining.indices) {
                    val (origIndex, cand) = remaining[i]
                    val candAnalysis = analysisOf(cand.id.value)?.takeIf { it.isUsable }
                    val transitionScore = if (candAnalysis != null) {
                        val bpmScore = HarmonicWheel.bpmCompatibility(prevAnalysis.bpm, candAnalysis.bpm) * 55.0
                        val keyWeight = if (preferHarmonic) 55.0 else 38.0
                        val keyScore = HarmonicWheel.compatibility(prevAnalysis.key, candAnalysis.key) * keyWeight
                        val vocalSmooth = (1.0 - abs(prevAnalysis.vocalProbability - candAnalysis.vocalProbability)) * 10.0
                        bpmScore + keyScore + vocalSmooth
                    } else {
                        22.0
                    }
                    val artistRepeatPenalty = if (artistSet(cand).any { it in prevArtists }) -14.0 else 0.0
                    val stability = -origIndex * 0.25
                    val total = transitionScore + artistRepeatPenalty + stability
                    if (total > bestScore) {
                        bestScore = total
                        bestPos = i
                    }
                }
                bestPos
            }

            val next = remaining.removeAt(bestIdx).second
            result += next
            prev = next
        }
        return result
    }

    private val DERIVATIVE_NOISE = Regex(
        """\b(?:slowed|reverb|nightcore|sped\s*up|8d|karaoke|instrumental|1\s*hour|hour\s*loop|ringtone|tribute)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val Track.isVideoKind: Boolean get() = kind == MediaKind.MUSIC_VIDEO || kind == MediaKind.VIDEO

    private val NOISE = Regex(
        """\((?:official|lyric|lyrics|lyrical|audio|video|visuali[sz]er|full song|hd|4k)[^)]*\)""" +
            """|\(from[^)]*\)""" +
            """|\[[^]]*]""" +
            """|\b(?:official (?:video|audio|music video)|lyrical video|full video|4k video)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val TOPIC = Regex("""\s*-\s*topic\b""", RegexOption.IGNORE_CASE)
    private val PUNCTUATION = Regex("""[^\p{L}\p{N}]+""")
    private val SPACES = Regex("""\s+""")
}
