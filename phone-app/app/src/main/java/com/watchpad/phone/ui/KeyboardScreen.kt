package com.watchpad.phone.ui

import android.app.Activity
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.watchpad.phone.bluetooth.ConnectionState
import com.watchpad.phone.bluetooth.MicState
import com.watchpad.phone.gesture.HapticCue
import com.watchpad.phone.gesture.PhoneGestureConfig
import com.watchpad.phone.gesture.PhoneTrackpadEngine
import com.watchpad.phone.gesture.TouchPoint
import com.watchpad.phone.keyboard.KeyPoint
import com.watchpad.phone.keyboard.PhoneKeyKind
import com.watchpad.phone.keyboard.PhoneKeyboardLayout
import com.watchpad.phone.keyboard.SwipeWordMatcher
import com.watchpad.phone.protocol.EdgeFlickAction
import com.watchpad.phone.protocol.Sensitivity
import com.watchpad.phone.protocol.TwoFingerTapAction
import com.watchpad.phone.protocol.WatchPadProtocol
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.min

private enum class ShiftMode {
    OFF, ONCE, CAPS;
    fun next(): ShiftMode = when (this) {
        OFF -> ONCE
        ONCE -> CAPS
        CAPS -> OFF
    }
}

@Composable
fun KeyboardScreen(
    connectionState: ConnectionState,
    micState: MicState,
    micRmsLevel: Float,
    sensitivity: Sensitivity,
    twoFingerTapAction: TwoFingerTapAction,
    onSendCommands: (List<String>) -> Unit,
    onStartMic: () -> Unit,
    onStopMic: () -> Unit,
    onOpenDevicePicker: () -> Unit,
    onBackToTrackpad: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current

    val latestConnection by rememberUpdatedState(connectionState)
    val latestMicState by rememberUpdatedState(micState)
    val latestSend by rememberUpdatedState(onSendCommands)
    val latestStartMic by rememberUpdatedState(onStartMic)
    val latestStopMic by rememberUpdatedState(onStopMic)
    val latestOpenPicker by rememberUpdatedState(onOpenDevicePicker)

    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    val wordMatcher = remember {
        val words = runCatching {
            context.assets.open("words_en.txt").bufferedReader().useLines { lines ->
                lines.map { it.trim() }.filter { it.isNotEmpty() }.toList()
            }
        }.getOrDefault(emptyList())
        SwipeWordMatcher(words)
    }

    // Upper live mini-trackpad state
    var padSize by remember { mutableStateOf(IntSize(1080, 900)) }
    val miniEngine = remember {
        PhoneTrackpadEngine(
            PhoneGestureConfig(1080f, 900f, leftEdgeGuardPx = 0f, touchSlopPx = 10f, sensitivity = sensitivity, twoFingerTapAction = twoFingerTapAction)
        )
    }
    var pendingTimerVersion by remember { mutableLongStateOf(0L) }
    var miniTouches by remember { mutableStateOf<List<Offset>>(emptyList()) }

    LaunchedEffect(padSize, sensitivity, twoFingerTapAction) {
        miniEngine.updateConfig(
            PhoneGestureConfig(
                screenWidthPx = padSize.width.toFloat().coerceAtLeast(1f),
                screenHeightPx = padSize.height.toFloat().coerceAtLeast(1f),
                leftEdgeGuardPx = 0f,
                touchSlopPx = with(density) { 5.dp.toPx() },
                sensitivity = sensitivity,
                twoFingerTapAction = twoFingerTapAction
            )
        )
    }
    LaunchedEffect(pendingTimerVersion) {
        if (pendingTimerVersion == 0L) return@LaunchedEffect
        while (miniEngine.isLongPressPending()) {
            delay(45L)
            val out = miniEngine.onTimerTick(SystemClock.uptimeMillis())
            if (out.commands.isNotEmpty()) {
                latestSend(out.commands)
                view.performHapticFeedback(
                    if (out.haptics.contains(HapticCue.LONG_PRESS)) HapticFeedbackConstants.LONG_PRESS else HapticFeedbackConstants.VIRTUAL_KEY
                )
            }
        }
    }

    // Keyboard state
    var kbdSize by remember { mutableStateOf(IntSize(1080, 720)) }
    val sidePadPx = with(density) { 6.dp.toPx() }
    val gapPx = with(density) { 6.dp.toPx() }
    val cornerPx = with(density) { 10.dp.toPx() }
    val swipeThresholdPx = with(density) { 20.dp.toPx() }

    val keys = remember(kbdSize, sidePadPx, gapPx) {
        PhoneKeyboardLayout.buildKeys(kbdSize.width.toFloat(), kbdSize.height.toFloat(), sidePadPx, gapPx)
    }
    val letterCenters = remember(keys) {
        keys.mapNotNull { k -> k.letter?.lowercaseChar()?.let { it to k.center } }.toMap()
    }
    val avgKeyRadiusPx = remember(keys) {
        val list = keys.filter { it.kind == PhoneKeyKind.LETTER }.map { min(it.width, it.height) * 0.5f }
        if (list.isEmpty()) 36f else list.average().toFloat()
    }

    var shiftMode by remember { mutableStateOf(ShiftMode.OFF) }
    var swipePoints by remember { mutableStateOf<List<KeyPoint>>(emptyList()) }
    var highlightedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val repeatScope = rememberCoroutineScope()
    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AmoledBlack)
            .safeDrawingPadding()
    ) {
        // Upper live mini-trackpad so you can point + type/dictate together
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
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
                                val pressed = event.changes.filter { it.pressed }
                                    .map { TouchPoint(it.id.value, it.position.x, it.position.y) }
                                miniTouches = pressed.map { Offset(it.x, it.y) }
                                val out = miniEngine.onPointerEvent(pressed, now)
                                if (out.commands.isNotEmpty()) {
                                    latestSend(out.commands)
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                }
                                if (miniEngine.isLongPressPending()) pendingTimerVersion++
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
            ) {
                for (pt in miniTouches) {
                    drawCircle(SkyCyan.copy(alpha = 0.14f), 32.dp.toPx(), pt)
                    drawCircle(SkyCyan.copy(alpha = 0.42f), 5.dp.toPx(), pt)
                }
                // Subtle divider separating mini-trackpad from keyboard zone
                drawLine(BorderDark, Offset(24.dp.toPx(), size.height - 1f), Offset(size.width - 24.dp.toPx(), size.height - 1f), 1.dp.toPx())
            }
        }

        // Full-width flat ergonomic swipe QWERTY keyboard
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(274.dp)
                .padding(top = 8.dp, bottom = 4.dp)
                .onSizeChanged { kbdSize = it }
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(keys, avgKeyRadiusPx) {
                        if (keys.isEmpty()) return@pointerInput
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()

                            val startPt = KeyPoint(down.position.x, down.position.y)
                            val downKey = PhoneKeyboardLayout.hitTest(keys, startPt.x, startPt.y)
                            val stroke = mutableListOf(startPt)
                            val touched = mutableSetOf<String>()
                            if (downKey != null) touched.add(downKey.id)
                            swipePoints = stroke.toList()
                            highlightedIds = touched.toSet()

                            var deleteJob: Job? = null
                            if (downKey?.kind == PhoneKeyKind.BACKSPACE) {
                                latestSend(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.BACKSPACE)))
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                deleteJob = repeatScope.launch {
                                    delay(360L)
                                    while (isActive) {
                                        latestSend(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.BACKSPACE)))
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        delay(70L)
                                    }
                                }
                            }

                            var pathLen = 0f
                            var lastPt = startPt
                            var cancelled = false
                            val startedNearLetters = downKey?.kind == PhoneKeyKind.LETTER

                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                        ?: event.changes.firstOrNull() ?: break
                                    if (change.isConsumed) {
                                        cancelled = true
                                        break
                                    }
                                    if (!change.pressed) {
                                        change.consume()
                                        break
                                    }
                                    val cur = KeyPoint(change.position.x, change.position.y)
                                    val seg = hypot(cur.x - lastPt.x, cur.y - lastPt.y)
                                    if (seg >= 2.5f) {
                                        pathLen += seg
                                        lastPt = cur
                                        stroke.add(cur)
                                        if (startedNearLetters) {
                                            val h = PhoneKeyboardLayout.hitTest(keys, cur.x, cur.y)
                                            if (h != null && h.kind == PhoneKeyKind.LETTER) touched.add(h.id)
                                            swipePoints = stroke.toList()
                                            highlightedIds = touched.toSet()
                                        }
                                    }
                                    change.consume()
                                }
                            } finally {
                                deleteJob?.cancel()
                                swipePoints = emptyList()
                                highlightedIds = emptySet()
                            }

                            if (cancelled || downKey?.kind == PhoneKeyKind.BACKSPACE) return@awaitEachGesture

                            if (startedNearLetters && pathLen >= swipeThresholdPx) {
                                val decoded = wordMatcher.decode(stroke, letterCenters, avgKeyRadiusPx)
                                if (!decoded.isNullOrEmpty()) {
                                    val cased = when (shiftMode) {
                                        ShiftMode.OFF -> decoded
                                        ShiftMode.ONCE -> decoded.replaceFirstChar {
                                            if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString()
                                        }
                                        ShiftMode.CAPS -> decoded.uppercase(Locale.US)
                                    }
                                    latestSend(listOf(WatchPadProtocol.text("$cased ")))
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    if (shiftMode == ShiftMode.ONCE) shiftMode = ShiftMode.OFF
                                }
                            } else {
                                val tapKey = downKey ?: PhoneKeyboardLayout.hitTest(keys, lastPt.x, lastPt.y)
                                if (tapKey != null) {
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    when (tapKey.kind) {
                                        PhoneKeyKind.SHIFT -> shiftMode = shiftMode.next()
                                        PhoneKeyKind.BACKSPACE -> latestSend(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.BACKSPACE)))
                                        PhoneKeyKind.SPACE -> latestSend(listOf(WatchPadProtocol.text(" ")))
                                        PhoneKeyKind.ENTER -> latestSend(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.ENTER)))
                                        PhoneKeyKind.LETTER -> {
                                            val ch = tapKey.letter ?: return@awaitEachGesture
                                            val out = if (shiftMode == ShiftMode.OFF) ch.lowercaseChar() else ch.uppercaseChar()
                                            latestSend(listOf(WatchPadProtocol.text(out.toString())))
                                            if (shiftMode == ShiftMode.ONCE) shiftMode = ShiftMode.OFF
                                        }
                                    }
                                }
                            }
                        }
                    }
            ) {
                for (k in keys) {
                    val active = k.id in highlightedIds
                    val shiftActive = k.kind == PhoneKeyKind.SHIFT && shiftMode != ShiftMode.OFF
                    val fill = if (active || (k.kind == PhoneKeyKind.SHIFT && shiftMode == ShiftMode.CAPS)) Color(0xFF0C2A3B) else SurfaceDark
                    val stroke = if (active || shiftActive) SkyCyan else BorderDark

                    drawRoundRect(
                        color = fill,
                        topLeft = Offset(k.left, k.top),
                        size = Size(k.width, k.height),
                        cornerRadius = CornerRadius(cornerPx, cornerPx)
                    )
                    drawRoundRect(
                        color = stroke,
                        topLeft = Offset(k.left, k.top),
                        size = Size(k.width, k.height),
                        cornerRadius = CornerRadius(cornerPx, cornerPx),
                        style = Stroke(width = if (active || shiftActive) 1.6.dp.toPx() else 1.dp.toPx())
                    )

                    val lbl = when (k.kind) {
                        PhoneKeyKind.LETTER -> if (shiftMode == ShiftMode.OFF) k.label.lowercase(Locale.US) else k.label.uppercase(Locale.US)
                        PhoneKeyKind.SHIFT -> if (shiftMode == ShiftMode.CAPS) "⇪" else "⇧"
                        else -> k.label
                    }
                    labelPaint.textSize = if (k.kind == PhoneKeyKind.SPACE) 15.dp.toPx() else min(20.dp.toPx(), k.height * 0.44f)
                    labelPaint.color = (if (active || shiftActive) SkyCyan else TextPrimary).toArgb()
                    val fm = labelPaint.fontMetrics
                    drawContext.canvas.nativeCanvas.drawText(
                        lbl,
                        k.center.x,
                        k.center.y - (fm.ascent + fm.descent) * 0.5f,
                        labelPaint
                    )
                }

                if (swipePoints.size >= 2) {
                    val path = Path().apply {
                        moveTo(swipePoints[0].x, swipePoints[0].y)
                        for (i in 1 until swipePoints.size) lineTo(swipePoints[i].x, swipePoints[i].y)
                    }
                    drawPath(path, SkyCyan.copy(alpha = 0.25f), style = Stroke(8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    drawPath(path, SkyCyan.copy(alpha = 0.92f), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }

        // Slim bottom bar: Mic (Smart Hybrid) on bottom-left, sweeping curved Back arrow on bottom-right
        val isLive = micState == MicState.STREAMING
        val isConnecting = micState == MicState.CONNECTING
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .background(DockBg)
                .padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp, 36.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        when {
                            isLive -> MicLiveSurface.copy(alpha = (0.75f + micRmsLevel * 0.25f).coerceIn(0.75f, 1f))
                            isConnecting -> Color(0xFF2D220B)
                            else -> Color.Transparent
                        }
                    )
                    .border(
                        width = if (isLive || isConnecting) 1.dp else 0.dp,
                        color = if (isLive) MicLiveRed else if (isConnecting) StandbyAmber else Color.Transparent,
                        shape = RoundedCornerShape(50)
                    )
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            if (latestConnection !is ConnectionState.Connected) {
                                waitForUpOrCancellation()
                                latestOpenPicker()
                                return@awaitEachGesture
                            }
                            val downMs = SystemClock.uptimeMillis()
                            val wasStreaming = latestMicState == MicState.STREAMING || latestMicState == MicState.CONNECTING
                            if (!wasStreaming) {
                                latestStartMic()
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            }
                            val up = waitForUpOrCancellation()
                            val heldMs = SystemClock.uptimeMillis() - downMs
                            if (up == null) {
                                if (!wasStreaming) latestStopMic()
                            } else if (heldMs < 300L) {
                                if (wasStreaming) {
                                    latestStopMic()
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                }
                            } else {
                                latestStopMic()
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                DrawMicIcon(
                    color = when {
                        isLive -> MicLiveRed
                        isConnecting -> StandbyAmber
                        else -> TextPrimary
                    },
                    modifier = Modifier.size(18.dp)
                )
            }

            Box(
                modifier = Modifier
                    .width(74.dp)
                    .height(34.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        onBackToTrackpad()
                    },
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawMinimalSweepBackArrow(
                        left = size.width * 0.10f,
                        top = size.height * 0.16f,
                        width = size.width * 0.80f,
                        height = size.height * 0.68f,
                        color = TextMuted,
                        strokeWidthPx = 2.dp.toPx()
                    )
                }
            }
        }
    }
}
