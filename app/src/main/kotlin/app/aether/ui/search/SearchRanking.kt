package app.aether.ui.search

import app.aether.core.lyrics.matching.ArtistNames
import app.aether.core.lyrics.matching.TrackNormalizer
import app.aether.core.lyrics.matching.VersionTag
import app.aether.core.model.MediaKind
import app.aether.core.model.Track
import kotlin.math.ln

/**
 * Ranks song candidates for search accuracy: matches title + artist intent cleanly, lifts official
 * studio masters above random re-uploads, and demotes slowed/nightcore/karaoke/cover/live variants
 * unless the listener explicitly typed those words in [query].
 */
internal object SearchRanking {

    fun rankSongs(query: String, tracks: List<Track>): List<Track> {
        if (tracks.size <= 1) return tracks
        val parsed = parseQuery(query)
        if (parsed.key.isEmpty() && parsed.words.isEmpty()) return tracks

        return tracks.mapIndexed { index, track ->
            ScoredTrack(track, index, scoreTrack(parsed, track, index))
        }.sortedWith(
            compareByDescending<ScoredTrack> { it.score }
                .thenBy { it.originalIndex }
        ).map { it.track }
    }

    private data class ScoredTrack(
        val track: Track,
        val originalIndex: Int,
        val score: Double,
    )

    private data class ParsedQuery(
        val key: String,
        val words: List<String>,
        val requestedTags: Set<VersionTag>,
        val wantsVideo: Boolean,
        val wantsDerivativeAudio: Boolean,
        val wantsExtendedLoop: Boolean,
    )

    private fun parseQuery(query: String): ParsedQuery {
        val analysis = TrackNormalizer.analyze(query, "")
        val key = analysis.version.identityKey.ifBlank { TrackNormalizer.identityKey(query) }
        val rawNorm = TrackNormalizer.identityKey(query)
        val words = rawNorm.split(' ').filter { it.isNotBlank() }.distinct()
        val wordSet = words.toSet()

        val requested = analysis.version.tags.toMutableSet()
        if (wordSet.any { it in SLOWED_HINTS }) requested += VersionTag.SLOWED
        if (wordSet.any { it in SPED_HINTS }) requested += VersionTag.SPED_UP
        if (wordSet.any { it == "nightcore" }) requested += VersionTag.NIGHTCORE
        if (wordSet.any { it == "reverb" }) requested += VersionTag.REVERB
        if (wordSet.any { it in REMIX_HINTS }) requested += VersionTag.REMIX
        if (wordSet.any { it in LIVE_HINTS }) requested += VersionTag.LIVE
        if (wordSet.any { it in ACOUSTIC_HINTS }) requested += VersionTag.ACOUSTIC
        if (wordSet.any { it in KARAOKE_HINTS }) requested += VersionTag.KARAOKE
        if ("instrumental" in wordSet || "inst" in wordSet) requested += VersionTag.INSTRUMENTAL
        if ("cover" in wordSet) requested += VersionTag.COVER
        if ("demo" in wordSet) requested += VersionTag.DEMO
        if ("extended" in wordSet) requested += VersionTag.EXTENDED

        val wantsVideo = wordSet.any { it in VIDEO_HINTS }
        val wantsDerivative = wordSet.any { it in DERIVATIVE_NOISE_WORDS }
        val wantsLoop = wordSet.any { it in LOOP_NOISE_WORDS }

        return ParsedQuery(
            key = key,
            words = words,
            requestedTags = requested,
            wantsVideo = wantsVideo,
            wantsDerivativeAudio = wantsDerivative,
            wantsExtendedLoop = wantsLoop,
        )
    }

