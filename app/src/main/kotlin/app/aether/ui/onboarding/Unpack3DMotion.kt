// Motion curves, partial-tear gesture, damped orbit inertia, and support-height bounce physics
// adapted from nOS setup / fundotinc/joyride (UnwrapMotion.java).
// Copyright 2026 Fun Limited Liability Company.
// SPDX-License-Identifier: Apache-2.0
// Melodrift modifications: 3D headphones cable whip dynamics, wired-headphones-to-star 3D morph,
// and interactive floating 3D silver compass star reveal.
package app.aether.ui.onboarding

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Single clock for the 3D pouch orbit, seam tear, top strip peel, wired headphones ejection,
 * floor bounce, cable whip, 3D morph into the Melodrift compass star, and live floating star.
 */
internal class Unpack3DMotion(private val dp: Float) {
    companion object {
        const val SEAM = 0.730f
        const val START = -0.90f
        const val END = 0.92f

        const val SIZE_UNWRAP = 282f
        const val SIZE_TEAR_DOT = 20f
        const val SIZE_TEAR_TARGET = 58f
        const val SQUARE_MS = 210f

        const val POUR_MS = 1310f
        const val STAND_MS = 1400f
        const val FLY_MS = 1280f
        const val SHOW_HEADPHONES_MS = 3500f
        const val RELEASE_MORPH_DELAY_MS = 1150f
        const val MORPH_MS = 1400f

        const val FLIGHT = POUR_MS + STAND_MS
        const val SHOWCASE = FLIGHT + FLY_MS
        const val MORPH_START = SHOWCASE + SHOW_HEADPHONES_MS
        const val INTRO = MORPH_START + MORPH_MS

        const val REVEAL_MS = 420f
        const val HI = 180f
        const val BUTTON = HI + REVEAL_MS + 320f
        const val READ = BUTTON + REVEAL_MS

        private const val FOIL_GONE = 1.14f
        private const val PI_F = PI.toFloat()
        private const val TURN = 1.9f
        private const val TILT = 1.5f
        private const val MAX_TILT = 1.14f

        private const val LAND_X = -0.20f
        private const val LAND_ROLL = 0.86f
        private const val LAND_YAW = -0.34f
        private const val LAND_PITCH = 0.24f

        fun clamp(x: Float): Float = max(0f, min(1f, x))
        fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
        fun sq(v: Float): Float = v * v

        fun ease(a: Float, b: Float, v: Float): Float {
            val t = clamp((v - a) / (b - a))
            return t * t * (3f - 2f * t)
        }

        private fun pulse(t: Float, start: Float, peak: Float, end: Float): Float =
            ease(start, peak, t) - ease(peak, end, t)

        private fun impact(t: Float, start: Float, peak: Float, end: Float): Float {
            val u = clamp((t - start) / (peak - start))
            return u * (2f - u) - ease(peak, end, t)
        }
    }

    class ObjectPose {
        val rotation = FloatArray(9)
        var x = 0f
        var y = 0f
        var z = 0f
        var radius = 0f
        var yaw = 0f
        var pitch = 0f
        var roll = 0f

        fun place(centerX: Float, centerY: Float, size: Float, turn: Float, tilt: Float, lean: Float) {
            x = centerX
            y = centerY
            z = 0f
            radius = size
            yaw = turn
            pitch = tilt
            roll = lean
            val a = cos(turn)
            val b = sin(turn)
            val c = cos(tilt)
            val d = sin(tilt)
            val e = cos(lean)
            val f = sin(lean)
            // Column-major Rz * Rx * Ry matching GL mat3 uniform layout.
            rotation[0] = e * a - f * d * b
            rotation[1] = f * a + e * d * b
            rotation[2] = -c * b
            rotation[3] = -f * c
            rotation[4] = e * c
            rotation[5] = d
            rotation[6] = e * b + f * d * a
            rotation[7] = f * b - e * d * a
            rotation[8] = c * a
        }
    }

    class Frame {
        val bag = ObjectPose()
        val headphones = ObjectPose()
        val star = ObjectPose()
        var focal = 1000f
        var floor = 0f
        var dotX = 0f
        var dotY = 0f
        var dotRadius = 0f
        var pulse = 0f
        var cut = 0f
        var tip = -1f
        var side = 1f
        var strip = 0f
        var mouth = 0f
        var light = 1f
        var glow = 1f
        var contact = 0f
        var squash = 1f
        var taper = 0f
        var bend = 0f
        var cableWhipX = 0f
        var cableWhipY = 0f
        var cableWhipZ = 0f
        var morphConverge = 0f
        var headphonesAlpha = 0f
        var starReach = 0f
        var starRing = 0f
        var starAlpha = 0f
        var starSheen = 0f
        var coreFlash = 0f
        var introTime = -1f
    }

