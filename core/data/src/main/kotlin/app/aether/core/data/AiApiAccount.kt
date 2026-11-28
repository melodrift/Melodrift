package app.aether.core.data

import android.content.Context
import kotlinx.coroutines.flow.StateFlow

/**
 * Holds an optional external AI API key (Google Gemini or OpenAI-compatible) sealed at rest using
 * AURA's Android Keystore AES-256-GCM store so credentials never leave the device in plaintext.
 */
class AiApiAccount(context: Context) {

    private val store = SealedStore(
        context = context,
        prefsName = "aura_ai_api",
        keyAlias = "aura.ai.apikey",
        entryKey = "api_key",
    )

    val apiKey: StateFlow<String?> = store.value

    fun save(rawKey: String): Boolean {
        val cleaned = cleanKey(rawKey) ?: return false
        store.save(cleaned)
        return true
    }

    fun clear() = store.clear()

    companion object {
        fun cleanKey(raw: String?): String? {
            val trimmed = raw?.trim().orEmpty()
            return trimmed.takeIf { it.length >= 12 && !it.contains('\n') && !it.contains('\r') }
        }

        fun mask(key: String?): String {
            val k = key?.trim().orEmpty()
            if (k.length <= 8) return if (k.isEmpty()) "" else "••••"
            return "${k.take(4)}••••${k.takeLast(4)}"
        }
    }
}
