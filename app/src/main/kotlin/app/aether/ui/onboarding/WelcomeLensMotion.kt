package app.aether.ui.onboarding

import app.aether.core.designsystem.glass.WabiLensState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Pure-Kotlin spring & meniscus physics for the Welcome screen's draggable liquid-glass dome.
 *
 * No Android imports so the full gesture, rubber-band, momentum handoff, wordmark linger, and
 * ripple-decay contract can be unit-tested on the JVM.
 */
class WelcomeLensMotion(private val dp: Float) {
    private var width = 0f
    private var height = 0f
    private var minX = 0f
    private var maxX = 0f
    private var minY = 0f
    private var maxY = 0f
    private var restX = 0f
    private var restY = 0f
    private var wordmarkY = 0f
    private var baseRadius = 46f * dp

    // Live lens center + velocity (px and px/s).
    private var x = 0f
    private var y = 0f
    private var vx = 0f
    private var vy = 0f

    // Press bulge (0..1) spring.
    private var press = 0f
    private var vPress = 0f

    // Drag / velocity stretch direction + smoothed magnitude (0..1).
    private var dirX = 1f
    private var dirY = 0f
    private var stretch = 0f
    private var vStretch = 0f

    // Concentric meniscus ripple triggered on tap, grab, or release.
    private var rippleAge = 10f
    private var ripplePeak = 0f

    // Interaction state.
    private var dragging = false
    private var pointerOffsetX = 0f
    private var pointerOffsetY = 0f
    private var lingerRemaining = 0f
    private var lingerX = 0f
    private var lingerY = 0f
    private var elapsed = 0f
    private var interacted = false
    private var laidOut = false

    val hasInteracted: Boolean get() = interacted
    val isDragging: Boolean get() = dragging
    val currentX: Float get() = x
    val currentY: Float get() = y
    val currentRippleAmp: Float get() = rippleAmplitude()
    val restingX: Float get() = restX
    val restingY: Float get() = restY

    /** Updates layout geometry whenever screen size or bottom control inset changes. */
    fun resize(w: Float, h: Float, controlsTopY: Float, wordmarkCenterY: Float) {
        if (w <= 0f || h <= 0f) return
        width = w
        height = h
        baseRadius = (min(w, h) * 0.13f).coerceIn(46f * dp, 66f * dp)
        val marginX = baseRadius + 16f * dp
        minX = marginX
        maxX = max(marginX, w - marginX)
        minY = baseRadius + 24f * dp
        val safeBottom = max(minY, controlsTopY - baseRadius - 22f * dp)
        maxY = safeBottom
        wordmarkY = wordmarkCenterY.coerceIn(minY, maxY)
        restX = w * 0.5f
        val idealRestY = (wordmarkCenterY + (controlsTopY - wordmarkCenterY) * 0.58f)
        restY = idealRestY.coerceIn(minY, maxY)
        if (!laidOut) {
            x = restX
            y = restY
            laidOut = true
        } else {
            x = x.coerceIn(minX, maxX)
            y = y.coerceIn(minY, maxY)
        }
    }

    /** Returns true if [px], [py] is inside the hero gesture area (above bottom controls). */
    fun hitTest(px: Float, py: Float): Boolean {
        if (!laidOut) return false
        return py <= maxY + baseRadius + 14f * dp
    }

    /**
     * Grabs the glass lens (catching it mid-flight if moving). Tapping away from the lens glides
     * the lens smoothly to the finger and triggers a meniscus ripple.
     */
    fun down(px: Float, py: Float) {
        if (!laidOut) return
        dragging = true
        interacted = true
        lingerRemaining = 0f
        val dx = px - x
        val dy = py - y
        val dist = hypot(dx, dy)
        if (dist <= baseRadius * 1.45f) {
            pointerOffsetX = x - px
            pointerOffsetY = y - py
        } else {
            pointerOffsetX = 0f
            pointerOffsetY = 0f
            // Gentle velocity impulse toward the touch point (never a hard snap).
            vx += dx * 2.2f
            vy += dy * 2.2f
        }
        triggerRipple(0.72f)
    }

    /** Updates drag target with elastic rubber-banding outside the hero safe bounds. */
    fun move(px: Float, py: Float, rawVx: Float, rawVy: Float) {
        if (!laidOut || !dragging) return
        val wantX = px + pointerOffsetX
        val wantY = py + pointerOffsetY
        val targetX = elasticClamp(wantX, minX, maxX, width * 0.18f)
        val targetY = elasticClamp(wantY, minY, maxY, height * 0.14f)
        val follow = 0.42f
        x += (targetX - x) * follow
        y += (targetY - y) * follow
        vx = rawVx.coerceIn(-4200f * dp, 4200f * dp)
        vy = rawVy.coerceIn(-4200f * dp, 4200f * dp)
        val speed = hypot(vx, vy)
        if (speed > 28f * dp) {
            dirX = vx / speed
            dirY = vy / speed
        }
    }

    /**
     * Releases the lens, carrying finger momentum into the spring-damper.
     * Releasing over the wordmark lingers briefly so the bent script stays visible before gliding home.
     */
    fun up(releaseVx: Float, releaseVy: Float, wasTap: Boolean) {
        if (!laidOut) return
        dragging = false
        if (wasTap) {
            triggerRipple(1.0f)
            vPress += 4.2f
            return
        }
        vx = releaseVx.coerceIn(-4200f * dp, 4200f * dp)
        vy = releaseVy.coerceIn(-4200f * dp, 4200f * dp)
        val speed = hypot(vx, vy)
        if (speed > 120f * dp) {
            triggerRipple((0.45f + speed / (2800f * dp)).coerceIn(0.45f, 1.0f))
        }
        val projectedY = y + vy * 0.09f
        if (abs(projectedY - wordmarkY) <= baseRadius * 1.65f) {
            lingerRemaining = WORDMARK_LINGER_S
            lingerX = (x + vx * 0.05f).coerceIn(minX, maxX)
            lingerY = wordmarkY
        } else {
            lingerRemaining = 0f
        }
    }