    private val hit = Frame()
    private var cx = 0f
    private var cy = 0f
    private var radius = 0f
    private var floor = 0f
    private var introY = 0f
    private var introRadius = 0f

    private var clock = 0f
    private var idleTime = 0f
    private var yaw = -0.34f
    private var pitch = 0.08f
    private var roll = -0.042f
    private var spin = 0f
    private var tiltSpeed = 0f
    private var direction = 1f

    private var starYaw = 0f
    private var starPitch = 0f
    private var starSpin = 0f
    private var starTiltSpeed = 0f
    private var starFace = 0f

    // Interactive wired-earphones orbit + damped elastic 3D cable whip spring state.
    private var hpInteracted = false
    private var hpYaw = 0f
    private var hpPitch = 0f
    private var hpRoll = 0f
    private var hpSpin = 0f
    private var hpTiltSpeed = 0f
    private var hpShowcaseTime = 0f
    private var morphStartCaptured = false
    private var morphStartYaw = 0.34f
    private var morphStartPitch = 0.09f
    private var morphStartRoll = 0f
    private var whipX = 0f
    private var whipY = 0f
    private var whipZ = 0f
    private var whipVx = 0f
    private var whipVy = 0f
    private var whipVz = 0f
    private var morphWhipX = 0f
    private var morphWhipY = 0f
    private var morphWhipZ = 0f

    private var gripX = 0f
    private var gripY = 0f
    private var gripCut = 0f
    private var squareAt = 0f
    private var squareYaw = 0f
    private var squarePitch = 0f
    private var squareRoll = 0f
    private var face = 0f
    private var holding = false
    private var tearing = false
    private var holdingHp = false
    private var holdingStar = false
    private var square = false

    private var cut = 0f
    private var elapsed = -1f
    private var sweep = 0f
    private var useTripoPouchSurface = false
    private var supportPoints: FloatArray = Unpack3DMesh.HEADPHONES.supportPoints

    fun setTripoSupport(points: FloatArray, tripoPouch: Boolean) {
        if (points.isNotEmpty() && points.size % 3 == 0) {
            supportPoints = points
        }
        useTripoPouchSurface = tripoPouch
    }

    fun resize(width: Int, height: Int) {
        cx = width * 0.5f
        cy = height * 0.50f
        radius = min(SIZE_UNWRAP * dp * 0.5f, min(width * 0.37f, height * 0.265f))
        floor = height * 0.85f
    }

    fun layout(middleY: Float, diameter: Float) {
        introY = middleY
        introRadius = diameter * 0.52f
    }

    fun opening(): Boolean = elapsed >= 0f
    fun needsFoil(): Boolean = elapsed < POUR_MS * FOIL_GONE + sweep
    fun landed(): Boolean = elapsed >= POUR_MS + sweep
    fun morphed(): Boolean = elapsed >= MORPH_START + MORPH_MS * 0.44f + sweep
    fun earphonesInteractive(): Boolean {
        if (!opening()) return false
        val t = max(0f, elapsed - sweep)
        return t >= SHOWCASE - 180f && t < MORPH_START
    }
    fun holdingEarphones(): Boolean = holdingHp
    fun introTime(): Float = elapsed - sweep - INTRO
    fun done(): Boolean = elapsed >= INTRO + READ + sweep
    fun holding(): Boolean = holding || holdingHp || holdingStar
    fun torn(): Float = cut
    fun needsFrames(): Boolean = true // keeps studio shimmer breathing softly on sealed pouch & revealed star

    fun rest() {
        elapsed = INTRO + READ + sweep
        cut = 1f
        holdingHp = false
        hpInteracted = false
        morphStartCaptured = false
        whipX = 0f; whipY = 0f; whipZ = 0f
        whipVx = 0f; whipVy = 0f; whipVz = 0f
        starYaw = 0f
        starPitch = 0f
        starSpin = 0f
        starTiltSpeed = 0f
        starFace = 0f
    }

