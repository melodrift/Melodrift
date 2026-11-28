// AURA: displays a signed-in listener's Spotify playlist or Liked Songs using AURA's sleeve
// chrome and resolves tracks through Finder for instant playback or saving into the local Library.
package app.aether.ui.library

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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.aether.core.designsystem.component.FolderFile
import app.aether.core.designsystem.component.GlassButton
import app.aether.core.designsystem.component.GlassCircle
import app.aether.core.designsystem.component.GlassPill
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.Notice
import app.aether.core.designsystem.component.TrackRow
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.AlbumRef
import app.aether.core.model.ArtistRef
import app.aether.core.model.Artwork
import app.aether.core.model.MediaId
import app.aether.core.model.Track
import app.aether.core.model.songCount
import app.aether.sources.spotify.SpotifyLibrary
import app.aether.sources.spotify.SpotifyTrack
import app.aether.ui.LocalActions
import app.aether.ui.common.LocalContainer
import app.aether.ui.common.pageLoading
import app.aether.ui.common.rememberPageListState
import app.aether.ui.detail.BackLine
import app.aether.ui.detail.SleeveHead
import app.aether.ui.folderPreview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SpotifyPlaylistScreen(
    id: String,
    name: String,
    owner: String?,
    imageUrl: String?,
) {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val scope = rememberCoroutineScope()
    val preview = folderPreview("folder:spotify:$id")

    val tracks = remember(id) { mutableStateListOf<SpotifyTrack>() }
    val resolved = remember(id) { mutableStateMapOf<String, Track>() }
    var loading by remember(id) { mutableStateOf(true) }
    var error by remember(id) { mutableStateOf<String?>(null) }
    var fullCover by remember(id) { mutableStateOf(imageUrl) }
    var resolvingStatus by remember(id) { mutableStateOf<String?>(null) }
    var reloadNonce by remember(id) { mutableStateOf(0) }

    LaunchedEffect(id, reloadNonce) {
        loading = true
        error = null
        tracks.clear()
        runCatching {
            if (imageUrl == null || id != SpotifyLibrary.LIKED_ID) {
                runCatching { container.spotifyLibrary.cover(id) }.getOrNull()?.let { fullCover = it }
            }
            container.spotifyLibrary.tracks(id) { latest ->
                withContext(Dispatchers.Main.immediate) {
                    tracks.clear()
                    tracks.addAll(latest)
                }
            }
        }.onFailure { err ->
            if (err is CancellationException) throw err
            error = err.message ?: "Couldn't load this Spotify playlist."
        }
        loading = false
    }

    suspend fun resolveOne(spot: SpotifyTrack): Track? {
        resolved[spot.id]?.let { return it }
        return container.transfer.resolveTrack(spot.toImportItem())?.also { resolved[spot.id] = it }
    }

    fun playList(shuffle: Boolean, queueOnly: Boolean = false) {
        if (tracks.isEmpty() || resolvingStatus != null) return
        scope.launch {
            val ordered = (if (shuffle) tracks.shuffled() else tracks.toList()).take(40)
            resolvingStatus = if (queueOnly) "Adding Spotify tracks to queue…" else "Finding playable tracks…"
            val matched = container.transfer.resolveTracks(ordered.map { it.toImportItem() })
            ordered.zip(matched).forEach { (s, t) ->
                if (t != null) resolved[s.id] = t
            }
            val found = matched.filterNotNull()
            resolvingStatus = null
            if (found.isEmpty()) {
                actions.keep.note("No playable matches found on your active sources")
            } else if (queueOnly) {
                actions.playback.addToQueue(found)
                actions.keep.note("Added ${found.size} songs to queue")
            } else {
                actions.play(found, 0)
            }
        }
    }

    fun playSingle(spot: SpotifyTrack) {
        if (resolvingStatus != null) return
        scope.launch {
            resolvingStatus = "Finding “${spot.title}”…"
            val match = resolveOne(spot)
            resolvingStatus = null
            if (match != null) {
                actions.playRadio(match)
            } else {
                actions.keep.note("Couldn't find “${spot.title}” on your active sources")
            }
        }
    }

    val headArtwork = preview?.artwork ?: fullCover?.let { Artwork.single(it) } ?: Artwork.None
    val headFiles = preview?.files ?: tracks.take(3).map { t ->
        FolderFile(t.title, t.imageUrl?.let { Artwork.single(it) } ?: Artwork.None)
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        state = rememberPageListState(),
        contentPadding = PaddingValues(bottom = 0.dp),
    ) {
        item { BackLine() }
        item(key = "head") {
            SleeveHead(
                title = preview?.title ?: name,
                detail = owner ?: songCount(tracks.size),
                artwork = headArtwork,
                files = headFiles,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlassCircle(Glyph.Shuffle, "Shuffle", { playList(shuffle = true) }, size = 50.dp)
                        Spacer(Modifier.width(12.dp))
                        GlassButton("Play", onClick = { playList(shuffle = false) })
                        Spacer(Modifier.width(12.dp))
                        GlassCircle(Glyph.Plus, "Add to queue", { playList(shuffle = false, queueOnly = true) }, size = 50.dp)
                        Spacer(Modifier.width(12.dp))
                        GlassCircle(
                            Glyph.Download,
                            "Import to Library",
                            {
                                if (tracks.isNotEmpty()) {
                                    container.transfer.importPlaylist(
                                        name = name,
                                        origin = "spotify:playlist:$id",
                                        items = tracks.map { it.toImportItem() },
                                    )
                                    actions.keep.note("Importing “$name” into Library")
                                }
                            },
                            size = 50.dp,
                        )
                    }
                    resolvingStatus?.let { status ->
                        Spacer(Modifier.height(6.dp))
                        Txt(status, Type.Meta, color = Ink.Grey)
                    }
                }
            }
        }

        if (loading && tracks.isEmpty()) {
            pageLoading()
        } else if (error != null && tracks.isEmpty()) {
            item {
                Notice(
                    "Couldn't reach Spotify",
                    error.orEmpty(),
                    action = "Try again",
                    onAction = { reloadNonce++ },
                )
            }
        } else if (tracks.isEmpty()) {
            item { Notice("No songs here", "This Spotify list doesn't have any playable tracks.") }
        } else {
            itemsIndexed(tracks, key = { idx, t -> "${t.id}:$idx" }) { idx, spot ->
                val display = remember(spot) { spot.toPreviewTrack() }
                Box(Modifier.padding(horizontal = 24.dp)) {
                    TrackRow(
                        track = display,
                        index = idx + 1,
                        onClick = { playSingle(spot) },
                    )
                }
            }
        }
        item(key = "colophon") { app.aether.ui.common.Colophon() }
    }
}

private fun SpotifyTrack.toPreviewTrack(): Track = Track(
    id = MediaId.of("spotify", id),
    title = title,
    artists = artist.split(",").map { it.trim() }.filter { it.isNotEmpty() }.map { ArtistRef(it) },
    album = album?.let { AlbumRef(it) },
    durationMs = durationMs.takeIf { it > 0 }?.toLong(),
    artwork = imageUrl?.let { Artwork.single(it) } ?: Artwork.None,
)
