package app.aether

import app.aether.sources.canvas.CommunityCanvas
import app.aether.sources.canvas.CanvasHttp
import app.aether.sources.canvas.CanvasChain
import app.aether.sources.canvas.CanvasWebClient
import app.aether.sources.canvas.CanvasWebReply
import app.aether.sources.canvas.SpotifyCanvas
import app.aether.sources.canvas.TidalCanvas
import app.aether.sources.spotify.SpotifyLibrary
import app.aether.sources.spotify.SpotifyToken
import app.aether.core.data.SpotifyAccount
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import app.aether.core.model.CanvasProvider
import app.aether.ui.player.isVideo
import app.aether.output.LosslessOutput
import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import app.aether.core.data.DatabaseQueueStore
import app.aether.core.data.Library
import app.aether.core.data.Settings
import app.aether.core.data.SourceManager
import app.aether.core.data.db.AetherDatabase
import app.aether.core.model.MediaId
import app.aether.core.model.Outcome
import app.aether.core.model.PlayRecorder
import app.aether.core.model.QueueStore
import app.aether.core.model.Stream
import app.aether.core.model.StreamPurpose
import app.aether.core.model.Track
import app.aether.player.PlaybackConnection
import app.aether.core.data.EqualiserStore
import app.aether.core.model.EqProfile
import app.aether.core.data.PlaylistSnapshots
import app.aether.player.PlaybackEnvironment
import app.aether.player.Station
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import app.aether.sources.youtube.YouTubeSource
import app.aether.sources.youtube.YouTubeStreamResolver
import app.aether.ui.common.Catalog
import app.aether.ytmusic.YouTubeMusic
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath
import java.util.Locale
import java.util.concurrent.TimeUnit
import app.aether.automix.LoopMix
import app.aether.core.lyrics.FileLyricsCache
import app.aether.core.lyrics.Lyrics
import app.aether.core.lyrics.LrclibProvider
import app.aether.core.lyrics.LyricsHttp
import app.aether.core.lyrics.LyricsRepository
import app.aether.core.lyrics.LyricsChain
import app.aether.core.lyrics.LyricsRequest
import app.aether.core.lyrics.LyricsResult
import app.aether.core.lyrics.LrcWriter
import app.aether.core.lyrics.LyricsProvider
import app.aether.core.lyrics.LrcRed
import app.aether.core.lyrics.BiniLyrics
import app.aether.core.lyrics.BetterLyrics
import app.aether.core.lyrics.LyricsPlus
import app.aether.core.lyrics.Unison
import app.aether.core.lyrics.KuGou
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import app.aether.player.Downloads
import app.aether.player.PlayerCaches
import app.aether.ui.FilmCache
import app.aether.sources.local.LocalSource
import app.aether.core.data.Account
import app.aether.ytmusic.WebSession
import app.aether.sources.addon.AddonSource
import app.aether.core.model.AlbumArtProvider
import app.aether.core.model.ArtistArtProvider
import app.aether.sources.apple.AppleArt
import app.aether.sources.apple.ArtHttp
import kotlinx.coroutines.launch
import app.aether.update.UpdateCenter
import app.aether.transfer.Transfer

