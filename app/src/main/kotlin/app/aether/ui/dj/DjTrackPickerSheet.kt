package app.aether.ui.dj

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.automix.HarmonicWheel
import app.aether.core.designsystem.component.GlassPill
import app.aether.core.designsystem.component.GlassSegments
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.GridDots
import app.aether.core.designsystem.component.IconAction
import app.aether.core.designsystem.component.SearchField
import app.aether.core.designsystem.component.Strapline
import app.aether.core.designsystem.component.TrackRow
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Mono
import app.aether.core.designsystem.theme.Space
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.Outcome
import app.aether.core.model.Track
import app.aether.player.Downloads
import app.aether.player.dj.DeckId
import app.aether.player.dj.DeckState
import app.aether.ui.common.LocalContainer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val BadgeMono = TextStyle(
    fontFamily = Mono,
    fontSize = 10.sp,
    lineHeight = 13.sp,
)

/**
 * In-console glass track loader allowing either deck to pick from active Queue, Liked songs,
 * On-Phone/Kept tracks, Playlists, or live Source Search — showing cached BPM & Camelot match tags.
 */
@Composable
fun DjTrackPickerSheet(
    targetDeck: DeckId,
    referenceDeck: DeckState,
    onPick: (Track) -> Unit,
    onClose: () -> Unit,
) {
    val container = LocalContainer.current
    val scope = rememberCoroutineScope()
    val playbackState by container.playback.state.collectAsStateWithLifecycle()
    val liked by container.library.liked.collectAsStateWithLifecycle(emptyList())
    val playlists by container.library.playlists.collectAsStateWithLifecycle(emptyList())
    val localSongs by container.local.songs.collectAsStateWithLifecycle()
    val downloaded by container.downloads.entries.collectAsStateWithLifecycle()

    var tab by remember { mutableIntStateOf(0) }
    var selectedPlaylistId by remember { mutableStateOf<Long?>(null) }
    var playlistTracks by remember { mutableStateOf<List<Track>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<Track>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }

    val refBpm = referenceDeck.effectiveBpm
    val refKey = referenceDeck.key

    // Load tracks inside chosen playlist
    LaunchedEffect(selectedPlaylistId) {
        val pid = selectedPlaylistId
        playlistTracks = if (pid != null) {
            runCatching { container.library.entries(pid).first().map { it.track } }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
    }

    // Debounced live song search across YouTube Music & On-Phone storage
    LaunchedEffect(tab, searchQuery) {
        if (tab != 4) return@LaunchedEffect
        val q = searchQuery.trim()
        if (q.length < 2) {
            searchResults = emptyList()
            searching = false
            return@LaunchedEffect
        }
        searching = true
        delay(320)
        val combined = ArrayList<Track>()
        val localAns = runCatching { container.local.search(q) }.getOrNull()
        if (localAns is Outcome.Ok) {
            combined += localAns.value.items.filterIsInstance<Track>()
        }
        val ytAns = runCatching { container.youtube.searchSongs(q) }.getOrNull()
        if (ytAns is Outcome.Ok) {
            combined += ytAns.value.items
        }
        searchResults = combined.distinctBy { it.id }
        searching = false
    }

    Column(Modifier.fillMaxSize().padding(horizontal = Space.edge, vertical = 10.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Txt("Load Deck ${targetDeck.name}", Type.TitleSmall, upper = true)
                val refHint = if (refBpm > 0.0 || refKey.isNotBlank()) {
                    val b = if (refBpm > 0.0) "${"%.1f".format(refBpm)} BPM" else ""
                    val k = HarmonicWheel.toCamelot(refKey)
                    listOf(b, k).filter { it.isNotBlank() }.joinToString(" · ")
                        .let { "Matching against Deck ${referenceDeck.id.name}: $it" }
                } else {
                    "Queue, library, phone storage or search"
                }
                Txt(refHint, Type.Meta, color = Ink.Grey, maxLines = 1)
            }
            IconAction(Glyph.Close, "Close picker", onClose, size = 18.dp)
        }

        Spacer(Modifier.height(10.dp))
        GlassSegments(
            options = listOf("Queue", "Liked", "On Phone", "Playlists", "Search"),
            selected = tab,
            onSelect = {
                tab = it
                selectedPlaylistId = null
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))

        if (tab == 4) {
            SearchField(
                query = searchQuery,
                onQuery = { searchQuery = it },
                onSubmit = {},
                loading = searching,
            )
            Spacer(Modifier.height(8.dp))
        }

        when {
            tab == 3 && selectedPlaylistId == null -> {
                if (playlists.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Strapline("No playlists saved yet")
                    }
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        items(playlists, key = { it.id }) { pl ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Txt(pl.title, Type.TitleSmall, maxLines = 1)
                                    Txt("${pl.count} songs", Type.Meta, color = Ink.Grey, maxLines = 1)
                                }
                                GlassPill("Open", small = true, trailingIcon = Glyph.Forward, onClick = {
                                    selectedPlaylistId = pl.id
                                })
                            }
                            Box(Modifier.fillMaxWidth().height(0.5.dp).background(Ink.Hairline))
                        }
                    }
                }
            }
            else -> {
                val tracks: List<Track> = when (tab) {
                    0 -> playbackState.queue
                    1 -> liked
                    2 -> {
                        val kept = downloaded.values
                            .filter { it.status == Downloads.Status.Kept }
                            .map { it.track }
                        val local = localSongs.orEmpty().map { it.track }
                        (kept + local).distinctBy { it.id }
                    }
                    3 -> playlistTracks
                    else -> searchResults
                }

                if (tab == 3 && selectedPlaylistId != null) {
                    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        GlassPill("Playlists", small = true, icon = Glyph.Back, onClick = {
                            selectedPlaylistId = null
                        })
                    }
                }

                when {
                    tab == 4 && searching -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            GridDots(size = 24.dp)
                        }
                    }
                    tracks.isEmpty() -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Strapline(
                                when (tab) {
                                    0 -> "Queue is empty"
                                    1 -> "No liked songs yet"
                                    2 -> "No local or kept audio on device"
                                    3 -> "Empty playlist"
                                    else -> if (searchQuery.trim().length < 2) "Type to search songs" else "No results"
                                },
                            )
                        }
                    }
                    else -> {
                        LazyColumn(
                            Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 24.dp),
                        ) {
                            items(tracks, key = { "${tab}:${it.id.value}" }) { track ->
                                val cached = remember(track.id.value) { container.playback.cachedAnalysis(track.id.value) }
                                val matchTag = remember(cached, refBpm, refKey) {
                                    if (cached == null || !cached.isUsable) null else {
                                        val parts = ArrayList<String>()
                                        if (cached.bpm > 0.0) parts += "${cached.bpm.toInt()}"
                                        val cam = HarmonicWheel.toCamelot(cached.key)
                                        if (cam.isNotBlank()) parts += cam
                                        val isHarmonic = refKey.isNotBlank() && HarmonicWheel.harmonicallyCompatible(refKey, cached.key)
                                        val text = parts.joinToString(" · ")
                                        if (text.isBlank()) null else (text to isHarmonic)
                                    }
                                }
                                TrackRow(
                                    track = track,
                                    onClick = { onPick(track) },
                                    trailing = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (matchTag != null) {
                                                Txt(
                                                    matchTag.first,
                                                    BadgeMono,
                                                    color = if (matchTag.second) Ink.White else Ink.Grey,
                                                )
                                                Spacer(Modifier.width(8.dp))
                                            }
                                            GlassPill(targetDeck.name, small = true, onClick = {
                                                onPick(track)
                                            })
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
