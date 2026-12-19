package app.aether.ui.onboarding

import java.io.File
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Unpack3DTest {
    @Test
    fun everyMeshHasValidIndicesFiniteNormalsAndUnitLengths() {
        val meshes = listOf(
            "pouch_body" to Unpack3DMesh.POUCH_BODY,
            "pouch_strip" to Unpack3DMesh.POUCH_STRIP,
            "headphones" to Unpack3DMesh.HEADPHONES,
            "star" to Unpack3DMesh.STAR,
        )
        for ((name, mesh) in meshes) {
            assertTrue(mesh.vertices.isNotEmpty(), "$name has vertices")
            assertTrue(mesh.indices.isNotEmpty(), "$name has indices")
            assertEquals(0, mesh.indices.size % 3, "$name triangles divisible by 3")
            val vertCount = mesh.vertices.size / Unpack3DMesh.STRIDE
            for (idx in mesh.indices) {
                assertTrue(idx in 0 until vertCount, "$name index $idx in range")
            }
            for (i in 0 until vertCount) {
                val p = i * Unpack3DMesh.STRIDE
                for (k in 0 until Unpack3DMesh.STRIDE) {
                    assertTrue(mesh.vertices[p + k].isFinite(), "$name vertex $i[$k] finite")
                }
                val nx = mesh.vertices[p + 3]
                val ny = mesh.vertices[p + 4]
                val nz = mesh.vertices[p + 5]
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                assertTrue(len > 0.9f && len < 1.1f, "$name vertex $i normal length $len")
            }
        }
        assertTrue(Unpack3DMesh.HEADPHONES.supportPoints.isNotEmpty())
        assertEquals(0, Unpack3DMesh.HEADPHONES.supportPoints.size % 3)
    }

    @Test
    fun partialTearCanBePickedUpFromEitherFace() {
        val frame = Unpack3DMotion.Frame()
        for (turn in floatArrayOf(0f, 1.95f, 3.14f, -2.1f)) {
            val m = Unpack3DMotion(dp = 1f)
            m.resize(412, 829)
            m.layout(315f, 178f)
            m.advance(400f, animate = true)
            m.sample(frame)

            assertFalse(m.down(206f, 414f))
            m.move(206f + turn * frame.bag.radius / 1.9f, 414f)
            m.up(0f, 0f)
            m.sample(frame)
            assertEquals(0f, m.torn(), 0.001f)

            val dotX = frame.dotX
            val dotY = frame.dotY
            assertTrue(m.down(dotX, dotY))
            m.advance(Unpack3DMotion.SQUARE_MS, animate = true)
            val end = 206f + frame.bag.radius * Unpack3DMotion.END
            m.move((dotX + end) * 0.5f, dotY)
            m.move(dotX, dotY)
            m.up(0f, 0f)
            m.advance(2500f, animate = true)
            m.sample(frame)
            assertEquals(0.5f, m.torn(), 0.02f)

            assertTrue(m.down(frame.dotX, frame.dotY))
            assertTrue(m.move(end, frame.dotY))
            assertTrue(m.opening())
            assertFalse(m.down(dotX, dotY))
        }
    }

    @Test
    fun headphonesDropRespectsFloorSupportAndBounces() {
        val m = Unpack3DMotion(dp = 1f)
        val f = Unpack3DMotion.Frame()
        m.resize(412, 829)
        m.layout(300f, 178f)
        m.open()
        m.advance(350f + Unpack3DMotion.POUR_MS, animate = true)

        var landings = 0
        var grounded = false
        val pts = Unpack3DMesh.HEADPHONES.supportPoints
        while (m.introTime() < 0f && m.torn() >= 0.99f) {
            m.sample(f)
            if (f.headphones.radius > 0f && f.morphConverge == 0f && f.contact > 0f) {
                val r = f.headphones.rotation
                var bottom = 0f
                var i = 0
                while (i + 2 < pts.size) {
                    val wy = r[1] * pts[i] + r[4] * pts[i + 1] + r[7] * pts[i + 2]
                    val denom = (1f + f.taper * wy).coerceAtLeast(0.35f)
                    bottom = max(bottom, -wy * f.squash / denom)
                    i += 3
                }
                val gap = (f.floor - f.headphones.y) / f.headphones.radius - bottom
                assertTrue(gap > -0.04f, "headphones penetrated floor: $gap")
                if (f.contact >= 0.99f && !grounded) landings++
                grounded = f.contact >= 0.99f
            }
            m.advance(1000f / 120f, animate = true)
        }
        assertTrue(landings >= 2, "expected multiple floor contacts, got $landings")
    }

    @Test
    fun packedTripoAssetsAreValidAndSupportBouncePhysics() {
        val assetDir = File("src/main/assets/unpack").takeIf { it.isDirectory }
            ?: File("app/src/main/assets/unpack")
        assertTrue(assetDir.isDirectory, "unpack asset directory exists at ${assetDir.absolutePath}")

        val names = listOf("pouch_body.m3d", "pouch_strip.m3d", "earphones.m3d", "logo.m3d")
        val decoded = names.associateWith { Unpack3DAssets.decodeM3d(File(assetDir, it).readBytes()) }

        for ((name, mesh) in decoded) {
            val vertCount = mesh.vertices.size / Unpack3DMesh.STRIDE
            assertTrue(vertCount in 100..65535, "$name vertCount=$vertCount")
            assertEquals(0, mesh.indicesShort.size % 3, "$name indices divisible by 3")
            for (rawIdx in mesh.indicesShort) {
                val idx = rawIdx.toInt() and 0xFFFF
                assertTrue(idx in 0 until vertCount, "$name index $idx out of bounds")
            }
            for (i in 0 until vertCount) {
                val p = i * Unpack3DMesh.STRIDE
                for (k in 0 until Unpack3DMesh.STRIDE) {
                    assertTrue(mesh.vertices[p + k].isFinite(), "$name vertex $i[$k] finite")
                }
                val nx = mesh.vertices[p + 3]
                val ny = mesh.vertices[p + 4]
                val nz = mesh.vertices[p + 5]
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                assertTrue(len > 0.9f && len < 1.1f, "$name vertex $i normal len=$len")
            }
        }

        val pouchBody = decoded.getValue("pouch_body.m3d")
        val pouchStrip = decoded.getValue("pouch_strip.m3d")
        assertEquals(Unpack3DMotion.SEAM, pouchBody.seamY, 0.002f)
        assertEquals(Unpack3DMotion.SEAM, pouchStrip.seamY, 0.002f)

        val earphones = decoded.getValue("earphones.m3d")
        assertTrue(earphones.supportPoints.size >= 30)
        assertEquals(0, earphones.supportPoints.size % 3)

        val m = Unpack3DMotion(dp = 1f)
        m.setTripoSupport(earphones.supportPoints, tripoPouch = true)
        val f = Unpack3DMotion.Frame()
        m.resize(412, 829)
        m.layout(300f, 178f)
        m.open()
        m.advance(350f + Unpack3DMotion.POUR_MS, animate = true)
        var landings = 0
        var grounded = false
        val pts = earphones.supportPoints
        while (m.introTime() < 0f && m.torn() >= 0.99f) {
            m.sample(f)
            if (f.headphones.radius > 0f && f.morphConverge == 0f && f.contact > 0f) {
                val r = f.headphones.rotation
                var bottom = 0f
                var i = 0
                while (i + 2 < pts.size) {
                    val wy = r[1] * pts[i] + r[4] * pts[i + 1] + r[7] * pts[i + 2]
                    val denom = (1f + f.taper * wy).coerceAtLeast(0.35f)
                    bottom = max(bottom, -wy * f.squash / denom)
                    i += 3
                }
                val gap = (f.floor - f.headphones.y) / f.headphones.radius - bottom
                assertTrue(gap > -0.04f, "Tripo earphones penetrated floor: $gap")
                if (f.contact >= 0.99f && !grounded) landings++
                grounded = f.contact >= 0.99f
            }
            m.advance(1000f / 120f, animate = true)
        }
        assertTrue(landings >= 2, "expected multiple floor contacts on Tripo earphones, got $landings")

        for (tex in listOf("pouch_tex.jpg", "earphones_tex.jpg", "logo_tex.jpg")) {
            val fTex = File(assetDir, tex)
            assertTrue(fTex.isFile && fTex.length() > 1024L, "$tex present and non-empty")
        }
    }

    @Test
    fun morphTransitionsHeadphonesIntoFullStarAndInteractiveIdle() {
        val m = Unpack3DMotion(dp = 1f)
        val f = Unpack3DMotion.Frame()
        m.resize(412, 829)
        m.layout(300f, 178f)
        m.open()

        m.advance(350f + Unpack3DMotion.MORPH_START, animate = true)
        m.sample(f)
        assertEquals(1f, f.headphonesAlpha, 0.01f)
        assertEquals(0f, f.starReach, 0.01f)

        m.advance(Unpack3DMotion.MORPH_MS * 0.42f, animate = true)
        m.sample(f)
        assertTrue(f.coreFlash > 0.85f)
        assertTrue(f.starRing > 0.4f)

        m.advance(Unpack3DMotion.MORPH_MS * 0.70f, animate = true)
        m.sample(f)
        assertEquals(0f, f.headphonesAlpha, 0.01f)
        assertEquals(1f, f.starReach, 0.02f)
        assertEquals(1f, f.starRing, 0.01f)
        assertEquals(1f, f.starAlpha, 0.01f)

        // Interactive 3D star orbit spin decays smoothly back to facing front.
        m.advance(Unpack3DMotion.READ, animate = true)
        m.sample(f)
        assertFalse(m.down(10f, 10f))
        m.down(f.star.x, f.star.y)
        m.move(f.star.x + 120f, f.star.y + 40f)
        m.up(900f, 120f)
        m.advance(16f, animate = true)
        m.sample(f)
        val turnedYaw = abs(f.star.yaw)
        assertTrue(turnedYaw > 0.2f, "expected star to spin when dragged, got $turnedYaw")
        m.advance(2500f, animate = true)
        m.sample(f)
        assertTrue(abs(kotlin.math.sin((f.star.yaw * 0.5f).toDouble())) < 0.2, "expected star to settle facing front, got ${f.star.yaw}")
    }

    @Test
    fun earphonesAreInteractiveWithSpringCableWhipAndAutoMorphOnRelease() {
        val m = Unpack3DMotion(dp = 1f)
        val f = Unpack3DMotion.Frame()
        m.resize(412, 829)
        m.layout(300f, 178f)
        m.open()
        m.advance(350f + Unpack3DMotion.SHOWCASE + 200f, animate = true)
        m.sample(f)
        assertTrue(m.earphonesInteractive(), "earphones should be interactive during showcase")

        // Grab earphones, drag horizontally & vertically, confirm yaw/pitch + cable whip respond.
        m.down(f.headphones.x, f.headphones.y)
        assertTrue(m.holdingEarphones())
        val yaw0 = f.headphones.yaw
        m.move(f.headphones.x + 110f, f.headphones.y - 36f)
        m.advance(16f, animate = true)
        m.sample(f)
        assertTrue(abs(f.headphones.yaw - yaw0) > 0.4f, "expected earphones yaw to respond to drag")
        assertTrue(abs(f.cableWhipX) > 0.05f || abs(f.cableWhipY) > 0.05f, "expected braided cable to whip on drag")

        // Holding past SHOW_HEADPHONES_MS must pause auto-morph until released.
        repeat(40) { m.advance(120f, animate = true) }
        m.sample(f)
        assertTrue(m.holdingEarphones())
        assertEquals(0f, f.morphConverge, 0.001f)
        assertEquals(1f, f.headphonesAlpha, 0.01f)

        // Release with a flick, verify momentum and zero-snap handoff into morph.
        m.up(1400f, -200f)
        assertFalse(m.holdingEarphones())
        m.advance(300f, animate = true)
        m.sample(f)
        val yawBeforeMorph = f.headphones.yaw
        assertEquals(0f, f.morphConverge, 0.001f)

        // Re-grabbing before morph completes pauses morph again.
        m.down(f.headphones.x, f.headphones.y)
        assertTrue(m.holdingEarphones())
        m.advance(1500f, animate = true)
        m.sample(f)
        assertEquals(0f, f.morphConverge, 0.001f)
        m.up(0f, 0f)

        // After final release + RELEASE_MORPH_DELAY_MS, earphones morph smoothly with no yaw snap.
        m.advance(Unpack3DMotion.RELEASE_MORPH_DELAY_MS + 10f, animate = true)
        m.sample(f)
        assertTrue(abs(f.headphones.yaw - yawBeforeMorph) < 0.8f, "morph should start smoothly from released orientation")
        assertTrue(f.morphConverge > 0f && f.morphConverge < 0.3f, "morph should begin right after release delay")

        m.advance(Unpack3DMotion.MORPH_MS + 50f, animate = true)
        m.sample(f)
        assertEquals(0f, f.headphonesAlpha, 0.01f)
        assertEquals(1f, f.starAlpha, 0.01f)
    }

    @Test
    fun earphonesFlexIndependentlyPerEarbudCordAndTwoFingerPinch() {
        val m = Unpack3DMotion(dp = 1f)
        val f = Unpack3DMotion.Frame()
        m.resize(412, 829)
        m.layout(300f, 178f)
        m.open()
        m.advance(350f + Unpack3DMotion.SHOWCASE + 200f, animate = true)
        m.sample(f)

        // 1. Grab and pull LEFT earbud -> left flex & tilt lead while cord bends.
        val leftX = f.headphones.x - f.headphones.radius * 0.55f
        val earY = f.headphones.y - f.headphones.radius * 0.55f
        m.down(leftX, earY)
        m.move(leftX - 42f, earY - 28f)
        m.sample(f)
        assertTrue(abs(f.leftFlexX) > 0.15f && abs(f.leftFlexY) > 0.12f, "left earbud should flex independently")
        assertTrue(abs(f.leftTiltZ) > 0.15f, "left earbud should tilt around its neck pivot")
        assertTrue(abs(f.bodyBendX) > 0.05f, "cord body should bend with earbud pull")
        m.up(0f, 0f)

        // 2. Grab and pull RIGHT earbud -> right flex moves independently.
        m.advance(80f, animate = true)
        m.sample(f)
        val rightX = f.headphones.x + f.headphones.radius * 0.55f
        m.down(rightX, earY)
        m.move(rightX + 44f, earY + 24f)
        m.sample(f)
        assertTrue(abs(f.rightFlexX) > 0.15f && abs(f.rightTiltZ) > 0.15f, "right earbud should flex independently")
        m.up(0f, 0f)

        // 3. Grab lower braided cord loop & yank down -> tethers both earbuds downward & narrows spread.
        m.advance(80f, animate = true)
        m.sample(f)
        val cordY = f.headphones.y + f.headphones.radius * 0.55f
        m.down(f.headphones.x, cordY)
        m.sample(f)
        val leftBeforeYank = f.leftFlexY
        val rightBeforeYank = f.rightFlexY
        m.move(f.headphones.x + 28f, cordY + 50f)
        m.sample(f)
        assertTrue(f.cableWhipY < -0.15f, "cable loop should stretch downward")
        assertTrue(
            f.leftFlexY < leftBeforeYank - 0.08f && f.rightFlexY < rightBeforeYank - 0.08f,
            "yanking cord should tether both earbuds downward (L: $leftBeforeYank -> ${f.leftFlexY}, R: $rightBeforeYank -> ${f.rightFlexY})",
        )
        m.up(0f, 0f)

        // 4. Two-finger pinch stretch & counter-twist flexes spread + helical twist.
        m.sample(f)
        val spreadBefore = f.bodySpread
        val twistBefore = f.bodyTwistY
        m.pinch(spreadDelta = 0.45f, twistDelta = 0.32f)
        m.sample(f)
        assertTrue(f.bodySpread > spreadBefore + 0.2f, "pinch should spread both earbuds & stems ($spreadBefore -> ${f.bodySpread})")
        assertTrue(f.bodyTwistY > twistBefore + 0.25f, "twist should apply helical torque along Y ($twistBefore -> ${f.bodyTwistY})")
        m.up(0f, 0f)

        // 5. After release + morph, all flex relaxes cleanly into the 3D logo.
        m.advance(Unpack3DMotion.RELEASE_MORPH_DELAY_MS + Unpack3DMotion.MORPH_MS + 50f, animate = true)
        m.sample(f)
        assertEquals(0f, f.headphonesAlpha, 0.01f)
        assertEquals(1f, f.starAlpha, 0.01f)
    }

    @Test
    fun shadersStartWithVersion300EsAndAvoidUnsafePow() {
        val shaders = listOf(
            "VERTEX" to Unpack3DShaders.VERTEX,
            "FRAGMENT" to Unpack3DShaders.FRAGMENT,
            "QUAD" to Unpack3DShaders.QUAD,
            "OVERLAY" to Unpack3DShaders.OVERLAY,
        )
        for ((name, src) in shaders) {
            assertTrue(
                src.startsWith("#version 300 es\n"),
                "$name must start directly with '#version 300 es\\n' per GLSL ES 3.00 §3.3",
            )
            assertFalse(src.contains("pow(0"), "$name must not call pow with zero base")
            assertFalse(src.contains("pow(max(0.0,"), "$name must not call pow(max(0.0, ...))")
            assertFalse(src.contains("pow(min("), "$name must not call pow(min(...))")
        }
    }

    @Test
    fun reducedMotionSettlesDirectlyToRevealedStar() {
        val m = Unpack3DMotion(dp = 1f)
        val f = Unpack3DMotion.Frame()
        m.resize(400, 700)
        m.layout(260f, 172f)
        m.open()
        m.advance(0f, animate = false)
        m.sample(f)
        assertTrue(m.done())
        assertEquals(0f, f.bag.radius, 0f)
        assertEquals(0f, f.headphonesAlpha, 0f)
        assertEquals(1f, f.starAlpha, 0f)
        assertEquals(260f, f.star.y, 12f)
    }
}
