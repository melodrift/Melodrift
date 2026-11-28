package app.aether

import app.aether.automix.AiApiCheckResult
import app.aether.automix.AiApiCheckState
import app.aether.automix.AiApiProvider
import app.aether.automix.DjFxGesture
import app.aether.automix.DjRemixStyle
import app.aether.automix.TrackAnalysis
import app.aether.core.model.ArtistRef
import app.aether.core.model.MediaId
import app.aether.core.model.Track
import app.aether.player.AutomixState
import app.aether.player.Station
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiDjApiClientTest {

    @After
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
            assertEquals("OpenAI", ok.providerLabel)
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

    @Test
    fun planDjMergeQueriesApiWithTrackTelemetryAndParsesMidSongPlan() = runTest {
        var promptBody = ""
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { exchange ->
            promptBody = String(exchange.requestBody.readBytes(), StandardCharsets.UTF_8)
            val body = """{"choices":[{"message":{"content":"{\"outFrac\":0.54,\"inFrac\":0.33,\"bars\":12,\"fx\":\"bass_drop\",\"note\":\"Mid Pocket Bass Swap\"}"}}]}"""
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
                        apiKey = "sk-merge-key",
                        provider = AiApiProvider.OPENAI,
                        modelOverride = "gpt-4o-mini",
                        endpointOverride = "http://127.0.0.1:${server.address.port}/v1",
                    )
                },
            )
            val outTrack = Track(MediaId("a"), "After Hours", listOf(ArtistRef("The Weeknd")), durationMs = 240_000L)
            val inTrack = Track(MediaId("b"), "Starboy", listOf(ArtistRef("The Weeknd")), durationMs = 220_000L)
            val outAna = TrackAnalysis(status = TrackAnalysis.STATUS_READY, trackId = "a", duration = 240.0, bpm = 120.0, key = "A minor")
            val inAna = TrackAnalysis(status = TrackAnalysis.STATUS_READY, trackId = "b", duration = 220.0, bpm = 122.0, key = "C major")

            val plan = client.planDjMerge(
                current = outTrack,
                next = inTrack,
                currentPosSec = 45.0,
                outDurationSec = 240.0,
                inDurationSec = 220.0,
                currentAnalysis = outAna,
                nextAnalysis = inAna,
                style = DjRemixStyle.ADAPTIVE,
            )
            assertNotNull(plan)
            assertEquals(0.54, plan.outFraction, 1e-6)
            assertEquals(0.33, plan.inFraction, 1e-6)
            assertEquals(12, plan.bars)
            assertEquals(DjFxGesture.BASS_DROP, plan.fxGesture)
            assertEquals("Mid Pocket Bass Swap", plan.note)
            assertTrue(promptBody.contains("After Hours") && promptBody.contains("Starboy"))
            assertEquals(AiApiCheckState.WORKING, AutomixState.aiApiCheck.value.state)
        } finally {
            server.stop(0)
        }
    }
}
