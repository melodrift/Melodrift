package app.aether

import app.aether.automix.AiApiCheckResult
import app.aether.automix.AiApiCheckState
import app.aether.automix.AiApiProvider
import app.aether.automix.AiDjAdvice
import app.aether.automix.AiDjAdvisorCodec
import app.aether.automix.AiDjMergePlan
import app.aether.automix.AiDjTrackBrief
import app.aether.automix.DjRemixStyle
import app.aether.automix.TrackAnalysis
import app.aether.core.data.AiApiAccount
import app.aether.core.data.Settings
import app.aether.core.model.Track
import app.aether.player.AutomixState
import app.aether.player.Station
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Runtime snapshot of external AI provider configuration. */
data class AiApiRuntimeConfig(
    val apiKey: String = "",
    val provider: AiApiProvider = AiApiProvider.AUTO,
    val modelOverride: String = "",
    val endpointOverride: String = "",
)

/**
 * External AI curator & diagnostics client supporting OpenAI-compatible APIs (OpenAI, Groq,
 * OpenRouter, Ollama, LM Studio, custom Base URLs) and Gemini. Caches curation responses cleanly
 * and exposes [checkConnection] for live connectivity & model verification.
 */
class AiDjApiClient(
    private val http: OkHttpClient,
    private val configProvider: () -> AiApiRuntimeConfig,
) {
    constructor(
        http: OkHttpClient,
        account: AiApiAccount,
        settings: Settings,
    ) : this(
        http = http,
        configProvider = {
            AiApiRuntimeConfig(
                apiKey = account.apiKey.value.orEmpty(),
                provider = AiApiProvider.fromKey(settings.aiApiProvider.value),
                modelOverride = settings.aiApiModel.value,
                endpointOverride = settings.aiApiEndpoint.value,
            )
        },
    )

    private class CachedAdvice(val advice: AiDjAdvice, val atMs: Long)
    private class CachedMerge(val plan: AiDjMergePlan, val atMs: Long)

    private data class ResolvedConfig(
        val rawKey: String,
        val provider: AiApiProvider,
        val model: String,
        val endpoint: String,
        val providerLabel: String,
    )

    private data class CallOutcome(
        val httpCode: Int? = null,
        val rawBody: String = "",
        val latencyMs: Long = 0L,
        val error: Throwable? = null,
    )

    private val cache = ConcurrentHashMap<String, CachedAdvice>()
    private val mergeCache = ConcurrentHashMap<String, CachedMerge>()

    private val adviseClient: OkHttpClient by lazy {
        http.newBuilder()
            .connectTimeout(3000L, TimeUnit.MILLISECONDS)
            .readTimeout(5000L, TimeUnit.MILLISECONDS)
            .writeTimeout(3000L, TimeUnit.MILLISECONDS)
            .build()
    }

    private val probeClient: OkHttpClient by lazy {
        http.newBuilder()
            .connectTimeout(5000L, TimeUnit.MILLISECONDS)
            .readTimeout(10_000L, TimeUnit.MILLISECONDS)
            .writeTimeout(5000L, TimeUnit.MILLISECONDS)
            .build()
    }

    fun clearCache() {
        cache.clear()
        mergeCache.clear()
    }

    /** Verifies whether the configured OpenAI-compatible or Gemini endpoint is reachable and responding. */
    suspend fun checkConnection(): AiApiCheckResult {
        val rawConfig = configProvider()
        val resolved = resolveConfig(rawConfig)
        val now = System.currentTimeMillis()

        if (!AiDjAdvisorCodec.isConfigured(rawConfig.apiKey, rawConfig.provider, rawConfig.endpointOverride)) {
            return publishCheck(
                AiApiCheckResult(
                    state = AiApiCheckState.FAILED,
                    providerLabel = resolved.providerLabel,
                    model = resolved.model,
                    endpoint = resolved.endpoint,
                    message = "Add an API key or set an OpenAI-compatible Base URL first",
                    checkedAtMs = now,
                ),
            )
        }
        if (resolved.provider == AiApiProvider.GEMINI && resolved.rawKey.isBlank()) {
            return publishCheck(
                AiApiCheckResult(
                    state = AiApiCheckState.FAILED,
                    providerLabel = resolved.providerLabel,
                    model = resolved.model,
                    endpoint = resolved.endpoint,
                    message = "Gemini requires an API key (or choose OpenAI / Custom for local URLs)",
                    checkedAtMs = now,
                ),
            )
        }

        publishCheck(
            AiApiCheckResult(
                state = AiApiCheckState.CHECKING,
                providerLabel = resolved.providerLabel,
                model = resolved.model,
                endpoint = resolved.endpoint,
                message = "Testing ${resolved.model}…",
                checkedAtMs = now,
            ),
        )

        val pingPrompt = AiDjAdvisorCodec.buildPingPrompt()
        val bodyJson = if (resolved.provider == AiApiProvider.GEMINI) {
            AiDjAdvisorCodec.buildGeminiRequestBody(pingPrompt, maxTokens = 16, jsonMode = false)
        } else {
            AiDjAdvisorCodec.buildOpenAiRequestBody(resolved.model, pingPrompt, maxTokens = 16, jsonMode = false)
        }

        val outcome = executeCompletion(resolved, bodyJson, useProbeClient = true)
        val result = interpretCheckOutcome(resolved, outcome, expectJsonAdvice = false)
        return publishCheck(result)
    }

    suspend fun advise(
        current: Track,
        candidates: List<Station.RecommendationCandidate>,
        style: DjRemixStyle,
    ): AiDjAdvice? {
        val rawConfig = configProvider()
        if (!AiDjAdvisorCodec.isConfigured(rawConfig.apiKey, rawConfig.provider, rawConfig.endpointOverride)) return null
        val unique = candidates.distinctBy { it.track.id }.take(12)
        if (unique.isEmpty()) return null

        val resolved = resolveConfig(rawConfig)
        val cacheKey = "${current.id.value}|${style.key}|${resolved.provider.key}|${resolved.model}|${resolved.endpoint}|${unique.joinToString(",") { it.track.id.value }}"

        cache[cacheKey]?.takeIf { System.currentTimeMillis() - it.atMs < CACHE_TTL_MS }?.let {
            return it.advice
        }

        val currentAnalysis = AutomixState.cachedAnalysis(current.id.value)
        val currentBrief = AiDjTrackBrief(
            index = -1,
            id = current.id.value,
            title = current.title,
            artist = current.artists.joinToString(", ") { it.name },
            bpm = currentAnalysis?.bpm?.takeIf { it > 0.0 },
            key = currentAnalysis?.key.orEmpty(),
            durationSec = ((current.durationMs ?: 0L) / 1000L).toInt().coerceAtLeast(0),
        )
        val briefList = unique.mapIndexed { idx, c ->
            val a = AutomixState.cachedAnalysis(c.track.id.value)
            AiDjTrackBrief(
                index = idx,
                id = c.track.id.value,
                title = c.track.title,
                artist = c.track.artists.joinToString(", ") { it.name },
                bpm = a?.bpm?.takeIf { it > 0.0 },
                key = a?.key.orEmpty(),
                durationSec = ((c.track.durationMs ?: 0L) / 1000L).toInt().coerceAtLeast(0),
            )
        }

        val prompt = AiDjAdvisorCodec.buildPrompt(currentBrief, briefList, style)
        val text = runJsonPrompt(resolved, prompt, maxTokens = 280) ?: return null
        val advice = AiDjAdvisorCodec.parseAdvice(text, unique.size, resolved.providerLabel)

        if (advice != null) {
            if (cache.size > 48) cache.clear()
            cache[cacheKey] = CachedAdvice(advice, System.currentTimeMillis())
        }
        return advice
    }

    /**
     * Queries the configured OpenAI-compatible or Gemini API to pick an optimal mid-song or outro
     * merge point (`outFrac`, `inFrac`, overlap `bars`, and transition `fx`) between [current] and [next].
     */
    suspend fun planDjMerge(
        current: Track,
        next: Track,
        currentPosSec: Double,
        outDurationSec: Double,
        inDurationSec: Double,
        currentAnalysis: TrackAnalysis,
        nextAnalysis: TrackAnalysis,
        style: DjRemixStyle,
        forceRefresh: Boolean = false,
    ): AiDjMergePlan? {
        val rawConfig = configProvider()
        if (!AiDjAdvisorCodec.isConfigured(rawConfig.apiKey, rawConfig.provider, rawConfig.endpointOverride)) return null

        val resolved = resolveConfig(rawConfig)
        val safeOutDur = outDurationSec.coerceAtLeast(1.0)
        val minOutFrac = kotlin.math.max(0.22, ((currentPosSec / safeOutDur) + 0.04).coerceAtMost(0.90))
        val posBucket = ((currentPosSec / safeOutDur) * 5).toInt()
        val cacheKey = "${current.id.value}->${next.id.value}|${style.key}|${resolved.provider.key}|${resolved.model}|" +
            "${resolved.endpoint}|${currentAnalysis.phraseBoundaries.size}|${nextAnalysis.phraseBoundaries.size}|$posBucket"

        if (!forceRefresh) {
            mergeCache[cacheKey]?.takeIf { System.currentTimeMillis() - it.atMs < CACHE_TTL_MS }?.let {
                return it.plan
            }
        }

        val prompt = AiDjAdvisorCodec.buildMergePrompt(
            outgoing = currentAnalysis,
            incoming = nextAnalysis,
            outTitle = current.title,
            outArtist = current.artists.joinToString(", ") { it.name },
            outDurationSec = outDurationSec,
            inTitle = next.title,
            inArtist = next.artists.joinToString(", ") { it.name },
            inDurationSec = inDurationSec,
            currentPosSec = currentPosSec,
            style = style,
        )
        val text = runJsonPrompt(resolved, prompt, maxTokens = 320) ?: return null
        val plan = AiDjAdvisorCodec.parseMergePlan(
            rawText = text,
            sourceLabel = resolved.providerLabel,
            minOutFraction = minOutFrac,
        )
        if (plan != null) {
            if (mergeCache.size > 48) mergeCache.clear()
            mergeCache[cacheKey] = CachedMerge(plan, System.currentTimeMillis())
        }
        return plan
    }

    private suspend fun runJsonPrompt(
        resolved: ResolvedConfig,
        prompt: String,
        maxTokens: Int,
    ): String? {
        val bodyJson = if (resolved.provider == AiApiProvider.GEMINI) {
            AiDjAdvisorCodec.buildGeminiRequestBody(prompt, maxTokens = maxTokens, jsonMode = true)
        } else {
            AiDjAdvisorCodec.buildOpenAiRequestBody(resolved.model, prompt, maxTokens = maxTokens, jsonMode = true)
        }
        val outcome = executeCompletion(resolved, bodyJson, useProbeClient = false)
        publishCheck(interpretCheckOutcome(resolved, outcome, expectJsonAdvice = true))
        if (outcome.error != null || (outcome.httpCode ?: 0) !in 200..299) return null
        return extractReply(resolved.provider, outcome.rawBody)
    }

    private fun resolveConfig(rawConfig: AiApiRuntimeConfig): ResolvedConfig {
        val rawKey = rawConfig.apiKey.trim()
        val endpointOverride = rawConfig.endpointOverride.trim()
        val provider = AiDjAdvisorCodec.detectProvider(rawKey, rawConfig.provider, endpointOverride)
        val model = rawConfig.modelOverride.trim().ifBlank { AiDjAdvisorCodec.defaultModel(provider) }
        val endpoint = AiDjAdvisorCodec.resolvedEndpoint(provider, model, endpointOverride)
        val label = when {
            provider == AiApiProvider.GEMINI -> "Gemini AI"
            else -> AiDjAdvisorCodec.matchingPreset(endpoint)?.takeIf { it != app.aether.automix.OpenAiPreset.CUSTOM }?.label ?: "OpenAI"
        }
        return ResolvedConfig(
            rawKey = rawKey,
            provider = provider,
            model = model,
            endpoint = endpoint,
            providerLabel = label,
        )
    }

    private suspend fun executeCompletion(
        resolved: ResolvedConfig,
        bodyJson: String,
        useProbeClient: Boolean,
    ): CallOutcome = withContext(Dispatchers.IO) {
        val startedNs = System.nanoTime()
        try {
            val builder = Request.Builder()
                .url(resolved.endpoint)
                .header("Content-Type", "application/json")
                .post(bodyJson.toRequestBody(JSON_MEDIA))
            if (resolved.provider == AiApiProvider.GEMINI) {
                if (resolved.rawKey.isNotBlank()) builder.header("x-goog-api-key", resolved.rawKey)
            } else {
                if (resolved.rawKey.isNotBlank()) builder.header("Authorization", "Bearer ${resolved.rawKey}")
            }
            val client = if (useProbeClient) probeClient else adviseClient
            client.newCall(builder.build()).await().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val ms = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
                CallOutcome(httpCode = resp.code, rawBody = raw, latencyMs = ms)
            }
        } catch (t: Throwable) {
            val ms = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
            CallOutcome(latencyMs = ms, error = t)
        }
    }

    private fun interpretCheckOutcome(
        resolved: ResolvedConfig,
        outcome: CallOutcome,
        expectJsonAdvice: Boolean,
    ): AiApiCheckResult {
        val now = System.currentTimeMillis()
        if (outcome.error != null) {
            val reason = AiDjAdvisorCodec.classifyFailure(
                httpCode = null,
                errorMessage = null,
                exceptionName = outcome.error::class.simpleName,
                exceptionMessage = outcome.error.message,
            )
            return AiApiCheckResult(
                state = AiApiCheckState.FAILED,
                providerLabel = resolved.providerLabel,
                model = resolved.model,
                endpoint = resolved.endpoint,
                latencyMs = outcome.latencyMs,
                message = reason,
                checkedAtMs = now,
            )
        }

        val code = outcome.httpCode ?: 0
        if (code !in 200..299) {
            val parsedErr = AiDjAdvisorCodec.extractErrorMessage(outcome.rawBody)
            return AiApiCheckResult(
                state = AiApiCheckState.FAILED,
                providerLabel = resolved.providerLabel,
                model = resolved.model,
                endpoint = resolved.endpoint,
                httpCode = code,
                latencyMs = outcome.latencyMs,
                message = AiDjAdvisorCodec.classifyFailure(code, parsedErr),
                checkedAtMs = now,
            )
        }

        val reply = extractReply(resolved.provider, outcome.rawBody)
        if (reply.isNullOrBlank()) {
            val parsedErr = AiDjAdvisorCodec.extractErrorMessage(outcome.rawBody)
            val msg = if (!parsedErr.isNullOrBlank()) {
                parsedErr
            } else if (expectJsonAdvice) {
                "HTTP $code returned empty completion"
            } else {
                "HTTP $code didn't return an OpenAI/Gemini chat reply — check Base URL"
            }
            return AiApiCheckResult(
                state = AiApiCheckState.FAILED,
                providerLabel = resolved.providerLabel,
                model = resolved.model,
                endpoint = resolved.endpoint,
                httpCode = code,
                latencyMs = outcome.latencyMs,
                message = msg,
                checkedAtMs = now,
            )
        }

        val preview = reply.replace('\n', ' ').trim().take(36)
        return AiApiCheckResult(
            state = AiApiCheckState.WORKING,
            providerLabel = resolved.providerLabel,
            model = resolved.model,
            endpoint = resolved.endpoint,
            httpCode = code,
            latencyMs = outcome.latencyMs,
            message = "Working · ${outcome.latencyMs} ms · HTTP $code",
            replyPreview = preview,
            checkedAtMs = now,
        )
    }

    private fun extractReply(provider: AiApiProvider, rawBody: String): String? =
        if (provider == AiApiProvider.GEMINI) {
            AiDjAdvisorCodec.extractModelTextFromGemini(rawBody)
        } else {
            AiDjAdvisorCodec.extractModelTextFromOpenAi(rawBody)
        }

    private fun publishCheck(result: AiApiCheckResult): AiApiCheckResult {
        AutomixState.aiApiCheck.value = result
        return result
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private const val CACHE_TTL_MS = 10 * 60_000L
    }
}