    private fun scoreTrack(q: ParsedQuery, track: Track, originalIndex: Int): Double {
        var score = 0.0

        // Unavailable tracks are always last.
        if (track.available) score += 1000.0

        // Prefer audio masters for song queries unless user queried a video/MV.
        score += when (track.kind) {
            MediaKind.SONG -> 90.0
            MediaKind.MUSIC_VIDEO -> if (q.wantsVideo) 140.0 else -60.0
            else -> if (q.wantsVideo) 100.0 else -110.0
        }

        val artistLine = track.artistLine
        val titleAnalysis = TrackNormalizer.analyze(track.title, artistLine)
        val titleKey = titleAnalysis.version.identityKey.ifBlank { TrackNormalizer.identityKey(track.title) }
        val titleWords = titleKey.split(' ').filter { it.isNotBlank() }

        val artistNorm = ArtistNames.normalize(artistLine)
        val artistWords = artistNorm.split(' ').filter { it.isNotBlank() }.toSet()
        val featuredWords = titleAnalysis.featuredArtists
            .flatMap { ArtistNames.normalize(it).split(' ') }
            .filter { it.isNotBlank() }
            .toSet()
        val albumWords = track.album?.title?.let { TrackNormalizer.identityKey(it) }
            ?.split(' ')?.filter { it.isNotBlank() }.orEmpty().toSet()

        val lowerTitle = TrackNormalizer.identityKey(track.title)
        val rawLowerWords = lowerTitle.split(' ').filter { it.isNotBlank() }.toSet()
        val allArtistWords = artistWords + featuredWords
        val combinedWords = (titleWords + allArtistWords + rawLowerWords).toSet()

        // Strip matched artist tokens from the query so "blinding lights the weeknd"
        // discovers that the remaining title portion is an exact match for "blinding lights".
        val queryWithoutArtist = q.words.filter { it !in allArtistWords }.joinToString(" ")
        val queryArtistHits = q.words.count { it in allArtistWords }

        // Title similarity score.
        val titleScore = when {
            titleKey == q.key && q.key.isNotEmpty() -> 720.0
            queryWithoutArtist.isNotEmpty() && titleKey == queryWithoutArtist && queryArtistHits > 0 -> 760.0
            q.key.isNotEmpty() && (titleKey.startsWith("${q.key} ") || q.key.startsWith("$titleKey ")) -> {
                val coverage = tokenOverlapRatio(q.words, combinedWords)
                420.0 + 180.0 * coverage
            }
            else -> {
                val combinedCoverage = tokenOverlapRatio(q.words, combinedWords + albumWords)
                val titleCoverage = if (queryWithoutArtist.isNotEmpty()) {
                    tokenOverlapRatio(queryWithoutArtist.split(' '), titleWords.toSet())
                } else {
                    tokenOverlapRatio(q.words, titleWords.toSet())
                }
                320.0 * combinedCoverage + 220.0 * titleCoverage
            }
        }
        score += titleScore

        // Exact raw title bonus when there are no bracket/dash modifiers at all.
        val rawTitleKey = TrackNormalizer.identityKey(track.title)
        if (rawTitleKey == q.key || (queryWithoutArtist.isNotEmpty() && rawTitleKey == queryWithoutArtist)) {
            score += 75.0
        }

        // Artist match bonus when query names the artist directly.
        if (queryArtistHits > 0) {
            score += (queryArtistHits.coerceAtMost(3)) * 85.0
            if (ArtistNames.comparableForms(artistLine).any { q.key.contains(it) }) {
                score += 65.0
            }
        }

        // Penalize bloated/unrelated extra words in base title.
        val queryWordSet = q.words.toSet()
        val extraTitleWords = titleWords.count { it !in queryWordSet }
        score -= (extraTitleWords.coerceAtMost(6)) * 16.0

        // Version/derivative fidelity modifier.
        val tags = titleAnalysis.version.tags
        val hasUnbracketedDerivative = rawLowerWords.any { it in DERIVATIVE_NOISE_WORDS } && !q.wantsDerivativeAudio
        val hasLoopNoise = rawLowerWords.any { it in LOOP_NOISE_WORDS } && !q.wantsExtendedLoop

        if (tags.isEmpty() && !hasUnbracketedDerivative && !hasLoopNoise) {
            // Pure studio master: boosted only when user did not explicitly request a variant tag.
            if (q.requestedTags.isEmpty()) {
                score += 150.0
                if (titleAnalysis.version.variants.isEmpty()) score += 20.0
            }
        } else {
            val matchedRequested = tags.count { it in q.requestedTags }
            score += matchedRequested * 340.0

            val unwantedTags = tags.filter { it !in q.requestedTags }
            for (tag in unwantedTags) {
                score -= when (tag) {
                    // "Slowed + Reverb" commonly go together when listener asks for "slowed".
                    VersionTag.REVERB -> if (VersionTag.SLOWED in q.requestedTags) 15.0 else 480.0
                    VersionTag.SLOWED, VersionTag.NIGHTCORE, VersionTag.SPED_UP -> 480.0
                    VersionTag.KARAOKE, VersionTag.A_CAPPELLA, VersionTag.INSTRUMENTAL, VersionTag.COVER, VersionTag.DEMO -> 430.0
                    VersionTag.MASHUP, VersionTag.MEDLEY -> 320.0
                    VersionTag.REMIX -> 270.0
                    VersionTag.LIVE, VersionTag.ACOUSTIC, VersionTag.ORCHESTRAL, VersionTag.REPRISE -> 220.0
                    VersionTag.MUSIC_VIDEO_AUDIO -> 90.0
                    VersionTag.EXTENDED -> 70.0
                    VersionTag.RADIO_EDIT, VersionTag.SINGLE_EDIT, VersionTag.MONO, VersionTag.RE_RECORDING -> 45.0
                }
            }
            if (hasUnbracketedDerivative && VersionTag.SLOWED !in tags && VersionTag.SPED_UP !in tags && VersionTag.NIGHTCORE !in tags) {
                score -= 380.0
            }
            if (hasLoopNoise) {
                score -= 360.0
            }
        }

        // Metadata completeness & duration sanity (typical song: 60s..10m).
        if (track.album != null) score += 25.0
        val dur = track.durationMs
        if (dur != null) {
            when {
                dur in 60_000L..600_000L -> score += 22.0
                dur < 45_000L -> score -= 90.0
                dur > 900_000L && !q.wantsExtendedLoop -> score -= 180.0
            }
        }

        // Popularity signal from play/view string ("1.4B plays", "82M views").
        parseCompactCount(track.plays)?.let { plays ->
            if (plays > 0.0) score += (ln(plays + 1.0) * 3.0).coerceAtMost(72.0)
        }

        // Slight preservation of original source ranking for near-ties.
        score -= originalIndex * 1.5
        return score
    }