    fun down(x: Float, y: Float): Boolean {
        if (radius <= 0f) return false
        sample(hit)
        if (opening()) {
            val time = max(0f, elapsed - sweep)
            if (time in (SHOWCASE - 240f)..MORPH_START && hit.headphones.radius > 0f && hit.morphConverge < 0.01f) {
                val targetR = max(hit.headphones.radius * 1.25f, 96f * dp)
                if (hypot((x - hit.headphones.x).toDouble(), (y - hit.headphones.y).toDouble()) <= targetR + 24f * dp) {
                    if (!hpInteracted) {
                        hpInteracted = true
                        hpYaw = hit.headphones.yaw
                        hpPitch = hit.headphones.pitch
                        hpRoll = hit.headphones.roll
                        whipX = hit.cableWhipX
                        whipY = hit.cableWhipY
                        whipZ = hit.cableWhipZ
                    }
                    holdingHp = true
                    hpSpin = 0f
                    hpTiltSpeed = 0f
                    // Subtle tactile cable jiggle on grab or tap.
                    whipVy = max(-4.8f, min(4.8f, whipVy + 1.9f))
                    // Keep showcase active under the listener's finger.
                    elapsed = min(elapsed, sweep + MORPH_START - RELEASE_MORPH_DELAY_MS * 0.25f)
                    gripX = x
                    gripY = y
                    return false
                }
            }
            if (introTime() < 0f || hit.star.radius <= 0f) return false
            val targetR = max(hit.star.radius, 72f * dp)
            if (hypot((x - hit.star.x).toDouble(), (y - hit.star.y).toDouble()) > targetR + 18f * dp) return false
            holdingStar = true
            starYaw %= 2f * PI_F
            starSpin = 0f
            starTiltSpeed = 0f
            gripX = x
            gripY = y
            return false
        }
        val nearDot = hypot((hit.dotX - x).toDouble(), (hit.dotY - y).toDouble()) <= SIZE_TEAR_TARGET * dp * 0.56f
        val onBag = hypot((hit.bag.x - x).toDouble(), (hit.bag.y - y).toDouble()) <= hit.bag.radius * 1.18f
        if (!nearDot && !onBag) return false
        holding = true
        spin = 0f
        tiltSpeed = 0f
        gripX = x
        gripY = y
        gripCut = cut
        tearing = nearDot
        if (tearing && !square) align()
        return tearing
    }

    private fun align() {
        square = true
        squareAt = clock
        squareYaw = yaw
        squarePitch = pitch
        squareRoll = roll
        face = round(yaw / PI_F) * PI_F
    }

    fun move(x: Float, y: Float): Boolean {
        if (holdingHp) {
            val s = max(introRadius, 64f * dp)
            val dx = x - gripX
            val dy = y - gripY
            hpYaw += dx * (TURN * 1.15f) / s
            hpPitch = max(-MAX_TILT, min(MAX_TILT, hpPitch + dy * TILT / s))
            // Lag the braided cable physically opposite drag direction in earphone-local 3D space.
            val cs = cos(hpYaw)
            val sn = sin(hpYaw)
            val screenImpulseX = -(dx / s) * 18f
            val localX = cs * screenImpulseX
            val localZ = sn * screenImpulseX + (abs(dx) / s) * 7f
            val localY = (dy / s) * 14f
            whipVx = max(-6.5f, min(6.5f, whipVx + localX))
            whipVy = max(-6.5f, min(6.5f, whipVy + localY))
            whipVz = max(-5.5f, min(5.5f, whipVz + localZ))
            // Slightly tilt roll into fast horizontal whip for weighted feel.
            hpRoll = max(-0.36f, min(0.36f, hpRoll - (dx / s) * 0.28f))
            gripX = x
            gripY = y
            return false
        }
        if (holdingStar) {
            val s = max(introRadius, 60f * dp)
            starYaw += (x - gripX) * TURN / s
            starPitch = max(-MAX_TILT, min(MAX_TILT, starPitch + (y - gripY) * TILT / s))
            gripX = x
            gripY = y
            return false
        }
        if (!holding) return false
        if (tearing) {
            val travel = max(dp * 12f, cx + END * radius - gripX)
            if (cut == 0f && x - gripX < dp * 5f) return false
            val drag = clamp((x - gripX) / travel)
            cut = max(cut, lerp(gripCut, 1f, drag))
            if (cut >= 0.965f) {
                open()
                return true
            }
        } else if (cut == 0f) {
            square = false
            yaw += (x - gripX) * TURN / max(1f, radius)
            pitch = max(-MAX_TILT, min(MAX_TILT, pitch + (y - gripY) * TILT / max(1f, radius)))
            gripX = x
            gripY = y
        }
        return false
    }

    fun up(vx: Float, vy: Float) {
        if (holdingHp) {
            val s = max(introRadius, 64f * dp)
            hpSpin = max(-16f, min(16f, vx * (TURN * 1.1f) / s))
            hpTiltSpeed = max(-7f, min(7f, vy * TILT / s))
            // Release flick sends a springy whip ripple through the braided cable & 3.5mm jack.
            val nvx = max(-8f, min(8f, vx / (s * 4.2f)))
            val nvy = max(-8f, min(8f, vy / (s * 4.2f)))
            val cs = cos(hpYaw)
            val sn = sin(hpYaw)
            whipVx = max(-7.5f, min(7.5f, whipVx - cs * nvx * 2.4f))
            whipVz = max(-6.5f, min(6.5f, whipVz - sn * nvx * 2.2f + abs(nvx) * 1.1f))
            whipVy = max(-7.5f, min(7.5f, whipVy + nvy * 2.1f))
            // Auto-morph smoothly into the 3D logo shortly after releasing so flick inertia & cable whip play out.
            elapsed = sweep + MORPH_START - RELEASE_MORPH_DELAY_MS
            holdingHp = false
            return
        }
        if (holdingStar) {
            val s = max(introRadius, 60f * dp)
            starSpin = max(-18f, min(18f, vx * TURN / s))
            starTiltSpeed = max(-7f, min(7f, vy * TILT / s))
            val turn = 2f * PI_F
            starFace = round((starYaw + starSpin * 0.45f) / turn) * turn
            holdingStar = false
            return
        }
        if (holding && !tearing && !square && cut == 0f) {
            val s = max(1f, radius)
            spin = max(-17f, min(17f, vx * TURN / s))
            tiltSpeed = max(-7f, min(7f, vy * TILT / s))
            if (abs(spin) > 0.4f) direction = sign(spin)
        }
        holding = false
        tearing = false
    }

