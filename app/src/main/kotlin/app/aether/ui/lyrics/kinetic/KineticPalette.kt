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
 * Color roles for the kinetic lyric poster stage, derived from BitChord's primary
 * [AmbientColors.of] mesh/Canvas colour so both the orbiting background blobs and kinetic
 * perimeter/text glow move together around a single unified album/Canvas hue.
 */
data class KineticPalette(
    val ink: Color,
    val accent: Color,
    val deepAccent: Color,
    val onAccent: Color,
    val frameGlow: Color,
    val meshColors: List<Color>,
    val meshGround: Color,
) {
    /** Returns the 5-colour `[c0, c1, c2, c3, ground]` list expected by [app.aether.ui.player.AmbientLight]. */
    fun meshLights(): List<Color> = meshColors.take(4).let { base ->
        val padded = if (base.size == 4) base else List(4) { i -> base.getOrElse(i) { frameGlow } }
        padded + meshGround
    }

    companion object {
        private const val CHROMATIC_SATURATION_MIN = 0.10f
        private val DefaultMain = Color(0xFFCC8B32)
        private val DefaultMesh = listOf(
            Color(0xFFCC8B32),
            Color(0xFFA96E24),
            Color(0xFFE0A44B),
            Color(0xFF8C561B),
        )

        val Default = KineticPalette(
            ink = Color(0xFFF6EFE4),
            accent = Color(0xFFF4BA5A),
            deepAccent = Color(0xFFA94D19),
            onAccent = Color(0xFF14100C),
            frameGlow = Color(0xFFF2C15A),
            meshColors = DefaultMesh,
            meshGround = AmbientColors.dimmed(DefaultMain),
        )

        /** Builds a single-hue kinetic poster & mesh palette from BitChord's [AmbientColors.of] swatches. */
        fun fromSwatches(swatches: List<Color>): KineticPalette {
            if (swatches.isEmpty()) return Default

            val mainSource = swatches.firstOrNull {
                AmbientColors.saturationOf(it) >= CHROMATIC_SATURATION_MIN
            } ?: swatches.first()

            val mesh = listOf(
                AmbientColors.tunedRange(mainSource, minSaturation = 0.48f, minLightness = 0.44f, maxLightness = 0.58f),
                AmbientColors.tunedRange(mainSource, minSaturation = 0.44f, minLightness = 0.32f, maxLightness = 0.46f),
                AmbientColors.tunedRange(mainSource, minSaturation = 0.48f, minLightness = 0.38f, maxLightness = 0.54f),
                AmbientColors.tunedRange(mainSource, minSaturation = 0.40f, minLightness = 0.24f, maxLightness = 0.38f),
            )
            val meshGround = AmbientColors.dimmed(mainSource)

            val primaryGlow = AmbientColors.tunedRange(
                color = mainSource,
                minSaturation = 0.52f,
                minLightness = 0.60f,
                maxLightness = 0.78f,
            )
            val primaryAccent = AmbientColors.tunedRange(
                color = mainSource,
                minSaturation = 0.48f,
                minLightness = 0.60f,
                maxLightness = 0.76f,
            )
            val deep = AmbientColors.tunedRange(
                color = mainSource,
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
                meshGround = meshGround,
            )
        }
    }
}

private const val PALETTE_PX = 128

/**
 * Remembers the active [KineticPalette] for [artwork], sourcing BitChord's single main colour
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
