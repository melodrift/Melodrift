package app.aether.ui.search

import app.aether.core.lyrics.matching.ArtistNames
import app.aether.core.lyrics.matching.Explicitness
import app.aether.core.lyrics.matching.TrackNormalizer
import app.aether.core.lyrics.matching.VersionTag
import app.aether.core.model.Album
import app.aether.core.model.Artist
import app.aether.core.model.MediaEntity
import app.aether.core.model.MediaId
import app.aether.core.model.MediaKind
import app.aether.core.model.Track
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max

/**
 * Ranks song candidates for accuracy and real-world popularity:
 * 1. Resolves query intent cleanly (song title, artist name, or title + artist, without corrupting
 *    titles that share articles like "the"/"and" with artist names).
 * 2. Resists contractions ("dont" ↔ "don't", "boys" ↔ "boy's"), missing spaces, and small typos.
 * 3. Uses dynamic logarithmic popularity weighting (`plays`) plus Top Result / verified-artist
 *    context from mixed search results so canonical hits decisively lead obscure lookalikes.
 * 4. Demotes slowed/nightcore/karaoke/cover/parody/lullaby/tribute/custom-version derivatives and
 *    spam uploads unless explicitly requested by the listener.
 */
internal object SearchRanking {

    /** Authoritative hints harvested from mixed catalogue search results. */
    internal data class SearchContext(
        val topSongId: MediaId? = null,
        val featuredArtistIds: Set<MediaId> = emptySet(),
        val featuredArtistNames: Set<String> = emptySet(),
    ) {
        companion object {
            val Empty = SearchContext()

            fun fromEntities(entities: List<MediaEntity>, query: String = ""): SearchContext {
                if (entities.isEmpty()) return Empty
                val qKey = normalizeSearchText(query)
                val qWords = qKey.split(' ').filter { it.isNotBlank() }.toSet()

                val topSongId = (entities.firstOrNull() as? Track)
                    ?.takeIf { it.kind == MediaKind.SONG }
                    ?.id

                val artistIds = LinkedHashSet<MediaId>()
                val artistNames = LinkedHashSet<String>()

                fun addArtist(id: MediaId?, name: String) {
                    if (id != null) artistIds += id
                    ArtistNames.comparableForms(name).mapTo(artistNames) { normalizeSearchText(it) }
                }

                when (val first = entities.firstOrNull()) {
                    is Artist -> addArtist(first.id, first.title)
                    is Album -> first.artists.forEach { addArtist(it.id, it.name) }
                    else -> Unit
                }

                if (qWords.isNotEmpty()) {
                    entities.asSequence().take(6).filterIsInstance<Artist>().forEach { artist ->
                        val forms = ArtistNames.comparableForms(artist.title).map { normalizeSearchText(it) }
                        val matchesQuery = forms.any { form ->
                            form.length >= 3 && (qKey == form || qKey.startsWith("$form ") || qKey.endsWith(" $form") ||
                                form.split(' ').all { it in qWords })
                        }
                        if (matchesQuery) addArtist(artist.id, artist.title)
                    }
                }

                return SearchContext(
                    topSongId = topSongId,
                    featuredArtistIds = artistIds,
                    featuredArtistNames = artistNames.filter { it.isNotBlank() }.toSet(),
                )
            }
        }
    }

    fun rankSongs(
        query: String,
        tracks: List<Track>,
        context: SearchContext = SearchContext.Empty,
    ): List<Track> {
        if (tracks.size <= 1) return tracks
        val parsed = parseQuery(query)
        if (parsed.key.isEmpty() && parsed.words.isEmpty()) return tracks

        val scored = tracks.mapIndexed { index, track ->
            ScoredTrack(track, index, scoreTrack(parsed, track, index, context))
        }

        // Collapse duplicate uploads/clean-twins of the exact same recording so top slots show distinct songs.
        val sortedByRaw = scored.sortedWith(
            compareByDescending<ScoredTrack> { it.score }
                .thenBy { it.originalIndex },
        )
        val seenRecordings = ArrayList<RecordingKey>()
        val deduped = sortedByRaw.map { item ->
            val rec = recordingKey(item.track)
            val isDuplicate = rec != null && seenRecordings.any { prev -> prev.matches(rec) }
            if (isDuplicate) {
                item.copy(score = item.score - DUPLICATE_RECORDING_PENALTY)
            } else {
                if (rec != null) seenRecordings += rec
                item
            }
        }

        return deduped.sortedWith(
            compareByDescending<ScoredTrack> { it.score }
                .thenBy { it.originalIndex },
        ).map { it.track }
    }

