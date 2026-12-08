@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.aether.ui.home

import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.rememberUpdatedState
import app.aether.ui.player.DispersionField
import app.aether.ui.player.DispersionFieldLayer
import app.aether.ui.player.buildBitmapDispersionField
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import app.aether.core.designsystem.art.DotMorphLayer
import app.aether.core.designsystem.art.DotMorph
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.onSizeChanged
import android.os.Build
import android.util.Log
import android.content.Context
import kotlinx.coroutines.delay
import app.aether.core.designsystem.art.Pictures
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import app.aether.ui.common.rememberPageListState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.art.ArtTreatment
import app.aether.core.designsystem.art.TreatedArtwork
import app.aether.core.designsystem.art.edgeRefraction
import app.aether.core.designsystem.art.gentleEdgeRefraction
import app.aether.core.designsystem.component.FolderCard
import app.aether.core.designsystem.component.FolderFile
import app.aether.core.designsystem.component.GlassPill
import app.aether.core.designsystem.component.Strapline
import app.aether.core.designsystem.component.LightCross
import app.aether.core.designsystem.component.Loading
import app.aether.core.designsystem.component.Notice
import app.aether.core.designsystem.component.SectionHeading
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.glass.LocalReduceMotion
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Space
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.songCount
import app.aether.core.model.Artwork
import app.aether.core.model.Feed
import app.aether.core.model.FeedFilter
import app.aether.core.model.FeedSection
import app.aether.core.model.Outcome
import app.aether.core.model.PageToken
import app.aether.core.model.SectionStyle
import app.aether.ui.LocalActions
import app.aether.ui.Route
import app.aether.ui.Tab
import app.aether.ui.common.Load
import app.aether.ui.common.LocalContainer
import app.aether.ui.common.SectionBlock
import app.aether.ui.common.rememberLoad
import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import app.aether.ui.LocalArrival
import app.aether.ui.LocalRoomsHidden
import app.aether.ui.LocalPageSettled
import app.aether.core.designsystem.theme.FluidSpring
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.withTimeoutOrNull
import app.aether.ui.common.Colophon
import app.aether.ui.common.DockClearance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import app.aether.R
import app.aether.core.designsystem.theme.Motion
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.ui.platform.LocalWindowInfo
import app.aether.ui.DockHeight
import app.aether.ui.FolderLink
import app.aether.ui.FolderPreview
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.layout.layout
import app.aether.core.designsystem.theme.retained
import app.aether.core.designsystem.theme.separate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.size