/** Everything the app is made of, built once. Screens reach it through `LocalContainer`. */
class Container(private val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    val settings = Settings(app)
    val equaliser = EqualiserStore(app, scope)
    val database = AetherDatabase.open(app)
    val library = Library(database)
    val queueStore = DatabaseQueueStore(database)

    /** The listener's YouTube Music session, if they've signed in (sealed with the Keystore). */
    val account = Account(app)

    /** The listener's Spotify web session (`sp_dc`), if they've signed in (sealed with the Keystore). */
    val spotifyAccount = SpotifyAccount(app)
    val spotifyToken = SpotifyToken(app, spotifyAccount, http)
    val spotifyLibrary = SpotifyLibrary(
        http = http,
        tokensProvider = spotifyToken::tokens,
        onUnauthorized = spotifyToken::invalidate,
    )

    private val language = { Locale.getDefault().language.ifBlank { "en" } }
    private val region = { Locale.getDefault().country.takeIf { it.length == 2 } ?: "US" }
    val youtube = YouTubeSource(
        YouTubeMusic(language = language, region = region, session = { account.cookies.value?.let(WebSession::parse) }),
        YouTubeStreamResolver(http, region),
    )
    // Kept songs written out to the Music folder are AETHER's own: listed under Kept, not twice.
    val local = LocalSource(app) { uri -> downloads.files.isKept(uri) }
    val sources = SourceManager(listOf(youtube, local), primaryId = youtube.id)
    val catalog = Catalog()

    /** What each catalogue playlist holds, as last seen, for its kept songs to be found offline. */
    val snapshots = PlaylistSnapshots(app)

    /** Whether the phone can reach the internet now. */
    val online = Online(app)
    val accountPlaylists by lazy { AccountPlaylists(app, scope, account, sources, library, online, linked = { playlistSync.linkedRemotes() }) }

    /** Playlists and Liked songs kept in step with the listener's YouTube Music account, each while its sync key is on. */
    val playlistSync by lazy { PlaylistSync(app, scope, account, sources, library, online) }
    val playback = PlaybackConnection(app, scope)

    /**
     * Songs kept on the phone to play offline, each a file in the listener's Music folder with its
     * words and cover in its tags (the words only when timed lyrics are on, the cover as the source has it).
     */
    val downloads = Downloads(
        app,
        scope,
        lyricsOf = { t ->
            // A video is kept without words, as it plays without them.
            if (t.isVideo) null else {
                val answer = lyrics.lyrics(LyricsRequest(t.id.toString(), t.title, t.artistLine, t.album?.title, t.durationMs))
                (answer as? LyricsResult.Found)?.lyrics?.let(LrcWriter::write)
            }
        },
        coverOf = { t ->
            // Asked once, a moment's blip would leave the file without its cover for good: the full size
            // twice more after a pause, then a smaller one.
            val tries = listOfNotNull(t.artwork.url(1200), t.artwork.url(1200), t.artwork.url(1200), t.artwork.url(600))
            withContext(Dispatchers.IO) {
                var cover: ByteArray? = null
                for ((i, url) in tries.withIndex()) {
                    if (i > 0) kotlinx.coroutines.delay(1_500L * i)
                    cover = runCatching { http.newCall(Request.Builder().url(url).header("User-Agent", UserAgent).build()).await().use { r -> if (r.isSuccessful) r.body?.bytes()?.takeIf { it.isNotEmpty() && it.size < 4 * 1024 * 1024 } else null } }.getOrNull()
                    if (cover != null) break
                }
                cover
            }
        },
    ).also { it.start() }

    /** Lyrics already on the phone: a song's .lrc, the words in its file, a kept song's own. */
    val localLyrics = LocalLyrics(app, local, settings) { id -> downloads.keptFile(id) }

    /** Kept playlists and albums go on being kept: what's added to them later comes down on Wi-Fi. */
    val keepSync = KeepSync(app, scope, sources, library, downloads, settings).also { it.start() }

    /** AETHER's own updates, from its GitHub releases (PODIUM's update check), off the main thread. */
    val updates: UpdateCenter = UpdateCenter.of(app, CoroutineScope(SupervisorJob() + Dispatchers.IO))

    /** Playlists in and out: files, public playlists' links, AETHER's own file (core:transfer). */
    val transfer by lazy { Transfer(app, scope, library, sources, local, http, online) { updates.version } }

    /** Whether a lossless-capable output is connected, for addons that ask for one (BitChord's test). */
    val losslessOutput = LosslessOutput.also { it.init(app) }

    private class CachedCandidates(val items: List<Station.RecommendationCandidate>, val atMs: Long)
    private val stationCandidateCache = ConcurrentHashMap<String, CachedCandidates>()

    /** Collects YTM Up Next and Related tracks with session caching and fast timeouts for station playback. */
    suspend fun stationCandidates(track: Track): List<Station.RecommendationCandidate> {
        val cacheKey = track.id.value
        stationCandidateCache[cacheKey]?.takeIf { System.currentTimeMillis() - it.atMs < 10 * 60_000L }?.let {
            return it.items
        }
        val source = sources.of(track.id) ?: return emptyList()
        val next = source.upNext(track.copy(context = null)) as? Outcome.Ok ?: return emptyList()
        val upNextTracks = next.value.tracks.filter { it.id != track.id }
        val relatedDest = next.value.related
        val relatedTracks = if (relatedDest != null) {
            withTimeoutOrNull(900L) {
                (source.related(relatedDest) as? Outcome.Ok)?.value
                    ?.flatMap { section -> section.items.filterIsInstance<Track>() }
                    ?.filter { it.id != track.id }
            }.orEmpty()
        } else {
            emptyList()
        }
        val combined = upNextTracks.mapIndexed { idx, t ->
            Station.RecommendationCandidate(track = t, fromUpNext = true, similarityRank = idx)
        } + relatedTracks.mapIndexed { idx, t ->
            Station.RecommendationCandidate(track = t, fromUpNext = false, fromRelated = true, similarityRank = idx)
        }
        if (combined.isNotEmpty()) {
            if (stationCandidateCache.size > 64) stationCandidateCache.clear()
            stationCandidateCache[cacheKey] = CachedCandidates(combined, System.currentTimeMillis())
        }
        return combined
    }

    suspend fun fetchTasteHints(): Station.TasteHints {
        val liked = runCatching { library.liked.first().take(40) }.getOrDefault(emptyList())
        val recent = runCatching { library.recent(20).first() }.getOrDefault(emptyList())
        return Station.TasteHints(
            likedIds = liked.map { it.id }.toSet(),
            likedArtists = liked.flatMap { t -> t.artists.map { it.name } }.toSet(),
            recentArtists = recent.flatMap { t -> t.artists.map { it.name } }.toSet(),
        )
    }

    /** Connects [address] as one of the listener's sources: the addon, or why not. */
    suspend fun connectAddon(address: String) =
        AddonSource.connect(address, http, { settings.addonChoices(address) }, { losslessOutput.capable })

    private val reconnecting = kotlinx.coroutines.sync.Mutex()

    /**
     * Every saved source not yet connected, asked again. At launch the phone may not be online yet, or
     * an addon's server may be waking: one that doesn't answer then is asked when the connection comes
     * back and every two minutes after, never left out for the rest of the session.
     */
    fun reconnectAddons() {
        scope.launch(Dispatchers.IO) {
            if (!reconnecting.tryLock()) return@launch
            try {
                settings.addons.value.filter { sources.of(AddonSource.idFor(it)) == null }.forEach { address ->
                    (connectAddon(address) as? Outcome.Ok)?.value?.let(sources::register)
                }
            } finally {
                reconnecting.unlock()
            }
        }
    }

    init {
        // The listener's own sources, reconnected by their addresses, and again until each answers.
        reconnectAddons()
        scope.launch { online.now.collect { up -> if (up) reconnectAddons() } }
        scope.launch {
            while (true) {
                kotlinx.coroutines.delay(120_000)
                if (online.now.value && settings.addons.value.any { sources.of(AddonSource.idFor(it)) == null }) reconnectAddons()
            }
        }
    }

    private val appleArt = AppleArt(
        ArtHttp { url ->
            withContext(Dispatchers.IO) {
                http.newCall(Request.Builder().url(url).header("User-Agent", UserAgent).build()).execute().use {
                    if (it.isSuccessful) it.body?.string() else null
                }
            }
        },
        File(app.cacheDir, "artist-art"),
    )

    /** An artist's portrait, lettering and film, kept on the phone; asked only with the listener's consent (the page checks). */
    val artistArt: ArtistArtProvider = appleArt

    /** An album's film and the lettering of who made it, on the same terms. */
    val albumArt: AlbumArtProvider = appleArt

    private val canvasWeb = object : CanvasWebClient {
        override suspend fun get(url: String, headers: Map<String, String>): CanvasWebReply = try {
            val req = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
            withContext(Dispatchers.IO) {
                http.newCall(req).await().use { r ->
                    CanvasWebReply(r.code, if (r.isSuccessful) r.body?.string() else null)
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            CanvasWebReply(-1, null)
        }

        override suspend fun postJson(url: String, body: String, headers: Map<String, String>): CanvasWebReply = try {
            val req = Request.Builder()
                .url(url)
                .post(body.toRequestBody("application/json".toMediaType()))
                .apply { headers.forEach { (k, v) -> header(k, v) } }
                .build()
            withContext(Dispatchers.IO) {
                http.newCall(req).await().use { r ->
                    CanvasWebReply(r.code, if (r.isSuccessful) r.body?.string() else null)
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            CanvasWebReply(-1, null)
        }

        override suspend fun postProto(url: String, body: ByteArray, headers: Map<String, String>): ByteArray? = try {
            val req = Request.Builder()
                .url(url)
                .post(body.toRequestBody("application/protobuf".toMediaType()))
                .apply { headers.forEach { (k, v) -> header(k, v) } }
                .build()
            withContext(Dispatchers.IO) {
                http.newCall(req).await().use { r ->
                    if (r.isSuccessful) r.body?.bytes() else null
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /**
     * A song's moving cover: Apple Music motion artwork, Spotify Canvas (when signed in), Tidal
     * looping video covers, and the community's index.
     */
    val canvases: CanvasProvider = CanvasChain(
        appleCached = appleArt::cachedSongFilm,
        apple = appleArt::findSongFilm,
        community = CommunityCanvas(CanvasHttp { url -> canvasWeb.get(url, mapOf("User-Agent" to UserAgent)).body }),
        tidal = TidalCanvas(canvasWeb, region),
        spotify = SpotifyCanvas(canvasWeb, tokens = spotifyToken::tokens),
        spotifyEnabled = { settings.spotifyCanvas.value },
        preferSpotify = { settings.prioritizeSpotifyCanvas.value },
        spotifyReady = { spotifyAccount.cookies.value != null },
    )

    /** Lyrics libraries are asked quickly: words that come after the second chorus are no use to anyone. */
    private val lyricsHttp: LyricsHttp = object : LyricsHttp {
        private val client = http.newBuilder().callTimeout(6, TimeUnit.SECONDS).connectTimeout(4, TimeUnit.SECONDS).build()
        override suspend fun get(url: String): Pair<Int, String> = reply(url).let { it.code to it.body }
        override suspend fun reply(url: String): LyricsHttp.Reply {
            val request = Request.Builder().url(url).header("User-Agent", UserAgent).header("Accept", "application/json, text/xml, */*").build()
            // Lyrics are asked from the screen: the answer is read on the I/O threads, not the main one.
            return withContext(Dispatchers.IO) {
                client.newCall(request).await().use { r ->
                    LyricsHttp.Reply(r.code, r.body?.string().orEmpty(), r.header("Retry-After")?.toLongOrNull())
                }
            }
        }
    }

    private val lrclib = LrclibProvider(lyricsHttp)

    /**
     * The lyrics libraries, as BitChord and LastWave ask them: those that time words first (Apple's
     * timings through lrc.red, BiniLyrics and BetterLyrics, then LyricsPlus and Unison), then those
     * that time lines (LRCLIB, KuGou). All are asked at once and the best answer kept.
     */
    private val libraries: List<LyricsProvider> = listOf(
        LrcRed(lyricsHttp),
        BiniLyrics(lyricsHttp),
        BetterLyrics(lyricsHttp),
        LyricsPlus(lyricsHttp),
        Unison(lyricsHttp),
        lrclib,
        KuGou(lyricsHttp),
    )

    /**
     * Timed lyrics from the libraries above (PODIUM's lyrics layer, BitChord's sources), cached on the
     * phone, asked only with the listener's consent and only of the libraries they leave on.
     */
    val lyrics = LyricsRepository(
        provider = LyricsChain({ libraries.filter { it.id !in settings.lyricsSourcesOff.value } }),
        cache = FileLyricsCache(File(app.cacheDir, "lyrics")),
        consent = { settings.timedLyrics.value },
    )

    /** Every library, in the order it's preferred, for Settings. */
    val lyricsLibraries: List<LyricsProvider> get() = libraries

    /** Bytes currently held across all regenerable caches (excluding user data and kept songs). */
    suspend fun cacheSizeBytes(): Long = withContext(Dispatchers.IO) {
        directorySize(app.cacheDir) + PlayerCaches.legacyAnalysisBytes(app)
    }

    /** Clears all regenerable caches and tidies orphaned database rows; keeps likes, playlists, accounts, and kept songs intact. */
    suspend fun clearCaches() {
        withContext(Dispatchers.IO) {
            val loader = SingletonImageLoader.get(app)
            loader.memoryCache?.clear()
            loader.diskCache?.clear()
            FilmCache.clear(app)
            PlayerCaches.clearAutomixAudio(app)
            PlayerCaches.clearAnalysisCache(app)
            lyrics.clear()
            appleArt.clearCache()
            updates.clearDownloadsIfIdle()
            stationCandidateCache.clear()
            File(app.cacheDir, "shared").takeIf { it.exists() }?.listFiles()?.forEach { it.deleteRecursively() }
            app.cacheDir.listFiles { f -> f.isFile && f.name.startsWith("import-") && f.name.endsWith(".zip") }?.forEach { it.delete() }
            library.optimizeStorage()
        }
    }

    private fun directorySize(root: File): Long {
        if (!root.exists()) return 0L
        if (root.isFile) return root.length()
        var total = 0L
        root.listFiles()?.forEach { child ->
            total += if (child.isDirectory) directorySize(child) else child.length()
        }
        return total
    }
}

class AetherApp : Application(), PlaybackEnvironment, SingletonImageLoader.Factory {
    lateinit var container: Container
        private set

    override fun onCreate() {
        super.onCreate()
        CrashNote.keep(this)
        container = Container(this)
        keepCoversOffline()
        container.playlistSync.start()
        container.accountPlaylists.start()
        // Casting: the TVs on this Wi-Fi can be listed from the first screen, and AETHER's own receiver is
        // kept told what's playing.
        app.aether.player.cast.CastController.ensureStarted(this)
        app.aether.cast.CastStage(this, container).start(container.scope)
        container.scope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(4_000)
            PlayerCaches.pruneLegacyAnalysis(this@AetherApp)
            container.library.optimizeStorage()
        }
    }

    /**
     * A kept song plays without a connection, so its cover must show without one too: each kept song's
     * cover, at every size the catalogue gives, is fetched into the image cache once as it's kept.
     */
    private fun keepCoversOffline() {
        val fetched = HashSet<String>()
        container.scope.launch {
            container.downloads.entries.collect { entries ->
                val loader = coil3.SingletonImageLoader.get(this@AetherApp)
                entries.values.filter { it.status == app.aether.player.Downloads.Status.Kept }
                    .flatMap { e -> e.track.artwork.sizes.map { it.url } }
                    .filter { it.startsWith("http") && fetched.add(it) }
                    .forEach { url ->
                        loader.enqueue(
                            coil3.request.ImageRequest.Builder(this@AetherApp).data(url)
                                .memoryCachePolicy(coil3.request.CachePolicy.DISABLED).build(),
                        )
                    }
            }
        }
    }

    // --- The engine's needs ---

    override suspend fun stream(id: MediaId, purpose: StreamPurpose, track: Track?): Outcome<Stream> =
        container.sources.stream(id, container.settings.efficient.value, purpose, track)
    override fun invalidate(id: MediaId) = container.sources.invalidate(id)
    override fun keptFile(id: MediaId): android.net.Uri? = container.downloads.keptFile(id)
    override fun knownTrack(id: MediaId): Track? = container.downloads.entries.value[id]?.track?.takeIf { it.title.isNotBlank() }
    override val queueStore: QueueStore get() = container.queueStore
    override val recorder: PlayRecorder get() = container.library
    override val http: OkHttpClient get() = container.http
    override val equaliser: StateFlow<EqProfile?> get() = container.equaliser.shaping
    override val automix: StateFlow<Boolean> get() = container.settings.automix
    override val crossfadeSeconds: StateFlow<Int> get() = container.settings.crossfade
    override val replayGain: StateFlow<Int> get() = container.settings.replayGain
    override val volumeLevel: StateFlow<Int> get() = container.settings.volumeLevel
    override val bitPerfect: StateFlow<Boolean> get() = container.settings.bitPerfect
    override suspend fun suggestionsAfter(track: Track): List<Track> =
        recommendationCandidatesAfter(track).map { it.track }.distinctBy { it.id }

    override suspend fun recommendationCandidatesAfter(track: Track): List<Station.RecommendationCandidate> =
        container.stationCandidates(track)

    override suspend fun tasteHints(): Station.TasteHints =
        container.fetchTasteHints()

    override val lateCopies: kotlinx.coroutines.flow.Flow<MediaId> get() = container.sources.lateCopies
    override fun lateCopy(id: MediaId): Stream? = container.sources.lateCopy(id)
    override fun hearingCopy(id: MediaId, hearing: Boolean) = if (hearing) container.sources.hearing(id) else container.sources.notHearing(id)
    override fun adoptCopy(id: MediaId): Boolean = container.sources.adopt(id)
    override fun dropLateCopy(id: MediaId) = container.sources.dropLate(id)

    override suspend fun syncedLyrics(track: Track): List<LoopMix.Line>? {
        if (track.isVideo) return null
        val local = runCatching { container.localLyrics.of(track)?.lyrics }.getOrNull()
        val fetched = local ?: withTimeoutOrNull(2_500L) {
            (container.lyrics.lyrics(
                LyricsRequest(track.id.toString(), track.title, track.artistLine, track.album?.title, track.durationMs),
            ) as? LyricsResult.Found)?.lyrics
        }
        val synced = (fetched as? Lyrics.Synced)?.takeIf { !it.estimated } ?: return null
        return synced.lines.map { LoopMix.Line(it.startMs, it.sungUntilMs, it.text.isBlank()) }
    }

    override fun widgetsChanged() = app.aether.widget.MediaWidget.refresh(this)

    override fun sessionActivity(): PendingIntent? = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    // --- Artwork ---

    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(OkHttpNetworkFetcherFactory(callFactory = { container.http }))
            add(AudioArtFetcher.Factory(context))
        }
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.20).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("artwork").toOkioPath()).maxSizeBytes(64L * 1024 * 1024).build() }
        .crossfade(320)
        .build()
}