    private data class RecordingKey(
        val titleKey: String,
        val extraQualifiers: List<String>,
        val primaryArtist: String,
        val tags: Set<VersionTag>,
        val durationMs: Long?,
    ) {
        fun matches(other: RecordingKey): Boolean {
            if (titleKey != other.titleKey || extraQualifiers != other.extraQualifiers || tags != other.tags) return false
            if (primaryArtist != other.primaryArtist) return false
            val d1 = durationMs
            val d2 = other.durationMs
            return d1 == null || d2 == null || abs(d1 - d2) <= 3_500L
        }
    }

    private fun recordingKey(track: Track): RecordingKey? {
        val rawFirst = track.artists.firstOrNull()?.name ?: return null
        val firstSplit = ArtistNames.split(rawFirst).firstOrNull().orEmpty()
        val primary = normalizeSearchText(ArtistNames.normalize(firstSplit))
        if (primary.isEmpty()) return null
        val analysis = TrackNormalizer.analyze(track.title, track.artistLine)
        val key = analysis.version.identityKey.ifBlank { TrackNormalizer.identityKey(track.title) }
        if (key.isEmpty()) return null
        val extra = extractExtraSegments(track.title)
            .map(::normalizeSearchText)
            .filter { it.isNotEmpty() && it !in EXPLICIT_ONLY_MARKERS }
            .sorted()
        return RecordingKey(key, extra, primary, analysis.version.tags, track.durationMs)
    }

    private data class ScoredTrack(
        val track: Track,
        val originalIndex: Int,
        val score: Double,
    )

    private data class ParsedQuery(
        val key: String,
        val searchKey: String,
        val compactKey: String,
        val words: List<String>,
        val searchWords: List<String>,
        val requestedTags: Set<VersionTag>,
        val requestedClean: Boolean,
        val wantsVideo: Boolean,
        val wantsDerivativeAudio: Boolean,
        val wantsExtendedLoop: Boolean,
    )

    private data class QuerySplit(
        val artistMatched: Boolean,
        val artistExact: Boolean,
        val artistHits: Int,
        val primaryArtistMatched: Boolean,
        val titlePart: String,
        val titleWords: List<String>,
    )

    private fun parseQuery(query: String): ParsedQuery {
        val analysis = TrackNormalizer.analyze(query, "")
        val key = analysis.version.identityKey.ifBlank { TrackNormalizer.identityKey(query) }
        val searchKey = normalizeSearchText(analysis.baseTitle).ifBlank { normalizeSearchText(query) }
        val rawNorm = TrackNormalizer.identityKey(query)
        val rawSearch = normalizeSearchText(query)
        val words = rawNorm.split(' ').filter { it.isNotBlank() }.distinct()
        val searchWords = (rawSearch.split(' ') + words).filter { it.isNotBlank() }.distinct()
        val wordSet = (words + searchWords).toSet()

        val requested = analysis.version.tags.toMutableSet()
        if (wordSet.any { it in SLOWED_HINTS }) requested += VersionTag.SLOWED
        if (wordSet.any { it in SPED_HINTS }) requested += VersionTag.SPED_UP
        if ("nightcore" in wordSet) requested += VersionTag.NIGHTCORE
        if ("reverb" in wordSet) requested += VersionTag.REVERB
        if (wordSet.any { it in REMIX_HINTS }) requested += VersionTag.REMIX
        if (wordSet.any { it in LIVE_HINTS }) requested += VersionTag.LIVE
        if (wordSet.any { it in ACOUSTIC_HINTS }) requested += VersionTag.ACOUSTIC
        if (wordSet.any { it in KARAOKE_HINTS }) requested += VersionTag.KARAOKE
        if ("instrumental" in wordSet || "inst" in wordSet) requested += VersionTag.INSTRUMENTAL
        if ("cover" in wordSet || "covered" in wordSet) requested += VersionTag.COVER
        if ("demo" in wordSet) requested += VersionTag.DEMO
        if ("extended" in wordSet) requested += VersionTag.EXTENDED

        return ParsedQuery(
            key = key,
            searchKey = rawSearch.ifBlank { searchKey },
            compactKey = searchKey.replace(" ", ""),
            words = words,
            searchWords = searchWords,
            requestedTags = requested,
            requestedClean = "clean" in wordSet || "censored" in wordSet,
            wantsVideo = wordSet.any { it in VIDEO_HINTS },
            wantsDerivativeAudio = wordSet.any { it in DERIVATIVE_NOISE_WORDS || it in NOVELTY_ALBUM_WORDS },
            wantsExtendedLoop = wordSet.any { it in LOOP_NOISE_WORDS },
        )
    }