/** Iconic full-colour song & album posters cycled behind Listen, paired with live library & feed covers. */
internal val HeroCuratedPosterUrls = listOf(
    "https://is1-ssl.mzstatic.com/image/thumb/Music115/v4/e2/61/f8/e261f8c1-73db-9a7a-c89e-1068f19970e0/16UMGIM67863.rgb.jpg/900x900bb.jpg", // Starboy — The Weeknd
    "https://is1-ssl.mzstatic.com/image/thumb/Music122/v4/f7/48/1b/f7481be7-f879-64de-fccb-9a464aa7506f/190394310509_cover.jpg/900x900bb.jpg", // Who Really Cares — TV Girl
    "https://is1-ssl.mzstatic.com/image/thumb/Music115/v4/32/4f/fd/324ffda2-9e51-8f6a-0c2d-c6fd2b41ac55/074643811224.jpg/900x900bb.jpg", // Thriller — Michael Jackson
    "https://is1-ssl.mzstatic.com/image/thumb/Music124/v4/b3/b5/d9/b3b5d986-7f6d-a860-b8aa-769e1eef1a92/8902894356299_cover.jpg/900x900bb.jpg", // Desi Kalakaar — Yo Yo Honey Singh
    "https://is1-ssl.mzstatic.com/image/thumb/Music125/v4/6f/bc/e6/6fbce6c4-c38c-72d8-4fd0-66cfff32f679/20UMGIM12176.rgb.jpg/900x900bb.jpg", // After Hours — The Weeknd
    "https://is1-ssl.mzstatic.com/image/thumb/Music112/v4/2e/88/88/2e8888ad-a0cf-eece-70a7-1ff81377a3ab/24UMGIM00198.rgb.jpg/900x900bb.jpg", // eternal sunshine — Ariana Grande
    "https://is1-ssl.mzstatic.com/image/thumb/Music115/v4/a8/2e/b4/a82eb490-f30a-a321-461a-0383c88fec95/15UMGIM23316.rgb.jpg/900x900bb.jpg", // Currents — Tame Impala
    "https://is1-ssl.mzstatic.com/image/thumb/Music124/v4/d2/53/62/d2536245-b94c-b3fd-7168-9512f655f6d4/00602527899091.rgb.jpg/900x900bb.jpg", // Take Care — Drake
    "https://is1-ssl.mzstatic.com/image/thumb/Music126/v4/2f/22/a9/2f22a9a6-5af1-5846-a44e-ba016724ed69/21UM1IM58860.rgb.jpg/900x900bb.jpg", // Dawn FM — The Weeknd
    "https://is1-ssl.mzstatic.com/image/thumb/Music122/v4/3d/09/0c/3d090c87-f02b-3c3c-cedf-603cc900082f/888174780955_cover.jpg/900x900bb.jpg", // French Exit — TV Girl
    "https://is1-ssl.mzstatic.com/image/thumb/Music211/v4/d5/5f/28/d55f28f4-610c-ee81-dc16-a01cda46bbc4/886443546264.jpg/900x900bb.jpg", // Bad — Michael Jackson
    "https://is1-ssl.mzstatic.com/image/thumb/Music71/v4/81/0b/a4/810ba47e-952c-8818-ad3c-9899b4928cd4/8902894354943_cover.jpg/900x900bb.jpg", // Blue Eyes — Yo Yo Honey Singh
    "https://is1-ssl.mzstatic.com/image/thumb/Music115/v4/bb/69/07/bb6907de-8ad4-970b-3311-121320e1bf9c/19UMGIM03691.rgb.jpg/900x900bb.jpg", // thank u, next — Ariana Grande
    "https://is1-ssl.mzstatic.com/image/thumb/Music211/v4/92/9f/69/929f69f1-9977-3a44-d674-11f70c852d1b/24UMGIM36186.rgb.jpg/900x900bb.jpg", // HIT ME HARD AND SOFT — Billie Eilish
    "https://is1-ssl.mzstatic.com/image/thumb/Music115/v4/e8/43/5f/e8435ffa-b6b9-b171-40ab-4ff3959ab661/886443919266.jpg/900x900bb.jpg", // Random Access Memories — Daft Punk
    "https://is1-ssl.mzstatic.com/image/thumb/Music115/v4/95/f5/87/95f587f7-21c3-d5f9-d81a-4350f9caa020/16UMGIM27643.rgb.jpg/900x900bb.jpg", // Views — Drake
    "https://is1-ssl.mzstatic.com/image/thumb/Music125/v4/e7/49/8f/e7498f65-df8f-bead-d6e3-2a8d4d642a79/886447235317.jpg/900x900bb.jpg", // ASTROWORLD — Travis Scott
    "https://is1-ssl.mzstatic.com/image/thumb/Music115/v4/bb/45/68/bb4568f3-68cd-619d-fbcb-4e179916545d/BlondCover-Final.jpg/900x900bb.jpg", // Blonde — Frank Ocean
    "https://is1-ssl.mzstatic.com/image/thumb/Music122/v4/62/93/13/6293132e-20ff-67ab-3d1f-96bb6797a6ba/196589564955.jpg/900x900bb.jpg", // SOS — SZA
    "https://is1-ssl.mzstatic.com/image/thumb/Music211/v4/49/9b/6e/499b6e2d-648f-1a4e-31b8-fb7f06a8123c/25UMGIM09490.rgb.jpg/900x900bb.jpg", // Hurry Up Tomorrow — The Weeknd
)

internal fun heroPostersForHome(
    recentArtworks: List<Artwork>,
    playlistArtworks: List<Artwork>,
    feedArtworks: List<Artwork>,
    curatedUrls: List<String> = HeroCuratedPosterUrls,
    limit: Int = 36,
): List<Artwork> {
    val seen = HashSet<String>()
    val out = ArrayList<Artwork>(limit)
    fun addIfNew(art: Artwork) {
        if (out.size >= limit) return
        val u = art.url(1080) ?: return
        if (u.isNotBlank() && seen.add(u)) out += art
    }
    // Keep index 0 deterministic across launch before async library/feed updates arrive.
    curatedUrls.firstOrNull()?.let { addIfNew(Artwork.single(it, 900, 900)) }
    val dynamic = (recentArtworks + playlistArtworks + feedArtworks)
        .filter { !it.isEmpty && !it.url(1080).isNullOrBlank() }
    val curatedRest = curatedUrls.drop(1).map { Artwork.single(it, 900, 900) }
    var d = 0
    var c = 0
    while (out.size < limit && (d < dynamic.size || c < curatedRest.size)) {
        if (c < curatedRest.size) addIfNew(curatedRest[c++])
        if (d < dynamic.size) addIfNew(dynamic[d++])
    }
    return out
}

