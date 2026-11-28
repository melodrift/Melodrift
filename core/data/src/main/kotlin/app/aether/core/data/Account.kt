package app.aether.core.data

import android.content.Context
import kotlinx.coroutines.flow.StateFlow

/**
 * The listener's signed-in YouTube Music session: the cookies Google's own sign-in page left (AURA
 * never sees a password). Sealed at rest with a key that lives in the phone's Keystore and never
 * leaves it, so the session can't be read off the phone's storage. Signing out forgets it.
 */
class Account(context: Context) {
    private val store = SealedStore(context, prefsName = "account", keyAlias = "aether.session", entryKey = "sealed")

    /** The session's `Cookie` header, or null when signed out. */
    val cookies: StateFlow<String?> = store.value

    fun signIn(cookieHeader: String) = store.save(cookieHeader)

    fun signOut() = store.clear()
}
