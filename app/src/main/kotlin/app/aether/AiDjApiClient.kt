package app.aether

import app.aether.automix.AiApiProvider
import app.aether.automix.AiDjAdvice
import app.aether.automix.AiDjAdvisorCodec
import app.aether.automix.AiDjTrackBrief
import app.aether.automix.DjRemixStyle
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

/**
 * Fast, non-blocking external AI curator client supporting Gemini and OpenAI-compatible APIs
 * using keys stored in Android Keystore via [AiApiAccount]. Falls back cleanly to null whenever
 * no key is set or a request exceeds its tight 2.2s budget so local ONNX mixing stays instant.
 */
class AiDjApiClient(
    private val http: OkHttpClient,
    private val account: AiApiAccount,
    private val settings: Settings,
) {
    private class CachedAdvice(val advice: AiDjAdvice, val atMs: Long)

    private val cache = ConcurrentHashMap<String, CachedAdvice>()
    private val fastClient: OkHttpClient by lazy {
        http.newBuilder()
            .connectTimeout(1500L, TimeUnit.MILLISECONDS)
            .readTimeout(2200L, TimeUnit.MILLISECONDS)
            .writeTimeout(1500L, TimeUnit.MILLISECONDS)
            .build()
    }

    suspend fun advise(
        current: Track,
        candidates: List<Station.RecommendationCandidate>,
        style: DjRemixStyle,
    ): AiDjAdvice? {
        val rawKey = account.apiKey.value?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val unique = candidates.distinctBy { it.track.id }.take(12)
        if (unique.isEmpty()) return null

        val selected = AiApiProvider.fromKey(settings.aiApiProvider.value)
        val resolved = AiDjAdvisorCodec.detectProvider(rawKey, selected)
        val model = settings.aiApiModel.value.ifBlank { AiDjAdvisorCodec.defaultModel(resolved) }
        val endpoint = settings.aiApiEndpoint.value.ifBlank { AiDjAdvisorCodec.defaultEndpoint(resolved, model) }
        val cacheKey = "${current.id.value}|${style.key}|${resolved.key}|$model|${unique.joinToString(",") { it.track.id.value }}"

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
        val sourceLabel = if (resolved == AiApiProvider.GEMINI) "Gemini AI" else "OpenAI"

        return withContext(Dispatchers.IO) {
            runCatching {
                val request = if (resolved == AiApiProvider.GEMINI) {
                    val body = AiDjAdvisorCodec.buildGeminiRequestBody(prompt).toRequestBody(JSON_MEDIA)
                    Request.Builder()
                        .url(endpoint)
                        .header("x-goog-api-key", rawKey)
                        .header("Content-Type", "application/json")
                        .post(body)
                        .build()
                } else {
                    val body = AiDjAdvisorCodec.buildOpenAiRequestBody(model, prompt).toRequestBody(JSON_MEDIA)
                    Request.Builder()
                        .url(endpoint)
                        .header("Authorization", "Bearer $rawKey")
                        .header("Content-Type", "application/json")
                        .post(body)
                        .build()
                }
                fastClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val raw = resp.body?.string().orEmpty()
                    val text = if (resolved == AiApiProvider.GEMINI) {
                        AiDjAdvisorCodec.extractModelTextFromGemini(raw)
                    } else {
                        AiDjAdvisorCodec.extractModelTextFromOpenAi(raw)
                    } ?: return@use null
                    AiDjAdvisorCodec.parseAdvice(text, unique.size, sourceLabel)
                }
            }.getOrNull()?.also { advice ->
                if (cache.size > 48) cache.clear()
                cache[cacheKey] = CachedAdvice(advice, System.currentTimeMillis())
            }
        }
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private const val CACHE_TTL_MS = 10 * 60_000L
    }
}
