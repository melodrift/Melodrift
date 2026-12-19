// EGL/GLES3 indexed mesh rendering pipeline adapted from nOS setup / fundotinc/joyride.
// Copyright 2026 Fun Limited Liability Company.
// SPDX-License-Identifier: Apache-2.0
// Melodrift modifications: TextureView EGL14 host with MSAA for seamless Compose alpha fades,
// Tripo Studio HD v2.5 textured 3D holographic headphone pouch, wired in-ear earphones,
// and forged sterling-silver 3D Melodrift compass star medallion with jewel glow.
package app.aether.ui.onboarding

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30.*
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

internal class Unpack3DRenderer(
    private val context: Context,
    private val motion: Unpack3DMotion,
    private val onError: (String) -> Unit,
) {
    private val frame = Unpack3DMotion.Frame()
    private val renderThread = HandlerThread("MelodriftUnpackGL").apply { start() }
    private val handler = Handler(renderThread.looper)

    @Volatile
    private var disposed = false

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var width = 0
    private var height = 0
    private var ready = false
    private var usingTripo = false

    private var modelProg = 0
    private var quadProg = 0
    private var uScreen = 0
    private var uObject = 0
    private var uRotation = 0
    private var uPart = 0
    private var uUseTripo = 0
    private var uTear = 0
    private var uBody = 0
    private var uCableWhip = 0
    private var uHpLeftFlex = 0
    private var uHpRightFlex = 0
    private var uHpBodyFlex = 0
    private var uMorph = 0
    private var uFloorY = 0
    private var uIllumination = 0
    private var uStamp = 0
    private var uAlbedoMap = 0
    private var uPrintMap = 0
    private var uStarAlpha = 0
    private var uHpAlpha = 0
    private var uQuadScreen = 0
    private var uQuadRect = 0
    private var uQuadPulse = 0
    private var uQuadFloorLight = 0
    private var uQuadDotColor = 0

    private var printTexId = 0
    private var pouchTexId = 0
    private var earphonesTexId = 0
    private var logoTexId = 0

    private var bagGeom: GlGeometry? = null
    private var stripGeom: GlGeometry? = null
    private var earphonesGeom: GlGeometry? = null
    private var starGeom: GlGeometry? = null
    private var emptyVao = 0

    @Volatile
    private var renderPending = false

    fun attach(surfaceTexture: SurfaceTexture, w: Int, h: Int) {
        handler.post {
            if (disposed) return@post
            try {
                initEgl(surfaceTexture)
                initProgramsAndMeshes()
                width = max(1, w)
                height = max(1, h)
                glViewport(0, 0, width, height)
                synchronized(motion) { motion.resize(width, height) }
                ready = true
                drawFrameInternal()
            } catch (e: Throwable) {
                releaseGlInternal()
                val msg = e.message ?: e::class.java.simpleName
                Log.e("MelodriftUnpack3D", "GLES3 unpack failed, falling back to Canvas: $msg", e)
                Handler(Looper.getMainLooper()).post { onError(msg) }
            }
        }
    }

    fun resize(w: Int, h: Int) {
        handler.post {
            if (!ready || disposed) return@post
            width = max(1, w)
            height = max(1, h)
            glViewport(0, 0, width, height)
            synchronized(motion) { motion.resize(width, height) }
            drawFrameInternal()
        }
    }

    fun requestRender() {
        if (disposed || renderPending) return
        renderPending = true
        handler.post {
            renderPending = false
            if (!ready || disposed) return@post
            drawFrameInternal()
        }
    }

    fun detach() {
        if (disposed) return
        disposed = true
        handler.removeCallbacksAndMessages(null)
        val latch = CountDownLatch(1)
        handler.post {
            try {
                releaseGlInternal()
            } finally {
                latch.countDown()
                renderThread.quitSafely()
            }
        }
        runCatching { latch.await(400, TimeUnit.MILLISECONDS) }
    }

    private fun initEgl(surfaceTexture: SurfaceTexture) {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(eglDisplay != EGL14.EGL_NO_DISPLAY) { "EGL display unavailable" }
        val version = IntArray(2)
        check(EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) { "EGL init failed" }

        val config = chooseConfig(samples = 4, renderableBit = 0x0040)
            ?: chooseConfig(samples = 0, renderableBit = 0x0040)
            ?: chooseConfig(samples = 0, renderableBit = EGL14.EGL_OPENGL_ES2_BIT)
            ?: error("No compatible GLES3 EGLConfig")
        val ctxAttrs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, config, EGL14.EGL_NO_CONTEXT, ctxAttrs, 0)
        check(eglContext != EGL14.EGL_NO_CONTEXT) { "GLES3 context creation failed" }

        val surfaceAttrs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config, surfaceTexture, surfaceAttrs, 0)
        check(eglSurface != EGL14.EGL_NO_SURFACE) { "EGL window surface failed" }
        check(EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) { "eglMakeCurrent failed" }
        EGL14.eglSwapInterval(eglDisplay, 1)
    }

    private fun chooseConfig(samples: Int, renderableBit: Int): EGLConfig? {
        val attrs = if (samples > 0) {
            intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, renderableBit,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 16,
                EGL14.EGL_SAMPLE_BUFFERS, 1,
                EGL14.EGL_SAMPLES, samples,
                EGL14.EGL_NONE,
            )
        } else {
            intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, renderableBit,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 16,
                EGL14.EGL_NONE,
            )
        }
        val configs = arrayOfNulls<EGLConfig>(1)
        val num = IntArray(1)
        val ok = EGL14.eglChooseConfig(eglDisplay, attrs, 0, configs, 0, 1, num, 0)
        return if (ok && num[0] > 0) configs[0] else null
    }

    private fun initProgramsAndMeshes() {
        modelProg = buildProgram(Unpack3DShaders.VERTEX, Unpack3DShaders.FRAGMENT)
        uScreen = glGetUniformLocation(modelProg, "screen")
        uObject = glGetUniformLocation(modelProg, "object")
        uRotation = glGetUniformLocation(modelProg, "rotation")
        uPart = glGetUniformLocation(modelProg, "part")
        uUseTripo = glGetUniformLocation(modelProg, "useTripo")
        uTear = glGetUniformLocation(modelProg, "tear")
        uBody = glGetUniformLocation(modelProg, "body")
        uCableWhip = glGetUniformLocation(modelProg, "cableWhip")
        uHpLeftFlex = glGetUniformLocation(modelProg, "hpLeftFlex")
        uHpRightFlex = glGetUniformLocation(modelProg, "hpRightFlex")
        uHpBodyFlex = glGetUniformLocation(modelProg, "hpBodyFlex")
        uMorph = glGetUniformLocation(modelProg, "morph")
        uFloorY = glGetUniformLocation(modelProg, "floorY")
        uIllumination = glGetUniformLocation(modelProg, "illumination")
        uStamp = glGetUniformLocation(modelProg, "stamp")
        uAlbedoMap = glGetUniformLocation(modelProg, "albedoMap")
        uPrintMap = glGetUniformLocation(modelProg, "printMap")
        uStarAlpha = glGetUniformLocation(modelProg, "starAlpha")
        uHpAlpha = glGetUniformLocation(modelProg, "hpAlpha")

        quadProg = buildProgram(Unpack3DShaders.QUAD, Unpack3DShaders.OVERLAY)
        uQuadScreen = glGetUniformLocation(quadProg, "screen")
        uQuadRect = glGetUniformLocation(quadProg, "rect")
        uQuadPulse = glGetUniformLocation(quadProg, "pulse")
        uQuadFloorLight = glGetUniformLocation(quadProg, "floorLight")
        uQuadDotColor = glGetUniformLocation(quadProg, "dotColor")

        val vaoArr = IntArray(1)
        glGenVertexArrays(1, vaoArr, 0)
        emptyVao = vaoArr[0]

        val needsFoil = synchronized(motion) { motion.needsFoil() }
        val bundle = runCatching { Unpack3DAssets.loadBundle(context, loadPouch = needsFoil) }
            .onFailure { Log.e("MelodriftUnpack3D", "Failed to load Tripo M3D1 bundle, using procedural meshes", it) }
            .getOrNull()
        if (bundle != null) {
            try {
                usingTripo = true
                if (needsFoil && bundle.pouchBody != null && bundle.pouchStrip != null && bundle.pouchTex != null) {
                    bagGeom = GlGeometry.fromPacked(bundle.pouchBody)
                    stripGeom = GlGeometry.fromPacked(bundle.pouchStrip)
                    pouchTexId = uploadBitmapTexture(bundle.pouchTex, repeat = false)
                    printTexId = uploadMedallionTexture()
                }
                earphonesGeom = GlGeometry.fromPacked(bundle.earphones)
                earphonesTexId = uploadBitmapTexture(bundle.earphonesTex, repeat = false)
                starGeom = GlGeometry.fromPacked(bundle.logo)
                logoTexId = uploadBitmapTexture(bundle.logoTex, repeat = false)
                synchronized(motion) {
                    motion.setTripoSupport(bundle.earphones.supportPoints, tripoPouch = needsFoil && bagGeom != null)
                }
            } finally {
                bundle.recycleBitmaps()
            }
        } else {
            usingTripo = false
            if (needsFoil) {
                bagGeom = GlGeometry.fromMesh(Unpack3DMesh.POUCH_BODY)
                stripGeom = GlGeometry.fromMesh(Unpack3DMesh.POUCH_STRIP)
                printTexId = uploadMedallionTexture()
            }
            earphonesGeom = GlGeometry.fromMesh(Unpack3DMesh.HEADPHONES)
            starGeom = GlGeometry.fromMesh(Unpack3DMesh.STAR)
        }

        glUseProgram(modelProg)
        glUniform1i(uAlbedoMap, 0)
        glUniform1i(uPrintMap, 1)
        glUniform1i(uUseTripo, if (usingTripo) 1 else 0)
        glUniform3f(uStamp, 0.58f, -0.56f, 0.30f)
        glClearColor(0f, 0f, 0f, 1f)
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
    }

    private fun uploadBitmapTexture(bmp: Bitmap, repeat: Boolean): Int {
        val tex = IntArray(1)
        glGenTextures(1, tex, 0)
        glBindTexture(GL_TEXTURE_2D, tex[0])
        GLUtils.texImage2D(GL_TEXTURE_2D, 0, bmp, 0)
        glGenerateMipmap(GL_TEXTURE_2D)
        val wrap = if (repeat) GL_REPEAT else GL_CLAMP_TO_EDGE
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, wrap)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, wrap)
        return tex[0]
    }

    private fun uploadMedallionTexture(): Int {
        val sz = 256
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = sz * 0.5f
        val cy = sz * 0.5f
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 10f
        }
        c.drawCircle(cx, cy, sz * 0.41f, ringPaint)
        ringPaint.strokeWidth = 5f
        c.drawCircle(cx, cy, sz * 0.34f, ringPaint)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val star = Path().apply {
            moveTo(cx, cy - sz * 0.31f)
            lineTo(cx + sz * 0.032f, cy - sz * 0.045f)
            lineTo(cx + sz * 0.11f, cy - sz * 0.11f)
            lineTo(cx + sz * 0.045f, cy - sz * 0.032f)
            lineTo(cx + sz * 0.23f, cy)
            lineTo(cx + sz * 0.045f, cy + sz * 0.032f)
            lineTo(cx + sz * 0.11f, cy + sz * 0.11f)
            lineTo(cx + sz * 0.032f, cy + sz * 0.045f)
            lineTo(cx, cy + sz * 0.23f)
            lineTo(cx - sz * 0.032f, cy + sz * 0.045f)
            lineTo(cx - sz * 0.11f, cy + sz * 0.11f)
            lineTo(cx - sz * 0.045f, cy + sz * 0.032f)
            lineTo(cx - sz * 0.23f, cy)
            lineTo(cx - sz * 0.045f, cy - sz * 0.032f)
            lineTo(cx - sz * 0.11f, cy - sz * 0.11f)
            lineTo(cx - sz * 0.032f, cy - sz * 0.045f)
            close()
        }
        c.drawPath(star, fillPaint)
        val id = uploadBitmapTexture(bmp, repeat = false)
        bmp.recycle()
        return id
    }

    private fun drawFrameInternal() {
        if (modelProg == 0 || eglSurface == EGL14.EGL_NO_SURFACE) return
        synchronized(motion) { motion.sample(frame) }

        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)

        // 1. Studio floor light pool + dynamic contact shadow under pouch/earphones.
        if (frame.glow > 0.005f) {
            val poolW = min(width * 0.62f, height * 0.45f)
            drawOverlay(width * 0.5f, frame.floor, poolW, poolW * 0.175f, -1f - frame.contact, additive = false)
        }

        // 2. 3D scene pass.
        glEnable(GL_DEPTH_TEST)
        glUseProgram(modelProg)
        glUniform3f(uScreen, width.toFloat(), height.toFloat(), frame.focal)
        glUniform4f(uTear, frame.tip, frame.side, frame.strip, frame.mouth)
        glUniform3f(uBody, frame.squash, frame.taper, frame.bend)
        glUniform3f(uCableWhip, frame.cableWhipX, frame.cableWhipY, frame.cableWhipZ)
        glUniform4f(uHpLeftFlex, frame.leftFlexX, frame.leftFlexY, frame.leftFlexZ, frame.leftTiltZ)
        glUniform4f(uHpRightFlex, frame.rightFlexX, frame.rightFlexY, frame.rightFlexZ, frame.rightTiltZ)
        glUniform4f(uHpBodyFlex, frame.bodyBendX, frame.bodyBendZ, frame.bodyTwistY, frame.bodySpread)
        glUniform4f(uMorph, frame.morphConverge, frame.starReach, frame.starRing, frame.starSheen)
        glUniform1f(uFloorY, frame.floor)
        glUniform1f(uIllumination, frame.light)
        glUniform1f(uHpAlpha, frame.headphonesAlpha)
        glUniform1f(uStarAlpha, frame.starAlpha)

        if (printTexId != 0) {
            glActiveTexture(GL_TEXTURE1)
            glBindTexture(GL_TEXTURE_2D, printTexId)
        }

        // Holographic silver-iridescent headphone pouch + peeling top strip.
        val pouch = frame.bag
        if (pouch.radius > 0f && bagGeom != null) {
            glActiveTexture(GL_TEXTURE0)
            glBindTexture(GL_TEXTURE_2D, pouchTexId)
            glDisable(GL_BLEND)
            if (frame.cut == 0f) glEnable(GL_CULL_FACE) else glDisable(GL_CULL_FACE)
            drawPart(bagGeom!!, pouch, partId = 0)
            if (frame.strip < 1f && stripGeom != null) {
                drawPart(stripGeom!!, pouch, partId = 1)
            }
        } else if (bagGeom != null) {
            bagGeom?.release()
            stripGeom?.release()
            bagGeom = null
            stripGeom = null
            if (pouchTexId != 0) {
                glDeleteTextures(1, intArrayOf(pouchTexId), 0)
                pouchTexId = 0
            }
        }

        // Tripo 3D Wired In-Ear Earphones (with dynamic braided cable whip & 3.5mm gold TRS jack).
        val hp = frame.headphones
        if (hp.radius > 0f && frame.headphonesAlpha > 0.005f && earphonesGeom != null) {
            glActiveTexture(GL_TEXTURE0)
            glBindTexture(GL_TEXTURE_2D, earphonesTexId)
            glEnable(GL_CULL_FACE)
            if (frame.headphonesAlpha < 0.995f) {
                glEnable(GL_BLEND)
                glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
            } else {
                glDisable(GL_BLEND)
            }
            drawPart(earphonesGeom!!, hp, partId = 2)
            glDisable(GL_BLEND)
        }

        // Tripo 3D Forged Sterling-Silver Melodrift Compass Star Logo.
        val star = frame.star
        if (star.radius > 0f && frame.starAlpha > 0.005f && starGeom != null) {
            glActiveTexture(GL_TEXTURE0)
            glBindTexture(GL_TEXTURE_2D, logoTexId)
            glEnable(GL_CULL_FACE)
            if (frame.starAlpha < 0.995f) {
                glEnable(GL_BLEND)
                glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
            } else {
                glDisable(GL_BLEND)
            }
            drawPart(starGeom!!, star, partId = 3)
            glDisable(GL_BLEND)
        }

        glDisable(GL_CULL_FACE)
        glBindVertexArray(0)
        glDisable(GL_DEPTH_TEST)

        // 3. Soft additive optical core flash during earphones -> 3D logo transform + 3D-tracked jewel core glow.
        val isFlash = frame.coreFlash > 0.08f
        val coreIntensity = max(frame.coreFlash, frame.starAlpha * 0.36f * frame.starReach)
        if (coreIntensity > 0.005f) {
            val flareR = if (isFlash) {
                max(frame.star.radius, frame.headphones.radius) * 1.45f
            } else {
                frame.star.radius * 0.50f
            }
            val flareX: Float
            val flareY: Float
            if (isFlash || frame.star.radius <= 0f) {
                flareX = if (frame.star.radius > 0f) frame.star.x else width * 0.5f
                flareY = if (frame.star.radius > 0f) frame.star.y else height * 0.4f
            } else if (usingTripo) {
                val hy = -0.203f * frame.starReach
                val r = frame.star.rotation
                val wx = r[3] * hy
                val wy = r[4] * hy
                val wz = r[5] * hy
                val k = frame.star.radius / max(0.25f, 1f - wz * frame.star.radius / frame.focal)
                flareX = frame.star.x + k * wx
                flareY = frame.star.y - k * wy
            } else {
                flareX = frame.star.x
                flareY = frame.star.y
            }
            drawOverlay(flareX, flareY, flareR, flareR, 2f + coreIntensity, additive = true)
        }

        // 4. Luminous pulsing pearl-silver tear dot & expanding ripple.
        if (frame.dotRadius > 0f) {
            val dotBox = frame.dotRadius * 6.6f
            drawOverlay(frame.dotX, frame.dotY, dotBox, dotBox, frame.pulse, additive = false)
        }

        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    private fun drawPart(geom: GlGeometry, pose: Unpack3DMotion.ObjectPose, partId: Int) {
        glUniform4f(uObject, pose.x, pose.y, pose.radius, pose.z)
        glUniformMatrix3fv(uRotation, 1, false, pose.rotation, 0)
        glUniform1i(uPart, partId)
        geom.draw()
    }

    private fun drawOverlay(x: Float, y: Float, w: Float, h: Float, phase: Float, additive: Boolean) {
        glEnable(GL_BLEND)
        if (additive) {
            glBlendFunc(GL_ONE, GL_ONE)
        } else {
            glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
        }
        glUseProgram(quadProg)
        glBindVertexArray(emptyVao)
        glUniform2f(uQuadScreen, width.toFloat(), height.toFloat())
        glUniform4f(uQuadRect, x, y, w, h)
        glUniform1f(uQuadPulse, phase)
        // Pearl-silver dot with subtle holographic ice-blue undertone.
        glUniform3f(uQuadDotColor, 0.88f, 0.94f, 1.0f)
        if (phase < 0f) {
            val focus = if (frame.headphones.radius > 0f) frame.headphones else frame.bag
            val spread = max(1f, focus.radius / kotlin.math.sqrt(max(0.5f, frame.squash)))
            glUniform3f(uQuadFloorLight, frame.glow, (focus.x - x) / max(1f, w), w / spread)
        }
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
        glDisable(GL_BLEND)
    }

    private fun releaseGlInternal() {
        ready = false
        bagGeom?.release()
        stripGeom?.release()
        earphonesGeom?.release()
        starGeom?.release()
        bagGeom = null
        stripGeom = null
        earphonesGeom = null
        starGeom = null
        if (emptyVao != 0) {
            glDeleteVertexArrays(1, intArrayOf(emptyVao), 0)
            emptyVao = 0
        }
        val textures = intArrayOf(printTexId, pouchTexId, earphonesTexId, logoTexId).filter { it != 0 }.toIntArray()
        if (textures.isNotEmpty()) glDeleteTextures(textures.size, textures, 0)
        printTexId = 0
        pouchTexId = 0
        earphonesTexId = 0
        logoTexId = 0
        if (modelProg != 0) {
            glDeleteProgram(modelProg)
            modelProg = 0
        }
        if (quadProg != 0) {
            glDeleteProgram(quadProg)
            quadProg = 0
        }
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
            if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglTerminate(eglDisplay)
        }
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglContext = EGL14.EGL_NO_CONTEXT
        eglSurface = EGL14.EGL_NO_SURFACE
    }

    private fun compileShader(type: Int, source: String): Int {
        val handle = glCreateShader(type)
        glShaderSource(handle, source)
        glCompileShader(handle)
        val ok = IntArray(1)
        glGetShaderiv(handle, GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = glGetShaderInfoLog(handle)
            glDeleteShader(handle)
            error("Shader compile failed: $log")
        }
        return handle
    }

    private fun buildProgram(vertex: String, fragment: String): Int {
        val prog = glCreateProgram()
        val vs = compileShader(GL_VERTEX_SHADER, vertex)
        val fs = compileShader(GL_FRAGMENT_SHADER, fragment)
        glAttachShader(prog, vs)
        glAttachShader(prog, fs)
        glLinkProgram(prog)
        glDeleteShader(vs)
        glDeleteShader(fs)
        val ok = IntArray(1)
        glGetProgramiv(prog, GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = glGetProgramInfoLog(prog)
            glDeleteProgram(prog)
            error("Program link failed: $log")
        }
        return prog
    }

    private class GlGeometry(
        vertices: FloatArray,
        indicesShort: ShortArray?,
        indicesInt: IntArray?,
    ) {
        private val ids = IntArray(3)
        private val indexCount = indicesShort?.size ?: indicesInt!!.size
        private val indexType = if (indicesShort != null) GL_UNSIGNED_SHORT else GL_UNSIGNED_INT

        companion object {
            fun fromPacked(mesh: Unpack3DAssets.PackedMesh) = GlGeometry(mesh.vertices, mesh.indicesShort, null)
            fun fromMesh(mesh: Unpack3DMesh) = GlGeometry(mesh.vertices, null, mesh.indices)
        }

        init {
            glGenVertexArrays(1, ids, 0)
            glGenBuffers(2, ids, 1)
            glBindVertexArray(ids[0])

            val vBytes = vertices.size * 4
            val vBuf = ByteBuffer.allocateDirect(vBytes).order(ByteOrder.nativeOrder()).asFloatBuffer()
            vBuf.put(vertices).flip()
            glBindBuffer(GL_ARRAY_BUFFER, ids[1])
            glBufferData(GL_ARRAY_BUFFER, vBytes, vBuf, GL_STATIC_DRAW)

            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ids[2])
            if (indicesShort != null) {
                val iBytes = indicesShort.size * 2
                val iBuf = ByteBuffer.allocateDirect(iBytes).order(ByteOrder.nativeOrder()).asShortBuffer()
                iBuf.put(indicesShort).flip()
                glBufferData(GL_ELEMENT_ARRAY_BUFFER, iBytes, iBuf, GL_STATIC_DRAW)
            } else {
                val iBytes = indicesInt!!.size * 4
                val iBuf = ByteBuffer.allocateDirect(iBytes).order(ByteOrder.nativeOrder()).asIntBuffer()
                iBuf.put(indicesInt).flip()
                glBufferData(GL_ELEMENT_ARRAY_BUFFER, iBytes, iBuf, GL_STATIC_DRAW)
            }

            val stride = Unpack3DMesh.STRIDE * 4
            glEnableVertexAttribArray(0)
            glVertexAttribPointer(0, 3, GL_FLOAT, false, stride, 0)
            glEnableVertexAttribArray(1)
            glVertexAttribPointer(1, 3, GL_FLOAT, false, stride, 12)
            glEnableVertexAttribArray(2)
            glVertexAttribPointer(2, 2, GL_FLOAT, false, stride, 24)
            glBindVertexArray(0)
        }

        fun draw() {
            glBindVertexArray(ids[0])
            glDrawElements(GL_TRIANGLES, indexCount, indexType, 0)
        }

        fun release() {
            glDeleteVertexArrays(1, ids, 0)
            glDeleteBuffers(2, ids, 1)
        }
    }
}
