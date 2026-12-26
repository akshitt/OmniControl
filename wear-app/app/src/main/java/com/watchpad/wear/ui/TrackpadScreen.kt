package com.watchpad.wear.ui

import android.app.Activity
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Text
import com.watchpad.wear.bluetooth.ConnectionState
import com.watchpad.wear.bluetooth.MicState
import com.watchpad.wear.gesture.GestureConfig
import com.watchpad.wear.gesture.HapticCue
import com.watchpad.wear.gesture.TouchPoint
import com.watchpad.wear.gesture.TrackpadGestureEngine
import com.watchpad.wear.protocol.Sensitivity
import com.watchpad.wear.protocol.TwoFingerTapAction
import com.watchpad.wear.protocol.WatchPadProtocol
import kotlinx.coroutines.delay

private val AmoledBlack = Color(0xFF000000)
private val SkyAccent = Color(0xFF38BDF8)
private val ConnectedGreen = Color(0xFF22C55E)
private val StandbyAmber = Color(0xFFF59E0B)
private val MicLiveRed = Color(0xFFEF4444)
private val MicLiveSurface = Color(0xFF3A1219)
private val ChromeSurface = Color(0xFF141820)
private val ChromeBorder = Color(0xFF263040)

@Composable
fun TrackpadScreen(
    connectionState: ConnectionState,
    micState: MicState,
    sensitivity: Sensitivity,
    twoFingerTapAction: TwoFingerTapAction,
    stealthDimEnabled: Boolean,
    onSendCommands: (List<String>) -> Unit,
    onOpenKeyboard: () -> Unit,
    onOpenVideo: () -> Unit,
    onOpenQuickDrawer: () -> Unit,
    onOpenDevicePicker: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val focusRequester = remember { FocusRequester() }

    var keepScreenOn by remember { mutableStateOf(true) }

    // Keep screen awake while Trackpad screen is active (up to 1h in stealth dim)
    DisposableEffect(keepScreenOn) {
        val window = (context as? Activity)?.window
        if (keepScreenOn) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    var canvasSize by remember { mutableStateOf(IntSize(450, 450)) }
    val deadZonePx = with(density) { 6.dp.toPx() }
    val touchSlopPx = with(density) { 4.dp.toPx() }

    val engine = remember {
        TrackpadGestureEngine(
            GestureConfig(
                screenWidthPx = 450f,
                screenHeightPx = 450f,
                deadZonePx = deadZonePx,
                touchSlopPx = touchSlopPx,
                sensitivity = sensitivity,
                twoFingerTapAction = twoFingerTapAction
            )
        )
    }

    // Keep engine config synced with screen size & Quick Drawer settings
    LaunchedEffect(canvasSize, sensitivity, twoFingerTapAction, deadZonePx, touchSlopPx) {
        if (canvasSize.width > 0 && canvasSize.height > 0) {
            engine.updateConfig(
                GestureConfig(
                    screenWidthPx = canvasSize.width.toFloat(),
                    screenHeightPx = canvasSize.height.toFloat(),
                    deadZonePx = deadZonePx,
                    touchSlopPx = touchSlopPx,
                    sensitivity = sensitivity,
                    twoFingerTapAction = twoFingerTapAction
                )
            )
        }
    }

    // Touch ripples, bezel arc glow, and Stealth Dim state
    var activeTouches by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var lastInteractionMs by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    var isDimmed by remember { mutableStateOf(false) }
    var bezelGlowAngleDeg by remember { mutableFloatStateOf(0f) }
    var bezelGlowActive by remember { mutableStateOf(false) }
    var lastBezelEventMs by remember { mutableLongStateOf(0L) }
    var pendingTimerVersion by remember { mutableLongStateOf(0L) }

    fun markActive() {
        lastInteractionMs = SystemClock.uptimeMillis()
        isDimmed = false
        keepScreenOn = true
    }

    fun performHaptics(cues: List<HapticCue>) {
        for (cue in cues) {
            when (cue) {
                HapticCue.BEZEL_TICK -> view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                HapticCue.LONG_PRESS -> view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                HapticCue.CLICK, HapticCue.FLICK -> view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            }
        }
    }

    // Stealth Dim timer: dim chrome to 15% opacity after 4s idle, keep screen-on for 1h
    LaunchedEffect(lastInteractionMs, stealthDimEnabled) {
        keepScreenOn = true
        if (!stealthDimEnabled) {
            isDimmed = false
            return@LaunchedEffect
        }
        delay(4_000L)
        isDimmed = true
        delay(3_600_000L - 4_000L)
        keepScreenOn = false
    }

    // Outer bezel arc glow auto-fade
    LaunchedEffect(lastBezelEventMs) {
        if (lastBezelEventMs == 0L) return@LaunchedEffect
        bezelGlowActive = true
        delay(450L)
        bezelGlowActive = false
    }

    // Long-press (450ms) and double-tap-hold timer ticker while a finger is down
    LaunchedEffect(pendingTimerVersion) {
        if (pendingTimerVersion == 0L) return@LaunchedEffect
        while (engine.isLongPressPending()) {
            delay(50L)
            val out = engine.onTimerTick(SystemClock.uptimeMillis())
            if (out.commands.isNotEmpty()) {
                onSendCommands(out.commands)
                performHaptics(out.haptics)
            }
        }
    }

    val chromeAlpha by animateFloatAsState(
        targetValue = if (stealthDimEnabled && isDimmed) 0.15f else 1.0f,
        animationSpec = tween(durationMillis = 350),
        label = "chromeAlpha"
    )

    val bezelGlowAlpha by animateFloatAsState(
        targetValue = if (bezelGlowActive) 0.85f else 0.0f,
        animationSpec = tween(durationMillis = 220),
        label = "bezelGlowAlpha"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AmoledBlack)
            .onSizeChanged { canvasSize = it }
            .focusRequester(focusRequester)
            .onRotaryScrollEvent { rotaryEvent ->
                markActive()
                val out = engine.onRotaryDelta(rotaryEvent.verticalScrollPixels)
                if (out.commands.isNotEmpty()) {
                    onSendCommands(out.commands)
                    performHaptics(out.haptics)
                }
                if (out.bezelGlowAngleDeg != null) {
                    bezelGlowAngleDeg = out.bezelGlowAngleDeg
                    lastBezelEventMs = SystemClock.uptimeMillis()
                }
                true
            }
            .focusable()
    ) {
        // Full-screen touch canvas
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val now = SystemClock.uptimeMillis()
                            markActive()

                            val pressedPointers = event.changes
                                .filter { it.pressed }
                                .map { change ->
                                    TouchPoint(
                                        id = change.id.value,
                                        x = change.position.x,
                                        y = change.position.y
                                    )
                                }

                            activeTouches = pressedPointers.map { Offset(it.x, it.y) }

                            val out = engine.onPointerEvent(pressedPointers, now)
                            if (out.commands.isNotEmpty()) {
                                onSendCommands(out.commands)
                                performHaptics(out.haptics)
                            }
                            if (out.bezelGlowAngleDeg != null) {
                                bezelGlowAngleDeg = out.bezelGlowAngleDeg
                                lastBezelEventMs = now
                            }
                            if (engine.isLongPressPending()) {
                                pendingTimerVersion++
                            }

                            event.changes.forEach { it.consume() }
                        }
                    }
                }
        ) {
            // Subtle #38BDF8 18%-alpha touch ripple under active fingers
            for (pt in activeTouches) {
                drawCircle(
                    color = SkyAccent.copy(alpha = 0.18f),
                    radius = 28.dp.toPx(),
                    center = pt
                )
                drawCircle(
                    color = SkyAccent.copy(alpha = 0.42f),
                    radius = 5.dp.toPx(),
                    center = pt
                )
            }

            // Outer bezel arc glow when scrolling via touch bezel or rotary
            if (bezelGlowAlpha > 0.01f) {
                val strokeWidth = 4.dp.toPx()
                val inset = strokeWidth * 0.5f + 2.dp.toPx()
                val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
                drawArc(
                    color = SkyAccent.copy(alpha = bezelGlowAlpha),
                    startAngle = bezelGlowAngleDeg - 42f,
                    sweepAngle = 84f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )
            }
        }

        // Bare status dot at 12 o'clock; expands to [● ⇄] pill only when dot is pressed
        TopStatusDotOrPill(
            connectionState = connectionState,
            micState = micState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 8.dp)
                .alpha(chromeAlpha),
            onDotTapWhenCollapsed = { markActive() },
            onStatusClick = {
                markActive()
                onOpenDevicePicker()
            },
            onDrawerClick = {
                markActive()
                onOpenQuickDrawer()
            }
        )

        // Left tiny peeking semicircle -> Keyboard
        PeekingKeyboardSemicircle(
            chromeAlpha = chromeAlpha,
            modifier = Modifier.align(Alignment.CenterStart),
            onClick = {
                markActive()
                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onOpenKeyboard()
            }
        )

        // Right tiny peeking semicircle -> Video Controller (R button removed)
        PeekingVideoSemicircle(
            chromeAlpha = chromeAlpha,
            modifier = Modifier.align(Alignment.CenterEnd),
            onClick = {
                markActive()
                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onOpenVideo()
            }
        )
    }
}

