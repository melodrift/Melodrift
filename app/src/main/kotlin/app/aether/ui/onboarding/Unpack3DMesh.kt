// Pouch surface relief and normal-smoothing approach adapted from nOS setup / fundotinc/joyride.
// Copyright 2026 Fun Limited Liability Company.
// SPDX-License-Identifier: Apache-2.0
// Melodrift modifications: matte ballistic headphones pouch relief, 3D wired over-ear headphones
// with dynamic 3D cable & 3.5mm TRS jack, and 3D faceted silver compass star logo.
package app.aether.ui.onboarding

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Indexed 3D triangle mesh built once per GL context.
 * Vertex stride is 8 floats: (px, py, pz, nx, ny, nz, u, v).
 */
internal class Unpack3DMesh(
    val vertices: FloatArray,
    val indices: IntArray,
    val supportPoints: FloatArray = FloatArray(0),
) {
    companion object {
        const val STRIDE = 8
        const val MARK_X = 0.61f
        const val MARK_Y = -0.58f
        const val MARK_SIZE = 0.31f

        private const val STAR_REF_MAX = 551f
        private const val STAR_WORLD_NORTH = 0.96f
        private const val STAR_SCALE = STAR_WORLD_NORTH / STAR_REF_MAX

        val POUCH_BODY: Unpack3DMesh by lazy { buildPouch(strip = false) }
        val POUCH_STRIP: Unpack3DMesh by lazy { buildPouch(strip = true) }
        val HEADPHONES: Unpack3DMesh by lazy { buildHeadphones() }
        val STAR: Unpack3DMesh by lazy { buildStar() }

        /**
         * Computes how far below the object center the lowest rigid point of [mesh] sits along
         * the screen-down axis after [rotation] and volume-preserving [squash]/[taper].
         */
        fun support(mesh: Unpack3DMesh, rotation: FloatArray, squash: Float, taper: Float): Float {
            val pts = mesh.supportPoints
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

        private fun wave(x: Float): Float = sin(x.toDouble()).toFloat()

        // Heat-sealed perimeter silhouette with subtle corner tuck and side zipper notch.
        fun filmX(x: Float, y: Float): Float {
            val notch = 0.042f * max(0f, 1f - abs(y - Unpack3DMotion.SEAM) * 26f)
            return x * (1f - 0.032f * (1f - y * y) + 0.004f * wave(9f * y + x) - notch)
        }

        fun filmY(x: Float, y: Float): Float =
            y * (1f - 0.028f * (1f - x * x) + 0.004f * wave(7f * x - y))

        fun filmZ(x: Float, y: Float, side: Float): Float {
            val edge = min(1f - abs(x), 1f - abs(y))
            val warp = 0.018f * x * y + 0.010f * wave(4f * x + 2f * y)
            return warp + side * (pouchLoft(x * side, y, side > 0f) + min(0.006f, edge * 0.45f))
        }

        private fun gauss(x: Float, width: Float): Float {
            val u = x / width
            return kotlin.math.exp(-(u * u).toDouble()).toFloat()
        }

        private fun pouchLoft(x: Float, y: Float, front: Boolean): Float {
            val l = 0.935f + x
            val r = 0.935f - x
            val b = 0.92f + y
            val t = 0.765f - y
            val d = min(min(l, r), min(b, t))
            if (d <= 0f) return 0f

            // Structured hard-shell EVA headphones pouch: fuller domed crown than flat foil.
            val air = sqrt(max(0f, l * r * b * t))
            val pillow = 0.34f * air + 0.075f * sqrt(min(1f, d * 5.2f))
            // Crisp molded perimeter welt ridge framing the pouch shell.
            val welt = 0.026f * gauss(d - 0.065f, 0.026f)
            // Subtle molded acoustic headphones contour pressed into the matte shell.
            val archR = hypot(x.toDouble(), (y + 0.14f).toDouble()).toFloat()
            val archMask = Unpack3DMotion.ease(-0.18f, 0.04f, y)
            val moldedArch = 0.028f * gauss(archR - 0.46f, 0.075f) * archMask
            val leftCup = 0.038f * gauss(hypot((x + 0.34f) * 1.15f, (y + 0.20f) * 0.92f), 0.21f)
            val rightCup = 0.038f * gauss(hypot((x - 0.34f) * 1.15f, (y + 0.20f) * 0.92f), 0.21f)
            // Recessed top zipper channel along the tear seam.
            val channel = -0.028f * gauss(y - Unpack3DMotion.SEAM, 0.042f)

            var relief = welt + moldedArch + leftCup + rightCup + channel
            // Subtle tactile ripples along edges rather than loud crinkled foil.
            val edgeSoft = 0.008f * wave(11f * x + 5f * y) / (1f + 36f * d * d)
            relief += edgeSoft

            if (front) {
                val dist = hypot((x - MARK_X).toDouble(), (y - MARK_Y).toDouble()).toFloat() / MARK_SIZE
                relief *= 0.08f + 0.92f * Unpack3DMotion.ease(0.45f, 0.95f, dist)
            }
            return max(0.004f, pillow + relief * min(1f, 10f * d))
        }

        private fun buildPouch(strip: Boolean): Unpack3DMesh {
            val w = 124
            val h = if (strip) 18 else 110
            val cols = w + 1
            val rows = h + 1
            val verts = FloatArray(cols * rows * 2 * STRIDE)
            val inds = IntArray(w * h * 2 * 6)
            var nextIdx = 0

            fun sheetIndex(sheet: Int, x: Int, y: Int) = (sheet * rows + y) * cols + x

            for (s in 0 until 2) {
                val side = 1 - 2 * s
                for (i in 0..w) {
                    val x = 2f * i / w - 1f
                    val tear = 0.0035f * wave(i * 15.1f) + 0.002f * wave(i * 2.1f)
                    for (j in 0..h) {
                        val row = if (strip) j else h - j
                        val span = (if (strip) 1f else -1f) - Unpack3DMotion.SEAM
                        val y = Unpack3DMotion.SEAM + if (row == 0) tear else span * row / h
                        val vi = sheetIndex(s, i, j)
                        val p = vi * STRIDE
                        verts[p] = filmX(x, y)
                        verts[p + 1] = filmY(x, y)
                        verts[p + 2] = filmZ(x, y, side.toFloat())
                        verts[p + 6] = x
                        verts[p + 7] = y
                        if (i > 0 && j > 0) {
                            inds[nextIdx++] = vi - cols - 1
                            inds[nextIdx++] = vi - cols
                            inds[nextIdx++] = vi
                            inds[nextIdx++] = vi - cols - 1
                            inds[nextIdx++] = vi
                            inds[nextIdx++] = vi - 1
                        }
                    }
                }
                // Compute smoothed outward normals from actual 3D shell relief.
                for (y in 0 until rows) {
                    for (x in 0 until cols) {
                        val i = sheetIndex(s, x, y) * STRIDE
                        val l = sheetIndex(s, max(0, x - 1), y) * STRIDE
                        val r = sheetIndex(s, min(cols - 1, x + 1), y) * STRIDE
                        val b = sheetIndex(s, x, max(0, y - 1)) * STRIDE
                        val t = sheetIndex(s, x, min(rows - 1, y + 1)) * STRIDE
                        val ax = verts[r] - verts[l]
                        val ay = verts[r + 1] - verts[l + 1]
                        val az = verts[r + 2] - verts[l + 2]
                        val bx = verts[t] - verts[b]
                        val by = verts[t + 1] - verts[b + 1]
                        val bz = verts[t + 2] - verts[b + 2]
                        val nx = ay * bz - az * by
                        val ny = az * bx - ax * bz
                        val nz = ax * by - ay * bx
                        val len = sqrt(max(1e-10f, nx * nx + ny * ny + nz * nz))
                        val inv = side / len
                        verts[i + 3] = nx * inv
                        verts[i + 4] = ny * inv
                        verts[i + 5] = nz * inv
                    }
                }
            }

            // Flip back sheet triangle winding so sealed pouches can cull hidden faces cleanly.
            var k = inds.size / 2
            while (k < inds.size) {
                val tmp = inds[k]
                inds[k] = inds[k + 1]
                inds[k + 1] = tmp
                k += 3
            }
            return Unpack3DMesh(verts, inds)
        }

        // ------------------------- 3D Wired Over-Ear Headphones -------------------------

        private fun buildHeadphones(): Unpack3DMesh {
            val mb = MeshBuilder()

            // 1. Brushed silver outer headband arch (flattened elliptical spring-steel band).
            addSweptTube(
                mb = mb,
                segments = 52,
                sides = 20,
                material = 0f,
                pointFn = { t ->
                    val a = (-0.06f + 1.12f * t) * PI.toFloat()
                    val x = -0.68f * cos(a)
                    val y = -0.02f + 0.72f * sin(a)
                    floatArrayOf(x, y, 0f)
                },
                radiusFn = { t ->
                    val end = min(t, 1f - t)
                    val flare = 1f + 0.08f * Unpack3DMotion.ease(0.08f, 0f, end)
                    floatArrayOf(0.048f * flare, 0.145f)
                },
                upHint = floatArrayOf(0f, 0f, 1f),
                closeEnds = true,
            )

            // 2. Plush matte-black lambskin headband underside cushion pad.
            addSweptTube(
                mb = mb,
                segments = 36,
                sides = 18,
                material = 2f,
                pointFn = { t ->
                    val a = (0.16f + 0.68f * t) * PI.toFloat()
                    val x = -0.625f * cos(a)
                    val y = -0.02f + 0.66f * sin(a)
                    floatArrayOf(x, y, 0f)
                },
                radiusFn = { t ->
                    val taper = sin((t * PI).toDouble()).toFloat()
                    val plump = 0.38f + 0.62f * sqrt(max(0f, taper))
                    floatArrayOf(0.056f * plump, 0.132f * (0.72f + 0.28f * plump))
                },
                upHint = floatArrayOf(0f, 0f, 1f),
                closeEnds = true,
            )

            // 3. Left & Right telescoping sliders, sculpted Y-yoke gimbals, and earcup assemblies.
            for (side in intArrayOf(-1, 1)) {
                val s = side.toFloat()
                // Vertical metallic slider stem connecting headband tip to yoke fork.
                addSweptTube(
                    mb = mb,
                    segments = 14,
                    sides = 14,
                    material = 0f,
                    pointFn = { t ->
                        val x = s * (0.66f + 0.03f * sin((t * PI).toDouble()).toFloat())
                        val y = Unpack3DMotion.lerp(-0.08f, -0.26f, t)
                        floatArrayOf(x, y, 0f)
                    },
                    radiusFn = { floatArrayOf(0.032f, 0.068f) },
                    upHint = floatArrayOf(0f, 0f, 1f),
                    closeEnds = true,
                )

                // Sculpted front (+Z) and rear (-Z) gimbal arms cradling the earcup pivot pins.
                for (zSign in intArrayOf(-1, 1)) {
                    val zs = zSign.toFloat()
                    addSweptTube(
                        mb = mb,
                        segments = 20,
                        sides = 12,
                        material = 0f,
                        pointFn = { t ->
                            val x = s * (0.68f - 0.11f * t * t + 0.06f * sin((t * PI).toDouble()).toFloat())
                            val y = Unpack3DMotion.lerp(-0.22f, -0.45f, t)
                            val z = zs * (0.04f + 0.23f * sin((t * PI * 0.56).toDouble()).toFloat())
                            floatArrayOf(x, y, z)
                        },
                        radiusFn = { floatArrayOf(0.022f, 0.034f) },
                        upHint = floatArrayOf(1f, 0f, 0f),
                        closeEnds = true,
                    )
                    // Machined pivot pin cap gripping earcup shell.
                    addRotatedCylinder(
                        mb = mb,
                        cx = s * 0.57f,
                        cy = -0.45f,
                        cz = zs * 0.225f,
                        axis = floatArrayOf(0f, 0f, zs),
                        radius = 0.034f,
                        length = 0.042f,
                        sides = 16,
                        material = 0f,
                    )
                }

                // Earcup frame tilted ergonomically inward around Z.
                addEarcupAssembly(mb, side = s)
            }

            // 4. Real 3D wired braided audio cable + strain relief + stepped 3.5mm TRS stereo jack.
            val cableStart = floatArrayOf(-0.55f, -0.73f, 0.03f)
            val cableC1 = floatArrayOf(-0.63f, -0.96f, 0.10f)
            val cableC2 = floatArrayOf(-0.08f, -1.16f, 0.24f)
            val cableEnd = floatArrayOf(0.46f, -0.84f, 0.08f)

            // Strain relief collar exiting the left earcup bottom.
            addSweptTube(
                mb = mb,
                segments = 10,
                sides = 14,
                material = 0f,
                pointFn = { t ->
                    val p = cubicBezier3(cableStart, cableC1, cableC2, cableEnd, t * 0.09f)
                    p
                },
                radiusFn = { t ->
                    val r = Unpack3DMotion.lerp(0.036f, 0.023f, t)
                    floatArrayOf(r, r)
                },
                upHint = floatArrayOf(0f, 0f, 1f),
                vFn = { t -> 0.02f + t * 0.08f },
                closeEnds = true,
            )

            // Braided dark-gunmetal flexible cable body with progressive whip factor v in [0.06..1.0].
            addSweptTube(
                mb = mb,
                segments = 52,
                sides = 14,
                material = 3f,
                pointFn = { t -> cubicBezier3(cableStart, cableC1, cableC2, cableEnd, 0.06f + t * 0.94f) },
                radiusFn = { floatArrayOf(0.0195f, 0.0195f) },
                upHint = floatArrayOf(0f, 1f, 0f),
                vFn = { t -> 0.06f + t * 0.94f },
                closeEnds = true,
            )

            // Stepped brushed-silver 3.5mm TRS stereo jack barrel + collar + plug shaft at cableEnd.
            val tangent = cubicBezierTangent3(cableStart, cableC1, cableC2, cableEnd, 1f)
            val tLen = sqrt(max(1e-8f, tangent[0] * tangent[0] + tangent[1] * tangent[1] + tangent[2] * tangent[2]))
            val dir = floatArrayOf(tangent[0] / tLen, tangent[1] / tLen, tangent[2] / tLen)
            addJackAssembly(mb, origin = cableEnd, dir = dir)

            val rigidPoints = mb.collectRigidSupport(strideStep = 5)
            return Unpack3DMesh(mb.buildVertices(), mb.buildIndices(), rigidPoints)
        }

        private fun addEarcupAssembly(mb: MeshBuilder, side: Float) {
            val cupCx = side * 0.56f
            val cupCy = -0.45f
            val tiltRad = -side * 0.19f // gentle ergonomic inward angle
            val ct = cos(tiltRad)
            val st = sin(tiltRad)

            fun xform(lx: Float, ly: Float, lz: Float): FloatArray = floatArrayOf(
                cupCx + lx * ct - ly * st,
                cupCy + lx * st + ly * ct,
                lz,
            )

            fun xformN(nx: Float, ny: Float, nz: Float): FloatArray = floatArrayOf(
                nx * ct - ny * st,
                nx * st + ny * ct,
                nz,
            )

            // Outer anodized obsidian domed housing (closed oval lathe facing outward along side * X).
            val lonSteps = 32
            val latSteps = 14
            val housingStart = mb.vertexCount
            for (i in 0..lonSteps) {
                val lon = 2.0 * PI * i / lonSteps
                val cy = cos(lon).toFloat()
                val cz = sin(lon).toFloat()
                for (j in 0..latSteps) {
                    val lat = (PI * 0.5) * j / latSteps
                    val r = cos(lat).toFloat()
                    val dome = sin(lat).toFloat()
                    // Slight flat bevel crest at center of housing dome.
                    val lx = side * (0.04f + 0.115f * Math.pow(dome.toDouble(), 0.72).toFloat())
                    val ly = 0.305f * r * cy
                    val lz = 0.228f * r * cz
                    val p = xform(lx, ly, lz)
                    val nRaw = xformN(side * max(0.05f, dome) / 0.115f, r * cy / 0.305f, r * cz / 0.228f)
                    val nLen = sqrt(max(1e-8f, nRaw[0] * nRaw[0] + nRaw[1] * nRaw[1] + nRaw[2] * nRaw[2]))
                    mb.vertex(p[0], p[1], p[2], nRaw[0] / nLen, nRaw[1] / nLen, nRaw[2] / nLen, 1f, 0f)
                }
            }
            emitGrid(mb, housingStart, lonSteps, latSteps)

            // Flat dark inner acoustic baffle plate behind ear cushion.
            addEllipticCap(
                mb = mb,
                rings = 3,
                sides = 28,
                material = 1f,
                pointFn = { r, a -> xform(side * 0.032f, 0.265f * r * cos(a), 0.195f * r * sin(a)) },
                normalFn = { xformN(-side, 0f, 0f) },
            )

            // Machined brushed-silver chamfer bezel ring framing outer earcup housing.
            val ringLon = 36
            val ringLat = 12
            val ringStart = mb.vertexCount
            for (i in 0..ringLon) {
                val u = 2.0 * PI * i / ringLon
                val cu = cos(u).toFloat()
                val su = sin(u).toFloat()
                for (j in 0..ringLat) {
                    val v = 2.0 * PI * j / ringLat
                    val cv = cos(v).toFloat()
                    val sv = sin(v).toFloat()
                    val majY = 0.295f * cu
                    val majZ = 0.218f * su
                    val lx = side * (0.044f + 0.032f * sv)
                    val ly = majY + 0.026f * cv * cu
                    val lz = majZ + 0.026f * cv * su
                    val p = xform(lx, ly, lz)
                    val n = xformN(side * sv, cv * cu, cv * su)
                    val nLen = sqrt(max(1e-8f, n[0] * n[0] + n[1] * n[1] + n[2] * n[2]))
                    mb.vertex(p[0], p[1], p[2], n[0] / nLen, n[1] / nLen, n[2] / nLen, 0f, 0f)
                }
            }
            emitGrid(mb, ringStart, ringLon, ringLat)

            // Plush matte-black lambskin oval ear cushion hugging inward face.
            val padLon = 36
            val padLat = 14
            val padStart = mb.vertexCount
            for (i in 0..padLon) {
                val u = 2.0 * PI * i / padLon
                val cu = cos(u).toFloat()
                val su = sin(u).toFloat()
                for (j in 0..padLat) {
                    val v = 2.0 * PI * j / padLat
                    val cv = cos(v).toFloat()
                    val sv = sin(v).toFloat()
                    val majY = 0.225f * cu
                    val majZ = 0.155f * su
                    val lx = side * (-0.048f + 0.095f * sv)
                    val ly = majY + 0.088f * cv * cu
                    val lz = majZ + 0.082f * cv * su
                    val p = xform(lx, ly, lz)
                    val n = xformN(side * sv, cv * cu, cv * su)
                    val nLen = sqrt(max(1e-8f, n[0] * n[0] + n[1] * n[1] + n[2] * n[2]))
                    mb.vertex(p[0], p[1], p[2], n[0] / nLen, n[1] / nLen, n[2] / nLen, 2f, 0f)
                }
            }
            emitGrid(mb, padStart, padLon, padLat)

            // Subtle raised brushed-silver 4-point Melodrift emblem on outer dome cap.
            val badgeX = side * 0.160f
            val rTip = 0.092f
            val rMid = 0.017f
            val badgePts = arrayOf(
                floatArrayOf(0f, rTip),
                floatArrayOf(rMid, rMid),
                floatArrayOf(rTip, 0f),
                floatArrayOf(rMid, -rMid),
                floatArrayOf(0f, -rTip),
                floatArrayOf(-rMid, -rMid),
                floatArrayOf(-rTip, 0f),
                floatArrayOf(-rMid, rMid),
            )
            val apex = xform(badgeX + side * 0.012f, 0f, 0f)
            val outerN = xformN(side, 0f, 0f)
            for (k in badgePts.indices) {
                val p0 = badgePts[k]
                val p1 = badgePts[(k + 1) % badgePts.size]
                val w0 = xform(badgeX, p0[0], p0[1])
                val w1 = xform(badgeX, p1[0], p1[1])
                mb.addFlatTriangle(apex, w0, w1, outerN, material = 5f, v = 0f)
            }
        }

        private fun addJackAssembly(mb: MeshBuilder, origin: FloatArray, dir: FloatArray) {
            // Build orthogonal basis around jack axis.
            val up = if (abs(dir[1]) < 0.85f) floatArrayOf(0f, 1f, 0f) else floatArrayOf(0f, 0f, 1f)
            val uAxis = normalize3(cross3(dir, up))
            val vAxis = normalize3(cross3(dir, uAxis))

            // Profile sections: (distanceAlongDir, radius, materialEncodedU)
            val sections = arrayOf(
                floatArrayOf(0.00f, 0.021f, 0f),   // cable entry
                floatArrayOf(0.025f, 0.031f, 0f),  // strain boot collar
                floatArrayOf(0.045f, 0.045f, 0f),  // brushed silver barrel start
                floatArrayOf(0.115f, 0.046f, 0f),  // barrel groove mid
                floatArrayOf(0.125f, 0.042f, 0f),  // knurl ring recess
                floatArrayOf(0.135f, 0.046f, 0f),
                floatArrayOf(0.205f, 0.044f, 0f),  // barrel end
                floatArrayOf(0.220f, 0.032f, 0f),  // stepped shoulder
                floatArrayOf(0.232f, 0.0195f, 4.02f), // TRS sleeve start
                floatArrayOf(0.285f, 0.0195f, 4.30f), // insulator ring 1
                floatArrayOf(0.300f, 0.0195f, 4.38f), // ring contact
                floatArrayOf(0.340f, 0.0195f, 4.65f), // insulator ring 2
                floatArrayOf(0.355f, 0.0195f, 4.72f), // tip neck
                floatArrayOf(0.382f, 0.0215f, 4.90f), // tip bulb
                floatArrayOf(0.402f, 0.004f, 4.99f),  // tip rounded apex
            )
            val sides = 18
            val start = mb.vertexCount
            for (i in 0..sides) {
                val a = 2.0 * PI * i / sides
                val ca = cos(a).toFloat()
                val sa = sin(a).toFloat()
                val radDir = floatArrayOf(
                    uAxis[0] * ca + vAxis[0] * sa,
                    uAxis[1] * ca + vAxis[1] * sa,
                    uAxis[2] * ca + vAxis[2] * sa,
                )
                for (j in sections.indices) {
                    val sec = sections[j]
                    val d = sec[0]
                    val r = sec[1]
                    val mat = sec[2]
                    val px = origin[0] + dir[0] * d + radDir[0] * r
                    val py = origin[1] + dir[1] * d + radDir[1] * r
                    val pz = origin[2] + dir[2] * d + radDir[2] * r
                    val nx = if (j == sections.lastIndex) dir[0] else radDir[0]
                    val ny = if (j == sections.lastIndex) dir[1] else radDir[1]
                    val nz = if (j == sections.lastIndex) dir[2] else radDir[2]
                    mb.vertex(px, py, pz, nx, ny, nz, mat, 1f)
                }
            }
            emitGrid(mb, start, sides, sections.size - 1)
        }

        // ----------------------- 3D Faceted Silver Compass Star -----------------------

        private fun buildStar(): Unpack3DMesh {
            val mb = MeshBuilder()

            fun p2(wx: Float, wy: Float, z: Float = 0f): FloatArray =
                floatArrayOf(wx * STAR_SCALE, -wy * STAR_SCALE, z * STAR_SCALE)

            // 1. Four cardinal elongated diamond-faceted spires (North tallest, exact Wordmark ratios).
            val cardinals = arrayOf(
                // tip, leftShoulder, rightShoulder, innerCrest
                Triple(p2(0f, -551f), p2(-29.8f, -28f), p2(29.8f, -28f)),
                Triple(p2(-340f, 0f), p2(-28f, 29.8f), p2(-28f, -29.8f)),
                Triple(p2(341f, 0f), p2(28f, -29.8f), p2(28f, 29.8f)),
                Triple(p2(0f, 337f), p2(29.8f, 28f), p2(-29.8f, 28f)),
            )
            val ridges = arrayOf(
                p2(0f, -96f, 52f),
                p2(-96f, 0f, 50f),
                p2(96f, 0f, 50f),
                p2(0f, 96f, 50f),
            )
            val ridgeBacks = arrayOf(
                p2(0f, -96f, -52f),
                p2(-96f, 0f, -50f),
                p2(96f, 0f, -50f),
                p2(0f, 96f, -50f),
            )
            val originF = floatArrayOf(0f, 0f, 64f * STAR_SCALE)
            val originB = floatArrayOf(0f, 0f, -64f * STAR_SCALE)

            for (i in cardinals.indices) {
                val (tip, left, right) = cardinals[i]
                val ridgeF = ridges[i]
                val ridgeB = ridgeBacks[i]
                // Front sharp bevel facets
                mb.addFlatTriangle(tip, left, ridgeF, hintOut = floatArrayOf(0f, 0f, 1f), material = 0f, v = 1f)
                mb.addFlatTriangle(tip, ridgeF, right, hintOut = floatArrayOf(0f, 0f, 1f), material = 0f, v = 1f)
                mb.addFlatTriangle(left, originF, ridgeF, hintOut = floatArrayOf(0f, 0f, 1f), material = 0f, v = 1f)
                mb.addFlatTriangle(ridgeF, originF, right, hintOut = floatArrayOf(0f, 0f, 1f), material = 0f, v = 1f)
                // Back sharp bevel facets
                mb.addFlatTriangle(tip, ridgeB, left, hintOut = floatArrayOf(0f, 0f, -1f), material = 0f, v = 1f)
                mb.addFlatTriangle(tip, right, ridgeB, hintOut = floatArrayOf(0f, 0f, -1f), material = 0f, v = 1f)
                mb.addFlatTriangle(left, ridgeB, originB, hintOut = floatArrayOf(0f, 0f, -1f), material = 0f, v = 1f)
                mb.addFlatTriangle(ridgeB, right, originB, hintOut = floatArrayOf(0f, 0f, -1f), material = 0f, v = 1f)
            }

            // 2. Four diagonal secondary compass rays.
            val diagonals = arrayOf(
                Triple(p2(-149f, -149f), p2(0f, -15f), p2(-15f, 0f)),
                Triple(p2(148f, -148f), p2(15f, 0f), p2(0f, -15f)),
                Triple(p2(-147f, 147f), p2(-15f, 0f), p2(0f, 15f)),
                Triple(p2(148f, 148f), p2(0f, 15f), p2(15f, 0f)),
            )
            for ((tip, a, b) in diagonals) {
                mb.addFlatTriangle(tip, a, originF, hintOut = floatArrayOf(0f, 0f, 1f), material = 0f, v = 1f)
                mb.addFlatTriangle(tip, originF, b, hintOut = floatArrayOf(0f, 0f, 1f), material = 0f, v = 1f)
                mb.addFlatTriangle(tip, originB, a, hintOut = floatArrayOf(0f, 0f, -1f), material = 0f, v = 1f)
                mb.addFlatTriangle(tip, b, originB, hintOut = floatArrayOf(0f, 0f, -1f), material = 0f, v = 1f)
            }

            // 3. Central raised 4-point sparkle jewel.
            val sparkleTip = 77f
            val sparkleMid = 11f
            val sPts = arrayOf(
                p2(0f, -sparkleTip),
                p2(sparkleMid, -sparkleMid),
                p2(sparkleTip, 0f),
                p2(sparkleMid, sparkleMid),
                p2(0f, sparkleTip),
                p2(-sparkleMid, sparkleMid),
                p2(-sparkleTip, 0f),
                p2(-sparkleMid, -sparkleMid),
            )
            val jewelF = floatArrayOf(0f, 0f, 82f * STAR_SCALE)
            val jewelB = floatArrayOf(0f, 0f, -82f * STAR_SCALE)
            for (k in sPts.indices) {
                val a = sPts[k]
                val b = sPts[(k + 1) % sPts.size]
                mb.addFlatTriangle(jewelF, a, b, hintOut = floatArrayOf(0f, 0f, 1f), material = 2f, v = 1f)
                mb.addFlatTriangle(jewelB, b, a, hintOut = floatArrayOf(0f, 0f, -1f), material = 2f, v = 1f)
            }

            // 4. Dual concentric 3D beveled metallic silver rings (v = 0 so rings lock in separately).
            addTorusRing(mb, majorR = 127.5f * STAR_SCALE, minorR = 4.6f * STAR_SCALE, lonSteps = 64, latSteps = 12, material = 1f, v = 0f)
            addTorusRing(mb, majorR = 112.5f * STAR_SCALE, minorR = 5.0f * STAR_SCALE, lonSteps = 64, latSteps = 12, material = 1f, v = 0f)

            return Unpack3DMesh(mb.buildVertices(), mb.buildIndices())
        }

        private fun addTorusRing(
            mb: MeshBuilder,
            majorR: Float,
            minorR: Float,
            lonSteps: Int,
            latSteps: Int,
            material: Float,
            v: Float,
        ) {
            val start = mb.vertexCount
            for (i in 0..lonSteps) {
                val a = 2.0 * PI * i / lonSteps
                val ca = cos(a).toFloat()
                val sa = sin(a).toFloat()
                for (j in 0..latSteps) {
                    val b = 2.0 * PI * j / latSteps
                    val cb = cos(b).toFloat()
                    val sb = sin(b).toFloat()
                    val r = majorR + minorR * cb
                    mb.vertex(r * ca, r * sa, minorR * sb, cb * ca, cb * sa, sb, material, v)
                }
            }
            emitGrid(mb, start, lonSteps, latSteps)
        }

        private fun addSweptTube(
            mb: MeshBuilder,
            segments: Int,
            sides: Int,
            material: Float,
            pointFn: (Float) -> FloatArray,
            radiusFn: (Float) -> FloatArray,
            upHint: FloatArray,
            vFn: (Float) -> Float = { 0f },
            closeEnds: Boolean = false,
        ) {
            val pts = Array(segments + 1) { pointFn(it.toFloat() / segments) }
            val start = mb.vertexCount
            for (j in 0..segments) {
                val t = j.toFloat() / segments
                val pPrev = pts[max(0, j - 1)]
                val pNext = pts[min(segments, j + 1)]
                val tan = normalize3(floatArrayOf(pNext[0] - pPrev[0], pNext[1] - pPrev[1], pNext[2] - pPrev[2]))
                val safeUp = if (abs(dot3(tan, upHint)) > 0.92f) floatArrayOf(1f, 0f, 0f) else upHint
                val sideAxis = normalize3(cross3(tan, safeUp))
                val upAxis = normalize3(cross3(sideAxis, tan))
                val radii = radiusFn(t)
                val rx = radii[0]
                val ry = radii[1]
                val vAttr = vFn(t)
                val p = pts[j]
                for (i in 0..sides) {
                    val a = 2.0 * PI * i / sides
                    val ca = cos(a).toFloat()
                    val sa = sin(a).toFloat()
                    val px = p[0] + sideAxis[0] * (rx * ca) + upAxis[0] * (ry * sa)
                    val py = p[1] + sideAxis[1] * (rx * ca) + upAxis[1] * (ry * sa)
                    val pz = p[2] + sideAxis[2] * (rx * ca) + upAxis[2] * (ry * sa)
                    val nx = sideAxis[0] * (ca / max(1e-4f, rx)) + upAxis[0] * (sa / max(1e-4f, ry))
                    val ny = sideAxis[1] * (ca / max(1e-4f, rx)) + upAxis[1] * (sa / max(1e-4f, ry))
                    val nz = sideAxis[2] * (ca / max(1e-4f, rx)) + upAxis[2] * (sa / max(1e-4f, ry))
                    val n = normalize3(floatArrayOf(nx, ny, nz))
                    mb.vertex(px, py, pz, n[0], n[1], n[2], material, vAttr)
                }
            }
            val cols = sides + 1
            for (j in 0 until segments) {
                for (i in 0 until sides) {
                    val a = start + j * cols + i
                    val b = a + 1
                    val c = a + cols + 1
                    val d = a + cols
                    mb.orientedQuad(a, b, c, d)
                }
            }
            if (closeEnds) {
                val p0 = pts.first()
                val t0 = normalize3(floatArrayOf(pts[0][0] - pts[1][0], pts[0][1] - pts[1][1], pts[0][2] - pts[1][2]))
                val center0 = mb.vertex(p0[0], p0[1], p0[2], t0[0], t0[1], t0[2], material, vFn(0f))
                for (i in 0 until sides) {
                    mb.orientedTriangle(center0, start + i + 1, start + i)
                }
                val lastRow = start + segments * cols
                val pL = pts.last()
                val tL = normalize3(floatArrayOf(pts[segments][0] - pts[segments - 1][0], pts[segments][1] - pts[segments - 1][1], pts[segments][2] - pts[segments - 1][2]))
                val centerL = mb.vertex(pL[0], pL[1], pL[2], tL[0], tL[1], tL[2], material, vFn(1f))
                for (i in 0 until sides) {
                    mb.orientedTriangle(centerL, lastRow + i, lastRow + i + 1)
                }
            }
        }

        private fun addRotatedCylinder(
            mb: MeshBuilder,
            cx: Float,
            cy: Float,
            cz: Float,
            axis: FloatArray,
            radius: Float,
            length: Float,
            sides: Int,
            material: Float,
        ) {
            val dir = normalize3(axis)
            val half = length * 0.5f
            addSweptTube(
                mb = mb,
                segments = 2,
                sides = sides,
                material = material,
                pointFn = { t ->
                    val s = (t - 0.5f) * 2f * half
                    floatArrayOf(cx + dir[0] * s, cy + dir[1] * s, cz + dir[2] * s)
                },
                radiusFn = { floatArrayOf(radius, radius) },
                upHint = if (abs(dir[1]) < 0.85f) floatArrayOf(0f, 1f, 0f) else floatArrayOf(1f, 0f, 0f),
                closeEnds = true,
            )
        }

        private fun addEllipticCap(
            mb: MeshBuilder,
            rings: Int,
            sides: Int,
            material: Float,
            pointFn: (Float, Float) -> FloatArray,
            normalFn: () -> FloatArray,
        ) {
            val n = normalize3(normalFn())
            val start = mb.vertexCount
            for (rIdx in 0..rings) {
                val r = rIdx.toFloat() / rings
                for (i in 0..sides) {
                    val a = (2.0 * PI * i / sides).toFloat()
                    val p = pointFn(r, a)
                    mb.vertex(p[0], p[1], p[2], n[0], n[1], n[2], material, 0f)
                }
            }
            emitGrid(mb, start, rings, sides)
        }

        private fun emitGrid(mb: MeshBuilder, start: Int, outerSteps: Int, innerSteps: Int) {
            val cols = innerSteps + 1
            for (i in 0 until outerSteps) {
                for (j in 0 until innerSteps) {
                    val a = start + i * cols + j
                    val b = start + (i + 1) * cols + j
                    val c = b + 1
                    val d = a + 1
                    mb.orientedQuad(a, b, c, d)
                }
            }
        }

        private fun cubicBezier3(p0: FloatArray, p1: FloatArray, p2: FloatArray, p3: FloatArray, t: Float): FloatArray {
            val u = 1f - t
            val u2 = u * u
            val u3 = u2 * u
            val t2 = t * t
            val t3 = t2 * t
            return floatArrayOf(
                u3 * p0[0] + 3f * u2 * t * p1[0] + 3f * u * t2 * p2[0] + t3 * p3[0],
                u3 * p0[1] + 3f * u2 * t * p1[1] + 3f * u * t2 * p2[1] + t3 * p3[1],
                u3 * p0[2] + 3f * u2 * t * p1[2] + 3f * u * t2 * p2[2] + t3 * p3[2],
            )
        }

        private fun cubicBezierTangent3(p0: FloatArray, p1: FloatArray, p2: FloatArray, p3: FloatArray, t: Float): FloatArray {
            val u = 1f - t
            return floatArrayOf(
                3f * u * u * (p1[0] - p0[0]) + 6f * u * t * (p2[0] - p1[0]) + 3f * t * t * (p3[0] - p2[0]),
                3f * u * u * (p1[1] - p0[1]) + 6f * u * t * (p2[1] - p1[1]) + 3f * t * t * (p3[1] - p2[1]),
                3f * u * u * (p1[2] - p0[2]) + 6f * u * t * (p2[2] - p1[2]) + 3f * t * t * (p3[2] - p2[2]),
            )
        }

        private fun dot3(a: FloatArray, b: FloatArray): Float = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

        private fun cross3(a: FloatArray, b: FloatArray): FloatArray = floatArrayOf(
            a[1] * b[2] - a[2] * b[1],
            a[2] * b[0] - a[0] * b[2],
            a[0] * b[1] - a[1] * b[0],
        )

        private fun normalize3(v: FloatArray): FloatArray {
            val len = sqrt(max(1e-10f, dot3(v, v)))
            return floatArrayOf(v[0] / len, v[1] / len, v[2] / len)
        }
    }

    private class MeshBuilder {
        private var verts = FloatArray(1024 * STRIDE)
        private var inds = IntArray(2048 * 3)
        var vertexCount = 0
            private set
        var indexCount = 0
            private set

        private fun ensureVerts(extra: Int) {
            val needed = (vertexCount + extra) * STRIDE
            if (needed > verts.size) {
                verts = verts.copyOf(max(verts.size * 2, needed))
            }
        }

        private fun ensureInds(extra: Int) {
            val needed = indexCount + extra
            if (needed > inds.size) {
                inds = inds.copyOf(max(inds.size * 2, needed))
            }
        }

        fun vertex(px: Float, py: Float, pz: Float, nx: Float, ny: Float, nz: Float, u: Float, v: Float): Int {
            ensureVerts(1)
            val id = vertexCount++
            val p = id * STRIDE
            verts[p] = px
            verts[p + 1] = py
            verts[p + 2] = pz
            verts[p + 3] = nx
            verts[p + 4] = ny
            verts[p + 5] = nz
            verts[p + 6] = u
            verts[p + 7] = v
            return id
        }

        fun orientedTriangle(a: Int, b: Int, c: Int) {
            ensureInds(3)
            val pa = a * STRIDE
            val pb = b * STRIDE
            val pc = c * STRIDE
            val e1x = verts[pb] - verts[pa]
            val e1y = verts[pb + 1] - verts[pa + 1]
            val e1z = verts[pb + 2] - verts[pa + 2]
            val e2x = verts[pc] - verts[pa]
            val e2y = verts[pc + 1] - verts[pa + 1]
            val e2z = verts[pc + 2] - verts[pa + 2]
            val fnx = e1y * e2z - e1z * e2y
            val fny = e1z * e2x - e1x * e2z
            val fnz = e1x * e2y - e1y * e2x
            val anx = verts[pa + 3] + verts[pb + 3] + verts[pc + 3]
            val any = verts[pa + 4] + verts[pb + 4] + verts[pc + 4]
            val anz = verts[pa + 5] + verts[pb + 5] + verts[pc + 5]
            if (fnx * anx + fny * any + fnz * anz >= 0f) {
                inds[indexCount++] = a
                inds[indexCount++] = b
                inds[indexCount++] = c
            } else {
                inds[indexCount++] = a
                inds[indexCount++] = c
                inds[indexCount++] = b
            }
        }

        fun orientedQuad(a: Int, b: Int, c: Int, d: Int) {
            orientedTriangle(a, b, c)
            orientedTriangle(a, c, d)
        }

        fun addFlatTriangle(
            p0: FloatArray,
            p1: FloatArray,
            p2: FloatArray,
            hintOut: FloatArray,
            material: Float,
            v: Float,
        ) {
            val e1 = floatArrayOf(p1[0] - p0[0], p1[1] - p0[1], p1[2] - p0[2])
            val e2 = floatArrayOf(p2[0] - p0[0], p2[1] - p0[1], p2[2] - p0[2])
            var n = cross3(e1, e2)
            val flip = dot3(n, hintOut) < 0f
            if (flip) n = floatArrayOf(-n[0], -n[1], -n[2])
            n = normalize3(n)
            val a = vertex(p0[0], p0[1], p0[2], n[0], n[1], n[2], material, v)
            val b = if (flip) vertex(p2[0], p2[1], p2[2], n[0], n[1], n[2], material, v) else vertex(p1[0], p1[1], p1[2], n[0], n[1], n[2], material, v)
            val c = if (flip) vertex(p1[0], p1[1], p1[2], n[0], n[1], n[2], material, v) else vertex(p2[0], p2[1], p2[2], n[0], n[1], n[2], material, v)
            ensureInds(3)
            inds[indexCount++] = a
            inds[indexCount++] = b
            inds[indexCount++] = c
        }

        fun collectRigidSupport(strideStep: Int): FloatArray {
            val out = FloatArray(((vertexCount / strideStep) + 1) * 3)
            var count = 0
            var i = 0
            while (i < vertexCount) {
                val p = i * STRIDE
                val vAttr = verts[p + 7]
                // Flexible cable & jack vertices carry v > 0; exclude them from rigid floor collision.
                if (vAttr <= 0.01f) {
                    out[count++] = verts[p]
                    out[count++] = verts[p + 1]
                    out[count++] = verts[p + 2]
                }
                i += strideStep
            }
            return out.copyOf(count)
        }

        fun buildVertices(): FloatArray = verts.copyOf(vertexCount * STRIDE)
        fun buildIndices(): IntArray = inds.copyOf(indexCount)
    }
}