    fun open() {
        if (opening()) return
        if (!square) align()
        up(0f, 0f)
        gripCut = cut
        sweep = (1f - cut) * 350f
        elapsed = 0f
    }

    fun advance(ms: Float, animate: Boolean) {
        if (animate) clock += ms
        if (opening()) {
            val prevTime = max(0f, elapsed - sweep)
            if (holdingHp && animate) {
                // Pause the morph countdown while the user holds/spins the wired earphones.
                elapsed = min(elapsed, sweep + MORPH_START - 4f)
            } else {
                elapsed = if (animate) min(INTRO + READ + sweep, elapsed + ms) else INTRO + READ + sweep
            }
            cut = lerp(gripCut, 1f, ease(0f, 90f + sweep, elapsed))
            val curTime = max(0f, elapsed - sweep)
            if (curTime >= SHOWCASE - 240f && curTime < MORPH_START) {
                advanceEarphones(ms, animate)
            }
            if (!morphStartCaptured && curTime >= MORPH_START) {
                captureMorphStart(prevTime)
            }
            if (introTime() >= 0f) {
                advanceStarIdle(ms, animate)
            }
        }
        if (square) {
            val s = if (animate) ease(0f, SQUARE_MS, clock - squareAt) else 1f
            yaw = lerp(squareYaw, face, s)
            pitch = squarePitch * (1f - s)
            roll = squareRoll * (1f - s)
            if (!holding && !opening() && cut == 0f && clock - squareAt > 2200f) square = false
        } else if (!holding && !opening() && animate) {
            val dt = ms * 0.001f
            val t = clock * 0.001f
            val target = direction * (0.14f + 0.46f * sq(sin(yaw)))
            val drag = 1.65f
            val lost = (spin - target) * (1f - exp((-drag * dt).toDouble()).toFloat())
            yaw = (yaw + target * dt + lost / drag) % (2f * PI_F)
            spin -= lost
            levelPitch(0.11f * cos(t * 1.05f), dt)
            roll = lerp(roll, -0.04f * cos(t * 0.78f), min(1f, 3f * dt))
        }
    }

    private fun levelPitch(rest: Float, dt: Float) {
        val offset = pitch - rest
        val drift = (tiltSpeed + 5f * offset) * dt
        val decay = exp((-5f * dt).toDouble()).toFloat()
        pitch = rest + (offset + drift) * decay
        tiltSpeed = (tiltSpeed - 5f * drift) * decay
        if (abs(pitch) > MAX_TILT) {
            pitch = if (pitch >= 0f) MAX_TILT else -MAX_TILT
            tiltSpeed = 0f
        }
    }

    private fun advanceStarIdle(ms: Float, animate: Boolean) {
        if (!animate) {
            starYaw = 0f
            starPitch = 0f
            starSpin = 0f
            starTiltSpeed = 0f
            starFace = 0f
            return
        }
        idleTime += ms
        if (holdingStar) return
        val dt = ms * 0.001f
        val rate = 3.6f
        val offset = starYaw - starFace
        val drift = (starSpin + rate * offset) * dt
        val decay = exp((-rate * dt).toDouble()).toFloat()
        starYaw = starFace + (offset + drift) * decay
        starSpin = (starSpin - rate * drift) * decay

        val pOff = starPitch
        val pDrift = (starTiltSpeed + 4.8f * pOff) * dt
        val pDecay = exp((-4.8f * dt).toDouble()).toFloat()
        starPitch = (pOff + pDrift) * pDecay
        starTiltSpeed = (starTiltSpeed - 4.8f * pDrift) * pDecay
    }