/** How long each hero poster stays resting before morphing to the next. */
private const val PosterHoldMs = 6_200L

/** How long Listen must have been perfectly still before a poster changes. */
private const val StillBeforeChangeMs = 1_500L

/** How long it must be still again before an interrupted morph carries on. */
private const val StillBeforeResumeMs = 900L

/** The dots have all landed by 0.94 of this; it has a long, slow end, in which one print becomes the other. */
private val Reassembles = FluidSpring(3.6f, 1f)
private val Crossfades = FluidSpring(1.7f, 1f)

/** 0 to 1 along [spring], [seconds] into it; null once it has come to rest. */
private fun FluidSpring.progressAt(seconds: Float, rest: Float): Float? {
    val (offset, velocity) = solve(-1f, 0f, seconds)
    if (kotlin.math.abs(offset) < rest && kotlin.math.abs(velocity) < rest * 8f) return null
    return (1f + offset).coerceIn(0f, 1f)
}

private fun ramp(x: Float, from: Float, to: Float) = ((x - from) / (to - from)).coerceIn(0f, 1f)

private class HeroMorph(
    val gpu: DotMorph? = null,
    val fallback: DispersionField? = null,
)

/** Full-colour halftone particle morph between two hero song/album posters. */
private suspend fun buildHeroMorph(
    context: Context,
    from: Artwork,
    to: Artwork,
    box: IntSize,
    density: Float,
): HeroMorph? = runCatching {
    val a = Pictures.bitmap(context, from.url(1080), 1080) ?: return@runCatching null
    val b = Pictures.bitmap(context, to.url(1080), 1080) ?: return@runCatching null
    withContext(Dispatchers.Default) {
        val gpu = if (Build.VERSION.SDK_INT >= 34) {
            runCatching {
                DotMorph.build(a, b, box.width, box.height, HeroPrint.dotDp * density, HeroPrint.angle, HeroPrint.contrast, density, colour = true)
            }.getOrNull()
        } else {
            null
        }
        val fallback = if (gpu == null) {
            buildBitmapDispersionField(a, b, box.width, box.height, density, colour = true)
        } else {
            null
        }
        if (gpu == null && fallback == null) null else HeroMorph(gpu, fallback)
    }
}.onFailure { Log.w("Melodrift", "Hero dot morph unavailable", it) }.getOrNull()

private val HeroPrint = ArtTreatment.Halftone(dotDp = 2.4f, angle = 0.6f, contrast = 1.25f, colour = true)

/** What Home has loaded past its first page, and the first page it continues ([anchor], its first section's name). */
private class HomeMore(val anchor: String?, val sections: List<FeedSection>, val next: PageToken?)

private fun sectionKey(section: FeedSection): String = "s:${section.title}:${section.items.firstOrNull()?.title}"

