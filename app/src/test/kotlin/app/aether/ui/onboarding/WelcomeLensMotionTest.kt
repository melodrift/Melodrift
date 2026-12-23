package app.aether.ui.onboarding

import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WelcomeLensMotionTest {
    @Test
    fun restsCenteredInGapAndStaysFinite() {
        val m = WelcomeLensMotion(dp = 1f)
        m.resize(w = 412f, h = 915f, controlsTopY = 560f, wordmarkCenterY = 300f)
        m.advance(0.016f, reduceMotion = false)
        val s = m.snapshot()
        assertEquals(206f, s.centerX, 0.5f)
        assertTrue(s.centerY in 350f..530f, "expected rest inside hero gap, got ${s.centerY}")
        assertTrue(s.radiusX.isFinite() && s.radiusY.isFinite() && s.radiusX > 30f && s.radiusY > 30f)
    }

    @Test
    fun dragFollowsElasticBoundsAndStretchesAlongVelocity() {
        val m = WelcomeLensMotion(dp = 1f)
        m.resize(w = 412f, h = 915f, controlsTopY = 560f, wordmarkCenterY = 300f)
        val rx = m.restingX
        val ry = m.restingY

        m.down(rx, ry)
        repeat(8) {
            m.move(rx + 60f, ry - 90f, rawVx = 1600f, rawVy = -1400f)
            m.advance(0.016f, reduceMotion = false)
        }
        assertTrue(m.hasInteracted)
        assertTrue(m.isDragging)
        val s = m.snapshot()
        assertTrue(s.centerX > rx + 20f, "moved right")
        assertTrue(s.centerY < ry - 30f, "moved up")
        assertTrue(s.radiusX > s.radiusY, "elongated along drag direction")
        assertTrue(s.press > 0.4f, "inflated under press")

        // Pulling far past the right edge rubber-bands rather than teleporting off-screen.
        repeat(15) {
            m.move(1200f, -200f, rawVx = 2000f, rawVy = -1000f)
            m.advance(0.016f, reduceMotion = false)
        }
        val edge = m.snapshot()
        assertTrue(edge.centerX < 460f && edge.centerX > 300f, "rubber-banded right edge: ${edge.centerX}")
        assertTrue(edge.centerY > 0f, "rubber-banded top edge: ${edge.centerY}")
    }

    @Test
    fun releaseOverWordmarkLingersBeforeReturningHome() {
        val m = WelcomeLensMotion(dp = 1f)
        m.resize(w = 412f, h = 915f, controlsTopY = 560f, wordmarkCenterY = 300f)
        val ry = m.restingY

        m.down(206f, ry)
        repeat(10) {
            m.move(206f, 300f, rawVx = 0f, rawVy = -200f)
            m.advance(0.016f, reduceMotion = false)
        }
        m.up(releaseVx = 0f, releaseVy = -120f, wasTap = false)
        assertFalse(m.isDragging)

        // Half a second later it should still linger near the wordmark.
        repeat(30) { m.advance(0.016f, reduceMotion = false) }
        assertTrue(abs(m.currentY - 300f) < 42f, "expected linger near wordmark, got ${m.currentY}")

        // After linger + settling time, it returns cleanly to its resting dock.
        repeat(180) { m.advance(0.016f, reduceMotion = false) }
        assertTrue(hypot(m.currentX - 206f, m.currentY - ry) < 12f, "expected return home, got (${m.currentX}, ${m.currentY}) vs (206, $ry)")
    }

    @Test
    fun tapTriggersRippleThatDecaysAndReduceMotionStaysStill() {
        val m = WelcomeLensMotion(dp = 1f)
        m.resize(w = 412f, h = 915f, controlsTopY = 560f, wordmarkCenterY = 300f)
        m.down(206f, m.restingY)
        m.up(0f, 0f, wasTap = true)
        val peak = m.currentRippleAmp
        assertTrue(peak > 0.9f, "tap ripple peaked at $peak")

        repeat(140) { m.advance(0.016f, reduceMotion = false) }
        assertTrue(m.currentRippleAmp < 0.05f, "ripple decayed to ${m.currentRippleAmp}")

        // Reduce motion snaps quietly to rest with zero ripple or stretch.
        m.down(120f, 200f)
        m.advance(0.016f, reduceMotion = true)
        val calm = m.snapshot()
        assertEquals(206f, calm.centerX, 0.001f)
        assertEquals(m.restingY, calm.centerY, 0.001f)
        assertEquals(0f, calm.rippleAmp, 0.001f)
        assertEquals(0f, calm.velAmt, 0.001f)
    }

    @Test
    fun hardFlickKeepsMomentumInsideSafeBounds() {
        val m = WelcomeLensMotion(dp = 1f)
        m.resize(w = 412f, h = 915f, controlsTopY = 560f, wordmarkCenterY = 300f)
        m.down(206f, m.restingY)
        m.up(releaseVx = 3800f, releaseVy = -3200f, wasTap = false)
        repeat(60) {
            m.advance(0.016f, reduceMotion = false)
            val s = m.snapshot()
            assertTrue(s.centerX in 0f..412f && s.centerY in 0f..560f, "out of bounds: (${s.centerX}, ${s.centerY})")
            assertTrue(s.centerX.isFinite() && s.centerY.isFinite())
        }
    }
}
