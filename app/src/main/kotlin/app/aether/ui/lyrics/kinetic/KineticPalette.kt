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
 * Color roles for the kinetic lyric poster stage, derived directly from BitChord's 4-color
 * [AmbientColors.of] mesh/Canvas palette so kinetic glow, perimeter sweeps, and text highlights
 * move in lockstep with Now Playing's orbiting background and active Canvas video.
 */
data class KineticPalette(
    val ink: Color,
    val accent: Color,
    val deepAccent: Color,
    val onAccent: Color,
    val frameGlow: Color,
    val meshColors: List<Color>,
    val glowColors: List<Color>,
    val meshGround: Color,
) {
    companion object {
        private val DefaultMesh = listOf(
            Color(0xFFCC8B32),
            Color(0xFF9F5328),
            Color(0xFFE0A44B),
            Color(0xFF7D3B1D),
        )
        private val DefaultGlows = listOf(
            Color(0xFFF2C15A),
            Color(0xFFE68A4F),
            Color(0xFFF6D27A),
            Color(0xFFC46B3B),
        )

        val Default = KineticPalette(
            ink = Color(0xFFF6EFE4),
            accent = DefaultGlows.first(),
            deepAccent = Color(0xFFA94D19),
            onAccent = Color(0xFF14100C),
            frameGlow = DefaultGlows.first(),
            meshColors = DefaultMesh,
            glowColors = DefaultGlows,
            meshGround = AmbientColors.dimmed(DefaultMesh.first()),
        )

        /** Builds a 4-color kinetic glow palette from BitChord's [AmbientColors.of] swatches. */
        fun fromSwatches(swatches: List<Color>): KineticPalette {
            if (swatches.isEmpty()) return Default

            val mesh = List(4) { idx -> swatches[idx % swatches.size] }
            val meshGround = AmbientColors.dimmed(mesh.first())
            val glows = mesh.mapIndexed { idx, color ->
                AmbientColors.tunedRange(
                    color = color,
                    minSaturation = 0.50f,
                    minLightness = if (idx == 0) 0.58f else 0.52f,
                    maxLightness = 0.76f,
                )
            }

            val primaryGlow = glows.first()
            val primaryAccent = AmbientColors.tunedRange(
                color = mesh.first(),
                minSaturation = 0.48f,
                minLightness = 0.60f,
                maxLightness = 0.76f,
            )
            val deep = AmbientColors.tunedRange(
                color = mesh.getOrElse(1) { mesh.first() },
                minSaturation = 0.44f,
                minLightness = 0.30f,
                maxLightness = 0.46f,
            )
            val onAccent = if (primaryAccent.luminance() > 0.36f) Color(0xFF120E0A) else Color(0xFFFAF5EE)

            return KineticPalette(
                ink = Color(0xFFF7F0E6),
                accent = primaryAccent,
                deepAccent = deep,
                onAccent = onAccent,
                frameGlow = primaryGlow,
                meshColors = mesh,
                glowColors = glows,
                meshGround = meshGround,
            )
        }
    }
}

private const val PALETTE_PX = 128

/**
 * Remembers the active [KineticPalette] for [artwork], sourcing BitChord's 4 orbiting mesh colors
 * via [AmbientColors.of] and seamlessly switching to [overrideMeshColors] when a Canvas frame supplies them.
 */
@Composable
internal fun rememberKineticPalette(
    artwork: Artwork,
    overrideMeshColors: List<Color>? = null,
): KineticPalette {
    val url = artwork.url(PALETTE_PX)
    val picture = rememberPicture(url, PALETTE_PX, software = true)
    var coverMesh by remember(url) { mutableStateOf<List<Color>>(emptyList()) }
    LaunchedEffect(url, picture) {
        if (picture != null) {
            coverMesh = withContext(Dispatchers.Default) { AmbientColors.of(picture) }
        }
    }
    val effective = if (!overrideMeshColors.isNullOrEmpty()) overrideMeshColors else coverMesh
    return remember(effective) { KineticPalette.fromSwatches(effective) }
}
