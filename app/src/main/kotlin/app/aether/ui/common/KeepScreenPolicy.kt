package app.aether.ui.common

import app.aether.core.model.PlaybackStatus
import java.util.Collections
import java.util.IdentityHashMap
import java.util.WeakHashMap

/** Statuses representing an active listening session (including brief seeks or track transitions). */
internal fun isActivePlaybackStatus(status: PlaybackStatus): Boolean = when (status) {
    PlaybackStatus.PLAYING,
    PlaybackStatus.BUFFERING,
    PlaybackStatus.LOADING,
    PlaybackStatus.SEEKING,
    -> true
    PlaybackStatus.IDLE,
    PlaybackStatus.PAUSED,
    PlaybackStatus.ENDED,
    PlaybackStatus.ERROR,
    -> false
}

/** Whether the display should be kept awake for this screen right now. */
internal fun shouldKeepScreenOn(
    enabled: Boolean,
    screenVisible: Boolean,
    status: PlaybackStatus,
): Boolean = enabled && screenVisible && isActivePlaybackStatus(status)

/**
 * Coordinates `keepScreenOn` across multiple simultaneous Composables (Now Playing and Lyrics)
 * sharing one host view so dismissing or pausing one never clears the other's active hold.
 */
internal class KeepScreenCoordinator {
    private val locks = WeakHashMap<Any, MutableSet<Any>>()

    fun update(host: Any, token: Any, active: Boolean, apply: (Boolean) -> Unit) {
        val set = locks[host]
        val changed = if (active) {
            val target = set ?: Collections.newSetFromMap(IdentityHashMap<Any, Boolean>()).also { locks[host] = it }
            target.add(token)
        } else {
            set?.remove(token) == true
        }
        val shouldStayOn = locks[host]?.isNotEmpty() == true
        if (!shouldStayOn) locks.remove(host)
        if (changed || !shouldStayOn) {
            apply(shouldStayOn)
        }
    }
}
