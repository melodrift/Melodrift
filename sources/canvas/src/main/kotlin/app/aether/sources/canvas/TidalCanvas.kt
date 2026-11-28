// Ported from BitChord (app/.../data/canvas/TidalCanvas.kt, github.com/kushagrasinghx/BitChord,
// GPL-3.0). Adapted to pure Kotlin with AURA's CanvasWebClient and script-preserving SameSong matcher.
package app.aether.sources.canvas

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale

/**
 * Tidal's square looping video cover (1280x1280 MP4) looked up through the public search endpoint
 * used by Tidal's embeddable player. Needs no user account.
 */
class TidalCanvas(
    private val http: CanvasWebClient,
    private val countryCode: () -> String = {
        Locale.getDefault().country.takeIf { it.length == 2 }?.uppercase(Locale.ROOT) ?: "US"
    },
) {
    suspend fun find(title: String, artist: String, album: String?): String? {
        val query = if (album.isNullOrBlank()) "$artist $title" else "$album $artist $title"
        val url = "$SEARCH?query=${urlEncode(query)}&limit=10&types=TRACKS&countryCode=${urlEncode(countryCode())}"
        val reply = http.get(url, mapOf("X-Tidal-Token" to EMBED_TOKEN, "User-Agent" to CANVAS_UA))
        val body = reply.body ?: return null
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val items = root["tracks"]?.jsonObject?.get("items")?.jsonArray ?: return null

        for (item in items) {
            val track = item as? JsonObject ?: continue
            val trackTitle = track["title"]?.jsonPrimitive?.contentOrNull ?: continue
            val artists = track["artists"]?.jsonArray
                ?.mapNotNull { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull }
                ?.joinToString(", ")
                .orEmpty()
            val albumObj = track["album"]?.jsonObject
            val albumTitle = albumObj?.get("title")?.jsonPrimitive?.contentOrNull
            if (!SameSong.matches(title, artist, album, trackTitle, artists, albumTitle)) continue

            val videoCover = albumObj?.get("videoCover")?.jsonPrimitive?.contentOrNull
            if (videoCover.isNullOrBlank()) continue
            coverUrl(videoCover)?.let { return it }
        }
        return null
    }

    internal companion object {
        private const val SEARCH = "https://api.tidal.com/v1/search"
        /** Public read-only token shipped by Tidal's embeddable player. */
        private const val EMBED_TOKEN = "vNVdglQOjFJJGG2U"
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /** Expands a five-segment dash-separated cover id to Tidal's 1280px MP4 CDN URL. */
        fun coverUrl(id: String): String? {
            val parts = id.split("-")
            if (parts.size != 5 || parts.any { it.isEmpty() || !it.all { c -> c.isLetterOrDigit() } }) return null
            return "https://resources.tidal.com/videos/${parts.joinToString("/")}/1280x1280.mp4"
        }
    }
}