/** Listen: the day's music, as an editorial front page. */
@Composable
fun HomeScreen() {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val source = container.sources.primary
    var filterTitle by rememberSaveable { mutableStateOf<String?>(null) }
    var filters by remember { mutableStateOf(container.catalog.peek<List<FeedFilter>>("home:filters").orEmpty()) }
    val filter = filters.firstOrNull { it.title == filterTitle }
    val key = "home:${filterTitle ?: ""}"
    val (load, retry) = rememberLoad(key) { if (filter == null) source.home() else source.filter(filter) }
    // The rest of the page, loaded further down: its sections and where to continue, kept with the
    // catalogue as one thing, so coming back to Home finds the page as long as it was. (They were
    // kept as three separate entries; when the catalogue let one go and not the others, Home came
    // back with only its first few sections and never asked for the rest.)
    var more by remember(key) { mutableStateOf(container.catalog.peek<HomeMore>("$key:more")) }
    val recent by container.library.recent(12).collectAsStateWithLifecycle(emptyList())
    val playlists by container.library.playlistsWithPreview().collectAsStateWithLifecycle(emptyList())

    val feed = (load as? Load.Ready<Feed>)?.value
    LaunchedEffect(feed) {
        if (feed == null) return@LaunchedEffect
        val anchor = feed.sections.firstOrNull()?.title
        // A fresh first page (or a different one) continues from its own token.
        if (more?.anchor != anchor) {
            more = HomeMore(anchor, emptyList(), feed.next).also { container.catalog.put("$key:more", it) }
        }
        if (feed.filters.isNotEmpty()) {
            filters = feed.filters
            container.catalog.put("home:filters", feed.filters)
        }
    }

    val list = rememberPageListState()
    // The day's capsule rides with the masthead: Home tells it how far the masthead has scrolled up,
    // and that the masthead is gone once it isn't the first row.
    val arrival = LocalArrival.current
    DisposableEffect(list) {
        arrival.homeScroll = { if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset else null }
        onDispose { arrival.homeScroll = null }
    }
    val heroPosters = remember(recent, playlists, feed) {
        heroPostersForHome(
            recentArtworks = recent.map { it.artwork },
            playlistArtworks = playlists.flatMap { p -> p.preview.map { it.artwork } },
            feedArtworks = feed?.sections?.flatMap { it.items }?.map { it.artwork }.orEmpty(),
        )
    }
    // A finger anywhere on the page, watched without being taken: the posters wait while one is down.
    var touching by remember { mutableStateOf(false) }
    LazyColumn(
        Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    touching = event.changes.any { it.pressed }
                }
            }
        },
        state = list,
        contentPadding = PaddingValues(bottom = 0.dp),
    ) {
        // Full-colour song & album artwork particles across the full-screen Listen hero.
        item(key = "masthead") { Masthead(Modifier.separate(), posters = heroPosters, onScreen = { list.firstVisibleItemIndex == 0 }, scrolling = { touching || list.isScrollInProgress }) }
        // Every row keeps its place in the list even while it's empty (the library's rows arrive a
        // frame after the page), so coming back restores the page exactly where it was left.
        item(key = "filters") {
            // Only the masthead can be above it: once it's scrolled off the top, it rests.
            if (filters.isNotEmpty()) Filters(filters, filterTitle, onScreen = { list.firstVisibleItemIndex <= 1 }) { t -> filterTitle = if (filterTitle == t) null else t }
        }
        // Recently played sits up front right under the masthead so listeners find their music first,
        // even before the network feed settles.
        item(key = "recent") {
            if (filterTitle == null && recent.isNotEmpty()) SectionBlock(FeedSection("Recently played", recent, strapline = "From your listening", style = SectionStyle.CAROUSEL))
        }
        when (load) {
            Load.Loading -> item(key = "loading") { Loading(Modifier.padding(top = 40.dp)) }
            is Load.Failed -> {
                item(key = "failed") { Notice(load.title, load.body, action = "Try again", onAction = retry) }
                item(key = "phone") { if (filterTitle == null) app.aether.ui.library.OfflineShelves() }
            }
            is Load.Ready -> {
                item(key = "yours") {
                    if (filterTitle == null && playlists.isNotEmpty()) Column(Modifier.separate().fillMaxWidth().padding(top = 52.dp)) {
                        SectionHeading("Your playlists", strapline = "Kept by you", onMore = { actions.nav.select(Tab.Library) })
                        Spacer(Modifier.height(18.dp))
                        val rowState = rememberLazyListState()
                        LazyRow(
                            state = rowState,
                            modifier = Modifier.fillMaxWidth().gentleEdgeRefraction(rowState),
                            contentPadding = PaddingValues(horizontal = Space.edge, vertical = 22.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(playlists, key = { it.id }) { p ->
                                FolderLink(
                                    FolderPreview("folder:local:${p.id}", p.title, songCount(p.count), p.preview.firstOrNull()?.artwork ?: Artwork.None, p.preview.map { FolderFile(it.title, it.artwork) }),
                                    Route.LocalPlaylist(p.id),
                                )
                            }
                        }
                    }
                }
                // A section the continuation repeats is shown once (and can't break the list's keys).
                val sections = (load.value.sections + more?.sections.orEmpty()).distinctBy(::sectionKey)
                items(sections, key = ::sectionKey) { SectionBlock(it) }
                // Local device & kept shelves sit at the end of Listen after discovery shelves.
                item(key = "phone") { if (filterTitle == null) app.aether.ui.library.OfflineShelves() }
                item(key = "tail") {
                    val m = more
                    val token = m?.next
                    if (m == null || token != null) {
                        if (m != null && token != null) LaunchedEffect(token) {
                            // A filtered page continues the same way as Home itself.
                            val r = source.homeMore(token)
                            val after = if (r is Outcome.Ok) HomeMore(m.anchor, m.sections + r.value.sections, r.value.next) else HomeMore(m.anchor, m.sections, null)
                            more = after
                            container.catalog.put("$key:more", after)
                        }
                        Loading(Modifier.padding(top = 48.dp, bottom = DockClearance))
                    } else {
                        Colophon()
                    }
                }
            }
        }
    }
}