    private fun tokenOverlapRatio(needle: List<String>, haystack: Set<String>): Double {
        if (needle.isEmpty()) return 0.0
        var sum = 0.0
        for (token in needle) {
            sum += when {
                token in haystack -> 1.0
                token.length >= 3 && haystack.any { it.startsWith(token) } -> 0.72
                else -> 0.0
            }
        }
        return sum / needle.size.toDouble()
    }

    internal fun parseCompactCount(raw: String?): Double? {
        if (raw.isNullOrBlank()) return null
        val match = COUNT_PATTERN.find(raw.replace(",", "")) ?: return null
        val base = match.groupValues[1].toDoubleOrNull() ?: return null
        return when (match.groupValues[2].uppercase()) {
            "K" -> base * 1_000.0
            "M" -> base * 1_000_000.0
            "B" -> base * 1_000_000_000.0
            else -> base
        }
    }

    private val COUNT_PATTERN = Regex("""(\d+(?:\.\d+)?)\s*([KMB])?\b""", RegexOption.IGNORE_CASE)

    private val SLOWED_HINTS = setOf("slowed", "reverb", "lofi", "chopped", "screwed")
    private val SPED_HINTS = setOf("sped", "spedup", "speedup", "8d")
    private val REMIX_HINTS = setOf("remix", "rmx", "rework", "bootleg", "flip", "vip", "mashup")
    private val LIVE_HINTS = setOf("live", "concert", "unplugged", "session")
    private val ACOUSTIC_HINTS = setOf("acoustic", "stripped")
    private val KARAOKE_HINTS = setOf("karaoke", "acapella", "acappella", "cappella")
    private val VIDEO_HINTS = setOf("video", "mv", "visualizer", "visualiser")
    private val DERIVATIVE_NOISE_WORDS = setOf(
        "slowed", "nightcore", "lofi", "karaoke", "8d", "bassboosted", "ringtone", "tiktok", "chopped",
    )
    private val LOOP_NOISE_WORDS = setOf("loop", "1hr", "1hour", "10hr", "hour")
}