    private fun scoreTrack(
        q: ParsedQuery,
        track: Track,
        originalIndex: Int,
        context: SearchContext,
    ): Double {
        var score = 0.0

        // Unavailable tracks are always last.
        if (track.available) score += 1000.0

        // Prefer audio masters for song queries unless user queried a video/MV.
        score += when (track.kind) {
            MediaKind.SONG -> 100.0
            MediaKind.MUSIC_VIDEO -> if (q.wantsVideo) 150.0 else -70.0
            else -> if (q.wantsVideo) 100.0 else -120.0
        }

        val artistLine = track.artistLine
        val titleAnalysis = TrackNormalizer.analyze(track.title, artistLine)
        val titleKey = titleAnalysis.version.identityKey.ifBlank { TrackNormalizer.identityKey(track.title) }
        val searchTitleKey = normalizeSearchText(titleAnalysis.baseTitle).ifBlank { normalizeSearchText(track.title) }
        val compactTitleKey = searchTitleKey.replace(" ", "")

        val titleTokens = (titleKey.split(' ') + searchTitleKey.split(' ')).filter { it.isNotBlank() }.toSet()
        val rawSearchTitle = normalizeSearchText(track.title)
        val rawTitleWords = rawSearchTitle.split(' ').filter { it.isNotBlank() }.toSet()

        val allArtistNames = buildList {
            addAll(track.artists.map { it.name })
            addAll(titleAnalysis.featuredArtists)
        }
        val allArtistForms = allArtistNames
            .flatMap { ArtistNames.comparableForms(it) }
            .flatMap { listOf(TrackNormalizer.identityKey(it), normalizeSearchText(it)) }
            .filter { it.length >= 2 }
            .distinct()
            .sortedByDescending { it.length }
            .toSet()
        val primaryArtistForms = track.artists.firstOrNull()?.name
            ?.let { ArtistNames.comparableForms(it).map(::normalizeSearchText).filter { f -> f.isNotBlank() }.toSet() }
            .orEmpty()
        val artistWordSet = allArtistForms
            .flatMap { it.split(' ') }
            .filter { it.isNotBlank() }
            .toSet()

        val albumTitle = track.album?.title.orEmpty()
        val albumWords = normalizeSearchText(albumTitle).split(' ').filter { it.isNotBlank() }.toSet()
        val combinedTokens = titleTokens + rawTitleWords + artistWordSet

        val split = splitArtistFromQuery(q, allArtistForms, primaryArtistForms, artistWordSet)

        // Context authority: does this track belong to YouTube Music's resolved Top Result Artist?
        val primaryMatchesContextArtist = track.artists.firstOrNull()?.let { matchesFeaturedArtist(it, context) } == true
        val anyMatchesContextArtist = primaryMatchesContextArtist || track.artists.any { matchesFeaturedArtist(it, context) }

        val isPureArtistQuery = split.titlePart.isEmpty() && (split.artistExact || split.artistMatched)
        val isContextArtistQuery = context.featuredArtistIds.isNotEmpty() &&
            split.titleWords.isEmpty() && anyMatchesContextArtist
        val artistOnlyIntent = isPureArtistQuery || isContextArtistQuery

        val targetTitleKey = if (split.artistMatched && split.titlePart.isNotEmpty()) split.titlePart else q.searchKey
        val targetCompact = targetTitleKey.replace(" ", "")
        val targetTitleWords = targetTitleKey.split(' ').filter { it.isNotBlank() }

        val candidateTitleKeys = listOf(titleKey, searchTitleKey).filter { it.isNotEmpty() }.distinct()
        val exactTitleMatch = candidateTitleKeys.any { it == targetTitleKey || (!split.artistMatched && it == q.key) }
        val nearExactCompact = !exactTitleMatch && targetCompact.length >= 4 &&
            (compactTitleKey == targetCompact || (targetTitleWords.size <= 3 && withinOneEdit(targetCompact, compactTitleKey)))
        val prefixOrPhraseMatch = !exactTitleMatch && !nearExactCompact && targetTitleKey.length >= 3 &&
            candidateTitleKeys.any { k ->
                k.startsWith("$targetTitleKey ") || targetTitleKey.startsWith("$k ") ||
                    (targetTitleWords.size >= 2 && " $k ".contains(" $targetTitleKey "))
            }

        val titleScore = when {
            artistOnlyIntent -> {
                // Artist search: rank authentic tracks by that artist using popularity & studio quality,
                // never penalizing normal multi-word hit song titles.
                when {
                    split.primaryArtistMatched || primaryMatchesContextArtist -> 660.0
                    split.artistExact || anyMatchesContextArtist -> 580.0
                    else -> 460.0
                }
            }
            exactTitleMatch -> {
                val base = if (split.artistMatched) 880.0 else 820.0
                val cleanRaw = rawSearchTitle == targetTitleKey ||
                    TrackNormalizer.identityKey(track.title) == targetTitleKey ||
                    (!split.artistMatched && TrackNormalizer.identityKey(track.title) == q.key)
                if (cleanRaw) base + 85.0 else base
            }
            nearExactCompact -> {
                if (split.artistMatched) 795.0 else 735.0
            }
            prefixOrPhraseMatch -> {
                val coverage = tokenOverlapRatio(q.searchWords, combinedTokens)
                val artistLift = if (split.artistMatched) 80.0 else 0.0
                540.0 + 180.0 * coverage + artistLift
            }
            else -> {
                val combinedCoverage = tokenOverlapRatio(q.searchWords, combinedTokens + albumWords)
                val titleCov = tokenOverlapRatio(targetTitleWords, titleTokens)
                300.0 * combinedCoverage + 240.0 * titleCov
            }
        }
        score += titleScore

        // Extra artist alignment bonus when user named both song and artist.
        if (!artistOnlyIntent && split.artistMatched) {
            score += (split.artistHits.coerceAtMost(3)) * 75.0
            if (split.artistExact) score += 75.0
            if (split.primaryArtistMatched) score += 55.0
        }

        // Penalize extra non-query words ONLY when the user is searching for a specific title,
        // or when a title is an ultra-long YouTube SEO/jukebox string.
        val canonicalTitleWords = searchTitleKey.split(' ').filter { it.isNotBlank() }
        val queryWordSet = q.searchWords.toSet()
        val extraTitleWords = canonicalTitleWords.count { it !in queryWordSet }
        if (!artistOnlyIntent) {
            score -= (extraTitleWords.coerceAtMost(6)) * 16.0
        } else if (extraTitleWords >= 8) {
            score -= (extraTitleWords - 7).coerceAtMost(6) * 20.0
        }

        // Penalize noisy compilation / spam formatting in upload titles ("Song | Best of | #Shorts").
        if (looksLikeSpamTitle(track.title, extraTitleWords, q.searchWords)) {
            score -= 160.0
        }

        // Context boosts/penalties from mixed search Top Result.
        if (context.topSongId != null && track.id == context.topSongId && titleScore >= 420.0) {
            score += 75.0
        }
        if (context.featuredArtistIds.isNotEmpty() && !artistOnlyIntent && anyMatchesContextArtist) {
            score += if (primaryMatchesContextArtist) 65.0 else 35.0
        }
        // In artist-led searches, keep third-party tracks that neither match the artist nor resolved artist context below.
        if (context.featuredArtistIds.isNotEmpty() && !anyMatchesContextArtist && !split.artistMatched && titleScore < 420.0) {
            score -= 220.0
        }

        // Version, cover, novelty, and explicitness scoring.
        score += versionFidelityScore(q, track, titleAnalysis, albumTitle, rawTitleWords)

        // Metadata completeness & duration sanity (keep bonuses modest so mixed-shelf rows lacking album/length don't lose to far smaller uploads).
        if (track.album != null) score += 12.0
        if (track.artists.any { it.id != null }) score += 18.0
        if (track.artists.size > 1 || ArtistNames.split(artistLine).size > 1) score += 4.0
        track.durationMs?.let { dur ->
            when {
                dur in 60_000L..480_000L -> score += 10.0
                dur in 45_000L..59_999L -> score += 4.0
                dur < 45_000L -> score -= 125.0
                dur > 720_000L && !q.wantsExtendedLoop -> score -= 200.0
            }
        }

        // Popularity signal: scales strongly across 10K / 1M / 100M / 1B+ while staying bounded below
        // strong title+artist relevance gaps so unrelated mega-hits never jump ahead of exact matches.
        val isRelevant = artistOnlyIntent || titleScore >= 240.0 || split.artistMatched
        val pop = parseCompactCount(track.plays)?.let { plays ->
            if (plays <= 0.0) 0.0
            else {
                val logPlays = log10(plays + 1.0)
                val full = logPlays * 44.0 + max(0.0, logPlays - 6.0) * 28.0
                if (isRelevant) full else full * 0.25
            }
        } ?: if (track.id == context.topSongId && isRelevant) 125.0 else 0.0
        score += pop

        // Slight preservation of original source ranking only for true near-ties.
        score -= originalIndex * 1.2
        return score
    }

