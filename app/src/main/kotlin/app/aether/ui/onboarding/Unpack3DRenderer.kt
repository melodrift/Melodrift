// EGL/GLES3 indexed mesh rendering pipeline adapted from nOS setup / fundotinc/joyride.
// Copyright 2026 Fun Limited Liability Company.
// SPDX-License-Identifier: Apache-2.0
// Melodrift modifications: TextureView EGL14 host with MSAA for seamless Compose alpha fades,
// 3D headphones & braided cable uniforms, 3D Melodrift star medallion & morph core flash.
package app.aether.ui.onboarding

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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

internal class Unpack3DRenderer(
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

    private var modelProg = 0
    private var quadProg = 0
    private var uScreen = 0
    private var uObject = 0
    private var uRotation = 0
    private var uPart = 0
    private var uTear = 0
    private var uBody = 0
    private var uCableWhip = 0
    private var uMorph = 0
    private var uFloorY = 0
    private var uIllumination = 0
    private var uStamp = 0
    private var uStarAlpha = 0
    private var uHpAlpha = 0
    private var uQuadScreen = 0
    private var uQuadRect = 0
    private var uQuadPulse = 0
    private var uQuadFloorLight = 0
    private var uQuadDotColor = 0
    private var printTexId = 0

    private var bagGeom: GlGeometry? = null
    private var stripGeom: GlGeometry? = null
    private var headphonesGeom: GlGeometry? = null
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

        val config = chooseConfig(samples = 4) ?: chooseConfig(samples = 0)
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

    private fun chooseConfig(samples: Int): EGLConfig? {
        val attrs = if (samples > 0) {
            intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, 0x0040, // EGL_OPENGL_ES3_BIT_KHR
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
                EGL14.EGL_RENDERABLE_TYPE, 0x0040,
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
        uTear = glGetUniformLocation(modelProg, "tear")
        uBody = glGetUniformLocation(modelProg, "body")
        uCableWhip = glGetUniformLocation(modelProg, "cableWhip")
        uMorph = glGetUniformLocation(modelProg, "morph")
        uFloorY = glGetUniformLocation(modelProg, "floorY")
        uIllumination = glGetUniformLocation(modelProg, "illumination")
        uStamp = glGetUniformLocation(modelProg, "stamp")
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
        if (needsFoil) {
            bagGeom = GlGeometry(Unpack3DMesh.POUCH_BODY)
            stripGeom = GlGeometry(Unpack3DMesh.POUCH_STRIP)
            printTexId = uploadMedallionTexture()
        }
        headphonesGeom = GlGeometry(Unpack3DMesh.HEADPHONES)
        starGeom = GlGeometry(Unpack3DMesh.STAR)

        glUseProgram(modelProg)
        glUniform3f(uStamp, Unpack3DMesh.MARK_X, Unpack3DMesh.MARK_Y, Unpack3DMesh.MARK_SIZE)
        glClearColor(0f, 0f, 0f, 1f)
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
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

        // Draw crisp 8-point Melodrift compass star emblem inside the satin medallion.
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

        val tex = IntArray(1)
        glGenTextures(1, tex, 0)
        glBindTexture(GL_TEXTURE_2D, tex[0])
        GLUtils.texImage2D(GL_TEXTURE_2D, 0, bmp, 0)
        bmp.recycle()
        glGenerateMipmap(GL_TEXTURE_2D)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        return tex[0]
    }

    private fun drawFrameInternal() {
        if (modelProg == 0 || eglSurface == EGL14.EGL_NO_SURFACE) return
        synchronized(motion) { motion.sample(frame) }

        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)

        // 1. Studio floor light pool + dynamic contact shadow under pouch/headphones.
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
        glUniform4f(uMorph, frame.morphConverge, frame.starReach, frame.starRing, frame.starSheen)
        glUniform1f(uFloorY, frame.floor)
        glUniform1f(uIllumination, frame.light)
        glUniform1f(uHpAlpha, frame.headphonesAlpha)
        glUniform1f(uStarAlpha, frame.starAlpha)

        if (printTexId != 0) {
            glActiveTexture(GL_TEXTURE0)
            glBindTexture(GL_TEXTURE_2D, printTexId)
        }

        // Matte obsidian & brushed silver headphones pouch + peeling top strip.
        val pouch = frame.bag
        if (pouch.radius > 0f && bagGeom != null) {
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
        }

        // 3D Wired Over-Ear Headphones (with dynamic 3D braided cable & 3.5mm TRS jack).
        val hp = frame.headphones
        if (hp.radius > 0f && frame.headphonesAlpha > 0.005f && headphonesGeom != null) {
            glEnable(GL_CULL_FACE)
            if (frame.headphonesAlpha < 0.995f) {
                glEnable(GL_BLEND)
                glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
            } else {
                glDisable(GL_BLEND)
            }
            drawPart(headphonesGeom!!, hp, partId = 2)
            glDisable(GL_BLEND)
        }

        // 3D Faceted Metallic Silver Melodrift Compass Star.
        val star = frame.star
        if (star.radius > 0f && frame.starAlpha > 0.005f && starGeom != null) {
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

        // 3. Soft additive optical core flash during headphones -> star transformation.
        if (frame.coreFlash > 0.005f) {
            val flareR = max(frame.star.radius, frame.headphones.radius) * 1.45f
            val flareX = if (frame.star.radius > 0f) frame.star.x else width * 0.5f
            val flareY = if (frame.star.radius > 0f) frame.star.y else height * 0.4f
            drawOverlay(flareX, flareY, flareR, flareR, 2f + frame.coreFlash, additive = true)
        }

        // 4. Luminous pulsing pearl-silver zipper drag dot & expanding ripple.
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
        // Pearl-silver dot tint matching Melodrift's monochrome obsidian/chrome aesthetic.
        glUniform3f(uQuadDotColor, 0.92f, 0.94f, 0.98f)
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
        headphonesGeom?.release()
        starGeom?.release()
        bagGeom = null
        stripGeom = null
        headphonesGeom = null
        starGeom = null
        if (emptyVao != 0) {
            glDeleteVertexArrays(1, intArrayOf(emptyVao), 0)
            emptyVao = 0
        }
        if (printTexId != 0) {
            glDeleteTextures(1, intArrayOf(printTexId), 0)
            printTexId = 0
        }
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

    private class GlGeometry(mesh: Unpack3DMesh) {
        private val ids = IntArray(3)
        private val indexCount = mesh.indices.size

        init {
            glGenVertexArrays(1, ids, 0)
            glGenBuffers(2, ids, 1)
            glBindVertexArray(ids[0])

            val vBytes = mesh.vertices.size * 4
            val vBuf = ByteBuffer.allocateDirect(vBytes).order(ByteOrder.nativeOrder()).asFloatBuffer()
            vBuf.put(mesh.vertices).flip()
            glBindBuffer(GL_ARRAY_BUFFER, ids[1])
            glBufferData(GL_ARRAY_BUFFER, vBytes, vBuf, GL_STATIC_DRAW)

            val iBytes = mesh.indices.size * 4
            val iBuf = ByteBuffer.allocateDirect(iBytes).order(ByteOrder.nativeOrder()).asIntBuffer()
            iBuf.put(mesh.indices).flip()
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ids[2])
            glBufferData(GL_ELEMENT_ARRAY_BUFFER, iBytes, iBuf, GL_STATIC_DRAW)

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
            glDrawElements(GL_TRIANGLES, indexCount, GL_UNSIGNED_INT, 0)
        }

        fun release() {
            glDeleteVertexArrays(1, ids, 0)
            glDeleteBuffers(2, ids, 1)
        }
    }
}