    fun sample(f: Frame) {
        f.focal = max(1f, 7f * radius)
        val time = max(0f, elapsed - sweep)
        val pour = time / POUR_MS
        val turn = ease(0.16f, 0.60f, pour)
        val lift = ease(0.10f, 0.52f, pour)
        val away = ease(0.68f, FOIL_GONE, pour)
        val bob = 0.025f * sin(clock * 0.002f) * if (square) 1f - ease(0f, SQUARE_MS, clock - squareAt) else 1f
        val tug = pulse(pour, 0.505f, 0.642f, 0.765f)
        val height = lerp(cy, radius * 1.12f, lift) + (bob + 0.11f * tug) * radius
        val lean = 0.19f * turn + 0.58f * away - 0.16f * sin(PI_F * turn) - 0.07f * tug
        val tilt = 2.93f * turn + 0.12f * sin(2f * PI_F * turn)

        f.floor = floor
        f.glow = when {
            time < SHOWCASE -> 1f
            time < MORPH_START -> 1f - 0.55f * ease(0f, SHOW_HEADPHONES_MS, time - SHOWCASE)
            else -> 0.45f * (1f - ease(0f, MORPH_MS * 0.75f, time - MORPH_START))
        }
        f.cut = cut
        f.side = if (cos(if (square) face else yaw) < 0f) -1f else 1f
        f.strip = ease(0.065f, 0.39f, pour)
        f.mouth = ease(0.04f, 0.47f, pour) + 0.09f * tug
        f.bag.place(
            centerX = cx - radius * (0.15f * turn + 0.85f * away),
            centerY = height - radius * 2.8f * away,
            size = if (away >= 1f) 0f else radius * (1f - 0.17f * lift),
            turn = yaw + 0.28f * sin(PI_F * turn),
            tilt = pitch + tilt,
            lean = roll + lean,
        )

        val r = f.bag.rotation
        val grip = lerp(START, END, cut)
        f.tip = lerp(-1f, grip + 0.055f, ease(0f, 0.10f, cut)) + 0.15f * ease(0.96f, 1f, cut)
        val u = grip * f.side * ease(0f, 0.18f, abs(cos(yaw)))
        val gx = if (useTripoPouchSurface) u * 0.96f else Unpack3DMesh.filmX(u, SEAM)
        val gy = if (useTripoPouchSurface) SEAM else Unpack3DMesh.filmY(u, SEAM)
        val gz = if (useTripoPouchSurface) 0.178f * f.side else Unpack3DMesh.filmZ(u, SEAM, f.side)
        val k = radius / max(0.25f, 1f - radius * (r[2] * gx + r[5] * gy + r[8] * gz) / f.focal)
        f.dotX = f.bag.x + k * (r[0] * gx + r[3] * gy + r[6] * gz)
        f.dotY = f.bag.y - k * (r[1] * gx + r[4] * gy + r[7] * gz)
        f.dotRadius = if (opening()) 0f else dp * SIZE_TEAR_DOT * 0.5f
        f.pulse = (clock % 1480f) / 1480f

        f.headphones.radius = 0f
        f.star.radius = 0f
        f.headphonesAlpha = 0f
        f.starAlpha = 0f
        f.starReach = 0f
        f.starRing = 0f
        f.starSheen = 0f
        f.morphConverge = 0f
        f.coreFlash = 0f
        f.contact = 0f
        f.cableWhipX = 0f
        f.cableWhipY = 0f
        f.cableWhipZ = 0f
        f.introTime = introTime()
        if (!opening() || pour < 0.12f) return

        val free = ease(0.60f, 0.84f, pour)
        val hpSize = radius * lerp(0.26f, 0.56f, free)
        f.light = 0.52f + 0.48f * free
        val targetHeroY = if (introY > 0f) introY else cy * 0.72f
        val targetStarR = if (introRadius > 0f) introRadius else radius * 0.68f

        when {
            pour < 1f -> {
                fall(f, pour, height, turn, free, hpSize)
                f.headphonesAlpha = 1f
                applyFloorConstraint(f)
            }
            time < FLIGHT -> {
                recover(f, (time - POUR_MS) / STAND_MS, hpSize)
                f.headphonesAlpha = 1f
                applyFloorConstraint(f)
            }
            time < SHOWCASE -> {
                fly(f, (time - FLIGHT) / FLY_MS, hpSize, targetHeroY, targetStarR)
                f.headphonesAlpha = 1f
                applyFloorConstraint(f)
            }
            time < MORPH_START -> {
                showcaseHeadphones(f, (time - SHOWCASE) / SHOW_HEADPHONES_MS, targetHeroY, targetStarR)
                f.headphonesAlpha = 1f
            }
            time < INTRO -> {
                morphToStar(f, (time - MORPH_START) / MORPH_MS, targetHeroY, targetStarR)
            }
            else -> {
                idleStar(f, targetHeroY, targetStarR)
            }
        }
    }

