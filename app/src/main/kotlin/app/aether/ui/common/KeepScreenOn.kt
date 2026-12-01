package app.aether.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

private val AppKeepScreenCoordinator = KeepScreenCoordinator()

/** Keeps the host view awake while [active] is true, releasing its own token cleanly on leave. */
@Composable
internal fun KeepScreenOnEffect(active: Boolean) {
    val view = LocalView.current
    val token = remember { Any() }
    DisposableEffect(view, active) {
        AppKeepScreenCoordinator.update(view, token, active) { keepOn ->
            view.keepScreenOn = keepOn
        }
        onDispose {
            AppKeepScreenCoordinator.update(view, token, active = false) { keepOn ->
                view.keepScreenOn = keepOn
            }
        }
    }
}
