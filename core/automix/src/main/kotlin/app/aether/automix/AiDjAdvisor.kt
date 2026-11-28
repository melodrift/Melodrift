package app.aether.automix

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Optional cloud AI provider usable alongside AURA's built-in BeatThis & UMX-HQ neural models. */
enum class AiApiProvider(val key: String, val label: String) {
    AUTO("auto", "Auto"),
    GEMINI("gemini", "Gemini"),
    OPENAI("openai", "OpenAI / Custom"),
    ;

    companion object {
        fun fromKey(raw: String?): AiApiProvider =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: AUTO
    }
}

/** Pro-DJ transition FX gesture selectable locally or hinted by the AI DJ curator. */
enum class DjFxGesture(val key: String, val label: String) {
    BASS_DROP("bass_drop", "Bass Drop"),
    FILTER_SWEEP("filter_sweep", "Filter Sweep"),
    CLUB_CUT("dub_echo", "Club Cut"),
    HARMONIC_GLIDE("harmonic_glide", "Harmonic Glide"),
    ;

    companion object {
        fun fromKey(raw: String?): DjFxGesture =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: BASS_DROP
    }
}

/** Compact track descriptor serialized into AI DJ curation prompts. */
data class AiDjTrackBrief(
    val index: Int,
    val id: String,
    val title: String,
    val artist: String,
    val bpm: Double?,
    val key: String,
    val durationSec: Int,
)

/** AI DJ curator recommendation: queue priority order plus phrase & FX transition hints. */
data class AiDjAdvice(
    val orderedIndices: List<Int>,
    val outCueFraction: Double? = null,
    val inCueFraction: Double? = null,
    val fxGesture: DjFxGesture = DjFxGesture.BASS_DROP,
    val note: String = "",
    val sourceLabel: String = "",
)

/** Pure JSON codec for Gemini & OpenAI-compatible AI DJ curation calls (unit-tested without Android). */
object AiDjAdvisorCodec {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun detectProvider(apiKey: String, selected: AiApiProvider): AiApiProvider = when (selected) {
        AiApiProvider.GEMINI -> AiApiProvider.GEMINI
        AiApiProvider.OPENAI -> AiApiProvider.OPENAI
        AiApiProvider.AUTO -> if (apiKey.trim().startsWith("AIza")) AiApiProvider.GEMINI else AiApiProvider.OPENAI
    }

    fun defaultModel(provider: AiApiProvider): String = when (provider) {
        AiApiProvider.GEMINI -> "gemini-2.5-flash"
        AiApiProvider.OPENAI, AiApiProvider.AUTO -> "gpt-4o-mini"
    }

    fun defaultEndpoint(provider: AiApiProvider, model: String): String = when (provider) {
        AiApiProvider.GEMINI -> "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
        AiApiProvider.OPENAI, AiApiProvider.AUTO -> "https://api.openai.com/v1/chat/completions"
    }

    fun buildPrompt(
        current: AiDjTrackBrief,
        candidates: List<AiDjTrackBrief>,
        style: DjRemixStyle,
    ): String {
        val sb = StringBuilder()
        sb.appendLine("You are a pro club DJ music director planning a seamless L-cut transition set.")
        sb.appendLine("Style: ${style.label}. Pick the best next songs for BPM, Camelot harmonic flow, and energy continuity.")
        sb.appendLine("Return ONLY valid JSON: {\"order\":[indices],\"outFrac\":0.65,\"inFrac\":0.25,\"fx\":\"bass_drop|filter_sweep|dub_echo|harmonic_glide\",\"note\":\"3-5 word cue note\"}")
        sb.append("Now playing: ")
            .append(current.title).append(" - ").append(current.artist)
            .append(" (bpm=").append(current.bpm?.toInt() ?: 0)
            .append(", key=").append(current.key.ifBlank { "?" })
            .append(", dur=").append(current.durationSec).appendLine("s)")
        sb.appendLine("Candidates:")
        for (c in candidates.take(12)) {
            sb.append(c.index).append(": ").append(c.title).append(" - ").append(c.artist)
                .append(" [bpm=").append(c.bpm?.toInt() ?: 0)
                .append(", key=").append(c.key.ifBlank { "?" })
                .append(", ").append(c.durationSec).appendLine("s]")
        }
        return sb.toString()
    }

    fun buildGeminiRequestBody(prompt: String): String = buildJsonObject {
        putJsonArray("contents") {
            add(
                buildJsonObject {
                    putJsonArray("parts") {
                        add(buildJsonObject { put("text", prompt) })
                    }
                },
            )
        }
        putJsonObject("generationConfig") {
            put("temperature", 0.25)
            put("maxOutputTokens", 280)
            put("responseMimeType", "application/json")
        }
    }.toString()

    fun buildOpenAiRequestBody(model: String, prompt: String): String = buildJsonObject {
        put("model", model)
        put("temperature", 0.25)
        put("max_tokens", 280)
        putJsonArray("messages") {
            add(
                buildJsonObject {
                    put("role", "system")
                    put("content", "Respond only with valid JSON.")
                },
            )
            add(
                buildJsonObject {
                    put("role", "user")
                    put("content", prompt)
                },
            )
        }
    }.toString()

    fun extractModelTextFromGemini(rawBody: String): String? = runCatching {
        val root = json.parseToJsonElement(rawBody).jsonObject
        val candidates = root["candidates"]?.jsonArray ?: return null
        val content = candidates.firstOrNull()?.jsonObject?.get("content")?.jsonObject ?: return null
        val parts = content["parts"]?.jsonArray ?: return null
        parts.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.content }.joinToString("\n").ifBlank { null }
    }.getOrNull()

    fun extractModelTextFromOpenAi(rawBody: String): String? = runCatching {
        val root = json.parseToJsonElement(rawBody).jsonObject
        val choices = root["choices"]?.jsonArray ?: return null
        val message = choices.firstOrNull()?.jsonObject?.get("message")?.jsonObject ?: return null
        message["content"]?.jsonPrimitive?.content?.ifBlank { null }
    }.getOrNull()

    fun parseAdvice(
        rawText: String,
        maxCandidates: Int,
        sourceLabel: String,
    ): AiDjAdvice? {
        if (rawText.isBlank() || maxCandidates <= 0) return null
        val cleaned = stripMarkdownFences(rawText)
        val jsonSlice = sliceJsonObject(cleaned) ?: return null
        val obj = runCatching { json.parseToJsonElement(jsonSlice) as? JsonObject }.getOrNull() ?: return null

        val order = (obj["order"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }
            ?.filter { it in 0 until maxCandidates }
            ?.distinct()
            .orEmpty()
        if (order.isEmpty()) return null

        val outFrac = (obj["outFrac"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it in 0.28..0.95 }
        val inFrac = (obj["inFrac"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it in 0.0..0.70 }
        val fx = DjFxGesture.fromKey((obj["fx"] as? JsonPrimitive)?.content)
        val note = (obj["note"] as? JsonPrimitive)?.content?.trim().orEmpty().take(48)

        return AiDjAdvice(
            orderedIndices = order,
            outCueFraction = outFrac,
            inCueFraction = inFrac,
            fxGesture = fx,
            note = note,
            sourceLabel = sourceLabel,
        )
    }

    private fun stripMarkdownFences(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        return trimmed
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
    }

    private fun sliceJsonObject(text: String): String? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return text.substring(start, end + 1)
    }
}