    private fun applyFloorConstraint(f: Frame) {
        val hp = f.headphones
        val ground = floor - hp.radius * supportDepth(supportPoints, hp.rotation, f.squash, f.taper)
        hp.y = min(ground, hp.y)
        val gap = max(0f, ground - hp.y)
        f.contact = 1f / (1f + 2.8f * gap / max(1f, hp.radius))
    }

    private fun supportDepth(pts: FloatArray, rotation: FloatArray, squash: Float, taper: Float): Float {
        if (pts.isEmpty()) return 0.7f * squash
        var low = 0f
        var i = 0
        while (i + 2 < pts.size) {
            val x = pts[i]
            val y = pts[i + 1]
            val z = pts[i + 2]
            val wy = rotation[1] * x + rotation[4] * y + rotation[7] * z
            if (-wy > low) low = -wy
            i += 3
        }
        val denom = (1f - low * taper).coerceAtLeast(0.35f)
        return low * squash / denom
    }

    private fun fall(f: Frame, pour: Float, height: Float, turn: Float, free: Float, size: Float) {
        val t = clamp((pour - 0.43f) / 0.57f)
        val travel = 0.78f * sq(clamp(t / 0.44f))
        val r = f.bag.rotation
        val inside = radius * (-0.15f * turn + 0.83f * r[3] * travel)
        val x = lerp(inside, size * (LAND_X + 0.74f * (1f - t)), free)
        val lip = pulse(pour, 0.55f, 0.695f, 0.78f)
        val falling = ease(0.82f, 1f, pour)
        f.squash = 1f + 0.16f * lip - 0.08f * pulse(pour, 0.70f, 0.78f, 0.86f) + 0.14f * falling
        f.taper = 0.08f * lip + 0.03f * falling
        f.bend = 0.045f * falling
        f.cableWhipY = 0.34f * falling + 0.12f * free
        f.cableWhipX = -0.14f * sin(t * PI_F)
        f.cableWhipZ = 0.14f * free
        val y = lerp(height, floor - 1.15f * size, sq(t))
        f.headphones.place(
            centerX = cx + x,
            centerY = y,
            size = size,
            turn = lerp(-2.45f, LAND_YAW, ease(0.28f, 0.90f, pour)),
            tilt = LAND_PITCH + 0.16f * lip,
            lean = lerp(-2.1f, LAND_ROLL, t),
        )
        f.headphones.z = radius * (0.82f * r[5] * travel - 0.04f) * (1f - free)
    }

    private fun recover(f: Frame, t: Float, size: Float) {
        val hit1 = impact(t, 0f, 0.053f, 0.128f)
        val bounce = pulse(t, 0.118f, 0.227f, 0.34f)
        val second = impact(t, 0.34f, 0.38f, 0.454f)
        val wind = pulse(t, 0.487f, 0.56f, 0.645f)
        val hop = pulse(t, 0.621f, 0.698f, 0.775f)
        val stand = ease(0.55f, 0.78f, t)
        val catchFeet = impact(t, 0.775f, 0.813f, 0.892f)
        val settle = pulse(t, 0.82f, 0.887f, 0.99f)

        val rebound = 1.68f - 58f * sq(t - 0.225f)
        val getUp = 1.24f - 58f * sq(t - 0.694f)
        val y = floor - size * max(0f, max(rebound, getUp))
        val coast = 1f - sq(1f - clamp(t / 0.45f))
        val x = size * ((LAND_X - 0.36f * coast) * (1f - stand) - 0.08f * wind + 0.07f * pulse(t, 0.67f, 0.83f, 1f))
        val lean = (LAND_ROLL + 0.38f * coast) * (1f - stand) - 0.10f * bounce + 0.14f * wind -
            0.18f * pulse(t, 0.66f, 0.79f, 0.90f)
        val yaw = LAND_YAW * (1f - ease(0.405f, 0.74f, t)) + 0.16f * hop
        val pitch = LAND_PITCH * (1f - ease(0.47f, 0.68f, t)) + 0.18f * hit1 + 0.13f * wind -
            0.11f * hop + 0.14f * catchFeet - 0.045f * settle
        f.headphones.place(cx + x, y, size, yaw, pitch, lean)

        f.squash = 1f + 0.14f * sq(1f - clamp(t / 0.053f)) - 0.24f * hit1 +
            0.12f * pulse(t, 0.066f, 0.133f, 0.22f) - 0.03f * bounce +
            0.08f * pulse(t, 0.237f, 0.34f, 0.38f) - 0.15f * second +
            0.05f * pulse(t, 0.388f, 0.447f, 0.516f) - 0.12f * wind +
            0.12f * pulse(t, 0.57f, 0.645f, 0.745f) - 0.10f * catchFeet + 0.045f * settle
        f.taper = 0.03f * (1f - ease(0f, 0.04f, t)) - 0.08f * pulse(t, 0f, 0.07f, 0.134f) +
            0.07f * pulse(t, 0.076f, 0.151f, 0.24f) - 0.04f * (second + wind) +
            0.06f * pulse(t, 0.607f, 0.676f, 0.78f) - 0.04f * catchFeet
        f.bend = 0.04f * (1f - ease(0f, 0.055f, t)) - 0.10f * pulse(t, 0f, 0.084f, 0.185f) +
            0.06f * bounce - 0.09f * wind + 0.11f * hop - 0.05f * catchFeet

        // Elastic cable whip reacting cleanly to impacts and rebounds.
        f.cableWhipY = 0.42f * hit1 - 0.28f * bounce + 0.24f * second - 0.20f * hop + 0.16f * catchFeet
        f.cableWhipX = 0.26f * sin(t * PI_F * 3.1f) * (1f - t * 0.8f)
        f.cableWhipZ = 0.18f * cos(t * PI_F * 2.2f) * (1f - t * 0.75f)
    }

