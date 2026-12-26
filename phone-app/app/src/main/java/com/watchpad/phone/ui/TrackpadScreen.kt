package com.watchpad.phone.ui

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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchpad.phone.bluetooth.ConnectionState
import com.watchpad.phone.bluetooth.MicState
import com.watchpad.phone.gesture.HapticCue
import com.watchpad.phone.gesture.PhoneGestureConfig
import com.watchpad.phone.gesture.PhoneTrackpadEngine
import com.watchpad.phone.gesture.TouchPoint
import com.watchpad.phone.protocol.Sensitivity
import com.watchpad.phone.protocol.TwoFingerTapAction
import com.watchpad.phone.protocol.WatchPadProtocol
import kotlinx.coroutines.delay

internal val AmoledBlack = Color(0xFF000000)
internal val SurfaceDark = Color(0xFF141820)
internal val DockBg = Color(0xFF090C11)
internal val BorderDark = Color(0xFF263040)
internal val SkyCyan = Color(0xFF38BDF8)
internal val ConnectedGreen = Color(0xFF22C55E)
internal val StandbyAmber = Color(0xFFF59E0B)
internal val MicLiveRed = Color(0xFFEF4444)
internal val MicLiveSurface = Color(0xFF3A1219)
internal val TextPrimary = Color(0xFFF1F5F9)
internal val TextMuted = Color(0xFF94A3B8)

@Composable
fun TrackpadScreen(
    connectionState: ConnectionState,
    micState: MicState,
    micRmsLevel: Float,
    sensitivity: Sensitivity,
    twoFingerTapAction: TwoFingerTapAction,
    stealthDimEnabled: Boolean,
    onSendCommands: (List<String>) -> Unit,
    onOpenKeyboard: () -> Unit,
    onOpenVideo: () -> Unit,
    onStartMic: () -> Unit,
    onStopMic: () -> Unit,
    onOpenQuickDrawer: () -> Unit,
    onOpenDevicePicker: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current

    var keepScreenOn by remember { mutableStateOf(true) }
    DisposableEffect(keepScreenOn) {
        val window = (context as? Activity)?.window
        if (keepScreenOn) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    var padSize by remember { mutableStateOf(IntSize(1080, 1900)) }
    val leftGuardPx = with(density) { 14.dp.toPx() }
    val touchSlopPx = with(density) { 5.dp.toPx() }

    val engine = remember {
        PhoneTrackpadEngine(
            PhoneGestureConfig(
                screenWidthPx = 1080f,
                screenHeightPx = 1900f,
                leftEdgeGuardPx = leftGuardPx,
                touchSlopPx = touchSlopPx,
                sensitivity = sensitivity,
                twoFingerTapAction = twoFingerTapAction
            )
        )
    }

    LaunchedEffect(padSize, sensitivity, twoFingerTapAction, leftGuardPx, touchSlopPx) {
        if (padSize.width > 0 && padSize.height > 0) {
            engine.updateConfig(
                PhoneGestureConfig(
                    screenWidthPx = padSize.width.toFloat(),
                    screenHeightPx = padSize.height.toFloat(),
                    leftEdgeGuardPx = leftGuardPx,
                    touchSlopPx = touchSlopPx,
                    sensitivity = sensitivity,
                    twoFingerTapAction = twoFingerTapAction
                )
            )
        }
    }

    var activeTouches by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var railActive by remember { mutableStateOf(false) }
    var lastInteractionMs by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    var isDimmed by remember { mutableStateOf(false) }
    var pendingTimerVersion by remember { mutableLongStateOf(0L) }

    fun markActive() {
        lastInteractionMs = SystemClock.uptimeMillis()
        isDimmed = false
        keepScreenOn = true
    }

    fun performHaptics(cues: List<HapticCue>) {
        for (cue in cues) {
            when (cue) {
                HapticCue.TICK -> view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                HapticCue.LONG_PRESS -> view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                HapticCue.CLICK -> view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            }
        }
    }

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

    LaunchedEffect(pendingTimerVersion) {
        if (pendingTimerVersion == 0L) return@LaunchedEffect
        while (engine.isLongPressPending()) {
            delay(45L)
            val out = engine.onTimerTick(SystemClock.uptimeMillis())
            if (out.commands.isNotEmpty()) {
                onSendCommands(out.commands)
                performHaptics(out.haptics)
            }
        }
    }

    val chromeAlpha by animateFloatAsState(
        targetValue = if (stealthDimEnabled && isDimmed && micState != MicState.STREAMING) 0.16f else 1.0f,
        animationSpec = tween(durationMillis = 320),
        label = "phoneChromeAlpha"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AmoledBlack)
            .safeDrawingPadding()
            .onSizeChanged { padSize = it }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val now = SystemClock.uptimeMillis()
                            markActive()

                            val pressed = event.changes
                                .filter { it.pressed }
                                .map { TouchPoint(it.id.value, it.position.x, it.position.y) }
                            activeTouches = pressed.map { Offset(it.x, it.y) }

                            val out = engine.onPointerEvent(pressed, now)
                            if (out.commands.isNotEmpty()) {
                                onSendCommands(out.commands)
                                performHaptics(out.haptics)
                            }
                            if (engine.isLongPressPending()) {
                                pendingTimerVersion++
                            }
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
        ) {
            for (pt in activeTouches) {
                drawCircle(color = SkyCyan.copy(alpha = 0.14f), radius = 38.dp.toPx(), center = pt)
                drawCircle(color = SkyCyan.copy(alpha = 0.45f), radius = 6.dp.toPx(), center = pt)
            }
        }

        // One-handed right-edge thumb scroll rail (drag UP -> negative S -> scrollbar DOWN)
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight(0.76f)
                .width(24.dp)
                .alpha(if (railActive) 1f else chromeAlpha)
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = {
                            markActive()
                            railActive = true
                            engine.resetScrollRail()
                        },
                        onDragEnd = {
                            railActive = false
                            engine.resetScrollRail()
                        },
                        onDragCancel = {
                            railActive = false
                            engine.resetScrollRail()
                        },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            markActive()
                            val out = engine.onScrollRailDelta(dragAmount)
                            if (out.commands.isNotEmpty()) {
                                onSendCommands(out.commands)
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight(0.86f)
            ) {
                drawLine(
                    color = if (railActive) SkyCyan else BorderDark,
                    start = Offset(size.width * 0.5f, 0f),
                    end = Offset(size.width * 0.5f, size.height),
                    strokeWidth = if (railActive) 3.dp.toPx() else 2.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }

        // Bare top status dot (expands pill with profile & drawer button when tapped)
        TopStatusDotOrPill(
            connectionState = connectionState,
            micState = micState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 12.dp)
                .alpha(chromeAlpha),
            onDotTap = { markActive() },
            onStatusClick = {
                markActive()
                onOpenDevicePicker()
            },
            onDrawerClick = {
                markActive()
                onOpenQuickDrawer()
            }
        )

        // Individual floating classy bubbles (Keyboard · Mic · Video · R-Click)
        FloatingBubbleActions(
            connectionState = connectionState,
            micState = micState,
            micRmsLevel = micRmsLevel,
            chromeAlpha = chromeAlpha,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 18.dp),
            onMarkActive = { markActive() },
            onOpenKeyboard = {
                markActive()
                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onOpenKeyboard()
            },
            onOpenVideo = {
                markActive()
                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onOpenVideo()
            },
            onRightClick = {
                markActive()
                onSendCommands(listOf(WatchPadProtocol.clickRight()))
                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            },
            onStartMic = {
                onStartMic()
                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            },
            onStopMic = {
                onStopMic()
                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            },
            onNeedConnection = onOpenDevicePicker
        )
    }
}

