package app.aether.ui.player

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CoverDispersionTest {

    @Test
    fun `bottom cover particles peel before top particles to match reference dispersion motion`() {
        val n = 16
        val xs = FloatArray(n) { (it % 4) * 50f + 25f }
        val ys = FloatArray(n) { (it / 4) * 50f + 25f }
        val tonesA = FloatArray(n) { 0.8f }
        val tonesB = FloatArray(n) { 0.8f }
        val colorsA = IntArray(n) { 0xFFD92B2B.toInt() }
        val colorsB = IntArray(n) { 0xFF2B6BD9.toInt() }
        val seeds = FloatArray(n) { 0.5f }

        val dots = buildDispersionDotsFromSamples(
            n = n,
            xs = xs,
            ys = ys,
            tonesA = tonesA,
            tonesB = tonesB,
            colorsA = colorsA,
            colorsB = colorsB,
            seeds = seeds,
            height = 200f,
            reach = 6f,
            colour = true,
        )

        assertEquals(n, dots.size)
        val topDelay = dots.filter { it.oy < 50f }.map { it.delay }.average()
        val bottomDelay = dots.filter { it.oy > 150f }.map { it.delay }.average()
        assertTrue(bottomDelay < topDelay, "Expected bottom delay ($bottomDelay) < top delay ($topDelay)")
    }

    @Test
    fun `cover veil hides during dispersion and restores cleanly at completion`() {
        assertEquals(1f, printShown(0f), 1e-4f)
        assertEquals(0.5f, printShown(0.04f), 1e-4f)
        assertEquals(0f, printShown(0.10f), 1e-4f)
        assertEquals(0f, printShown(0.90f), 1e-4f)
        assertEquals(0.5f, printShown(0.96f), 1e-4f)
        assertEquals(1f, printShown(1f), 1e-4f)
        assertEquals(0f, dotsShown(0f), 1e-4f)
        assertEquals(0.5f, dotsShown(0.04f), 1e-4f)
        assertTrue(dotsShown(0.5f) > 0.99f)
        assertEquals(0.5f, dotsShown(0.96f), 1e-4f)
        assertEquals(0f, dotsShown(1f), 1e-4f)
    }
}
