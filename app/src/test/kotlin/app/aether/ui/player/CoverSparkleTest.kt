package app.aether.ui.player

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CoverSparkleTest {

    @Test
    fun sparkleFieldCoversCanvasCleanlyWithStarsAndDust() {
        val particles = buildSparkleField()
        assertEquals(114, particles.size)
        val stars = particles.count { it.isStar }
        val dust = particles.count { !it.isStar }
        assertTrue(stars > 20)
        assertTrue(dust > 50)
        assertTrue(particles.all { it.xFrac in 0.05f..0.95f && it.yFrac in 0.05f..0.95f })
        assertTrue(particles.all { it.delay in 0f..0.7f })
    }

    @Test
    fun sparkleEnvelopePeaksMidTransitionAndSettlesToZeroAtEdges() {
        assertEquals(0f, sparkleEnvelope(0f), 1e-4f)
        assertEquals(1f, sparkleEnvelope(0.5f), 1e-4f)
        assertEquals(0f, sparkleEnvelope(1f), 1e-4f)
        assertTrue(sparkleEnvelope(0.25f) in 0.65f..0.75f)
    }
}