    private fun fly(f: Frame, t: Float, size: Float, targetY: Float, targetR: Float) {
        val coil = pulse(t, 0.08f, 0.24f, 0.34f)
        val push = pulse(t, 0.26f, 0.38f, 0.56f)
        val bank = pulse(t, 0.30f, 0.52f, 0.82f)
        val brake = pulse(t, 0.70f, 0.83f, 0.94f)
        f.squash = 1f - 0.22f * coil + 0.20f * push - 0.09f * brake
        f.taper = -0.07f * coil + 0.09f * push - 0.04f * brake
        f.bend = -0.05f * coil + 0.15f * push - 0.08f * bank
        val pitch = 0.22f * coil - 0.14f * bank + 0.09f * brake
        val yaw = 0.42f * sin(ease(0.24f, 0.96f, t) * PI_F) - 0.22f * ease(0.45f, 1f, t)
        val lean = -0.14f * push + 0.16f * bank - 0.06f * brake
        val u = clamp((t - 0.32f) / 0.54f)
        val launch = 1f - sq(1f - u) * (1f + 0.62f * u)
        val y = if (u == 0f) floor else lerp(floor - size * 0.85f, targetY, launch) - targetR * 0.07f * brake
        val x = radius * (0.24f * bank - 0.06f * coil)
        val hpSize = lerp(size, targetR * 1.12f, ease(0.32f, 0.88f, t))
        f.headphones.place(cx + x, y, hpSize, yaw, pitch, lean)
        f.cableWhipY = 0.24f * coil - 0.38f * push + 0.18f * brake
        f.cableWhipX = -0.22f * bank + 0.08f * brake
        f.cableWhipZ = 0.16f * push
    }

    private fun advanceEarphones(ms: Float, animate: Boolean) {
        if (!animate) return
        hpShowcaseTime += ms
        val dt = min(0.05f, ms * 0.001f)
        // Second-order damped spring for the braided cable whip & 3.5mm jack follow-through.
        val k = 58f
        val c = 5.4f
        val ax = -k * whipX - c * whipVx
        val ay = -k * whipY - c * whipVy
        val az = -k * whipZ - c * whipVz
        whipVx += ax * dt
        whipVy += ay * dt
        whipVz += az * dt
        whipX = max(-0.72f, min(0.72f, whipX + whipVx * dt))
        whipY = max(-0.62f, min(0.62f, whipY + whipVy * dt))
        whipZ = max(-0.56f, min(0.56f, whipZ + whipVz * dt))

        if (!hpInteracted || holdingHp) return

        // Rotational inertia + gentle leveling on pitch & roll once released.
        val drag = 2.6f
        val decay = exp((-drag * dt).toDouble()).toFloat()
        hpYaw += hpSpin * (1f - decay) / drag
        hpSpin *= decay

        val pDrift = (hpTiltSpeed + 4.2f * hpPitch) * dt
        val pDecay = exp((-4.2f * dt).toDouble()).toFloat()
        hpPitch = max(-MAX_TILT, min(MAX_TILT, (hpPitch + pDrift) * pDecay))
        hpTiltSpeed = (hpTiltSpeed - 4.2f * pDrift) * pDecay

        hpRoll *= exp((-4.8f * dt).toDouble()).toFloat()
    }

    private fun captureMorphStart(prevTime: Float) {
        morphStartCaptured = true
        if (hpInteracted) {
            morphStartYaw = hpYaw
            morphStartPitch = hpPitch
            morphStartRoll = hpRoll
            morphWhipX = whipX
            morphWhipY = whipY
            morphWhipZ = whipZ
        } else {
            val prevT = clamp((prevTime - SHOWCASE) / SHOW_HEADPHONES_MS)
            val breathe = sin(prevT * PI_F)
            morphStartYaw = lerp(-0.26f, 0.34f, ease(0f, 1f, prevT))
            morphStartPitch = lerp(0f, 0.09f, breathe)
            morphStartRoll = 0.04f * breathe
            morphWhipX = 0.10f * sin(prevT * PI_F)
            morphWhipY = -0.06f * sin(prevT * PI_F * 1.5f)
            morphWhipZ = 0f
        }
    }

