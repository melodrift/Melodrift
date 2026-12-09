package app.aether.ui.lyrics.line

import org.junit.Test
import kotlin.test.assertEquals

class LineThemeTest {

    @Test
    fun `luma to white-alpha matrix keeps ink white and maps black paper to full transparency`() {
        val m = lineLumaToWhiteAlphaMatrix()
        assertEquals(20, m.size)

        fun transform(r: Float, g: Float, b: Float, a: Float): List<Float> = listOf(
            m[0] * r + m[1] * g + m[2] * b + m[3] * a + m[4],
            m[5] * r + m[6] * g + m[7] * b + m[8] * a + m[9],
            m[10] * r + m[11] * g + m[12] * b + m[13] * a + m[14],
            m[15] * r + m[16] * g + m[17] * b + m[18] * a + m[19],
        )

        // Black paper becomes transparent white with zero alpha.
        assertEquals(listOf(255f, 255f, 255f, 0f), transform(0f, 0f, 0f, 255f))
        // Half-lit settled grey becomes 50% white ink.
        assertEquals(listOf(255f, 255f, 255f, 128f), transform(128f, 128f, 128f, 255f))
        // Pure white stroke remains solid white ink.
        assertEquals(listOf(255f, 255f, 255f, 255f), transform(255f, 255f, 255f, 255f))
    }
}