@Composable
private fun FloatingBubbleActions(
    connectionState: ConnectionState,
    micState: MicState,
    micRmsLevel: Float,
    chromeAlpha: Float,
    modifier: Modifier = Modifier,
    onMarkActive: () -> Unit,
    onOpenKeyboard: () -> Unit,
    onOpenVideo: () -> Unit,
    onRightClick: () -> Unit,
    onStartMic: () -> Unit,
    onStopMic: () -> Unit,
    onNeedConnection: () -> Unit
) {
    val latestConnection by rememberUpdatedState(connectionState)
    val latestMicState by rememberUpdatedState(micState)
    val latestOnMarkActive by rememberUpdatedState(onMarkActive)
    val latestOnStartMic by rememberUpdatedState(onStartMic)
    val latestOnStopMic by rememberUpdatedState(onStopMic)
    val latestOnNeedConnection by rememberUpdatedState(onNeedConnection)

    val isLive = micState == MicState.STREAMING
    val isConnecting = micState == MicState.CONNECTING
    val bubbleBg = Color(0xD811161F)
    val bubbleBorder = Color(0xFF2B3648)

    Row(
        modifier = modifier
            .alpha(if (isLive || isConnecting) 1f else chromeAlpha),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 1. Keyboard bubble
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(bubbleBg)
                .border(0.8.dp, bubbleBorder, CircleShape)
                .clickable(onClick = onOpenKeyboard),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(16.dp)) {
                val w = size.width
                val h = size.height
                val s = 1.25.dp.toPx()
                val top = h * 0.20f
                val kh = h * 0.60f
                drawRoundRect(
                    color = TextPrimary.copy(alpha = 0.92f),
                    topLeft = Offset(0f, top),
                    size = Size(w, kh),
                    cornerRadius = CornerRadius(2.2.dp.toPx(), 2.2.dp.toPx()),
                    style = Stroke(width = s)
                )
                for (fx in floatArrayOf(0.26f, 0.5f, 0.74f)) {
                    drawCircle(TextPrimary.copy(alpha = 0.92f), 0.9.dp.toPx(), Offset(w * fx, top + kh * 0.36f))
                }
                drawLine(TextPrimary.copy(alpha = 0.92f), Offset(w * 0.28f, top + kh * 0.70f), Offset(w * 0.72f, top + kh * 0.70f), s, StrokeCap.Round)
            }
        }

        // 2. Smart Hybrid Mic bubble
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(
                    when {
                        isLive -> MicLiveSurface.copy(alpha = (0.80f + micRmsLevel * 0.20f).coerceIn(0.80f, 1f))
                        isConnecting -> Color(0xD82D220B)
                        else -> bubbleBg
                    }
                )
                .border(
                    0.8.dp,
                    when {
                        isLive -> MicLiveRed
                        isConnecting -> StandbyAmber
                        else -> bubbleBorder
                    },
                    CircleShape
                )
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        latestOnMarkActive()
                        if (latestConnection !is ConnectionState.Connected) {
                            waitForUpOrCancellation()
                            latestOnNeedConnection()
                            return@awaitEachGesture
                        }
                        val downMs = SystemClock.uptimeMillis()
                        val wasStreaming = latestMicState == MicState.STREAMING || latestMicState == MicState.CONNECTING
                        if (!wasStreaming) latestOnStartMic()
                        val up = waitForUpOrCancellation()
                        val heldMs = SystemClock.uptimeMillis() - downMs
                        if (up == null) {
                            if (!wasStreaming) latestOnStopMic()
                        } else if (heldMs < 300L) {
                            if (wasStreaming) latestOnStopMic()
                        } else {
                            latestOnStopMic()
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            DrawMicIcon(
                color = when {
                    isLive -> MicLiveRed
                    isConnecting -> StandbyAmber
                    else -> TextPrimary.copy(alpha = 0.92f)
                },
                modifier = Modifier.size(15.dp)
            )
        }

        // 3. Video Controller bubble
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(bubbleBg)
                .border(0.8.dp, bubbleBorder, CircleShape)
                .clickable(onClick = onOpenVideo),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(11.dp)) {
                val tri = Path().apply {
                    moveTo(size.width * 0.24f, size.height * 0.12f)
                    lineTo(size.width * 0.88f, size.height * 0.50f)
                    lineTo(size.width * 0.24f, size.height * 0.88f)
                    close()
                }
                drawPath(tri, SkyCyan)
            }
        }

        // 4. Right-Click bubble
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(bubbleBg)
                .border(0.8.dp, bubbleBorder, CircleShape)
                .clickable(onClick = onRightClick),
            contentAlignment = Alignment.Center
        ) {
            Text(text = "R", color = TextPrimary.copy(alpha = 0.92f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
internal fun DrawMicIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = 1.5.dp.toPx()
        val capW = w * 0.42f
        val capH = h * 0.48f
        drawRoundRect(
            color = color,
            topLeft = Offset((w - capW) * 0.5f, h * 0.06f),
            size = Size(capW, capH),
            cornerRadius = CornerRadius(capW * 0.5f, capW * 0.5f)
        )
        val arcW = w * 0.72f
        val arcH = h * 0.46f
        val arcTop = h * 0.20f
        drawArc(
            color = color,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset((w - arcW) * 0.5f, arcTop),
            size = Size(arcW, arcH),
            style = Stroke(width = s, cap = StrokeCap.Round)
        )
        val stemTop = arcTop + arcH
        val baseY = h * 0.90f
        drawLine(color, Offset(w * 0.5f, stemTop), Offset(w * 0.5f, baseY), s, StrokeCap.Round)
        drawLine(color, Offset(w * 0.28f, baseY), Offset(w * 0.72f, baseY), s, StrokeCap.Round)
    }
}

@Composable
private fun TopStatusDotOrPill(
    connectionState: ConnectionState,
    micState: MicState,
    modifier: Modifier = Modifier,
    onDotTap: () -> Unit,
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
        Box(
            modifier = modifier
                .clip(CircleShape)
                .clickable {
                    onDotTap()
                    pillExpanded = true
                }
                .padding(horizontal = 14.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
        }
    } else {
        Row(
            modifier = modifier
                .clip(RoundedCornerShape(50))
                .background(SurfaceDark)
                .border(1.dp, BorderDark, RoundedCornerShape(50))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable {
                        pillExpanded = false
                        onStatusClick()
                    }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(dotColor))
                val label = when (connectionState) {
                    is ConnectionState.Connected -> connectionState.activeProfile
                    is ConnectionState.Connecting -> "CONN"
                    is ConnectionState.Error -> "RETRY"
                    ConnectionState.Disconnected -> "PAIR"
                }
                Text(text = label, color = if (isConnected) SkyCyan else StandbyAmber, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF1E293B))
                    .clickable {
                        pillExpanded = false
                        onDrawerClick()
                    }
                    .padding(horizontal = 9.dp, vertical = 2.dp)
            ) {
                Text(text = "⇄", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