    private fun splitArtistFromQuery(
        q: ParsedQuery,
        artistForms: Set<String>,
        primaryArtistForms: Set<String>,
        artistWordSet: Set<String>,
    ): QuerySplit {
        for (form in artistForms) {
            val formWords = form.split(' ').filter { it.isNotBlank() }
            if (formWords.isEmpty()) continue
            val isPrimary = form in primaryArtistForms
            val matchedKey = when {
                q.searchKey == form || q.key == form -> ""
                q.searchKey.startsWith("$form ") -> q.searchKey.removePrefix("$form ").trim()
                q.searchKey.endsWith(" $form") -> q.searchKey.removeSuffix(" $form").trim()
                form.length >= 4 && " ${q.searchKey} ".contains(" $form ") ->
                    " ${q.searchKey} ".replace(" $form ", " ").trim()
                else -> null
            }
            if (matchedKey != null) {
                val titleWords = matchedKey.split(' ').filter { it.isNotBlank() }
                return QuerySplit(
                    artistMatched = true,
                    artistExact = true,
                    artistHits = formWords.size,
                    primaryArtistMatched = isPrimary,
                    titlePart = matchedKey,
                    titleWords = titleWords,
                )
            }
        }

        val queryWords = q.searchKey.split(' ').filter { it.isNotBlank() }
        val significantArtistWords = artistWordSet.filter { it !in TITLE_STOPWORDS && it.length >= 2 }.toSet()
        val directHits = queryWords.count { it in significantArtistWords }
        if (directHits == 0) {
            return QuerySplit(
                artistMatched = false,
                artistExact = false,
                artistHits = 0,
                primaryArtistMatched = false,
                titlePart = q.searchKey,
                titleWords = queryWords,
            )
        }

        val remainingWords = queryWords.filter { it !in significantArtistWords }
        val primaryWords = primaryArtistForms.flatMap { it.split(' ') }.filter { it.length >= 2 }.toSet()
        val primaryMatched = queryWords.any { it in primaryWords && it !in TITLE_STOPWORDS }
        val allMatchedWordsAreArtist = remainingWords.isEmpty() || remainingWords.all { it in TITLE_STOPWORDS }
        val remaining = if (allMatchedWordsAreArtist && queryWords.all { it in artistWordSet }) "" else remainingWords.joinToString(" ")
        return QuerySplit(
            artistMatched = true,
            artistExact = false,
            artistHits = directHits,
            primaryArtistMatched = primaryMatched,
            titlePart = remaining,
            titleWords = remainingWords,
        )
    }

