// Ported from BitChord (app/.../data/canvas/SpotifyCanvas.kt, github.com/kushagrasinghx/BitChord,
// GPL-3.0). Pure-Kotlin implementation with a hand-rolled varint protobuf wire codec for
// spclient canvaz-cache and strict SameSong validation.
package app.aether.sources.canvas

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.ByteArrayOutputStream

/**
 * Fetches Spotify's own vertical looping Canvas MP4 clip when the listener has signed in with Spotify.
 * Search uses Pathfinder `searchTracks` first and REST `/v1/search` as fallback; Canvas retrieval uses
 * Pathfinder v2 `canvas` GraphQL first and `spclient.wg.spotify.com/canvaz-cache/v0/canvases`
 * protobuf as fallback.
 */
class SpotifyCanvas(
    private val http: CanvasWebClient,
    private val tokens: suspend () -> SpotifySessionTokens?,
    now: () -> Long = System::currentTimeMillis,
) {
    private val queryHashes = SpotifyCanvasQuery.QueryHashes(
        fetch = { url -> http.get(url, mapOf("User-Agent" to CANVAS_UA)).body },
        now = now,
    )

    suspend fun find(title: String, artist: String, album: String?): String? {
        val session = tokens() ?: return null
        val trackUri = searchViaPathfinder(title, artist, album, session)
            ?: searchViaRest(title, artist, album, session)
            ?: return null
        return fetchCanvasUrl(trackUri, session)
    }

    private suspend fun searchViaPathfinder(
        title: String,
        artist: String,
        album: String?,
        session: SpotifySessionTokens,
    ): String? {
        val clientToken = session.clientToken ?: return null
        val searchTerm = listOfNotNull(title, artist, album).joinToString(" ")
        val variables = buildJsonObject {
            put("searchTerm", searchTerm)
            put("offset", 0)
            put("limit", 10)
            put("numberOfTopResults", 5)
            put("includeAudiobooks", false)
            put("includePreReleases", false)
        }.toString()
        val extensions = buildJsonObject {
            putJsonObject("persistedQuery") {
                put("version", 1)
                put("sha256Hash", PATHFINDER_SEARCH_HASH)
            }
        }.toString()
        val url = "$PATHFINDER_URL?operationName=searchTracks&variables=${urlEncode(variables)}&extensions=${urlEncode(extensions)}"
        val headers = mapOf(
            "Authorization" to "Bearer ${session.accessToken}",
            "Client-Token" to clientToken,
            "App-platform" to "WebPlayer",
            "Accept" to "application/json",
            "User-Agent" to CANVAS_UA,
        )
        val body = http.get(url, headers).body ?: return null
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val items = root["data"]?.jsonObject
            ?.get("searchV2")?.jsonObject
            ?.get("tracksV2")?.jsonObject
            ?.get("items")?.jsonArray
            ?: return null

        var fallbackUri: String? = null
        for (entry in items) {
            val data = entry.jsonObject["item"]?.jsonObject?.get("data")?.jsonObject ?: continue
            val uri = data["uri"]?.jsonPrimitive?.contentOrNull
                ?: data["id"]?.jsonPrimitive?.contentOrNull?.let { "spotify:track:$it" }
                ?: continue
            if (fallbackUri == null) fallbackUri = uri
            val hitTitle = data["name"]?.jsonPrimitive?.contentOrNull
            val hitArtists = data["artists"]?.jsonObject?.get("items")?.jsonArray
                ?.mapNotNull { it.jsonObject["profile"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull }
                ?.joinToString(", ")
            val hitAlbum = data["albumOfTrack"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
            if (hitTitle != null && !hitArtists.isNullOrBlank()) {
                if (SameSong.matches(title, artist, album, hitTitle, hitArtists, hitAlbum)) return uri
            }
        }
        return fallbackUri
    }

    private suspend fun searchViaRest(
        title: String,
        artist: String,
        album: String?,
        session: SpotifySessionTokens,
    ): String? {
        val query = listOfNotNull(title, artist, album).joinToString(" ")
        val url = "$SEARCH_URL?q=${urlEncode(query)}&type=track&limit=10"
        val body = http.get(url, authHeaders(session)).body ?: return null
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val items = root["tracks"]?.jsonObject?.get("items")?.jsonArray ?: return null

        for (item in items) {
            val track = item as? JsonObject ?: continue
            val trackTitle = track["name"]?.jsonPrimitive?.contentOrNull ?: continue
            val trackArtists = track["artists"]?.jsonArray
                ?.mapNotNull { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull }
                ?.joinToString(", ")
                .orEmpty()
            val albumName = track["album"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
            if (!SameSong.matches(title, artist, album, trackTitle, trackArtists, albumName)) continue
            track["uri"]?.jsonPrimitive?.contentOrNull?.let { return it }
        }
        return null
    }

    private suspend fun fetchCanvasUrl(trackUri: String, session: SpotifySessionTokens): String? =
        when (val answer = fetchCanvasViaPathfinder(trackUri, session)) {
            is SpotifyCanvasQuery.Answer.Found -> answer.url
            is SpotifyCanvasQuery.Answer.NoCanvas, is SpotifyCanvasQuery.Answer.Failed ->
                fetchCanvasViaCanvaz(trackUri, session)
        }

    private suspend fun fetchCanvasViaPathfinder(
        trackUri: String,
        session: SpotifySessionTokens,
        isRetry: Boolean = false,
    ): SpotifyCanvasQuery.Answer {
        val hash = queryHashes.canvasHash(forceRefresh = isRetry)
        val headers = buildMap {
            putAll(authHeaders(session))
            put("App-platform", "WebPlayer")
            put("Accept", "application/json")
            put("Accept-Language", "en")
        }
        val reply = http.postJson(
            SpotifyCanvasQuery.ENDPOINT,
            SpotifyCanvasQuery.requestBody(trackUri, hash),
            headers,
        )
        val body = reply.body ?: return SpotifyCanvasQuery.Answer.Failed("http ${reply.code}")
        val answer = SpotifyCanvasQuery.parse(body)
        if (answer is SpotifyCanvasQuery.Answer.Failed && answer.staleHash && !isRetry) {
            return fetchCanvasViaPathfinder(trackUri, session, isRetry = true)
        }
        return answer
    }

    private suspend fun fetchCanvasViaCanvaz(trackUri: String, session: SpotifySessionTokens): String? {
        val headers = buildMap {
            putAll(authHeaders(session))
            put("Accept", "application/protobuf")
            put("Accept-Language", "en")
            put("User-Agent", SPOTIFY_APP_UA)
        }
        val bytes = http.postProto(CANVAS_URL, encodeCanvasRequest(trackUri), headers) ?: return null
        val hits = decodeCanvasResponse(bytes)
        hits.firstOrNull { it.trackUri == trackUri }?.url?.let { return it }
        hits.firstOrNull()?.url?.let { return it }
        return CANVAS_URL_REGEX.find(String(bytes, Charsets.ISO_8859_1))?.value
    }

    private fun authHeaders(session: SpotifySessionTokens): Map<String, String> = buildMap {
        put("Authorization", "Bearer ${session.accessToken}")
        put("User-Agent", CANVAS_UA)
        session.clientToken?.let { put("Client-Token", it) }
    }

    internal data class CanvasHit(val id: String?, val url: String, val trackUri: String?)

    internal companion object {
        private const val SEARCH_URL = "https://api.spotify.com/v1/search"
        private const val CANVAS_URL = "https://spclient.wg.spotify.com/canvaz-cache/v0/canvases"
        private const val PATHFINDER_URL = "https://api-partner.spotify.com/pathfinder/v1/query"
        private const val PATHFINDER_SEARCH_HASH =
            "bc1ca2fcd0ba1013a0fc88e6cc4f190af501851e3dafd3e1ef85840297694428"
        private const val SPOTIFY_APP_UA = "Spotify/9.0.34.593 iOS/18.4 (iPhone15,3)"
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val CANVAS_URL_REGEX = Regex("""https://[^"'\s\x00-\x1F]+\.cnvs\.mp4""")

        /** Encodes `CanvasRequest { repeated Track tracks = 1; Track { string track_uri = 1; } }`. */
        fun encodeCanvasRequest(trackUri: String): ByteArray {
            val uriBytes = trackUri.toByteArray(Charsets.UTF_8)
            val track = ByteArrayOutputStream().apply {
                write((1 shl 3) or 2)
                writeVarint(uriBytes.size)
                write(uriBytes)
            }.toByteArray()
            return ByteArrayOutputStream().apply {
                write((1 shl 3) or 2)
                writeVarint(track.size)
                write(track)
            }.toByteArray()
        }

        /** Decodes `CanvasResponse { repeated Canvas canvases = 1; }` without protoc dependencies. */
        fun decodeCanvasResponse(bytes: ByteArray): List<CanvasHit> = runCatching {
            val hits = mutableListOf<CanvasHit>()
            var pos = 0
            while (pos < bytes.size) {
                val (tag, next) = readVarint(bytes, pos) ?: break
                pos = next
                if (tag == 0) break
                val field = tag ushr 3
                val wireType = tag and 7
                if (field == 1 && wireType == 2) {
                    val (len, bodyStart) = readVarint(bytes, pos) ?: break
                    val bodyEnd = bodyStart + len
                    if (len < 0 || bodyEnd > bytes.size) break
                    decodeCanvas(bytes, bodyStart, bodyEnd)?.let(hits::add)
                    pos = bodyEnd
                } else {
                    pos = skipField(bytes, pos, wireType) ?: break
                }
            }
            hits
        }.getOrElse { emptyList() }

        private fun decodeCanvas(bytes: ByteArray, from: Int, to: Int): CanvasHit? {
            var id: String? = null
            var url: String? = null
            var trackUri: String? = null
            var pos = from
            while (pos < to) {
                val (tag, next) = readVarint(bytes, pos) ?: break
                pos = next
                if (tag == 0) break
                val field = tag ushr 3
                val wireType = tag and 7
                if (wireType == 2 && (field == 1 || field == 2 || field == 5)) {
                    val (len, strStart) = readVarint(bytes, pos) ?: break
                    val strEnd = strStart + len
                    if (len < 0 || strEnd > to) break
                    val value = String(bytes, strStart, len, Charsets.UTF_8)
                    when (field) {
                        1 -> id = value
                        2 -> url = value
                        5 -> trackUri = value
                    }
                    pos = strEnd
                } else {
                    pos = skipField(bytes, pos, wireType) ?: break
                }
            }
            return url?.let { CanvasHit(id, it, trackUri) }
        }

        private fun ByteArrayOutputStream.writeVarint(value: Int) {
            var v = value
            while (true) {
                if ((v and 0x7F.inv()) == 0) {
                    write(v)
                    return
                }
                write((v and 0x7F) or 0x80)
                v = v ushr 7
            }
        }

        private fun readVarint(bytes: ByteArray, start: Int): Pair<Int, Int>? {
            var pos = start
            var result = 0
            var shift = 0
            while (pos < bytes.size && shift < 35) {
                val b = bytes[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F) shl shift)
                if ((b and 0x80) == 0) return result to pos
                shift += 7
            }
            return null
        }

        private fun skipField(bytes: ByteArray, start: Int, wireType: Int): Int? = when (wireType) {
            0 -> readVarint(bytes, start)?.second
            1 -> (start + 8).takeIf { it <= bytes.size }
            2 -> readVarint(bytes, start)?.let { (len, body) ->
                if (len < 0 || body + len > bytes.size) null else body + len
            }
            5 -> (start + 4).takeIf { it <= bytes.size }
            else -> null
        }
    }
}
