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
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Optional cloud or local AI provider usable alongside AURA's built-in BeatThis & UMX-HQ neural models. */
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

/** One-tap OpenAI-compatible API presets with default base URL and recommended fast model. */
enum class OpenAiPreset(
    val key: String,
    val label: String,
    val baseUrl: String,
    val defaultModel: String,
    val requiresKey: Boolean = true,
) {
    OPENAI("openai", "OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
    GROQ("groq", "Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
    OPENROUTER("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini"),
    GEMINI_OAI("gemini_oai", "Gemini OAI", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash"),
    OLLAMA("ollama", "Ollama", "http://127.0.0.1:11434/v1", "llama3.2", requiresKey = false),
    CUSTOM("custom", "Custom", "", "gpt-4o-mini", requiresKey = false),
}

/** Live health state for the configured AI API endpoint & credentials. */
enum class AiApiCheckState {
    IDLE,
    CHECKING,
    WORKING,
    FAILED,
}

/** Diagnostic snapshot returned by live AI connection checks and real curation calls. */
data class AiApiCheckResult(
    val state: AiApiCheckState = AiApiCheckState.IDLE,
    val providerLabel: String = "",
    val model: String = "",
    val endpoint: String = "",
    val httpCode: Int? = null,
    val latencyMs: Long? = null,
    val message: String = "",
    val replyPreview: String = "",
    val checkedAtMs: Long = 0L,
)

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

/** API-planned two-track DJ merge decision choosing exact Song A exit, Song B entry, bars & FX. */
data class AiDjMergePlan(
    val outFraction: Double,
    val inFraction: Double,
    val bars: Int = 8,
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

    fun detectProvider(apiKey: String, selected: AiApiProvider): AiApiProvider =
        detectProvider(apiKey, selected, customEndpoint = "")

    fun detectProvider(
        apiKey: String,
        selected: AiApiProvider,
        customEndpoint: String,
    ): AiApiProvider = when (selected) {
        AiApiProvider.GEMINI -> AiApiProvider.GEMINI
        AiApiProvider.OPENAI -> AiApiProvider.OPENAI
        AiApiProvider.AUTO -> {
            val url = customEndpoint.trim()
            when {
                url.isNotBlank() && url.contains("/openai", ignoreCase = true) -> AiApiProvider.OPENAI
                url.isNotBlank() && url.contains(":generateContent", ignoreCase = true) -> AiApiProvider.GEMINI
                url.isNotBlank() && !url.contains("generativelanguage.googleapis.com", ignoreCase = true) -> AiApiProvider.OPENAI
                apiKey.trim().startsWith("AIza") -> AiApiProvider.GEMINI
                else -> AiApiProvider.OPENAI
            }
        }
    }

    /** True when either an API key is saved or a custom OpenAI-compatible URL (e.g. Ollama) is set. */
    fun isConfigured(
        apiKey: String?,
        selected: AiApiProvider,
        customEndpoint: String,
    ): Boolean {
        if (!apiKey.isNullOrBlank()) return true
        val url = customEndpoint.trim()
        return url.isNotBlank() && detectProvider("", selected, url) == AiApiProvider.OPENAI
    }

    fun defaultModel(provider: AiApiProvider): String = when (provider) {
        AiApiProvider.GEMINI -> "gemini-2.5-flash"
        AiApiProvider.OPENAI, AiApiProvider.AUTO -> "gpt-4o-mini"
    }

    fun defaultEndpoint(provider: AiApiProvider, model: String): String = when (provider) {
        AiApiProvider.GEMINI -> "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
        AiApiProvider.OPENAI, AiApiProvider.AUTO -> "https://api.openai.com/v1/chat/completions"
    }

    /**
     * Normalizes an OpenAI-compatible Base URL or full endpoint into a `/chat/completions` URL.
     * Supports root hosts (`https://api.deepseek.com`), versioned bases (`https://api.groq.com/openai/v1`,
     * `http://127.0.0.1:11434/v1`), and full `/chat/completions?...` URLs.
     */
    fun normalizeOpenAiEndpoint(rawEndpoint: String): String {
        val trimmed = rawEndpoint.trim()
        if (trimmed.isBlank()) return defaultEndpoint(AiApiProvider.OPENAI, defaultModel(AiApiProvider.OPENAI))

        val qIdx = trimmed.indexOf('?')
        val rawPathPart = (if (qIdx >= 0) trimmed.substring(0, qIdx) else trimmed).trimEnd('/')
        val queryPart = if (qIdx >= 0) trimmed.substring(qIdx) else ""

        val withScheme = if ("://" in rawPathPart) {
            rawPathPart
        } else {
            val useHttp = isLocalHostPrefix(rawPathPart)
            "${if (useHttp) "http" else "https"}://$rawPathPart"
        }

        val schemeEnd = withScheme.indexOf("://")
        val afterScheme = withScheme.substring(schemeEnd + 3)
        val firstSlash = afterScheme.indexOf('/')
        val resolved = when {
            withScheme.endsWith("/chat/completions", ignoreCase = true) -> withScheme
            firstSlash < 0 || afterScheme.substring(firstSlash).isEmpty() -> "$withScheme/v1/chat/completions"
            else -> "$withScheme/chat/completions"
        }
        return resolved + queryPart
    }

    fun normalizeGeminiEndpoint(rawEndpoint: String, model: String): String {
        val trimmed = rawEndpoint.trim().trimEnd('/')
        if (trimmed.isBlank()) return defaultEndpoint(AiApiProvider.GEMINI, model)
        return if ("://" in trimmed) trimmed else "https://$trimmed"
    }

    fun resolvedEndpoint(provider: AiApiProvider, model: String, customEndpoint: String): String = when (provider) {
        AiApiProvider.GEMINI -> normalizeGeminiEndpoint(customEndpoint, model)
        AiApiProvider.OPENAI, AiApiProvider.AUTO -> normalizeOpenAiEndpoint(customEndpoint)
    }

    fun matchingPreset(customEndpoint: String): OpenAiPreset? {
        val trimmed = customEndpoint.trim()
        if (trimmed.isBlank()) return null
        val normalized = normalizeOpenAiEndpoint(trimmed).removeSuffix("/chat/completions").trimEnd('/')
        return OpenAiPreset.entries.firstOrNull { preset ->
            preset.baseUrl.isNotBlank() && normalized.equals(preset.baseUrl.trimEnd('/'), ignoreCase = true)
        } ?: OpenAiPreset.CUSTOM
    }

    private fun isLocalHostPrefix(hostAndPath: String): Boolean {
        val host = hostAndPath.substringBefore('/').substringBefore(':').lowercase()
        return host == "localhost" ||
            host == "0.0.0.0" ||
            host.startsWith("127.") ||
            host.startsWith("10.") ||
            host.startsWith("192.168.") ||
            host.endsWith(".local")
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

    /**
     * Builds a token-compact DJ remix planning prompt summarizing BPM, tempo-stretch, Camelot key,
     * playback progress, and measured phrase/drop/vocal pockets on both Song A and Song B so the
     * model can choose either a mid-song breakdown/drop merge or an outro blend.
     */
    fun buildMergePrompt(
        outgoing: TrackAnalysis,
        incoming: TrackAnalysis,
        outTitle: String,
        outArtist: String,
        outDurationSec: Double,
        inTitle: String,
        inArtist: String,
        inDurationSec: Double,
        currentPosSec: Double,
        style: DjRemixStyle,
    ): String {
        val outDur = max(outDurationSec, outgoing.duration).coerceAtLeast(1.0)
        val inDur = max(inDurationSec, incoming.duration).coerceAtLeast(1.0)
        val posFrac = (currentPosSec / outDur).coerceIn(0.0, 0.92)
        val minOutFrac = max(0.24, (posFrac + 0.05).coerceAtMost(0.90))

        val outCamelot = HarmonicWheel.toCamelot(outgoing.key).ifBlank { outgoing.key.ifBlank { "?" } }
        val inCamelot = HarmonicWheel.toCamelot(incoming.key).ifBlank { incoming.key.ifBlank { "?" } }
        val keyRel = HarmonicWheel.harmonicRelation(outgoing.key, incoming.key).ifBlank { "unknown" }
        val alignedInBpm = if (outgoing.bpm > 0 && incoming.bpm > 0) HarmonicWheel.alignedBpm(outgoing.bpm, incoming.bpm) else incoming.bpm
        val stretchPct = HarmonicWheel.stretchPercent(outgoing.bpm, incoming.bpm)

        val sb = StringBuilder()
        sb.appendLine("You are a pro club DJ & remix producer creating ONE seamless L-cut blend between Playing (A) and Next (B).")
        sb.appendLine("Style: ${style.label}. Pick whether A->B merges best MID-SONG (a clean breakdown/chorus turn in between A) or near A's outro, into the best-matching groove/drop in B based on BPM, key, vocal gaps, and energy.")
        sb.appendLine(
            "Constraints: outFrac in [${"%.2f".format(Locale.ROOT, minOutFrac)}..0.95], inFrac in [0.00..0.70], " +
                "bars in [4,8,12,16], fx in [bass_drop,filter_sweep,dub_echo,harmonic_glide]. Avoid overlapping heavy vocals on both tracks simultaneously.",
        )
        sb.appendLine("Return ONLY valid JSON: {\"outFrac\":0.52,\"inFrac\":0.32,\"bars\":8,\"fx\":\"bass_drop\",\"note\":\"short 3-5 word mix note\"}")
        sb.append("A (now at ").append((posFrac * 100).roundToInt()).append("% / ").append(fmtTime(currentPosSec)).append("): ")
            .append(outTitle).append(" - ").append(outArtist)
            .append(" [bpm=").append(outgoing.bpm.roundToInt())
            .append(", key=").append(outCamelot)
            .append(", dur=").append(fmtTime(outDur))
            .append(", vox=").append((outgoing.vocalProbability * 100).roundToInt()).appendLine("%]")
        appendAnchorSummary(sb, "A exits", outgoing, outDur, minFrac = minOutFrac, maxFrac = 0.96, isOutgoing = true)

        sb.append("B: ").append(inTitle).append(" - ").append(inArtist)
            .append(" [bpm=").append(incoming.bpm.roundToInt())
        if (alignedInBpm > 0 && abs(alignedInBpm - incoming.bpm) > 0.5) {
            sb.append(" (folded ").append(alignedInBpm.roundToInt()).append(')')
        }
        if (stretchPct != null) {
            sb.append(", stretch=").append(if (stretchPct >= 0) "+" else "").append("%.1f".format(Locale.ROOT, stretchPct)).append('%')
        }
        sb.append(", key=").append(inCamelot).append(" (").append(keyRel).append(')')
            .append(", dur=").append(fmtTime(inDur))
            .append(", vox=").append((incoming.vocalProbability * 100).roundToInt()).appendLine("%]")
        appendAnchorSummary(sb, "B entries", incoming, inDur, minFrac = 0.0, maxFrac = 0.72, isOutgoing = false)
        return sb.toString()
    }

    private fun appendAnchorSummary(
        sb: StringBuilder,
        label: String,
        analysis: TrackAnalysis,
        durationSec: Double,
        minFrac: Double,
        maxFrac: Double,
        isOutgoing: Boolean,
    ) {
        val raw = mutableListOf<Pair<Double, String>>()
        if (isOutgoing) {
            for (c in analysis.mixOutCandidates) raw += c.time to c.type
            if (analysis.mixOutTime > 0) raw += analysis.mixOutTime to "mix_out"
            if (analysis.outroStartTime > 0) raw += analysis.outroStartTime to "outro"
        } else {
            val introAt = analysis.audibleStartTime ?: 0.0
            raw += introAt to "intro"
            for (c in analysis.mixInCandidates) raw += c.time to c.type
            if (analysis.mixInTime > 0) raw += analysis.mixInTime to "drop"
            if (analysis.introEndTime > 0) raw += analysis.introEndTime to "intro_end"
        }
        for (p in analysis.phraseBoundaries) raw += p to "phrase"
        // Also seed a few evenly spaced checkpoints across middle sections when phrases are sparse.
        if (raw.size < 4) {
            for (f in listOf(0.15, 0.35, 0.50, 0.65, 0.85)) {
                raw += (f * durationSec) to "section"
            }
        }
        val filtered = raw
            .filter { (t, _) -> (t / durationSec) in minFrac..maxFrac }
            .sortedBy { it.first }
        val deduped = mutableListOf<Pair<Double, String>>()
        for (item in filtered) {
            if (deduped.none { abs(it.first - item.first) < max(8.0, durationSec * 0.06) }) {
                deduped += item
            }
        }
        val meanEnergy = analysis.energyCurve.map { it.energy }.takeIf { it.isNotEmpty() }?.average()?.takeIf { it > 0 }
        val picks = deduped.take(6)
        sb.append(label).append(": ")
        if (picks.isEmpty()) {
            sb.appendLine("standard window")
            return
        }
        sb.appendLine(
            picks.joinToString("; ") { (t, tag) ->
                val frac = (t / durationSec).coerceIn(0.0, 1.0)
                val eStr = if (meanEnergy != null) {
                    val nearestE = analysis.energyCurve.minByOrNull { abs(it.time - t) }?.energy
                    if (nearestE != null) " e${((nearestE / meanEnergy) * 100).roundToInt()}%" else ""
                } else {
                    ""
                }
                val vStr = if (analysis.vocalActivityMask.size == analysis.energyCurve.size && analysis.energyCurve.isNotEmpty()) {
                    val idx = analysis.energyCurve.indices.minByOrNull { abs(analysis.energyCurve[it].time - t) }
                    val v = idx?.let { analysis.vocalActivityMask.getOrNull(it) }
                    if (v != null) " v${(v * 100).roundToInt()}%" else ""
                } else {
                    ""
                }
                "$tag@${"%.2f".format(Locale.ROOT, frac)}(${fmtTime(t)}$eStr$vStr)"
            },
        )
    }

    private fun fmtTime(sec: Double): String {
        val total = sec.roundToInt().coerceAtLeast(0)
        return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
    }

    fun buildGeminiRequestBody(
        prompt: String,
        maxTokens: Int = 280,
        jsonMode: Boolean = true,
    ): String = buildJsonObject {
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
            put("temperature", if (jsonMode) 0.25 else 0.0)
            put("maxOutputTokens", maxTokens)
            if (jsonMode) put("responseMimeType", "application/json")
        }
    }.toString()

    fun buildOpenAiRequestBody(
        model: String,
        prompt: String,
        maxTokens: Int = 280,
        jsonMode: Boolean = true,
    ): String = buildJsonObject {
        put("model", model)
        put("temperature", if (jsonMode) 0.25 else 0.0)
        put("max_tokens", maxTokens)
        putJsonArray("messages") {
            add(
                buildJsonObject {
                    put("role", "system")
                    put("content", if (jsonMode) "Respond only with valid JSON." else "Reply concisely.")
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

    fun buildPingPrompt(): String = "Reply with only the single word OK."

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
        val first = choices.firstOrNull()?.jsonObject ?: return null
        val message = first["message"]?.jsonObject
        if (message != null) {
            val contentEl = message["content"]
            val text = when (contentEl) {
                is JsonPrimitive -> contentEl.content
                is JsonArray -> contentEl.mapNotNull { part ->
                    (part as? JsonObject)?.get("text")?.let { (it as? JsonPrimitive)?.content }
                }.joinToString("\n")
                else -> null
            }?.ifBlank { null }
            if (text != null) return@runCatching text

            val reasoning = (message["reasoning_content"] as? JsonPrimitive)?.content
                ?: (message["reasoning"] as? JsonPrimitive)?.content
            if (!reasoning.isNullOrBlank()) return@runCatching reasoning
        }
        (first["text"] as? JsonPrimitive)?.content?.ifBlank { null }
    }.getOrNull()

    fun extractErrorMessage(rawBody: String): String? = runCatching {
        if (rawBody.isBlank()) return@runCatching null
        val parsed = json.parseToJsonElement(rawBody)
        val root = when (parsed) {
            is JsonObject -> parsed
            is JsonArray -> parsed.firstOrNull() as? JsonObject
            else -> null
        } ?: return@runCatching null

        val errEl = root["error"]
        val raw = when (errEl) {
            is JsonObject -> (errEl["message"] as? JsonPrimitive)?.content
                ?: (errEl["status"] as? JsonPrimitive)?.content
            is JsonPrimitive -> errEl.content
            else -> null
        } ?: (root["message"] as? JsonPrimitive)?.content
            ?: (root["detail"] as? JsonPrimitive)?.content

        raw?.replace('\n', ' ')?.trim()?.ifBlank { null }?.take(140)
    }.getOrNull()

    fun classifyFailure(
        httpCode: Int?,
        errorMessage: String?,
        exceptionName: String? = null,
        exceptionMessage: String? = null,
    ): String {
        val detail = errorMessage?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
        if (httpCode != null) {
            return when (httpCode) {
                401 -> "Invalid or missing API key (HTTP 401)$detail"
                403 -> "Access denied for this key or model (HTTP 403)$detail"
                404 -> "Endpoint or model not found (HTTP 404)$detail"
                405 -> "Method not allowed — check Base URL ends with /v1 or /chat/completions (HTTP 405)$detail"
                429 -> "Rate limit or quota exceeded (HTTP 429)$detail"
                in 500..599 -> "Server error (HTTP $httpCode)$detail"
                else -> "Request failed (HTTP $httpCode)$detail"
            }
        }
        val exc = "${exceptionName.orEmpty()} ${exceptionMessage.orEmpty()}".lowercase()
        return when {
            "cleartext" in exc -> "HTTP blocked — use HTTPS or localhost/127.0.0.1"
            "timeout" in exc || "timed out" in exc -> "Timed out connecting to endpoint"
            "unknownhost" in exc || "unable to resolve host" in exc -> "Host not found — check internet or Base URL"
            "connect" in exc || "refused" in exc -> "Connection refused — check local server/port or URL"
            "ssl" in exc || "handshake" in exc || "cert" in exc -> "TLS/SSL handshake failed"
            !exceptionMessage.isNullOrBlank() -> exceptionMessage.take(120)
            else -> "Connection failed"
        }
    }

    fun parseAdvice(
        rawText: String,
        maxCandidates: Int,
        sourceLabel: String,
    ): AiDjAdvice? {
        if (rawText.isBlank() || maxCandidates <= 0) return null
        val obj = parseJsonObject(rawText) ?: return null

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

    fun parseMergePlan(
        rawText: String,
        sourceLabel: String,
        minOutFraction: Double = 0.20,
    ): AiDjMergePlan? {
        val obj = parseJsonObject(rawText) ?: return null
        val rawOut = (obj["outFrac"] as? JsonPrimitive)?.doubleOrNull ?: return null
        val rawIn = (obj["inFrac"] as? JsonPrimitive)?.doubleOrNull ?: return null
        if (!rawOut.isFinite() || !rawIn.isFinite()) return null

        val minOut = minOutFraction.coerceIn(0.15, 0.90)
        val outFrac = rawOut.coerceIn(minOut, 0.96)
        val inFrac = rawIn.coerceIn(0.0, 0.72)
        val rawBars = (obj["bars"] as? JsonPrimitive)?.intOrNull ?: 8
        val bars = listOf(4, 8, 12, 16).minByOrNull { abs(it - rawBars) } ?: 8
        val fx = DjFxGesture.fromKey((obj["fx"] as? JsonPrimitive)?.content)
        val note = (obj["note"] as? JsonPrimitive)?.content?.trim().orEmpty().take(48)

        return AiDjMergePlan(
            outFraction = outFrac,
            inFraction = inFrac,
            bars = bars,
            fxGesture = fx,
            note = note,
            sourceLabel = sourceLabel,
        )
    }

    private fun parseJsonObject(rawText: String): JsonObject? {
        if (rawText.isBlank()) return null
        val cleaned = stripMarkdownFences(rawText)
        val jsonSlice = sliceJsonObject(cleaned) ?: return null
        return runCatching { json.parseToJsonElement(jsonSlice) as? JsonObject }.getOrNull()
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
