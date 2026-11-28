package app.aether.ui.player

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.aether.core.designsystem.component.GlassPill
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.PlaybackState
import app.aether.ui.LocalActions

@Composable
internal fun ManualRemixSheet(state: PlaybackState, onDismiss: () -> Unit) {
    val actions = LocalActions.current
    var seconds by rememberSaveable { mutableIntStateOf(6) }
    var message by remember(state.index, state.isPlaying) { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Txt("Manual remix", Type.Display)
        Txt("Playing · " + (state.current?.title ?: "No track"), Type.Meta)
        Txt("Next · " + (state.upcoming.firstOrNull()?.title ?: "Choose Play next from a track menu"), Type.Meta)
        Txt("Blend duration", Type.TitleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(3, 6, 12).forEach { duration ->
                GlassPill("${duration}s", lit = duration == seconds, onClick = { seconds = duration })
            }
        }
        val ready = state.isPlaying && state.upcoming.isNotEmpty() && !state.bitPerfect
        GlassPill("Blend into next track", onClick = if (ready) ({
            if (actions.playback.blendNext(seconds)) onDismiss()
            else message = "Blend unavailable during this playback."
        }) else null)
        if (state.bitPerfect) Txt("Bit-perfect playback is active.", Type.Meta)
        else if (!state.isPlaying) Txt("Start playback to blend.", Type.Meta)
        if (message.isNotEmpty()) Txt(message, Type.Meta)
        GlassPill("Done", onClick = onDismiss)
    }
}
