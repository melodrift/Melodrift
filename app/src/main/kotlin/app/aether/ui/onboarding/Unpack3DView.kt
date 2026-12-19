// Display-clocked touch loop and haptic cues adapted from nOS setup / fundotinc/joyride (KineticView, SkyView).
// Copyright 2026 Fun Limited Liability Company.
// SPDX-License-Identifier: Apache-2.0
package app.aether.ui.onboarding

import android.app.ActivityManager
import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.TextureView
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.Button
import kotlin.math.atan2
import kotlin.math.hypot

internal fun supportsGles3(context: Context): Boolean {
    val am = context.getSystemService(ActivityManager::class.java) ?: return false
    return am.deviceConfigurationInfo.reqGlEsVersion >= 0x30000
}

/**
 * Hardware-accelerated OpenGL ES 3.0 TextureView hosting the interactive 3D headphones pouch,
 * wired over-ear headphones, and faceted silver Melodrift compass star. Uses TextureView so
 * Compose alpha transitions fade cleanly into Onboarding without SurfaceView punch-through.
 */
internal class Unpack3DView(
    context: Context,
    private val reduceMotion: () -> Boolean,
    private val hapticsEnabled: () -> Boolean,
    private val onProgress: (opening: Boolean, earphonesInteractive: Boolean, morphed: Boolean, introTimeMs: Float) -> Unit,
    private val onReadyTap: () -> Unit,
    private val onFailed: () -> Unit,
) : TextureView(context), TextureView.SurfaceTextureListener {

    private val motion = Unpack3DMotion(resources.displayMetrics.density)
    private val renderer = Unpack3DRenderer(context.applicationContext, motion) {
        if (isAttachedToWindow) onFailed()
    }
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val frameTick = Runnable { advance() }

    private var velocity: VelocityTracker? = null
    private var activePointer = -1
    private var downX = 0f
    private var downY = 0f
    private var moved = false
    private var visible = false
    private var lastFrameMs = 0L
    private var settledA11y = false
    private var earphonesA11y = false
    private var lastToothTick = 0
    private var firedLand = false
    private var firedMorph = false
    private var grabbedEarphones = false
    private var pinching = false
    private var lastPinchSpan = 0f
    private var lastPinchAngle = 0f

    init {
        isOpaque = true
        surfaceTextureListener = this
        isFocusable = true
        contentDescription = "Melodrift holographic headphone pouch. Drag across the top tear strip to open."
        setOnClickListener {
            val shouldStart = synchronized(motion) {
                if (motion.opening()) false
                else {
                    motion.open()
                    true
                }
            }
            if (shouldStart) {
                beginOpen()
            } else if (synchronized(motion) { motion.introTime() >= Unpack3DMotion.BUTTON }) {
                onReadyTap()
            }
        }
    }

    fun positionStar(centerY: Float, diameter: Float) {
        synchronized(motion) { motion.layout(centerY, diameter) }
        renderer.requestRender()
    }

    override fun getAccessibilityClassName(): CharSequence =
        if (isClickable) Button::class.java.name else android.widget.ImageView::class.java.name

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        renderer.attach(surface, width, height)
        if (visible) restartFrames()
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        renderer.resize(width, height)
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        pauseFrames()
        renderer.detach()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visible = isVisible
        pauseFrames()
        if (isVisible) restartFrames()
    }

    override fun onDetachedFromWindow() {
        visible = false
        pauseFrames()
        renderer.detach()
        super.onDetachedFromWindow()
    }

    private fun pauseFrames() {
        removeCallbacks(frameTick)
        lastFrameMs = 0L
        releasePointer(toss = false)
    }

    private fun restartFrames() {
        removeCallbacks(frameTick)
        lastFrameMs = 0L
        if (visible) postOnAnimation(frameTick)
    }

    private fun haptic(kind: Int) {
        if (hapticsEnabled()) performHapticFeedback(kind)
    }

    private fun beginOpen() {
        if (!settledA11y) {
            settledA11y = true
            isClickable = false
            isFocusable = false
            contentDescription = "Melodrift 3D compass star. Drag to rotate."
        }
        haptic(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
        notifyProgress()
        restartFrames()
    }

    private fun notifyProgress() {
        val opening: Boolean
        val earphonesInteractive: Boolean
        val morphed: Boolean
        val introMs: Float
        synchronized(motion) {
            opening = motion.opening()
            earphonesInteractive = motion.earphonesInteractive()
            morphed = motion.morphed()
            introMs = motion.introTime()
        }
        if (earphonesInteractive && !earphonesA11y) {
            earphonesA11y = true
            contentDescription = "Flexible wired 3D earphones. Pull either earbud, stretch the cord, spin, or pinch to flex."
        } else if (morphed && earphonesA11y) {
            earphonesA11y = false
            contentDescription = "Melodrift 3D compass star. Drag to rotate."
        }
        onProgress(opening, earphonesInteractive, morphed, introMs)
    }

    private fun advance() {
        if (!visible) return
        val now = SystemClock.uptimeMillis()
        val animate = !reduceMotion()
        val dt = if (lastFrameMs == 0L) 0f else (now - lastFrameMs).coerceAtMost(64L).toFloat()
        lastFrameMs = now
        val wasLanded: Boolean
        val wasMorphed: Boolean
        val nowLanded: Boolean
        val nowMorphed: Boolean
        val opening: Boolean
        synchronized(motion) {
            wasLanded = motion.landed()
            wasMorphed = motion.morphed()
            motion.advance(dt, animate)
            nowLanded = motion.landed()
            nowMorphed = motion.morphed()
            opening = motion.opening()
        }
        if (animate && !wasLanded && nowLanded && !firedLand) {
            firedLand = true
            haptic(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_END else HapticFeedbackConstants.CLOCK_TICK)
        }
        if (animate && !wasMorphed && nowMorphed && !firedMorph) {
            firedMorph = true
            haptic(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
        }
        if (opening) notifyProgress()
        renderer.requestRender()
        if (visible && animate && motion.needsFrames()) {
            postOnAnimation(frameTick)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            releasePointer(toss = false)
            downX = event.x
            downY = event.y
            moved = false
            val grippedTear: Boolean
            val grippedHp: Boolean
            val holding: Boolean
            val readyToContinue: Boolean
            synchronized(motion) {
                readyToContinue = motion.introTime() >= Unpack3DMotion.BUTTON
                grippedTear = motion.down(event.x, event.y)
                grippedHp = motion.holdingEarphones()
                holding = motion.holding()
            }
            if (!holding) {
                if (readyToContinue) {
                    onReadyTap()
                    return true
                }
                return false
            }
            grabbedEarphones = grippedHp
            parent?.requestDisallowInterceptTouchEvent(true)
            activePointer = event.getPointerId(0)
            velocity = VelocityTracker.obtain().also { it.addMovement(event) }
            if (grippedTear || grippedHp) {
                haptic(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_START else HapticFeedbackConstants.CLOCK_TICK)
            }
            restartFrames()
            return true
        }

        val vt = velocity ?: return false
        vt.addMovement(event)
        if (event.pointerCount >= 2 && (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_MOVE)) {
            val dx = event.getX(1) - event.getX(0)
            val dy = event.getY(1) - event.getY(0)
            val span = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            val angle = atan2(dy.toDouble(), dx.toDouble()).toFloat()
            val canPinch = synchronized(motion) { motion.earphonesInteractive() || motion.holdingEarphones() }
            if (canPinch && span > 1f) {
                if (!pinching || action == MotionEvent.ACTION_POINTER_DOWN) {
                    pinching = true
                    grabbedEarphones = true
                    lastPinchSpan = span
                    lastPinchAngle = angle
                    haptic(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_START else HapticFeedbackConstants.CLOCK_TICK)
                } else {
                    val spreadDelta = (span - lastPinchSpan) / maxOf(100f, resources.displayMetrics.density * 140f)
                    var angleDelta = angle - lastPinchAngle
                    while (angleDelta > Math.PI) angleDelta -= (2.0 * Math.PI).toFloat()
                    while (angleDelta < -Math.PI) angleDelta += (2.0 * Math.PI).toFloat()
                    lastPinchSpan = span
                    lastPinchAngle = angle
                    moved = true
                    synchronized(motion) { motion.pinch(spreadDelta, angleDelta) }
                    renderer.requestRender()
                }
                return true
            }
        }
        val idx = event.findPointerIndex(activePointer)
        if (action == MotionEvent.ACTION_CANCEL || idx < 0 || (action == MotionEvent.ACTION_POINTER_UP && idx == event.actionIndex)) {
            pinching = false
            releasePointer(toss = false)
            return true
        }
        if (action == MotionEvent.ACTION_POINTER_UP && event.pointerCount <= 2) {
            pinching = false
            return true
        }
        if (pinching) return true
        if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
            val x = event.getX(idx)
            val y = event.getY(idx)
            if (hypot((x - downX).toDouble(), (y - downY).toDouble()) > touchSlop) moved = true
            val opened: Boolean
            val toothNow: Int
            synchronized(motion) {
                opened = motion.move(x, y)
                toothNow = (motion.torn() * 10f).toInt()
            }
            if (opened) {
                beginOpen()
            } else if (toothNow != lastToothTick) {
                lastToothTick = toothNow
                haptic(if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK)
            }
            if (action == MotionEvent.ACTION_UP) releasePointer(toss = true)
            if (reduceMotion()) advance()
            renderer.requestRender()
        }
        return true
    }

    private fun releasePointer(toss: Boolean) {
        val vt = velocity ?: return
        var vx = 0f
        var vy = 0f
        if (toss && !reduceMotion()) {
            vt.computeCurrentVelocity(1000)
            vx = vt.getXVelocity(activePointer)
            vy = vt.getYVelocity(activePointer)
        }
        vt.recycle()
        velocity = null
        activePointer = -1
        val wasHp = grabbedEarphones
        grabbedEarphones = false
        pinching = false
        synchronized(motion) {
            motion.up(if (moved) vx else 0f, if (moved) vy else 0f)
        }
        if (wasHp && moved && !reduceMotion() && hypot(vx.toDouble(), vy.toDouble()) > 850.0 * resources.displayMetrics.density) {
            haptic(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_END else HapticFeedbackConstants.CLOCK_TICK)
        }
        parent?.requestDisallowInterceptTouchEvent(false)
        if (!moved && toss) {
            val opening = synchronized(motion) { motion.opening() }
            if (!opening) performClick()
            else if (synchronized(motion) { motion.introTime() >= Unpack3DMotion.BUTTON }) onReadyTap()
        }
    }
}
