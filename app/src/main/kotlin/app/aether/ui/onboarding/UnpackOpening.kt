@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.aether.ui.onboarding

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.aether.core.designsystem.component.GlassButton
import app.aether.core.designsystem.component.LocalHaptics
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.component.drawLightCross
import app.aether.core.designsystem.glass.GlassHost
import app.aether.core.designsystem.glass.LocalReduceMotion
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Motion
import app.aether.core.designsystem.theme.Space
import app.aether.core.designsystem.theme.Type
import app.aether.ui.common.LocalContainer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * First-install interactive opening: uses real-time OpenGL ES 3.0 rendering of Tripo Studio HD v2.5
 * 3D models (holographic silver-iridescent headphone pouch that orbits in 3D and tears open along
 * the top strip, fully wired in-ear earphones with braided cable & 3.5mm gold TRS jack that tumble
 * out and bounce on the floor light pool, then transform into an interactive forged sterling-silver
 * 3D Melodrift compass star logo), with a Compose Canvas fallback if GLES 3.0 is unavailable.
 */
@Composable
fun UnpackOpening(
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val hasGles3 = remember(context) { supportsGles3(context) }
    var glFailed by remember { mutableStateOf(false) }

    if (hasGles3 && !glFailed) {
        Unpack3DStage(
            onDone = onDone,
            onFallback = { glFailed = true },
            modifier = modifier,
        )
    } else {
        UnpackCanvasFallback(
            onDone = onDone,
            modifier = modifier,
        )
    }
}

@Composable
private fun Unpack3DStage(
    onDone: () -> Unit,
    onFallback: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduce = LocalReduceMotion.current
    val container = LocalContainer.current
    val haptics = LocalHaptics.current
    val density = LocalDensity.current

    var opening by remember { mutableStateOf(false) }
    var earphonesInteractive by remember { mutableStateOf(false) }
    var introTimeMs by remember { mutableFloatStateOf(-1f) }
    var doneTriggered by remember { mutableStateOf(false) }

    fun triggerContinue() {
        if (doneTriggered) return
        doneTriggered = true
        haptics.light()
        onDone()
    }

    val greetingAlpha = if (introTimeMs >= 0f) {
        Unpack3DMotion.ease(Unpack3DMotion.HI, Unpack3DMotion.HI + Unpack3DMotion.REVEAL_MS, introTimeMs)
    } else 0f
    val buttonAlpha = if (introTimeMs >= 0f) {
        Unpack3DMotion.ease(Unpack3DMotion.BUTTON, Unpack3DMotion.BUTTON + Unpack3DMotion.REVEAL_MS, introTimeMs)
    } else 0f
    val hintAlpha = if (opening) 0f else 1f

    BoxWithConstraints(modifier.fillMaxSize().background(Ink.Black)) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        val starDiameterDp = minOf(maxWidth * 0.44f, 178.dp)
        val starDiameterPx = with(density) { starDiameterDp.toPx() }
        val heroCenterYPx = heightPx * 0.36f
        val greetingTopPx = heroCenterYPx + starDiameterPx * 0.56f

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                Unpack3DView(
                    context = ctx,
                    reduceMotion = { reduce },
                    hapticsEnabled = { container.settings.haptics.value },
                    onProgress = { isOpening, isEarphonesInteractive, _, introMs ->
                        if (isOpening && !opening) opening = true
                        if (isEarphonesInteractive != earphonesInteractive) earphonesInteractive = isEarphonesInteractive
                        if (introMs != introTimeMs) introTimeMs = introMs
                    },
                    onReadyTap = ::triggerContinue,
                    onFailed = onFallback,
                ).apply {
                    positionStar(heroCenterYPx, starDiameterPx)
                }
            },
            update = { view ->
                view.positionStar(heroCenterYPx, starDiameterPx)
            },
        )

        if (greetingAlpha > 0.004f) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .offset { IntOffset(0, greetingTopPx.roundToInt()) }
                    .graphicsLayer {
                        alpha = greetingAlpha
                        translationY = (1f - greetingAlpha) * 16.dp.toPx()
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Txt("Melodrift", MastheadStyle, align = TextAlign.Center)
                Spacer(Modifier.height(6.dp))
                Txt(
                    "A private room for music",
                    Type.Aside,
                    color = Ink.Grey,
                    align = TextAlign.Center,
                )
            }
        }

        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
                .padding(horizontal = Space.edge)
                .padding(bottom = 26.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (!opening && hintAlpha > 0.01f) {
                Txt(
                    text = "Drag the glowing dot to open · spin the pouch",
                    style = Type.Meta.copy(fontSize = 14.sp),
                    color = Ink.Grey,
                    align = TextAlign.Center,
                    modifier = Modifier.graphicsLayer { alpha = hintAlpha },
                )
            } else if (earphonesInteractive) {
                Txt(
                    text = "Pull either earbud · stretch the cord · pinch to flex",
                    style = Type.Meta.copy(fontSize = 14.sp),
                    color = Ink.Grey,
                    align = TextAlign.Center,
                )
            } else if (buttonAlpha > 0.004f) {
                GlassButton(
                    text = "Continue",
                    onClick = ::triggerContinue,
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            alpha = buttonAlpha
                            translationY = (1f - buttonAlpha) * 20.dp.toPx()
                        },
                    lit = true,
                )
            }
        }
    }
}

