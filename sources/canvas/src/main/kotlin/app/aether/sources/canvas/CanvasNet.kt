// AURA: pure-Kotlin HTTP contract and query utilities shared by Canvas sources.
package app.aether.sources.canvas

import java.net.URLEncoder

data class CanvasWebReply(val code: Int, val body: String?)

/** Access tokens minted from the listener's Spotify web session. */
data class SpotifySessionTokens(val accessToken: String, val clientToken: String?)

/**
 * HTTP transport supplied by `:app` so `:sources:canvas` has zero Android or OkHttp dependencies.
 * Implementations fail softly and return null / `-1` rather than throwing on network errors.
 */
interface CanvasWebClient {
    suspend fun get(url: String, headers: Map<String, String> = emptyMap()): CanvasWebReply
    suspend fun postJson(url: String, body: String, headers: Map<String, String> = emptyMap()): CanvasWebReply
    suspend fun postProto(url: String, body: ByteArray, headers: Map<String, String> = emptyMap()): ByteArray?
}

internal const val CANVAS_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"

internal fun urlEncode(value: String): String =
    URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
