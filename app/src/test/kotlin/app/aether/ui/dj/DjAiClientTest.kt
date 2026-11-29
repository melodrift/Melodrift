package app.aether.ui.dj

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DjAiClientTest {
    private fun config(url: String, claude: Boolean = false) = DjAiConfig(claude, url, "provider-model", "test-key")

    @Test fun expandsBasesAndPreservesFullEndpoints() {
        mapOf(
            "https://provider.example" to "https://provider.example/v1/chat/completions",
            "https://provider.example/v1/" to "https://provider.example/v1/chat/completions",
            "https://provider.example/api/v1" to "https://provider.example/api/v1/chat/completions",
            "https://provider.example/openai" to "https://provider.example/openai/chat/completions",
            "https://provider.example/v1/chat/completions/" to "https://provider.example/v1/chat/completions",
        ).forEach { (base, expected) -> assertEquals(expected, djApiUrl(config(base)).toString()) }
        assertEquals("https://provider.example/v1/messages", djApiUrl(config("https://provider.example/", true)).toString())
        assertEquals("https://provider.example/api/v1/messages", djApiUrl(config("https://provider.example/api/v1/messages", true)).toString())
    }

    @Test fun rejectsInsecureOrAmbiguousUrls() {
        listOf("http://provider.example", "https://key@provider.example", "https://provider.example?key=secret",
            "https://provider.example/#fragment", "https://provider.example/v1/messages").forEach { base ->
            assertThrows(IllegalArgumentException::class.java) { djApiUrl(config(base)) }
        }
    }

    private fun client(code: Int = 200, reply: String, inspect: (Request) -> Unit = {}): DjAiClient = DjAiClient(
        OkHttpClient.Builder().addInterceptor { chain ->
            inspect(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("Test")
                .body(reply.toResponseBody("application/json".toMediaType())).build()
        }.build(),
    )

    @Test fun checksThirdPartyKeyAndModelWithoutDeckMetadata() = runBlocking {
        val reply = """{"choices":[{"message":{"content":"{\"ok\":true}"}}]}"""
        client(reply = reply) { request ->
            assertEquals("Bearer test-key", request.header("Authorization"))
            assertEquals("/gateway/v1/chat/completions", request.url.encodedPath)
            val buffer = Buffer()
            request.body!!.writeTo(buffer)
            val body = JSONObject(buffer.readUtf8())
            assertEquals("provider-model", body.getString("model"))
            val user = JSONObject(body.getJSONArray("messages").getJSONObject(1).getString("content"))
            assertEquals(setOf("request"), user.keys().asSequence().toSet())
        }.checkApi(config("https://provider.example/gateway/v1"))
    }

    @Test fun checksClaudeProtocol() = runBlocking {
        val reply = """{"content":[{"type":"text","text":"{\"ok\":true}"}]}"""
        client(reply = reply) { request ->
            assertEquals("test-key", request.header("x-api-key"))
            assertEquals("2023-06-01", request.header("anthropic-version"))
            assertNull(request.header("Authorization"))
            assertEquals("/v1/messages", request.url.encodedPath)
        }.checkApi(config("https://provider.example/v1", true))
    }

    @Test fun rejectsAuthenticationFailureAndInvalidModelOutput() {
        val failure = assertThrows(IllegalStateException::class.java) {
            runBlocking { client(401, "{}").checkApi(config("https://provider.example")) }
        }
        assertTrue(failure.message!!.contains("401"))
        assertThrows(IllegalStateException::class.java) {
            runBlocking { client(reply = """{"choices":[{"message":{"content":"{\"ok\":false}"}}]}""").checkApi(config("https://provider.example")) }
        }
    }
}
