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
 * Color roles for the kinetic lyric poster stage: lifted from the playing track's artwork
 * via [AmbientColors], falling back to warm amber-cream editorial poster tones on black.
 */
data class KineticPalette(
    val ink: Color,
    val accent: Color,
    val deepAccent: Color,
    val onAccent: Color,
    val frameGlow: Color,
) {
    companion object {
        val Default = KineticPalette(
            ink = Color(0xFFF6EFE4),
            accent = Color(0xFFF4BA5A),
            deepAccent = Color(0xFFA94D19),
            onAccent = Color(0xFF14100C),
            frameGlow = Color(0xFFF2C15A),
        )

        /** Derives a crisp, high-contrast poster palette from artwork swatches. */
        fun fromSwatches(swatches: List<Color>): KineticPalette {
            if (swatches.isEmpty()) return Default
            val primary = swatches.first()
            val secondary = swatches.getOrElse(1) { primary }

            val accent = AmbientColors.tunedRange(primary, minSaturation = 0.42f, minLightness = 0.62f, maxLightness = 0.78f)
            val deep = AmbientColors.tunedRange(secondary, minSaturation = 0.48f, minLightness = 0.34f, maxLightness = 0.48f)
            val glow = AmbientColors.tunedRange(accent, minSaturation = 0.55f, minLightness = 0.64f, maxLightness = 0.80f)
            val onAccent = if (accent.luminance() > 0.36f) Color(0xFF120E0A) else Color(0xFFFAF5EE)

            return KineticPalette(
                ink = Color(0xFFF7F0E6),
                accent = accent,
                deepAccent = deep,
                onAccent = onAccent,
                frameGlow = glow,
            )
        }
    }
}

private const val PALETTE_PX = 128

/** Remembers the active [KineticPalette] for [artwork], extracting swatches off the main thread. */
@Composable
internal fun rememberKineticPalette(artwork: Artwork): KineticPalette {
    val url = artwork.url(PALETTE_PX)
    val picture = rememberPicture(url, PALETTE_PX, software = true)
    var palette by remember(url) { mutableStateOf(KineticPalette.Default) }
    LaunchedEffect(picture) {
        if (picture != null) {
            palette = withContext(Dispatchers.Default) {
                KineticPalette.fromSwatches(AmbientColors.of(picture))
            }
        }
    }
    return palette
}
