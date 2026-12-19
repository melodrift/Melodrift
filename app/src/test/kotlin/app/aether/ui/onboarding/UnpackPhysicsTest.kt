package app.aether.ui.onboarding

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UnpackPhysicsTest {
    @Test
    fun unzipCompletesPastThresholdOrWithRightwardFlick() {
        assertFalse(UnpackPhysics.shouldCompleteUnzip(0.20f, 0f))
        assertFalse(UnpackPhysics.shouldCompleteUnzip(0.64f, 100f))
        assertTrue(UnpackPhysics.shouldCompleteUnzip(0.65f, 0f))
        assertTrue(UnpackPhysics.shouldCompleteUnzip(0.95f, -200f))
        assertTrue(UnpackPhysics.shouldCompleteUnzip(0.35f, 600f))
        assertFalse(UnpackPhysics.shouldCompleteUnzip(0.25f, 800f))
    }

    @Test
    fun zipperToothTicksAdvanceMonotonically() {
        var prev = UnpackPhysics.zipperToothIndex(0f)
        for (step in 1..20) {
            val cur = UnpackPhysics.zipperToothIndex(step / 20f)
            assertTrue(cur >= prev)
            prev = cur
        }
        assertEquals(UnpackPhysics.ZIPPER_TOOTH_TICKS, UnpackPhysics.zipperToothIndex(1f))
    }

    @Test
    fun ejectHandsOffContinuouslyToDrop() {
        val ejectStart = UnpackPhysics.evalEjectPose(0f)
        val ejectEnd = UnpackPhysics.evalEjectPose(1f)
        val dropStart = UnpackPhysics.evalDropPose(0f)

        assertEquals(1f, ejectStart.pouchAlpha, 1e-3f)
        assertTrue(ejectEnd.pouchAlpha <= 0.01f)
        assertTrue(ejectEnd.pouchLiftFraction < -1.2f)
        assertEquals(ejectEnd.headphonesYFraction, dropStart.yFraction, 1e-3f)
        assertEquals(ejectEnd.headphonesScale, dropStart.scale, 1e-3f)
        assertEquals(ejectEnd.headphonesRotateZDeg, dropStart.rotateZDeg, 1e-3f)
        assertEquals(ejectEnd.cableLagY, dropStart.cableLagY, 1e-3f)
    }

    @Test
    fun dropBouncesAndSettlesUpright() {
        assertEquals(0, UnpackPhysics.impactStage(0.2f))
        assertEquals(1, UnpackPhysics.impactStage(0.35f))
        assertEquals(2, UnpackPhysics.impactStage(0.68f))

        val impact = UnpackPhysics.evalDropPose(0.35f)
        assertEquals(1f, impact.yFraction, 1e-3f)
        assertTrue(impact.squashY < 0.92f)
        assertTrue(impact.squashX > 1.05f)

        val rebound = UnpackPhysics.evalDropPose(0.515f)
        assertTrue(rebound.yFraction < 0.7f)

        val rest = UnpackPhysics.evalDropPose(1f)
        assertEquals(1f, rest.yFraction, 1e-3f)
        assertEquals(0f, rest.rotateZDeg, 1e-3f)
        assertEquals(1f, rest.squashX, 1e-3f)
        assertEquals(1f, rest.squashY, 1e-3f)
        assertEquals(0f, rest.cableLagY, 1e-3f)
    }

    @Test
    fun morphTransformsHeadphonesIntoFullStar() {
        val start = UnpackPhysics.evalMorphState(0f)
        assertEquals(0f, start.converge, 1e-3f)
        assertEquals(1f, start.headphonesAlpha, 1e-3f)
        assertEquals(0f, start.starReach, 1e-3f)

        val mid = UnpackPhysics.evalMorphState(0.42f)
        assertTrue(mid.coreFlash > 0.9f)
        assertTrue(mid.ringReveal > 0.5f)
        assertTrue(mid.particleAlpha > 0.8f)

        val end = UnpackPhysics.evalMorphState(1f)
        assertEquals(1f, end.converge, 1e-3f)
        assertEquals(0f, end.headphonesAlpha, 1e-3f)
        assertEquals(1f, end.ringReveal, 1e-3f)
        assertEquals(1f, end.starReach, 1e-3f)
        assertEquals(0f, end.particleAlpha, 1e-3f)
    }
}