@Composable
private fun UnpackCanvasFallback(
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduce = LocalReduceMotion.current
    val haptics = LocalHaptics.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    var phase by remember { mutableStateOf(UnpackPhase.Sealed) }
    var sequenceStarted by remember { mutableStateOf(false) }
    var doneTriggered by remember { mutableStateOf(false) }

    val unzip = remember { Animatable(0f) }
    val eject = remember { Animatable(0f) }
    val drop = remember { Animatable(0f) }
    val lift = remember { Animatable(0f) }
    val morph = remember { Animatable(0f) }
    val reveal = remember { Animatable(0f) }

    var pullHeld by remember { mutableStateOf(false) }
    var dragVelocity by remember { mutableFloatStateOf(0f) }
    var lastTooth by remember { mutableIntStateOf(0) }
    var springBackJob by remember { mutableStateOf<Job?>(null) }

    val infinite = rememberInfiniteTransition(label = "pullPulse")
    val pulse by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1650, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pulseRing",
    )

    val pouchSurface = rememberPouchSurfacePainter()

    fun completeUnzip() {
        if (sequenceStarted) return
        springBackJob?.cancel()
        sequenceStarted = true
        pullHeld = false
        dragVelocity = 0f
        haptics.strong()
    }

    fun triggerContinue() {
        if (doneTriggered) return
        doneTriggered = true
        haptics.light()
        onDone()
    }

    LaunchedEffect(sequenceStarted, reduce) {
        if (!sequenceStarted) return@LaunchedEffect
        unzip.animateTo(1f, if (reduce) tween(160) else Motion.snappy())
        if (reduce) {
            phase = UnpackPhase.Ejecting
            eject.snapTo(0.85f)
            delay(220)
            phase = UnpackPhase.Headphones
            drop.snapTo(1f)
            lift.snapTo(1f)
            delay(480)
            phase = UnpackPhase.Morphing
            morph.animateTo(1f, tween(480))
            phase = UnpackPhase.Revealed
            reveal.animateTo(1f, tween(320))
            return@LaunchedEffect
        }

        phase = UnpackPhase.Ejecting
        eject.animateTo(1f, tween(540, easing = LinearEasing))

        phase = UnpackPhase.Dropping
        var hitFloor = false
        val dropJob = launch {
            snapshotFlow { drop.value }.collectLatest { t ->
                if (!hitFloor && UnpackPhysics.impactStage(t) >= 1) {
                    hitFloor = true
                    haptics.light()
                }
            }
        }
        drop.animateTo(1f, tween(940, easing = LinearEasing))
        dropJob.cancel()

        phase = UnpackPhase.Headphones
        lift.animateTo(1f, Motion.fluid(0.56f, 0.94f))
        delay(240)

        phase = UnpackPhase.Morphing
        var flashed = false
        val morphJob = launch {
            snapshotFlow { morph.value }.collectLatest { t ->
                if (!flashed && t >= 0.42f) {
                    flashed = true
                    haptics.light()
                }
            }
        }
        morph.animateTo(1f, tween(1150, easing = LinearEasing))
        morphJob.cancel()

        phase = UnpackPhase.Revealed
        reveal.animateTo(1f, Motion.fluid(0.60f, 1f))
    }

    GlassHost(
        modifier = modifier.fillMaxSize(),
        ground = Ink.Black,
        content = {
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .background(Ink.Black)
                    .pointerInput(phase, reveal.value) {
                        if (phase == UnpackPhase.Revealed && reveal.value >= 0.7f) {
                            detectTapGestures { triggerContinue() }
                        } else {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false).consume()
                                do {
                                    val event = awaitPointerEvent()
                                    event.changes.forEach { it.consume() }
                                } while (event.changes.any { it.pressed })
                            }
                        }
                    },
            ) {
                val widthPx = constraints.maxWidth.toFloat()
                val heightPx = constraints.maxHeight.toFloat()
                val pouchSizeDp = minOf(maxWidth * 0.72f, 272.dp)
                val canvasExtentDp = pouchSizeDp + 96.dp
                val canvasExtentPx = with(density) { canvasExtentDp.toPx() }
                val pouchCenterY = heightPx * 0.43f
                val floorCenterY = heightPx * 0.69f
                val heroTargetY = heightPx * 0.34f
                val headphonesExtent = with(density) { minOf(maxWidth * 0.56f, 212.dp).toPx() }
                val starExtent = with(density) { 148.dp.toPx() }

                val ejectPose = if (phase == UnpackPhase.Ejecting) UnpackPhysics.evalEjectPose(eject.value) else null
                val dropPose = if (phase == UnpackPhase.Dropping) UnpackPhysics.evalDropPose(drop.value) else null
                val morphState = when (phase) {
                    UnpackPhase.Morphing -> UnpackPhysics.evalMorphState(morph.value)
                    UnpackPhase.Revealed -> UnpackPhysics.evalMorphState(1f)
                    else -> null
                }

                val shadowScale = when {
                    phase == UnpackPhase.Sealed || phase == UnpackPhase.Unzipping -> 1f - 0.08f * unzip.value
                    phase == UnpackPhase.Ejecting -> UnpackPhysics.lerp(0.92f, 0.48f, eject.value)
                    phase == UnpackPhase.Dropping && dropPose != null -> dropPose.shadowScale
                    phase == UnpackPhase.Headphones -> UnpackPhysics.lerp(1f, 0.72f, lift.value)
                    phase == UnpackPhase.Morphing -> UnpackPhysics.lerp(0.72f, 0.85f, morph.value)
                    else -> 0.85f
                }
                val shadowAlpha = when {
                    phase == UnpackPhase.Sealed || phase == UnpackPhase.Unzipping -> 0.42f
                    phase == UnpackPhase.Ejecting -> UnpackPhysics.lerp(0.42f, 0.24f, eject.value)
                    phase == UnpackPhase.Dropping && dropPose != null -> dropPose.shadowAlpha * 0.62f
                    phase == UnpackPhase.Headphones -> UnpackPhysics.lerp(0.62f, 0.30f, lift.value)
                    phase == UnpackPhase.Morphing -> UnpackPhysics.lerp(0.30f, 0.16f, morph.value)
                    else -> 0.16f
                }

                Canvas(Modifier.fillMaxSize()) {
                    val glowCenter = Offset(size.width * 0.5f, floorCenterY + headphonesExtent * 0.34f)
                    val baseR = size.width * 0.32f * shadowScale
                    scale(scaleX = 2.4f, scaleY = 0.36f, pivot = glowCenter) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                0f to Color(0xFF4C5566).copy(alpha = shadowAlpha),
                                0.55f to Color(0xFF212630).copy(alpha = shadowAlpha * 0.45f),
                                1f to Color.Transparent,
                                center = glowCenter,
                                radius = baseR,
                            ),
                            radius = baseR,
                            center = glowCenter,
                        )
                    }
                }

                val pouchVisible = phase == UnpackPhase.Sealed ||
                    phase == UnpackPhase.Unzipping ||
                    (phase == UnpackPhase.Ejecting && (ejectPose?.pouchAlpha ?: 0f) > 0.01f)
                if (pouchVisible) {
                    val pouchLeft = (widthPx - canvasExtentPx) * 0.5f
                    val pouchTop = pouchCenterY - canvasExtentPx * 0.5f
                    val dragTiltZ = if (phase == UnpackPhase.Unzipping || phase == UnpackPhase.Sealed) {
                        (unzip.value - 0.15f).coerceAtLeast(0f) * 3.8f
                    } else 0f
                    val dragTiltY = if (phase == UnpackPhase.Unzipping || phase == UnpackPhase.Sealed) {
                        -(unzip.value) * 7f
                    } else 0f
                    val pouchYOffset = (ejectPose?.pouchLiftFraction ?: 0f) * canvasExtentPx * 0.65f
                    val pouchRotX = ejectPose?.pouchTiltXDeg ?: 0f
                    val pouchRotZ = (ejectPose?.pouchRotateZDeg ?: 0f) + dragTiltZ
                    val pouchAlpha = ejectPose?.pouchAlpha ?: 1f

                    val touchSlopPx = with(density) { 10.dp.toPx() }
                    val hitRadiusPx = with(density) { 64.dp.toPx() }

                    Box(
                        Modifier
                            .size(canvasExtentDp)
                            .offset { IntOffset(pouchLeft.roundToInt(), pouchTop.roundToInt()) }
                            .graphicsLayer {
                                cameraDistance = 14f * density.density
                                translationY = pouchYOffset
                                rotationX = pouchRotX
                                rotationY = dragTiltY
                                rotationZ = pouchRotZ
                                alpha = pouchAlpha
                            }
                            .semantics {
                                role = Role.Button
                                contentDescription = "Melodrift headphones pouch. Drag across the top zipper to open."
                                onClick(label = "Unzip headphones pouch") {
                                    if (!sequenceStarted) completeUnzip()
                                    true
                                }
                            }
                            .pointerInput(sequenceStarted, reduce) {
                                if (sequenceStarted) return@pointerInput
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val geom = computePouchGeometry(Size(size.width.toFloat(), size.height.toFloat()), unzip.value)
                                    val nearZipperY = abs(down.position.y - geom.zipperY) <= hitRadiusPx
                                    val nearZipperX = down.position.x in (geom.zipperLeftX - hitRadiusPx)..(geom.zipperRightX + hitRadiusPx)
                                    val grabbedZipper = nearZipperY && nearZipperX
                                    val onPouch = geom.pouchRect.contains(down.position)
                                    if (!grabbedZipper && !onPouch) return@awaitEachGesture

                                    down.consume()
                                    springBackJob?.cancel()
                                    val tracker = VelocityTracker()
                                    tracker.addPosition(down.uptimeMillis, down.position)
                                    var totalDrag = 0f
                                    if (grabbedZipper) {
                                        pullHeld = true
                                        phase = UnpackPhase.Unzipping
                                        haptics.select()
                                    }
                                    val startProgress = unzip.value
                                    val trackSpan = (geom.zipperRightX - geom.zipperLeftX).coerceAtLeast(1f)

                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) {
                                            change.consume()
                                            break
                                        }
                                        val delta = change.positionChange()
                                        totalDrag += abs(delta.x) + abs(delta.y)
                                        tracker.addPosition(change.uptimeMillis, change.position)
                                        if (grabbedZipper) {
                                            change.consume()
                                            val raw = startProgress + (change.position.x - down.position.x) / trackSpan
                                            val next = raw.coerceIn(0f, 1f)
                                            scope.launch { unzip.snapTo(next) }
                                            dragVelocity = tracker.calculateVelocity().x
                                            val tooth = UnpackPhysics.zipperToothIndex(next)
                                            if (tooth != lastTooth) {
                                                lastTooth = tooth
                                                haptics.tick()
                                            }
                                        }
                                    }

                                    pullHeld = false
                                    if (!grabbedZipper || totalDrag < touchSlopPx) {
                                        if (reduce && grabbedZipper) {
                                            completeUnzip()
                                        } else {
                                            dragVelocity = 0f
                                            haptics.select()
                                            springBackJob = scope.launch {
                                                unzip.animateTo(0.15f, Motion.snappy())
                                                unzip.animateTo(0f, Motion.fluid(0.38f, 0.78f))
                                                lastTooth = 0
                                                phase = UnpackPhase.Sealed
                                            }
                                        }
                                    } else {
                                        val vx = tracker.calculateVelocity().x
                                        dragVelocity = 0f
                                        if (UnpackPhysics.shouldCompleteUnzip(unzip.value, vx)) {
                                            completeUnzip()
                                        } else {
                                            springBackJob = scope.launch {
                                                unzip.animateTo(0f, Motion.fluid(0.38f, 0.78f))
                                                lastTooth = 0
                                                phase = UnpackPhase.Sealed
                                            }
                                        }
                                    }
                                }
                            },
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            val currentUnzip = unzip.value
                            val geom = computePouchGeometry(size, currentUnzip)
                            val mouthBloom = ejectPose?.pouchMouthOpen ?: 0f
                            val tiltX = if (phase == UnpackPhase.Unzipping) (currentUnzip - 0.35f) * 1.1f else 0f
                            val tiltY = if (pullHeld) 0.25f else 0f
                            drawHeadphonesPouch(
                                painter = pouchSurface,
                                geometry = geom,
                                unzipProgress = currentUnzip,
                                mouthBloom = mouthBloom,
                                tiltX = tiltX,
                                tiltY = tiltY,
                                pullHeld = pullHeld,
                                pulsePhase = if (reduce) 0f else pulse,
                                showPullGuide = phase == UnpackPhase.Sealed || phase == UnpackPhase.Unzipping,
                                sliderDragVelocity = dragVelocity,
                                showPeekingHeadphones = currentUnzip > 0.16f || phase == UnpackPhase.Ejecting,
                            )
                        }
                    }
                }

                val showObject = phase == UnpackPhase.Ejecting ||
                    phase == UnpackPhase.Dropping ||
                    phase == UnpackPhase.Headphones ||
                    phase == UnpackPhase.Morphing ||
                    phase == UnpackPhase.Revealed

                if (showObject) {
                    val objY: Float
                    val objScale: Float
                    val objRotZ: Float
                    val objAlpha: Float
                    val squashX: Float
                    val squashY: Float
                    val cableLagY: Float
                    val cableSwayX: Float
                    when {
                        phase == UnpackPhase.Ejecting && ejectPose != null -> {
                            objY = UnpackPhysics.lerp(pouchCenterY, floorCenterY, ejectPose.headphonesYFraction)
                            objScale = ejectPose.headphonesScale
                            objRotZ = ejectPose.headphonesRotateZDeg
                            objAlpha = ejectPose.headphonesAlpha
                            squashX = 1f; squashY = 1f; cableLagY = ejectPose.cableLagY; cableSwayX = 0f
                        }
                        phase == UnpackPhase.Dropping && dropPose != null -> {
                            objY = UnpackPhysics.lerp(pouchCenterY, floorCenterY, dropPose.yFraction)
                            objScale = dropPose.scale
                            objRotZ = dropPose.rotateZDeg
                            objAlpha = 1f
                            squashX = dropPose.squashX; squashY = dropPose.squashY
                            cableLagY = dropPose.cableLagY; cableSwayX = dropPose.cableSwayX
                        }
                        phase == UnpackPhase.Headphones -> {
                            val l = lift.value
                            objY = UnpackPhysics.lerp(floorCenterY, heroTargetY, l)
                            objScale = UnpackPhysics.lerp(0.95f, 1.06f, l)
                            objRotZ = 0f; objAlpha = 1f; squashX = 1f; squashY = 1f; cableLagY = 0f; cableSwayX = 0f
                        }
                        phase == UnpackPhase.Morphing -> {
                            val m = morph.value
                            objY = heroTargetY
                            objScale = UnpackPhysics.lerp(1.06f, 1.0f, UnpackPhysics.smoothstep(0f, 0.55f, m))
                            objRotZ = 0f; objAlpha = 1f; squashX = 1f; squashY = 1f; cableLagY = 0f; cableSwayX = 0f
                        }
                        else -> {
                            objY = heroTargetY; objScale = 1f; objRotZ = 0f; objAlpha = 1f
                            squashX = 1f; squashY = 1f; cableLagY = 0f; cableSwayX = 0f
                        }
                    }

                    Canvas(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                translationY = objY - heightPx * 0.5f
                                scaleX = objScale * squashX
                                scaleY = objScale * squashY
                                rotationZ = objRotZ
                            },
                    ) {
                        val centerPt = Offset(size.width * 0.5f, size.height * 0.5f)
                        if (phase == UnpackPhase.Revealed) {
                            drawLightCross(intensity = 1f, centre = centerPt, extent = starExtent)
                        } else {
                            val blendedExtent = UnpackPhysics.lerp(headphonesExtent, starExtent, morphState?.converge ?: 0f)
                            drawWiredHeadphones(
                                centre = centerPt,
                                extent = blendedExtent,
                                alpha = objAlpha,
                                cableLagY = cableLagY,
                                cableSwayX = cableSwayX,
                                morphState = morphState,
                            )
                        }
                    }
                }

                if (phase == UnpackPhase.Revealed) {
                    val rev = reveal.value
                    val greetingTopPx = heroTargetY + starExtent * 0.52f
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .offset { IntOffset(0, greetingTopPx.roundToInt()) }
                            .graphicsLayer {
                                alpha = rev
                                translationY = (1f - rev) * 18.dp.toPx()
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Txt("Melodrift", MastheadStyle, align = TextAlign.Center)
                        Spacer(Modifier.height(6.dp))
                        Txt("A private room for music", Type.Aside, color = Ink.Grey, align = TextAlign.Center)
                    }
                }
            }
        },
        overlay = {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
                    .padding(horizontal = Space.edge)
                    .padding(bottom = 26.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (phase == UnpackPhase.Sealed || phase == UnpackPhase.Unzipping) {
                    val promptAlpha = (1f - unzip.value * 1.4f).coerceIn(0f, 1f)
                    Txt(
                        text = "Drag the silver dot to open the pouch",
                        style = Type.Meta.copy(fontSize = 14.sp),
                        color = Ink.Grey,
                        align = TextAlign.Center,
                        modifier = Modifier.graphicsLayer { alpha = promptAlpha },
                    )
                } else if (phase == UnpackPhase.Revealed) {
                    val rev = reveal.value
                    GlassButton(
                        text = "Continue",
                        onClick = ::triggerContinue,
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                alpha = rev
                                translationY = (1f - rev) * 24.dp.toPx()
                            },
                        lit = true,
                    )
                }
            }
        },
    )
}
