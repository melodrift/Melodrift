package app.aether.ui.lyrics.kinetic

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.aether.core.designsystem.art.AmbientColors
import app.aether.core.designsystem.art.rememberPicture
import app.aether.core.model.Artwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Color roles for the kinetic lyric poster stage, matched directly to the playing track's
 * album cover/poster via [AmbientColors.posterColor], keeping true poster hue and saturation intact.
 */
data class KineticPalette(
    val ink: Color,
    val accent: Color,
    val deepAccent: Color,
    val onAccent: Color,
    val frameGlow: Color,
) {
    companion object {
        private const val CHROMATIC_SATURATION_MIN = 0.12f

        val Default = KineticPalette(
            ink = Color(0xFFF6EFE4),
            accent = Color(0xFFF4BA5A),
            deepAccent = Color(0xFFA94D19),
            onAccent = Color(0xFF14100C),
            frameGlow = Color(0xFFF2C15A),
        )

        /** Builds a poster-matched kinetic palette from a single extracted poster colour. */
        fun fromPosterColor(posterColor: Color?): KineticPalette {
            val source = posterColor ?: return Default
            return fromSwatches(listOf(source))
        }

        /** Builds a poster-matched kinetic palette from ordered album cover swatches. */
        fun fromSwatches(swatches: List<Color>): KineticPalette {
            if (swatches.isEmpty()) return Default

            val mainSource = swatches.firstOrNull {
                AmbientColors.saturationOf(it) >= CHROMATIC_SATURATION_MIN
            } ?: swatches.first()

            val exactGlow = AmbientColors.withLightnessBounds(
                color = mainSource,
                minLightness = 0.30f,
                maxLightness = 0.88f,
            )
            val deep = AmbientColors.withLightnessBounds(
                color = mainSource,
                minLightness = 0.16f,
                maxLightness = 0.42f,
                lightnessScale = 0.62f,
            )
            val onAccent = if (exactGlow.luminance() > 0.36f) Color(0xFF120E0A) else Color(0xFFFAF5EE)

            return KineticPalette(
                ink = Color(0xFFF7F0E6),
                accent = exactGlow,
                deepAccent = deep,
                onAccent = onAccent,
                frameGlow = exactGlow,
            )
        }
    }
}

private const val PALETTE_PX = 128

/** Remembers the active [KineticPalette] matched directly to [artwork]'s album poster off the main thread. */
@Composable
internal fun rememberKineticPalette(artwork: Artwork): KineticPalette {
    val url = artwork.url(PALETTE_PX)
    val picture = rememberPicture(url, PALETTE_PX, software = true)
    var palette by remember(url) { mutableStateOf(KineticPalette.Default) }
    LaunchedEffect(url, picture) {
        if (picture != null) {
            palette = withContext(Dispatchers.Default) {
                KineticPalette.fromPosterColor(AmbientColors.posterColor(picture))
            }
        }
    }
    return palette
}
