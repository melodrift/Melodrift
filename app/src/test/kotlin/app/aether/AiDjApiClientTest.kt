package app.aether

import app.aether.automix.AiApiCheckResult
import app.aether.automix.AiApiCheckState
import app.aether.automix.AiApiProvider
import app.aether.automix.DjFxGesture
import app.aether.automix.DjRemixStyle
import app.aether.core.model.ArtistRef
import app.aether.core.model.MediaId
import app.aether.core.model.Track
import app.aether.player.AutomixState
import app.aether.player.Station
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiDjApiClientTest {

    @AfterTest
    fun resetState() {
        AutomixState.aiApiCheck.value = AiApiCheckResult()
    }

    @Test
    fun checkConnectionVerifiesKeylessOpenAiBaseUrlAndCapturesAuthErrors() = runTest {
        var authHeaderSeen: String? = "unset"
        var replyStatus = 200
        var replyJson = """{"choices":[{"message":{"content":"OK"}}]}"""

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { exchange ->
            authHeaderSeen = exchange.requestHeaders.getFirst("Authorization")
            exchange.requestBody.readBytes()
            val bytes = replyJson.toByteArray(StandardCharsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(replyStatus, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()

        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}/v1"
            val client = AiDjApiClient(
                http = OkHttpClient(),
                configProvider = {
                    AiApiRuntimeConfig(
                        apiKey = "",
                        provider = AiApiProvider.AUTO,
                        modelOverride = "llama3.2",
                        endpointOverride = baseUrl,
                    )
                },
            )

            val ok = client.checkConnection()
            assertEquals(AiApiCheckState.WORKING, ok.state)
            assertEquals(200, ok.httpCode)
            assertEquals("Ollama", ok.providerLabel)
            assertEquals("llama3.2", ok.model)
            assertEquals("http://127.0.0.1:${server.address.port}/v1/chat/completions", ok.endpoint)
            assertEquals("OK", ok.replyPreview)
            assertNull(authHeaderSeen)
            assertEquals(AiApiCheckState.WORKING, AutomixState.aiApiCheck.value.state)

            replyStatus = 401
            replyJson = """{"error":{"message":"Invalid key supplied"}}"""
            val fail = client.checkConnection()
            assertEquals(AiApiCheckState.FAILED, fail.state)
            assertEquals(401, fail.httpCode)
            assertTrue(fail.message.contains("HTTP 401"))
            assertTrue(fail.message.contains("Invalid key supplied"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun adviseSendsBearerTokenAndUpdatesWorkingHealth() = runTest {
        var authHeaderSeen: String? = null
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { exchange ->
            authHeaderSeen = exchange.requestHeaders.getFirst("Authorization")
            exchange.requestBody.readBytes()
            val body = """{"choices":[{"message":{"content":"{\"order\":[1,0],\"outFrac\":0.64,\"inFrac\":0.22,\"fx\":\"filter_sweep\",\"note\":\"Clean OpenAI Filter Blend\"}"}}]}"""
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()

        try {
            val client = AiDjApiClient(
                http = OkHttpClient(),
                configProvider = {
                    AiApiRuntimeConfig(
                        apiKey = "sk-test-token",
                        provider = AiApiProvider.OPENAI,
                        modelOverride = "gpt-4o-mini",
                        endpointOverride = "http://127.0.0.1:${server.address.port}/v1",
                    )
                },
            )
            val current = Track(MediaId("t0"), "After Hours", listOf(ArtistRef("The Weeknd")), durationMs = 240_000L)
            val candidates = listOf(
                Station.RecommendationCandidate(Track(MediaId("t1"), "Faith", listOf(ArtistRef("The Weeknd")), durationMs = 220_000L)),
                Station.RecommendationCandidate(Track(MediaId("t2"), "Starboy", listOf(ArtistRef("The Weeknd")), durationMs = 230_000L)),
            )

            val advice = client.advise(current, candidates, DjRemixStyle.ADAPTIVE)
            assertNotNull(advice)
            assertEquals("Bearer sk-test-token", authHeaderSeen)
            assertEquals(listOf(1, 0), advice.orderedIndices)
            assertEquals(DjFxGesture.FILTER_SWEEP, advice.fxGesture)
            assertEquals(AiApiCheckState.WORKING, AutomixState.aiApiCheck.value.state)
        } finally {
            server.stop(0)
        }
    }
}