@Composable
private fun PeekingKeyboardSemicircle(
    chromeAlpha: Float,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(
        topStartPercent = 0,
        bottomStartPercent = 0,
        topEndPercent = 50,
        bottomEndPercent = 50
    )

    Box(
        modifier = modifier
            .alpha(chromeAlpha)
            .clickable(onClick = onClick)
            .padding(end = 10.dp, top = 8.dp, bottom = 8.dp)
    ) {
        Box(
            modifier = Modifier
                .width(15.dp)
                .height(30.dp)
                .clip(shape)
                .background(ChromeSurface)
                .border(1.dp, ChromeBorder, shape),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(9.dp)) {
                val w = size.width
                val h = size.height
                val stroke = 1.1.dp.toPx()
                val kTop = h * 0.16f
                val kH = h * 0.68f
                drawRoundRect(
                    color = Color(0xFFCBD5E1),
                    topLeft = Offset(w * 0.04f, kTop),
                    size = Size(w * 0.92f, kH),
                    cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()),
                    style = Stroke(width = stroke)
                )
                val row1Y = kTop + kH * 0.36f
                for (fx in floatArrayOf(0.26f, 0.50f, 0.74f)) {
                    drawCircle(
                        color = Color(0xFFCBD5E1),
                        radius = 0.75.dp.toPx(),
                        center = Offset(w * fx, row1Y)
                    )
                }
                val row2Y = kTop + kH * 0.70f
                drawLine(
                    color = Color(0xFFCBD5E1),
                    start = Offset(w * 0.28f, row2Y),
                    end = Offset(w * 0.72f, row2Y),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

@Composable
private fun PeekingVideoSemicircle(
    chromeAlpha: Float,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(
        topStartPercent = 50,
        bottomStartPercent = 50,
        topEndPercent = 0,
        bottomEndPercent = 0
    )

    Box(
        modifier = modifier
            .alpha(chromeAlpha)
            .clickable(onClick = onClick)
            .padding(start = 10.dp, top = 8.dp, bottom = 8.dp)
    ) {
        Box(
            modifier = Modifier
                .width(15.dp)
                .height(30.dp)
                .clip(shape)
                .background(ChromeSurface)
                .border(1.dp, ChromeBorder, shape),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(8.dp)) {
                val w = size.width
                val h = size.height
                val tri = Path().apply {
                    moveTo(w * 0.26f, h * 0.14f)
                    lineTo(w * 0.86f, h * 0.50f)
                    lineTo(w * 0.26f, h * 0.86f)
                    close()
                }
                drawPath(path = tri, color = SkyAccent)
            }
        }
    }
}

@Composable
private fun TopStatusDotOrPill(
    connectionState: ConnectionState,
    micState: MicState,
    modifier: Modifier = Modifier,
    onDotTapWhenCollapsed: () -> Unit,
    onStatusClick: () -> Unit,
    onDrawerClick: () -> Unit
) {
    val isConnected = connectionState is ConnectionState.Connected
    val dotColor = when {
        micState == MicState.STREAMING -> MicLiveRed
        isConnected -> ConnectedGreen
        else -> StandbyAmber
    }

    var pillExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(pillExpanded) {
        if (pillExpanded) {
            delay(3_500L)
            pillExpanded = false
        }
    }

    if (!pillExpanded) {
        // Bare dot only (invisible tap padding makes it effortless to hit)
        Box(
            modifier = modifier
                .clip(CircleShape)
                .clickable {
                    onDotTapWhenCollapsed()
                    pillExpanded = true
                }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
        }
    } else {
        Row(
            modifier = modifier
                .clip(RoundedCornerShape(50))
                .background(ChromeSurface)
                .border(1.dp, ChromeBorder, RoundedCornerShape(50))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable {
                        pillExpanded = false
                        onStatusClick()
                    }
                    .padding(horizontal = 4.dp, vertical = 3.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF1E293B))
                    .clickable {
                        pillExpanded = false
                        onDrawerClick()
                    }
                    .padding(horizontal = 7.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "⇄",
                    color = Color(0xFFE2E8F0),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