/**
 * The front page's head: full-screen song & album posters printed in full-colour halftone dots,
 * morphing across particle trajectories from track to track behind "Listen". Tap anywhere on the
 * hero artwork to advance immediately to the next poster.
 */
@Composable
private fun Masthead(
    modifier: Modifier = Modifier,
    posters: List<Artwork>,
    onScreen: () -> Boolean,
    scrolling: () -> Boolean,
) {
    val reduce = LocalReduceMotion.current
    val context = LocalContext.current
    val currentPosters by rememberUpdatedState(posters)
    val offlineStatue = remember { Artwork.single("android.resource://${context.packageName}/${R.drawable.art_statue}", 493, 740) }
    var activeArt by remember { mutableStateOf(posters.firstOrNull() ?: offlineStatue) }
    var comingArt by remember { mutableStateOf<Artwork?>(null) }
    var cursor by rememberSaveable { mutableIntStateOf(0) }
    var tapEpoch by remember { mutableIntStateOf(0) }
    var useOfflineFallback by remember { mutableStateOf(false) }
    var morph by remember { mutableStateOf<HeroMorph?>(null) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val change = remember { mutableFloatStateOf(0f) }
    val roomsHidden = LocalRoomsHidden.current
    val settled = LocalPageSettled.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val resumed by lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val density = LocalDensity.current.density
    // Seen: on show, the app in front. Still: seen, and nothing on the screen moving.
    val seen = { onScreen() && !roomsHidden() && resumed.isAtLeast(Lifecycle.State.RESUMED) && box != IntSize.Zero }
    val still = { seen() && settled() && !scrolling() }
    if (!reduce) LaunchedEffect(Unit) {
        // Warm initial artwork cleanly; fall back to bundled art only if offline with empty disk cache.
        val firstUrl = currentPosters.firstOrNull()?.url(1080)
        if (firstUrl != null && Pictures.bitmap(context, firstUrl, 1080) == null) {
            val reachable = currentPosters.drop(1).take(5).firstOrNull { a ->
                a.url(1080)?.let { u -> Pictures.bitmap(context, u, 1080) != null } == true
            }
            if (reachable != null) {
                activeArt = reachable
            } else {
                useOfflineFallback = true
            }
        }
        while (true) {
            var held = 0L
            val startTap = tapEpoch
            while (held < PosterHoldMs && tapEpoch == startTap) {
                snapshotFlow { seen() || tapEpoch != startTap }.first { it }
                if (tapEpoch != startTap) break
                val since = SystemClock.uptimeMillis()
                withTimeoutOrNull(PosterHoldMs - held) {
                    snapshotFlow { !seen() || tapEpoch != startTap }.first { it }
                }
                held += SystemClock.uptimeMillis() - since
            }
            val tapped = tapEpoch != startTap
            if (!tapped) stillFor(StillBeforeChangeMs, still)
            val list = currentPosters
            if (list.size < 2) {
                delay(1_000L)
                continue
            }
            val baseIdx = cursor.coerceIn(0, list.lastIndex)
            var nextIdx = -1
            for (step in 1 until list.size) {
                val cand = (baseIdx + step) % list.size
                val candUrl = list[cand].url(1080) ?: continue
                if (candUrl == activeArt.url(1080)) continue
                if (Pictures.bitmap(context, candUrl, 1080) != null) {
                    nextIdx = cand
                    break
                }
            }
            if (nextIdx < 0) {
                if (activeArt.url(1080)?.let { Pictures.bitmap(context, it, 1080) } == null) {
                    useOfflineFallback = true
                }
                delay(3_000L)
                continue
            }
            useOfflineFallback = false
            val fromArt = activeArt
            val toArt = list[nextIdx]
            Pictures.fetch(context, toArt.url(1080), 1080, software = false)
            val built = buildHeroMorph(context, fromArt, toArt, box, density)
            if (!tapped && !still()) stillFor(StillBeforeChangeMs, still)
            val spring = if (built != null) Reassembles else Crossfades
            val rest = if (built != null) 0.0008f else 0.002f
            try {
                change.floatValue = 0f
                comingArt = toArt
                morph = built
                var elapsed = 0f
                var last = -1L
                while (true) {
                    if (!still()) {
                        last = -1L
                        stillFor(StillBeforeResumeMs, still)
                        continue
                    }
                    val now = withFrameNanos { it }
                    if (last >= 0L) elapsed += ((now - last) / 1e9f).coerceAtMost(1f / 30f)
                    last = now
                    change.floatValue = spring.progressAt(elapsed, rest) ?: break
                }
                change.floatValue = 1f
                activeArt = toArt
                cursor = nextIdx
            } finally {
                comingArt = null
                morph = null
                change.floatValue = 0f
            }
        }
    }
    val emerge = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(Unit) { emerge.animateTo(1f, tween(if (reduce) 0 else 2400, easing = Motion.Editorial)) }

    // Fill the entire visible Listen hero above the filter ribbon and dock cleanly.
    val windowSize = LocalWindowInfo.current.containerSize
    val windowDensity = LocalDensity.current
    val windowW = with(windowDensity) { windowSize.width.toDp() }
    val window = with(windowDensity) { windowSize.height.toDp() }
    val isLandscape = windowW > window
    val foot = WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding() + DockHeight + RibbonHeight + 12.dp
    val heroHeight = if (isLandscape) (window - foot).coerceIn(220.dp, 420.dp) else (window - foot).coerceIn(480.dp, 920.dp)
    val shownArt = if (useOfflineFallback) offlineStatue else activeArt
    Box(
        modifier
            .fillMaxWidth()
            .height(heroHeight)
            .onSizeChanged { box = it }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { if (comingArt == null && !reduce) tapEpoch++ },
    ) {
        Box(Modifier.matchParentSize()) {
            key(shownArt) {
                TreatedArtwork(
                    shownArt,
                    HeroPrint,
                    Modifier.fillMaxSize().graphicsLayer {
                        alpha = emerge.value * 0.94f * when {
                            comingArt == null -> 1f
                            morph != null -> 1f - ramp(change.floatValue, 0f, 0.05f)
                            else -> 1f - change.floatValue
                        }
                    },
                    sizeHintPx = 1080,
                )
            }
            comingArt?.let { next ->
                key(next) {
                    TreatedArtwork(
                        next,
                        HeroPrint,
                        Modifier.fillMaxSize().graphicsLayer {
                            alpha = emerge.value * 0.94f * (if (morph != null) ramp(change.floatValue, 0.94f, 1f) else change.floatValue)
                        },
                        sizeHintPx = 1080,
                    )
                }
            }
            morph?.let { heroMorph ->
                val morphAlpha = Modifier.fillMaxSize().graphicsLayer {
                    alpha = 0.94f * ramp(change.floatValue, 0f, 0.05f) * (1f - ramp(change.floatValue, 0.94f, 1f))
                }
                when {
                    Build.VERSION.SDK_INT >= 34 && heroMorph.gpu != null -> {
                        DotMorphLayer(heroMorph.gpu, { change.floatValue }, morphAlpha)
                    }
                    heroMorph.fallback != null -> {
                        DispersionFieldLayer(heroMorph.fallback, { change.floatValue }, morphAlpha)
                    }
                }
            }
            // Gentle top & bottom vignette so chrome and "Listen" read cleanly without dimming the sides.
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.25f), 0.24f to Color.Transparent, 0.78f to Color.Black.copy(alpha = 0.48f), 1f to Color.Black)))
        }

        Txt(
            "Listen",
            Type.Monument.copy(fontSize = Type.Monument.fontSize * 1.35f, lineHeight = Type.Monument.lineHeight * 1.35f),
            align = TextAlign.Center,
            modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = Space.edge).padding(bottom = if (isLandscape) 20.dp else 36.dp),
        )
    }
}