    /** Accessibility / manual ripple trigger without moving the dome. */
    fun pulse() {
        interacted = true
        triggerRipple(0.95f)
        vPress += 3.8f
    }

    private fun triggerRipple(peak: Float) {
        rippleAge = 0f
        ripplePeak = peak.coerceIn(0f, 1.2f)
    }

    /** Steps all coupled 2nd-order spring-dampers with fixed sub-steps for stability at any refresh rate. */
    fun advance(dtSeconds: Float, reduceMotion: Boolean) {
        if (!laidOut) return
        val dt = dtSeconds.coerceIn(0f, 0.05f)
        if (reduceMotion) {
            dragging = false
            lingerRemaining = 0f
            x = restX
            y = restY
            vx = 0f
            vy = 0f
            press = 0f
            vPress = 0f
            stretch = 0f
            vStretch = 0f
            ripplePeak = 0f
            return
        }
        elapsed += dt
        rippleAge += dt

        val subSteps = 2
        val h = dt / subSteps
        repeat(subSteps) {
            if (!dragging) {
                val targetX: Float
                val targetY: Float
                val stiffness: Float
                val damping: Float
                if (lingerRemaining > 0f) {
                    lingerRemaining = max(0f, lingerRemaining - h)
                    targetX = lingerX
                    targetY = lingerY
                    stiffness = 32f
                    damping = 8.4f
                } else {
                    val breatheX = sin(elapsed * (2f * PI.toFloat() / 7.2f)) * 4.5f * dp
                    val breatheY = sin(elapsed * (2f * PI.toFloat() / 5.4f) + 0.8f) * 3.0f * dp
                    targetX = restX + breatheX
                    targetY = restY + breatheY
                    stiffness = 46f
                    damping = 9.8f
                }
                val ax = (targetX - x) * stiffness - vx * damping
                val ay = (targetY - y) * stiffness - vy * damping
                vx += ax * h
                vy += ay * h
                x += vx * h
                y += vy * h
                // Soft elastic wall bounce so a hard flick never loses the lens off-screen.
                if (x < minX) { x = minX; if (vx < 0f) vx *= -0.35f }
                if (x > maxX) { x = maxX; if (vx > 0f) vx *= -0.35f }
                if (y < minY) { y = minY; if (vy < 0f) vy *= -0.35f }
                if (y > maxY) { y = maxY; if (vy > 0f) vy *= -0.35f }
            }

            // Press bulge spring (snappy inflate on grab, slight elastic overshoot on release).
            val targetPress = if (dragging) 1f else 0f
            val aPress = (targetPress - press) * (if (dragging) 180f else 110f) - vPress * (if (dragging) 17f else 10.5f)
            vPress += aPress * h
            press = (press + vPress * h).coerceIn(-0.18f, 1.35f)

            // Velocity squash-and-stretch spring aligned to motion direction.
            val speed = hypot(vx, vy)
            if (!dragging && speed > 45f * dp) {
                val blend = 1f - exp(-10f * h)
                dirX += (vx / speed - dirX) * blend
                dirY += (vy / speed - dirY) * blend
                val dn = hypot(dirX, dirY)
                if (dn > 0.0001f) { dirX /= dn; dirY /= dn }
            }
            val targetStretch = (speed / (1800f * dp)).coerceIn(0f, 1f)
            val aStretch = (targetStretch - stretch) * 145f - vStretch * 15f
            vStretch += aStretch * h
            stretch = (stretch + vStretch * h).coerceIn(0f, 1.0f)
        }
    }

    private fun rippleAmplitude(): Float {
        if (ripplePeak <= 0.001f || rippleAge > 2.2f) return 0f
        return ripplePeak * exp(-2.9f * rippleAge)
    }

    fun snapshot(strength: Float = 1f, dispersion: Float = 0.20f): WabiLensState {
        val pressSafe = max(0f, press)
        val radius = baseRadius * (1f + 0.13f * pressSafe)
        val elong = 1f + stretch * 0.22f
        val squash = 1f / (1f + stretch * 0.13f)
        return WabiLensState(
            centerX = x,
            centerY = y,
            radiusX = radius * elong,
            radiusY = radius * squash,
            velDirX = dirX,
            velDirY = dirY,
            velAmt = stretch,
            press = pressSafe,
            ripplePhase = rippleAge * 13.5f,
            rippleAmp = rippleAmplitude(),
            strength = strength,
            time = elapsed,
            dispersion = dispersion,
        )
    }

    private fun elasticClamp(value: Float, low: Float, high: Float, dimension: Float): Float {
        if (value < low) return low - rubberBand(low - value, dimension)
        if (value > high) return high + rubberBand(value - high, dimension)
        return value
    }

    private fun rubberBand(overshoot: Float, dimension: Float, c: Float = 0.42f): Float {
        val d = max(1f, dimension)
        val o = abs(overshoot)
        return (o * d * c) / (d + c * o)
    }

    companion object {
        const val WORDMARK_LINGER_S = 0.95f
    }
}
