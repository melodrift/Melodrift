package app.aether.core.data

import android.content.Context
import kotlinx.coroutines.flow.StateFlow

/**
 * The listener's signed-in Spotify web session (`sp_dc` cookie from Spotify's own login page or
 * pasted directly). Sealed at rest with a dedicated Android Keystore AES-256-GCM key so it stays on
 * the phone and never touches disk in plaintext.
 */
class SpotifyAccount(context: Context) {
    private val store = SealedStore(context, prefsName = "spotify_account", keyAlias = "aura.spotify.session", entryKey = "sp_dc")

    /** The cleaned `sp_dc` cookie value, or null when signed out. */
    val cookies: StateFlow<String?> = store.value

    fun signIn(rawCookie: String): Boolean {
        val clean = cleanSpDc(rawCookie) ?: return false
        store.save(clean)
        return true
    }

    fun signOut() = store.clear()

    companion object {
        /** Extracts a bare `sp_dc` token even if pasted as `sp_dc=...;` or with surrounding whitespace. */
        fun cleanSpDc(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val candidate = if (trimmed.contains("sp_dc=")) {
                trimmed.split(";").map { it.trim() }.firstOrNull { it.startsWith("sp_dc=") }?.substringAfter("=")?.trim()
            } else {
                trimmed.substringBefore(";").trim()
            }
            return candidate?.takeIf { it.isNotBlank() }
        }
    }
}