    private fun matchesFeaturedArtist(artist: app.aether.core.model.ArtistRef, context: SearchContext): Boolean =
        (artist.id != null && artist.id in context.featuredArtistIds) ||
            ArtistNames.comparableForms(artist.name).any { normalizeSearchText(it) in context.featuredArtistNames }

    private fun versionFidelityScore(
        q: ParsedQuery,
        track: Track,
        titleAnalysis: TrackNormalizer.TitleAnalysis,
        albumTitle: String,
        rawTitleWords: Set<String>,
    ): Double {
        var mod = 0.0
        val tags = titleAnalysis.version.tags
        val queryWordSet = q.searchWords.toSet()

        val hasUnbracketedDerivative = rawTitleWords.any { it in DERIVATIVE_NOISE_WORDS } && !q.wantsDerivativeAudio
        val hasLoopNoise = rawTitleWords.any { it in LOOP_NOISE_WORDS } && !q.wantsExtendedLoop

        val extraSegments = extractExtraSegments(track.title)
        val noveltyWordsInSegments = extraSegments.flatMap { normalizeSearchText(it).split(' ') }.filter { it.isNotBlank() }
        val albumNorm = normalizeSearchText(albumTitle)
        val albumWords = albumNorm.split(' ').filter { it.isNotBlank() }.toSet()

        val hasNoveltyAlbum = (albumWords.any { it in NOVELTY_ALBUM_WORDS && it !in queryWordSet } ||
            hasNoveltyPhrase(albumNorm, q.searchKey)) && !q.wantsDerivativeAudio
        val hasNoveltySegment = extraSegments.any { seg ->
            val segNorm = normalizeSearchText(seg)
            val segWords = segNorm.split(' ').filter { it.isNotBlank() }
            segWords.any { w -> w in NOVELTY_SEGMENT_WORDS && w !in queryWordSet } ||
                hasNoveltyPhrase(segNorm, q.searchKey) ||
                (segWords.lastOrNull()?.let { last -> last.length >= 5 && (last.endsWith("mix") || last.endsWith("edit") || last.endsWith("flip")) && last !in BENIGN_MIX_TOKENS && last !in queryWordSet } == true)
        }
        val hasUnrecognizedAlternateVersion = extraSegments.any { seg ->
            val segNorm = normalizeSearchText(seg)
            val segWords = segNorm.split(' ').filter { it.isNotBlank() }
            if (segWords.isEmpty()) return@any false
            val isVersionLabel = segWords.lastOrNull() == "version" || segWords.lastOrNull() == "edition" || segWords.lastOrNull() == "mix"
            if (!isVersionLabel) return@any false
            val qualifier = segWords.dropLast(1).joinToString(" ")
            val isBenign = qualifier.isBlank() || segWords.any { it in BENIGN_VERSION_QUALIFIERS } ||
                segNorm.endsWith("'s version") || segNorm.startsWith("from ") ||
                segWords.any { it in queryWordSet }
            !isBenign
        }

        // Explicit vs Clean preference.
        if (q.requestedClean) {
            when {
                titleAnalysis.explicitnessHint == Explicitness.CLEAN || "clean" in noveltyWordsInSegments -> mod += 280.0
                track.explicit -> mod -= 140.0
            }
        } else {
            if (titleAnalysis.explicitnessHint == Explicitness.CLEAN) mod -= 55.0
            else if (track.explicit) mod += 12.0
        }

        val missingRequestedTags = q.requestedTags.isNotEmpty() &&
            tags.none { it in q.requestedTags } &&
            q.requestedTags.none { requestedTagMatchesTokens(it, rawTitleWords) }
        if (missingRequestedTags) mod -= 260.0

        val isCleanMaster = tags.isEmpty() &&
            !hasUnbracketedDerivative &&
            !hasLoopNoise &&
            !hasNoveltyAlbum &&
            !hasNoveltySegment &&
            !hasUnrecognizedAlternateVersion

        if (isCleanMaster) {
            if (q.requestedTags.isEmpty()) {
                mod += 155.0
                if (titleAnalysis.version.variants.isEmpty()) mod += 25.0
            }
            return mod
        }

        val matchedRequested = tags.count { it in q.requestedTags }
        mod += matchedRequested * 460.0

        val unwantedTags = tags.filter { it !in q.requestedTags }
        for (tag in unwantedTags) {
            mod -= when (tag) {
                // "Slowed + Reverb" commonly go together when listener asks for "slowed".
                VersionTag.REVERB -> if (VersionTag.SLOWED in q.requestedTags) 15.0 else 480.0
                VersionTag.SLOWED, VersionTag.NIGHTCORE, VersionTag.SPED_UP -> 480.0
                VersionTag.KARAOKE, VersionTag.A_CAPPELLA, VersionTag.INSTRUMENTAL, VersionTag.COVER, VersionTag.DEMO -> 430.0
                VersionTag.MASHUP, VersionTag.MEDLEY -> 320.0
                VersionTag.REMIX -> 270.0
                VersionTag.LIVE, VersionTag.ACOUSTIC, VersionTag.ORCHESTRAL, VersionTag.REPRISE -> 220.0
                VersionTag.MUSIC_VIDEO_AUDIO -> 95.0
                VersionTag.EXTENDED -> 75.0
                VersionTag.RADIO_EDIT, VersionTag.SINGLE_EDIT, VersionTag.MONO, VersionTag.RE_RECORDING -> 45.0
            }
        }
        if (hasUnbracketedDerivative && VersionTag.SLOWED !in tags && VersionTag.SPED_UP !in tags && VersionTag.NIGHTCORE !in tags) {
            mod -= 380.0
        }
        if (hasLoopNoise) mod -= 360.0
        if (hasNoveltyAlbum) mod -= 430.0
        if (hasNoveltySegment && tags.isEmpty()) mod -= 340.0
        if (hasUnrecognizedAlternateVersion && !hasNoveltySegment && tags.isEmpty()) mod -= 230.0

        return mod
    }

