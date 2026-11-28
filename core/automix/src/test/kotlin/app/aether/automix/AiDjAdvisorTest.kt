package app.aether.automix

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiDjAdvisorTest {

    @Test
    fun `detectProvider infers Gemini from AIza prefix when set to Auto`() {
        assertEquals(AiApiProvider.GEMINI, AiDjAdvisorCodec.detectProvider("AIzaSyFakeKey", AiApiProvider.AUTO))
        assertEquals(AiApiProvider.OPENAI, AiDjAdvisorCodec.detectProvider("sk-proj-fake", AiApiProvider.AUTO))
        assertEquals(AiApiProvider.GEMINI, AiDjAdvisorCodec.detectProvider("sk-override", AiApiProvider.GEMINI))
        // Custom OpenAI-compatible URL overrides AIza auto-inference (e.g. Gemini OpenAI endpoint).
        assertEquals(
            AiApiProvider.OPENAI,
            AiDjAdvisorCodec.detectProvider(
                "AIzaSyFakeKey",
                AiApiProvider.AUTO,
                "https://generativelanguage.googleapis.com/v1beta/openai",
            ),
        )
    }

    @Test
    fun `isConfigured supports keyless custom OpenAI base URLs`() {
        assertFalse(AiDjAdvisorCodec.isConfigured(null, AiApiProvider.AUTO, ""))
        assertTrue(AiDjAdvisorCodec.isConfigured("", AiApiProvider.AUTO, "http://127.0.0.1:11434/v1"))
        assertTrue(AiDjAdvisorCodec.isConfigured("ollama", AiApiProvider.OPENAI, ""))
    }

    @Test
    fun `normalizeOpenAiEndpoint handles base URLs, local hosts, and full paths`() {
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            AiDjAdvisorCodec.normalizeOpenAiEndpoint(""),
        )
        assertEquals(
            "https://api.groq.com/openai/v1/chat/completions",
            AiDjAdvisorCodec.normalizeOpenAiEndpoint("https://api.groq.com/openai/v1/"),
        )
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            AiDjAdvisorCodec.normalizeOpenAiEndpoint("api.deepseek.com"),
        )
        assertEquals(
            "http://127.0.0.1:11434/v1/chat/completions",
            AiDjAdvisorCodec.normalizeOpenAiEndpoint("127.0.0.1:11434/v1"),
        )
        assertEquals(
            "https://example.azure.com/openai/deployments/gpt4o/chat/completions?api-version=2024-08-01",
            AiDjAdvisorCodec.normalizeOpenAiEndpoint("https://example.azure.com/openai/deployments/gpt4o/chat/completions?api-version=2024-08-01"),
        )
        assertEquals(OpenAiPreset.GROQ, AiDjAdvisorCodec.matchingPreset("https://api.groq.com/openai/v1/chat/completions"))
        assertEquals(OpenAiPreset.OLLAMA, AiDjAdvisorCodec.matchingPreset("http://127.0.0.1:11434/v1"))
    }

    @Test
    fun `extractModelTextFromOpenAi supports array content parts and error diagnostics`() {
        val arrayReply = """
            {"choices":[{"message":{"content":[{"type":"text","text":"OK"}]}}]}
        """.trimIndent()
        assertEquals("OK", AiDjAdvisorCodec.extractModelTextFromOpenAi(arrayReply))

        val errorBody = """{"error":{"message":"Incorrect API key provided","type":"invalid_request_error"}}"""
        val msg = AiDjAdvisorCodec.extractErrorMessage(errorBody)
        assertEquals("Incorrect API key provided", msg)
        val diagnosed = AiDjAdvisorCodec.classifyFailure(httpCode = 401, errorMessage = msg)
        assertTrue(diagnosed.contains("HTTP 401") && diagnosed.contains("Incorrect API key provided"))
    }

    @Test
    fun `parseAdvice extracts fenced Gemini JSON and validates bounds`() {
        val body = """
            {"candidates":[{"content":{"parts":[{"text":"```json\n{\"order\":[2,0,99,-1,1],\"outFrac\":0.62,\"inFrac\":0.38,\"fx\":\"filter_sweep\",\"note\":\"Club L-Cut Peak Drop\"}\n```"}]}}]}
        """.trimIndent()
        val text = AiDjAdvisorCodec.extractModelTextFromGemini(body)
        assertNotNull(text)
        val advice = AiDjAdvisorCodec.parseAdvice(text, maxCandidates = 4, sourceLabel = "Gemini AI")
        assertNotNull(advice)
        assertEquals(listOf(2, 0, 1), advice.orderedIndices)
        assertEquals(0.62, advice.outCueFraction!!, 1e-6)
        assertEquals(0.38, advice.inCueFraction!!, 1e-6)
        assertEquals(DjFxGesture.FILTER_SWEEP, advice.fxGesture)
        assertEquals("Club L-Cut Peak Drop", advice.note)
    }

    @Test
    fun `parseAdvice extracts OpenAI response and handles out-of-range fractions safely`() {
        val body = """
            {"choices":[{"message":{"content":"Sure: {\"order\":[1,0],\"outFrac\":1.9,\"inFrac\":-0.2,\"fx\":\"dub_echo\",\"note\":\"Echo Slam\"}"}}]}
        """.trimIndent()
        val text = AiDjAdvisorCodec.extractModelTextFromOpenAi(body)
        assertNotNull(text)
        val advice = AiDjAdvisorCodec.parseAdvice(text, maxCandidates = 3, sourceLabel = "OpenAI")
        assertNotNull(advice)
        assertEquals(listOf(1, 0), advice.orderedIndices)
        assertNull(advice.outCueFraction)
        assertNull(advice.inCueFraction)
        assertEquals(DjFxGesture.CLUB_CUT, advice.fxGesture)
        assertTrue(advice.note.isNotBlank())
    }
}
