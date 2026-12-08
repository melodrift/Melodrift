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
 * Color roles for the kinetic lyric poster stage: lifted directly from the playing track's
 * cover via [AmbientColors.distinctCoverColors], keeping single-hue albums pure to their own
 * colour and expanding multi-colour covers into up to four synced perimeter and text glow tones.
 */
data class KineticPalette(
    val ink: Color,
    val accent: Color,
    val deepAccent: Color,
    val onAccent: Color,
    val frameGlow: Color,
    val glowColors: List<Color>,
    val isMultiColor: Boolean,
) {
    companion object {
        private val DefaultGlow = Color(0xFFF2C15A)

        val Default = KineticPalette(
            ink = Color(0xFFF6EFE4),
            accent = Color(0xFFF4BA5A),
            deepAccent = Color(0xFFA94D19),
            onAccent = Color(0xFF14100C),
            frameGlow = DefaultGlow,
            glowColors = listOf(DefaultGlow),
            isMultiColor = false,
        )

        private const val CHROMATIC_SATURATION_MIN = 0.12f
        private const val MULTI_COLOR_HUE_THRESHOLD_DEG = 20f

        /** Derives a crisp, album-synced single- or multi-colour poster palette from artwork swatches. */
        fun fromSwatches(swatches: List<Color>): KineticPalette {
            if (swatches.isEmpty()) return Default

            val chromatic = swatches.filter { AmbientColors.saturationOf(it) >= CHROMATIC_SATURATION_MIN }
            val distinctHues = buildList<Color> {
                for (c in chromatic) {
                    if (size < 4 && none { AmbientColors.hueDistanceDeg(it, c) < MULTI_COLOR_HUE_THRESHOLD_DEG }) {
                        add(c)
                    }
                }
            }

            val isMulti = distinctHues.size >= 2
            val sourcePalette = when {
                isMulti -> distinctHues
                chromatic.isNotEmpty() -> listOf(chromatic.first())
                else -> listOf(swatches.first())
            }

            val tunedGlows = sourcePalette.mapIndexed { idx, c ->
                AmbientColors.tunedRange(
                    color = c,
                    minSaturation = 0.54f,
                    minLightness = if (idx == 0) 0.62f else 0.56f,
                    maxLightness = 0.78f,
                )
            }

            val primaryGlow = tunedGlows.first()
            val primaryAccent = AmbientColors.tunedRange(
                color = sourcePalette.first(),
                minSaturation = 0.48f,
                minLightness = 0.60f,
                maxLightness = 0.76f,
            )
            val secondarySource = sourcePalette.getOrElse(1) { swatches.getOrElse(1) { sourcePalette.first() } }
            val deep = AmbientColors.tunedRange(
                color = secondarySource,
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
                glowColors = tunedGlows,
                isMultiColor = isMulti,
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