    private fun requestedTagMatchesTokens(tag: VersionTag, rawWords: Set<String>): Boolean = when (tag) {
        VersionTag.SLOWED -> rawWords.any { it in SLOWED_HINTS }
        VersionTag.SPED_UP -> rawWords.any { it in SPED_HINTS }
        VersionTag.NIGHTCORE -> "nightcore" in rawWords
        VersionTag.REVERB -> "reverb" in rawWords
        VersionTag.REMIX -> rawWords.any { it in REMIX_HINTS }
        VersionTag.LIVE -> rawWords.any { it in LIVE_HINTS }
        VersionTag.ACOUSTIC -> rawWords.any { it in ACOUSTIC_HINTS }
        VersionTag.KARAOKE -> rawWords.any { it in KARAOKE_HINTS }
        VersionTag.INSTRUMENTAL -> "instrumental" in rawWords || "inst" in rawWords
        VersionTag.COVER -> "cover" in rawWords
        else -> false
    }

    private fun hasNoveltyPhrase(normText: String, queryNorm: String): Boolean =
        normText.isNotEmpty() && NOVELTY_PHRASES.any { p -> p in normText && p !in queryNorm }

    private fun extractExtraSegments(rawTitle: String): List<String> {
        val cleaned = TrackNormalizer.clean(rawTitle)
        val withoutLeading = LEADING_BRACKET.replaceFirst(cleaned, "")
        val segments = ArrayList<String>()
        BRACKETED.findAll(withoutLeading).forEach { m ->
            val inner = m.groupValues[1].trim()
            if (inner.isNotEmpty() && !FEATURING_SEGMENT.matches(inner)) segments += inner
        }
        val bare = BRACKETED.replace(withoutLeading, " ")
        val dashes = bare.split(DASH_SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }
        if (dashes.size > 1) segments.addAll(dashes.drop(1))
        return segments
    }

