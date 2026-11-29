package app.aether.core.data

import android.content.Context

/** Dedicated encrypted configuration, including the API key. */
class DjAiSettings(context: Context) {
    private val store = SealedStore(context, "dj_ai", "aura.dj.ai", "config")
    fun read(): String? = store.value.value
    fun save(config: String) = store.save(config)
    fun clear() = store.clear()
}
