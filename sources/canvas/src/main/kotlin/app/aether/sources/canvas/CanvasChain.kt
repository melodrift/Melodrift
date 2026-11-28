// After BitChord's and LastWave-Native's CanvasRepository (app/.../data/canvas/CanvasRepository.kt,
// GPL-3.0): their cascade across Apple Music, Spotify Canvas, Tidal video covers and the
// community's index, their remembering of misses, and re-checking a miss once the album is known.
package app.aether.sources.canvas

import app.aether.core.model.Canvas
import app.aether.core.model.CanvasProvider
import app.aether.core.model.CanvasSource
import kotlinx.coroutines.CancellationException

/**
 * Resolves a song's looping cover video from the first configured provider that has one:
 * - Apple Music motion artwork (asked with [apple] consent via [apple], HLS)
 * - Spotify Canvas ([spotify], MP4, asked when [spotifyEnabled] and Spotify is signed in)
 * - Tidal 1280px looping cover ([tidal], MP4, public embed search)
 * - The community index ([community], MP4, matched locally on device)
 *
 * When [preferSpotify] is true and Spotify Canvas is enabled, Spotify is tried before Apple Music;
 * otherwise Apple Music leads.
 */
class CanvasChain(
    private val appleCached: (id: String) -> String?,
    private val apple: suspend (id: String, title: String, artist: String, album: String?) -> String?,
    private val community: CommunityCanvas,
    private val tidal: TidalCanvas? = null,
    private val spotify: SpotifyCanvas? = null,
    private val spotifyEnabled: () -> Boolean = { true },
    private val preferSpotify: () -> Boolean = { false },
    private val spotifyReady: () -> Boolean = { spotify != null },
    private val now: () -> Long = System::currentTimeMillis,
) : CanvasProvider {

    private class Answer(val canvas: Canvas?, val withAlbum: Boolean, val at: Long)

    private val memory = object : LinkedHashMap<String, Answer>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Answer>?) = size > REMEMBERED
    }

    override fun cached(id: String, apple: Boolean): Canvas? =
        synchronized(memory) { memory[key(id, apple)]?.canvas }
            ?: if (apple && !preferSpotifyNow()) appleCached(id)?.let { Canvas(it, CanvasSource.APPLE) } else null

    override suspend fun find(id: String, title: String, artist: String, album: String?, apple: Boolean): Canvas? {
        val key = key(id, apple)
        synchronized(memory) { memory[key] }?.let { kept -> if (kept.stands(album != null)) return kept.canvas }

        val spotFirst = preferSpotifyNow()
        val found = if (spotFirst) {
            askSpotify(title, artist, album)
                ?: askApple(id, title, artist, album, apple)
        } else {
            askApple(id, title, artist, album, apple)
                ?: askSpotify(title, artist, album)
        }
            ?: tidal?.let { quietly { it.find(title, artist, album) }?.let { u -> Canvas(u, CanvasSource.TIDAL) } }
            ?: quietly { community.find(title, artist, album) }?.let { Canvas(it, CanvasSource.COMMUNITY) }

        synchronized(memory) { memory[key] = Answer(found, album != null, now()) }
        return found
    }

    private fun preferSpotifyNow(): Boolean =
        spotify != null && spotifyEnabled() && spotifyReady() && preferSpotify()

    private suspend fun askApple(
        id: String,
        title: String,
        artist: String,
        album: String?,
        consent: Boolean,
    ): Canvas? = if (consent) quietly { this.apple(id, title, artist, album) }?.let { Canvas(it, CanvasSource.APPLE) } else null

    private suspend fun askSpotify(title: String, artist: String, album: String?): Canvas? {
        val spot = spotify ?: return null
        if (!spotifyEnabled() || !spotifyReady()) return null
        return quietly { spot.find(title, artist, album) }?.let { Canvas(it, CanvasSource.SPOTIFY) }
    }

    private fun Answer.stands(knowsAlbum: Boolean): Boolean =
        canvas != null || ((withAlbum || !knowsAlbum) && now() - at < MISS_MS)

    /** Distinct cache keys for consent, Spotify session state, and Spotify-priority preference. */
    private fun key(id: String, apple: Boolean) =
        "$id|$apple|${spotify != null && spotifyEnabled() && spotifyReady()}|${preferSpotify()}"

    private suspend fun <T> quietly(ask: suspend () -> T?): T? = try {
        ask()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val REMEMBERED = 256
        const val MISS_MS = 10L * 60 * 1000
    }
}