    private fun looksLikeSpamTitle(rawTitle: String, extraWords: Int, queryWords: List<String>): Boolean {
        if ('|' in rawTitle && "|" !in queryWords) return true
        if ('#' in rawTitle && "#" !in queryWords) return true
        val lower = normalizeSearchText(rawTitle)
        if (extraWords >= 7 && SPAM_PHRASES.any { it in lower && it !in queryWords }) return true
        return false
    }

    private fun normalizeSearchText(text: String): String {
        val cleaned = TrackNormalizer.clean(text)
        val apostrophesFolded = cleaned.replace(APOSTROPHES, "")
        return TrackNormalizer.identityKey(apostrophesFolded)
    }

    private fun tokenOverlapRatio(needle: List<String>, haystack: Set<String>): Double {
        if (needle.isEmpty()) return 0.0
        var sum = 0.0
        for (token in needle) {
            sum += when {
                token in haystack -> 1.0
                token.length >= 3 && haystack.any { it.startsWith(token) || (it.length >= 4 && token.startsWith(it)) } -> 0.78
                token.length >= 5 && haystack.any { it.length >= 5 && withinOneEdit(token, it) } -> 0.75
                else -> 0.0
            }
        }
        return sum / needle.size.toDouble()
    }

    /** Zero-allocation check for edit distance <= 1 (substitution, insertion, deletion, or adjacent swap). */
    internal fun withinOneEdit(a: String, b: String): Boolean {
        if (a == b) return true
        val la = a.length
        val lb = b.length
        if (abs(la - lb) > 1) return false
        if (la == lb) {
            var diff1 = -1
            var diff2 = -1
            for (i in 0 until la) {
                if (a[i] != b[i]) {
                    if (diff1 == -1) diff1 = i
                    else if (diff2 == -1) diff2 = i
                    else return false
                }
            }
            if (diff2 == -1) return true
            return diff2 == diff1 + 1 && a[diff1] == b[diff2] && a[diff2] == b[diff1]
        }
        val shorter = if (la < lb) a else b
        val longer = if (la < lb) b else a
        var i = 0
        var j = 0
        var skipped = false
        while (i < shorter.length && j < longer.length) {
            if (shorter[i] != longer[j]) {
                if (skipped) return false
                skipped = true
                j++
            } else {
                i++
                j++
            }
        }
        return true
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
    private val APOSTROPHES = Regex("['’`＇]")
    private val LEADING_BRACKET = Regex("""^[(\[]([^()\[\]]+)[)\]]\s*(?=\S)""")
    private val BRACKETED = Regex("""[(\[{]([^()\[\]{}]*)[)\]}]""")
    private val DASH_SEPARATOR = Regex("""\s+-\s+""")
    private val FEATURING_SEGMENT = Regex("""^(feat\.?|ft\.?|featuring|with)\s+(.+)$""", RegexOption.IGNORE_CASE)

    private val TITLE_STOPWORDS = setOf("the", "and", "a", "an", "of", "in", "on", "to", "for", "with")
    private val SLOWED_HINTS = setOf("slowed", "reverb", "lofi", "chopped", "screwed")
    private val SPED_HINTS = setOf("sped", "spedup", "speedup", "8d")
    private val REMIX_HINTS = setOf("remix", "rmx", "rework", "bootleg", "flip", "vip", "mashup")
    private val LIVE_HINTS = setOf("live", "concert", "unplugged", "session")
    private val ACOUSTIC_HINTS = setOf("acoustic", "stripped")
    private val KARAOKE_HINTS = setOf("karaoke", "acapella", "acappella", "cappella")
    private val VIDEO_HINTS = setOf("video", "mv", "visualizer", "visualiser")
    private val DERIVATIVE_NOISE_WORDS = setOf(
        "slowed", "nightcore", "lofi", "karaoke", "8d", "bassboosted", "ringtone", "tiktok", "chopped", "parody",
    )
    private val LOOP_NOISE_WORDS = setOf("loop", "1hr", "1hour", "10hr", "hour")
    private const val DUPLICATE_RECORDING_PENALTY = 600.0
    private val NOVELTY_ALBUM_WORDS = setOf(
        "lullaby", "lullabies", "karaoke", "kidz", "tribute", "ringtone", "soundalike", "8bit",
        "gameboy", "chiptune", "parody",
    )
    private val NOVELTY_SEGMENT_WORDS = setOf(
        "parody", "lullaby", "lullabies", "tribute", "karaoke", "bachata", "salsa", "bossa", "cumbia",
        "mariachi", "piano", "guitar", "violin", "cello", "flute", "saxophone", "sax", "harp",
        "banjo", "ukulele", "ringtone", "8bit", "gameboy", "chiptune", "phonk", "spedup", "speedup",
        "lofi", "house", "techno", "edm", "synthwave", "drill", "afrobeats", "reggaeton",
    )
    private val NOVELTY_PHRASES = setOf(
        "game boy", "music box", "8 bit", "type beat", "made famous", "style of", "afro house",
    )
    private val BENIGN_MIX_TOKENS = setOf("original", "album", "single", "extended", "radio", "remix")
    private val EXPLICIT_ONLY_MARKERS = setOf("explicit", "clean", "clean version", "edited")
    private val BENIGN_VERSION_QUALIFIERS = setOf(
        "original", "album", "single", "lp", "explicit", "clean", "radio", "extended", "deluxe", "short", "remastered", "remaster",
    )
    private val SPAM_PHRASES = setOf("jukebox", "non stop", "full album", "back to back", "lyrical video")
}
