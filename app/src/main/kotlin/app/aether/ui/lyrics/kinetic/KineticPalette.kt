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
 * Color roles for the kinetic lyric poster stage: lifted from the playing track's dominant
 * cover swatch via [AmbientColors.distinctCoverColors], keeping both single-hue and multi-colour
 * sleeves unified around one synced primary glow and accent colour (or pure neutral monochrome).
 */
data class KineticPalette(
    val ink: Color,
    val accent: Color,
    val deepAccent: Color,
    val onAccent: Color,
    val frameGlow: Color,
) {
    companion object {
        private val DefaultGlow = Color(0xFFF2C15A)

        val Default = KineticPalette(
            ink = Color(0xFFF6EFE4),
            accent = Color(0xFFF4BA5A),
            deepAccent = Color(0xFFA94D19),
            onAccent = Color(0xFF14100C),
            frameGlow = DefaultGlow,
        )

        private const val CHROMATIC_SATURATION_MIN = 0.12f

        /** Derives a single unified, album-synced poster palette from artwork swatches. */
        fun fromSwatches(swatches: List<Color>): KineticPalette {
            if (swatches.isEmpty()) return Default

            val dominantSource = swatches.firstOrNull {
                AmbientColors.saturationOf(it) >= CHROMATIC_SATURATION_MIN
            } ?: swatches.first()

            val primaryGlow = AmbientColors.tunedRange(
                color = dominantSource,
                minSaturation = 0.54f,
                minLightness = 0.62f,
                maxLightness = 0.78f,
            )
            val primaryAccent = AmbientColors.tunedRange(
                color = dominantSource,
                minSaturation = 0.48f,
                minLightness = 0.60f,
                maxLightness = 0.76f,
            )
            val deep = AmbientColors.tunedRange(
                color = dominantSource,
                minSaturation = 0.48f,
                minLightness = 0.34f,
                maxLightness = 0.48f,
            )
            val onAccent = if (primaryAccent.luminance() > 0.36f) Color(0xFF120E0A) else Color(0xFFFAF5EE)

            return KineticPalette(
                ink = Color(0xFFF7F0E6),
                accent = primaryAccent,
                deepAccent = deep,
                onAccent = onAccent,
                frameGlow = primaryGlow,
            )
        }
    }
}

private const val PALETTE_PX = 128

/** Remembers the active [KineticPalette] for [artwork], extracting cover colours off the main thread. */
@Composable
internal fun rememberKineticPalette(artwork: Artwork): KineticPalette {
    val url = artwork.url(PALETTE_PX)
    val picture = rememberPicture(url, PALETTE_PX, software = true)
    var palette by remember(url) { mutableStateOf(KineticPalette.Default) }
    LaunchedEffect(url, picture) {
        if (picture != null) {
            palette = withContext(Dispatchers.Default) {
                KineticPalette.fromSwatches(AmbientColors.distinctCoverColors(picture))
            }
        }
    }
    return palette
}