    private fun showcaseHeadphones(f: Frame, t: Float, targetY: Float, targetR: Float) {
        val bobT = hpShowcaseTime * 0.001f
        val breathe = sin(bobT * 1.9f)
        val hpSize = targetR * 1.12f * (1f + 0.028f * breathe)
        val yaw: Float
        val pitch: Float
        val roll: Float
        if (hpInteracted) {
            yaw = hpYaw
            pitch = hpPitch + 0.03f * sin(bobT * 1.3f)
            roll = hpRoll
            f.cableWhipX = whipX
            f.cableWhipY = whipY + 0.025f * cos(bobT * 2.1f)
            f.cableWhipZ = whipZ
        } else {
            // Gentle floating showcase sweep invites spinning/flicking before auto-morph.
            yaw = lerp(-0.26f, 0.34f, ease(0f, 1f, t)) + 0.10f * sin(bobT * 1.6f)
            pitch = 0.07f * breathe
            roll = 0.04f * cos(bobT * 1.2f)
            f.cableWhipX = whipX + 0.08f * sin(bobT * 2.0f)
            f.cableWhipY = whipY - 0.05f * sin(bobT * 2.8f)
            f.cableWhipZ = whipZ
        }
        f.headphones.place(cx, targetY - targetR * 0.03f * breathe, hpSize, yaw, pitch, roll)
        f.squash = 1f
        f.taper = 0f
        f.bend = 0f
    }

    private fun morphToStar(f: Frame, t: Float, targetY: Float, targetR: Float) {
        val converge = ease(0.0f, 0.46f, t)
        val hpFade = 1f - ease(0.30f, 0.48f, t)
        val ringReveal = ease(0.24f, 0.56f, t)
        val starU = clamp((t - 0.32f) / 0.58f)
        val settle = 1f - (1f - starU) * (1f - starU) * (1f - starU)
        val overshoot = sin((starU * PI).toDouble()).toFloat() * (1f - starU) * 0.16f
        val starReach = if (t < 0.32f) 0f else (settle + overshoot).coerceIn(0f, 1.06f)
        val flashDist = (t - 0.42f) / 0.13f
        val flash = exp(-(flashDist * flashDist).toDouble()).toFloat()

        val hpYaw = lerp(morphStartYaw, morphStartYaw + 1.86f, ease(0f, 0.48f, t))
        val hpPitch = morphStartPitch * (1f - converge)
        val hpRoll = lerp(morphStartRoll, 0.18f, converge)
        val hpSize = targetR * lerp(1.12f, 0.58f, converge)
        f.headphones.place(cx, targetY, hpSize, hpYaw, hpPitch, hpRoll)
        f.headphonesAlpha = hpFade
        f.morphConverge = converge
        f.cableWhipX = morphWhipX * (1f - converge)
        f.cableWhipY = lerp(morphWhipY, -0.2f, converge)
        f.cableWhipZ = morphWhipZ * (1f - converge)
        f.squash = 1f
        f.taper = 0f
        f.bend = 0f

        // The 3D faceted silver compass star spins cleanly into face-on poise as it expands.
        val sYaw = lerp(-1.35f, 0f, ease(0.30f, 0.94f, t))
        val sPitch = lerp(0.24f, 0f, ease(0.30f, 0.92f, t))
        val sRoll = lerp(-0.18f, 0f, ease(0.30f, 0.88f, t))
        f.star.place(cx, targetY, targetR, sYaw, sPitch, sRoll)
        f.starReach = starReach
        f.starRing = ringReveal
        f.starAlpha = ease(0.22f, 0.40f, t)
        f.starSheen = ease(0.58f, 1.0f, t)
        f.coreFlash = flash
    }

    private fun idleStar(f: Frame, targetY: Float, targetR: Float) {
        val t = idleTime * 0.001f
        val breathe = sin(t * 1.45f)
        val shimmerYaw = 0.24f * sin(t * 0.72f)
        val shimmerPitch = 0.09f * cos(t * 0.94f)
        val shimmerRoll = 0.04f * sin(t * 0.55f)
        f.star.place(
            centerX = cx,
            centerY = targetY - targetR * 0.04f * breathe,
            size = targetR * (1f + 0.015f * breathe),
            turn = starYaw + shimmerYaw,
            tilt = starPitch + shimmerPitch,
            lean = shimmerRoll,
        )
        f.starReach = 1f
        f.starRing = 1f
        f.starAlpha = 1f
        f.starSheen = 1f
        f.light = 1f
        f.coreFlash = 0f
    }
}