/**
 * Moods and activities as glass capsules, the chosen one lit, on a ribbon that drifts by itself,
 * round and round (the list repeats), slowly enough to read as it passes. A touch stops it at once,
 * and it can be pushed by hand; a moment after you let go, and after any flick has run out, it eases
 * back into its drift, and keeps going for as long as you can see it. It holds still when reduced
 * motion is asked for; scrolled out of sight, under Now Playing or in another room, it asks for no
 * frames at all.
 */
@Composable
private fun Filters(filters: List<FeedFilter>, selected: String?, onScreen: () -> Boolean, onSelect: (String) -> Unit) {
    val count = filters.size
    val state = rememberLazyListState(initialFirstVisibleItemIndex = count * Laps / 2)
    val reduce = LocalReduceMotion.current
    val density = LocalDensity.current
    var touching by remember { mutableStateOf(false) }
    val roomsHidden = LocalRoomsHidden.current
    // Between the list's own steps the ribbon slides as one picture, by fractions of a pixel: the list
    // can only stand on whole pixels, which at this pace came unevenly and read as a stutter. The list
    // is laid out a little wider than the screen and moved only every so often, in step.
    val slide = remember { mutableFloatStateOf(0f) }
    val slack = with(density) { 56.dp.toPx() }
    if (!reduce && count > 1) LaunchedEffect(count) {
        val speed = with(density) { 18.dp.toPx() }
        while (true) {
            // Out of sight it isn't running: not a frame until it can be seen again.
            snapshotFlow { !roomsHidden() && onScreen() }.first { it }
            // Its pace follows a critically damped spring up to speed; a touch stops it outright.
            var pace = 0f
            var resumeAt = 0L
            var then = withFrameNanos { it }
            while (!roomsHidden() && onScreen()) {
                val now = withFrameNanos { it }
                val dt = ((now - then) / 1e9f).coerceIn(0f, 0.05f)
                then = now
                if (touching || state.isScrollInProgress) {
                    pace = 0f
                    resumeAt = now + DriftPauseNanos
                } else if (now >= resumeAt) {
                    pace += (1f - pace) * (1f - kotlin.math.exp(-dt / 0.45f))
                    slide.floatValue += speed * dt * pace
                    if (slide.floatValue >= slack) {
                        // A delta, not a scroll: it never competes with a finger for the list. (A scroll
                        // here lost to the finger with a cancellation, which ended this loop for good:
                        // the ribbon that never moved again once it had been touched.)
                        val whole = slide.floatValue.toInt()
                        state.dispatchRawDelta(whole.toFloat())
                        slide.floatValue -= whole
                    }
                }
            }
        }
    }
    LazyRow(
        state = state,
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(Unit) {
                // Seen before the row itself takes the touch: any finger on the ribbon holds it.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    touching = true
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                    } while (event.changes.any { it.pressed })
                    touching = false
                }
            }
            .edgeRefraction(state, liftFraction = 0.1f)
            .layout { measurable, constraints ->
                val wide = constraints.maxWidth + slack.toInt() + 1
                val placeable = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
                layout(constraints.maxWidth, placeable.height) {
                    placeable.placeWithLayer(0, 0) { translationX = -slide.floatValue }
                }
            },
        contentPadding = PaddingValues(horizontal = Space.edge, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(count * Laps, key = { it }) { i ->
            val f = filters[i % count]
            // Each capsule a picture, so the ribbon's every step is a few quads, and its words slide
            // with it instead of snapping from pixel to pixel against their glass.
            GlassPill(f.title, onClick = { onSelect(f.title) }, lit = f.title == selected, modifier = Modifier.retained())
        }
    }
}

/** How tall the ribbon stands, its capsules and the room left around them. */
private val RibbonHeight = 58.dp

/** How many times the ribbon's list repeats: enough that no one reaches either end. */
private const val Laps = 2000

/** The ribbon waits this long after a touch, or a flick's end, before drifting on. */
private const val DriftPauseNanos = 1_600_000_000L


/** Returns once [still] has held, without a break, for [ms]; a break starts the wait again. */
private suspend fun stillFor(ms: Long, still: () -> Boolean) {
    while (true) {
        snapshotFlow { still() }.first { it }
        val broken = withTimeoutOrNull(ms) { snapshotFlow { still() }.first { !it } }
        if (broken == null) return
    }
}
