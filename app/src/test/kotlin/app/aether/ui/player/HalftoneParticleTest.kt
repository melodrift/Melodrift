package app.aether.ui.player

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HalftoneParticleTest {
    @Test
    fun `transparent pixels are skipped while brighter pixels produce larger halftone dots`() {
        val w = 32
        val h = 16
        val pixels = IntArray(w * h)
        // Left cluster: dim translucent white glass pixel (a=40, rgb=255).
        for (y in 2 until 14) {
            for (x in 2 until 14) {
                pixels[y * w + x] = (40 shl 24) or 0xFFFFFF
            }
        }
        // Right cluster: opaque white glyph pixel (a=255, rgb=255).
        for (y in 2 until 14) {
            for (x in 18 until 30) {
                pixels[y * w + x] = (255 shl 24) or 0xFFFFFF
            }
        }

        val particles = sampleHalftoneParticles(pixels, w, h, density = 1f)
        assertTrue(particles.isNotEmpty())
        val dimRadius = particles.filter { it.x < 16f }.maxOf { it.radius }
        val brightRadius = particles.filter { it.x >= 16f }.maxOf { it.radius }
        assertTrue(brightRadius > dimRadius)
    }

    @Test
    fun `live button alpha crossfades into particle burst and restores cleanly at zero`() {
        assertEquals(1f, halftoneLiveAlpha(0f), 1e-5f)
        assertEquals(0f, halftoneLiveAlpha(1f), 1e-5f)
        assertEquals(0f, halftoneDotSizeFactor(0f, delay = 0f), 1e-5f)
        assertTrue(halftoneDotSizeFactor(0.25f, delay = 0.05f) > 0.5f)
        assertEquals(0f, halftoneDotSizeFactor(1f, delay = 0.45f), 1e-5f)
    }

    @Test
    fun `staggered sampling caps dot count on large surfaces`() {
        val w = 400
        val h = 200
        val pixels = IntArray(w * h) { (255 shl 24) or 0xFFFFFF }
        val particles = sampleHalftoneParticles(pixels, w, h, density = 1f, maxDots = 600)
        assertTrue(particles.isNotEmpty())
        assertTrue(particles.size <= 700)
        assertTrue(halftonePixelStrength(255, 255, 255, 255) > halftonePixelStrength(100, 100, 100, 100))
    }

    @Test
    fun `small label strips resolve dim text strokes at 2 dp floor pitch`() {
        val w = 300
        val h = 24
        val pixels = IntArray(w * h)
        // Thin dim label strokes (#5E5E5E, a=255) across center band.
        for (y in 8..15) {
            for (x in 12 until w - 12 step 4) {
                pixels[y * w + x] = (0xFF shl 24) or 0x5E5E5E
                pixels[y * w + x + 1] = (0xFF shl 24) or 0x5E5E5E
            }
        }
        val particles = sampleHalftoneParticles(pixels, w, h, density = 2f)
        assertTrue(particles.isNotEmpty())
    }
}
