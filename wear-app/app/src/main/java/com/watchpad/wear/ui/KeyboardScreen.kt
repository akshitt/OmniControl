package com.watchpad.wear.ui

import android.app.Activity
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
import com.watchpad.wear.bluetooth.ConnectionState
import com.watchpad.wear.bluetooth.MicState
import com.watchpad.wear.keyboard.ConvexDomeLayout
import com.watchpad.wear.keyboard.DomeKey
import com.watchpad.wear.keyboard.DomeKeyKind
import com.watchpad.wear.keyboard.KeyPoint
import com.watchpad.wear.keyboard.SwipeWordMatcher
import com.watchpad.wear.protocol.EdgeFlickAction
import com.watchpad.wear.protocol.WatchPadProtocol
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.min

private enum class ShiftMode {
    OFF,
    ONCE,
    CAPS;

    fun next(): ShiftMode = when (this) {
        OFF -> ONCE
        ONCE -> CAPS
        CAPS -> OFF
    }
}

private val KeyBgNormal = Color(0xFF141820)
private val KeyBgActive = Color(0xFF0C2A3B)
private val KeyBgMicLive = Color(0xFF3A1219)
private val KeyBorderNormal = Color(0xFF283346)
private val KeyBorderAccent = Color(0xFF38BDF8)
private val KeyMicRed = Color(0xFFEF4444)
private val KeyMicAmber = Color(0xFFF59E0B)
private val KeyTextPrimary = Color(0xFFF1F5F9)
private val KeyTextAccent = Color(0xFF38BDF8)

@Composable
fun KeyboardScreen(
    connectionState: ConnectionState,
    micState: MicState,
    micRmsLevel: Float,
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
    val latestSendCommands by rememberUpdatedState(onSendCommands)
    val latestStartMic by rememberUpdatedState(onStartMic)
    val latestStopMic by rememberUpdatedState(onStopMic)
    val latestOpenPicker by rememberUpdatedState(onOpenDevicePicker)
    val latestBack by rememberUpdatedState(onBackToTrackpad)

    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val wordMatcher = remember {
        val words = runCatching {
            context.assets.open("words_en.txt").bufferedReader().useLines { lines ->
                lines.map { it.trim() }.filter { it.isNotEmpty() }.toList()
            }
        }.getOrDefault(emptyList())
        SwipeWordMatcher(words)
    }

    var canvasSize by remember { mutableStateOf(IntSize(450, 450)) }
    val domeKeys = remember(canvasSize) {
        if (canvasSize.width > 0 && canvasSize.height > 0) {
            ConvexDomeLayout.buildKeys(canvasSize.width.toFloat(), canvasSize.height.toFloat())
        } else {
            emptyList()
        }
    }
    val letterCenters = remember(domeKeys) {
        domeKeys.mapNotNull { key ->
            val ch = key.letter?.lowercaseChar()
            if (ch != null) ch to key.center else null
        }.toMap()
    }
    val avgKeyRadiusPx = remember(domeKeys) {
        val letterDims = domeKeys.filter { it.kind == DomeKeyKind.LETTER }
            .map { min(it.inscribedWidth, it.inscribedHeight) * 0.5f }
        if (letterDims.isEmpty()) 20f else letterDims.average().toFloat()
    }

    var shiftMode by remember { mutableStateOf(ShiftMode.OFF) }
    var activeSwipePoints by remember { mutableStateOf<List<KeyPoint>>(emptyList()) }
    var highlightedKeyIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val repeatScope = rememberCoroutineScope()

    val swipeThresholdPx = with(density) { 15.dp.toPx() }
    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { canvasSize = it }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(domeKeys, avgKeyRadiusPx) {
                    if (domeKeys.isEmpty()) return@pointerInput

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()

                        val downMs = SystemClock.uptimeMillis()
                        val startPt = KeyPoint(down.position.x, down.position.y)
                        val downKey = ConvexDomeLayout.hitTest(domeKeys, startPt.x, startPt.y)
                        val stroke = mutableListOf(startPt)
                        val touchedIds = mutableSetOf<String>()
                        if (downKey != null) {
                            touchedIds.add(downKey.id)
                        }

                        activeSwipePoints = stroke.toList()
                        highlightedKeyIds = touchedIds.toSet()

                        // Smart Hybrid Mic on bottom-left rim
                        var wasMicStreamingOnDown = false
                        if (downKey?.kind == DomeKeyKind.MIC) {
                            if (latestConnection is ConnectionState.Connected) {
                                wasMicStreamingOnDown = latestMicState == MicState.STREAMING ||
                                    latestMicState == MicState.CONNECTING
                                if (!wasMicStreamingOnDown) {
                                    latestStartMic()
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                }
                            }
                        }

                        // Android-style long-press repeat delete on Backspace
                        var deleteRepeatJob: Job? = null
                        if (downKey?.kind == DomeKeyKind.BACKSPACE) {
                            latestSendCommands(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.BACKSPACE)))
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            deleteRepeatJob = repeatScope.launch {
                                delay(360L)
                                while (isActive) {
                                    latestSendCommands(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.BACKSPACE)))
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    delay(70L)
                                }
                            }
                        }

                        var pathLength = 0f
                        var lastPt = startPt
                        var cancelled = false
                        val startedNearLetters = downKey?.kind == DomeKeyKind.LETTER ||
                            (downKey == null && letterCenters.values.any {
                                hypot(startPt.x - it.x, startPt.y - it.y) <= avgKeyRadiusPx * 1.9f
                            })

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                    ?: event.changes.firstOrNull()
                                    ?: break

                                if (change.isConsumed) {
                                    cancelled = true
                                    break
                                }

                                if (!change.pressed) {
                                    change.consume()
                                    break
                                }

                                val curPt = KeyPoint(change.position.x, change.position.y)
                                val seg = hypot(curPt.x - lastPt.x, curPt.y - lastPt.y)
                                if (seg >= 2.0f) {
                                    pathLength += seg
                                    lastPt = curPt
                                    stroke.add(curPt)

                                    if (startedNearLetters) {
                                        val hovered = ConvexDomeLayout.hitTest(domeKeys, curPt.x, curPt.y)
                                        if (hovered != null && hovered.kind == DomeKeyKind.LETTER) {
                                            touchedIds.add(hovered.id)
                                        }
                                        activeSwipePoints = stroke.toList()
                                        highlightedKeyIds = touchedIds.toSet()
                                    }
                                }
                                change.consume()
                            }
                        } finally {
                            deleteRepeatJob?.cancel()
                            activeSwipePoints = emptyList()
                            highlightedKeyIds = emptySet()
                        }

                        // Handle Smart Hybrid Mic release / cancel
                        if (downKey?.kind == DomeKeyKind.MIC) {
                            if (latestConnection !is ConnectionState.Connected) {
                                if (!cancelled) latestOpenPicker()
                                return@awaitEachGesture
                            }
                            val heldMs = SystemClock.uptimeMillis() - downMs
                            if (cancelled) {
                                if (!wasMicStreamingOnDown) latestStopMic()
                            } else if (heldMs < 300L) {
                                if (wasMicStreamingOnDown) {
                                    latestStopMic()
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                }
                            } else {
                                latestStopMic()
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            }
                            return@awaitEachGesture
                        }

                        if (cancelled || downKey?.kind == DomeKeyKind.BACKSPACE) {
                            return@awaitEachGesture
                        }

                        if (startedNearLetters && pathLength >= swipeThresholdPx) {
                            val decoded = wordMatcher.decode(stroke, letterCenters, avgKeyRadiusPx)
                            if (!decoded.isNullOrEmpty()) {
                                val cased = when (shiftMode) {
                                    ShiftMode.OFF -> decoded
                                    ShiftMode.ONCE -> decoded.replaceFirstChar {
                                        if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString()
                                    }
                                    ShiftMode.CAPS -> decoded.uppercase(Locale.US)
                                }
                                latestSendCommands(listOf(WatchPadProtocol.text("$cased ")))
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                if (shiftMode == ShiftMode.ONCE) {
                                    shiftMode = ShiftMode.OFF
                                }
                            }
                        } else {
                            val tapKey = downKey ?: ConvexDomeLayout.hitTest(domeKeys, lastPt.x, lastPt.y)
                            if (tapKey != null) {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                when (tapKey.kind) {
                                    DomeKeyKind.BACK -> latestBack()
                                    DomeKeyKind.MIC -> Unit
                                    DomeKeyKind.SHIFT -> shiftMode = shiftMode.next()
                                    DomeKeyKind.BACKSPACE -> latestSendCommands(
                                        listOf(WatchPadProtocol.keyAction(EdgeFlickAction.BACKSPACE))
                                    )
                                    DomeKeyKind.SPACE -> latestSendCommands(
                                        listOf(WatchPadProtocol.text(" "))
                                    )
                                    DomeKeyKind.ENTER -> latestSendCommands(
                                        listOf(WatchPadProtocol.keyAction(EdgeFlickAction.ENTER))
                                    )
                                    DomeKeyKind.LETTER -> {
                                        val ch = tapKey.letter ?: return@awaitEachGesture
                                        val outChar = if (shiftMode == ShiftMode.OFF) {
                                            ch.lowercaseChar()
                                        } else {
                                            ch.uppercaseChar()
                                        }
                                        latestSendCommands(listOf(WatchPadProtocol.text(outChar.toString())))
                                        if (shiftMode == ShiftMode.ONCE) {
                                            shiftMode = ShiftMode.OFF
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
        ) {
            val maxTextPx = 15.dp.toPx()

            for (key in domeKeys) {
                val isHighlighted = key.id in highlightedKeyIds

                // Minimal sweeping curved-left arrow following the watch rim (single Back icon, no box)
                if (key.kind == DomeKeyKind.BACK) {
                    val arrowColor = if (isHighlighted) KeyTextAccent else Color(0xFF94A3B8)
                    val arrowStroke = (if (isHighlighted) 2.2f else 1.7f).dp.toPx()
                    val aw = key.inscribedWidth * 0.72f
                    val ah = key.inscribedHeight * 0.66f
                    drawMinimalSweepBackArrow(
                        left = key.center.x - aw * 0.5f,
                        top = key.center.y - ah * 0.5f,
                        width = aw,
                        height = ah,
                        color = arrowColor,
                        strokeWidthPx = arrowStroke
                    )
                    continue
                }

                // Bottom-left Mic button along the slim curved bottom rim
                if (key.kind == DomeKeyKind.MIC) {
                    val isLive = micState == MicState.STREAMING
                    val isConnecting = micState == MicState.CONNECTING
                    val micColor = when {
                        isLive -> KeyMicRed
                        isConnecting -> KeyMicAmber
                        micState == MicState.ERROR -> Color(0xFFFCA5A5)
                        isHighlighted -> KeyTextAccent
                        else -> Color(0xFFCBD5E1)
                    }
                    if (isLive || isHighlighted) {
                        drawCircle(
                            color = if (isLive) {
                                KeyBgMicLive.copy(alpha = (0.7f + micRmsLevel * 0.3f).coerceIn(0.7f, 1f))
                            } else {
                                KeyBgActive
                            },
                            radius = min(key.inscribedWidth, key.inscribedHeight) * 0.56f,
                            center = Offset(key.center.x, key.center.y)
                        )
                    }

                    val iconSz = min(key.inscribedWidth, key.inscribedHeight) * 0.62f
                    val left = key.center.x - iconSz * 0.5f
                    val top = key.center.y - iconSz * 0.5f
                    val stroke = 1.4.dp.toPx()

                    val capW = iconSz * 0.40f
                    val capH = iconSz * 0.46f
                    drawRoundRect(
                        color = micColor,
                        topLeft = Offset(key.center.x - capW * 0.5f, top + iconSz * 0.06f),
                        size = Size(capW, capH),
                        cornerRadius = CornerRadius(capW * 0.5f, capW * 0.5f)
                    )
                    val arcW = iconSz * 0.72f
                    val arcH = iconSz * 0.46f
                    val arcTop = top + iconSz * 0.20f
                    drawArc(
                        color = micColor,
                        startAngle = 0f,
                        sweepAngle = 180f,
                        useCenter = false,
                        topLeft = Offset(key.center.x - arcW * 0.5f, arcTop),
                        size = Size(arcW, arcH),
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )
                    val stemTop = arcTop + arcH
                    val baseY = top + iconSz * 0.88f
                    drawLine(
                        color = micColor,
                        start = Offset(key.center.x, stemTop),
                        end = Offset(key.center.x, baseY),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = micColor,
                        start = Offset(left + iconSz * 0.28f, baseY),
                        end = Offset(left + iconSz * 0.72f, baseY),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round
                    )
                    continue
                }

                val isShiftActive = key.kind == DomeKeyKind.SHIFT && shiftMode != ShiftMode.OFF
                val fillColor = when {
                    isHighlighted -> KeyBgActive
                    key.kind == DomeKeyKind.SHIFT && shiftMode == ShiftMode.CAPS -> KeyBgActive
                    else -> KeyBgNormal
                }
                val strokeColor = if (isHighlighted || isShiftActive) KeyBorderAccent else KeyBorderNormal
                val strokeWidthPx = if (isHighlighted || isShiftActive) 1.6.dp.toPx() else 1.dp.toPx()

                val keyPath = buildRoundedDomeKeyPath(key, roundFrac = 0.24f)
                drawPath(path = keyPath, color = fillColor)
                drawPath(
                    path = keyPath,
                    color = strokeColor,
                    style = Stroke(width = strokeWidthPx, join = StrokeJoin.Round)
                )

                val displayLabel = when (key.kind) {
                    DomeKeyKind.LETTER -> if (shiftMode == ShiftMode.OFF) {
                        key.label.lowercase(Locale.US)
                    } else {
                        key.label.uppercase(Locale.US)
                    }
                    DomeKeyKind.SHIFT -> if (shiftMode == ShiftMode.CAPS) "⇪" else "⇧"
                    else -> key.label
                }

                // Strictly fit text inside the key's inscribed boundary
                val safeW = key.inscribedWidth * 0.72f
                val safeH = key.inscribedHeight * 0.50f
                var fontSizePx = min(maxTextPx, safeH)
                labelPaint.textSize = fontSizePx
                val measuredW = labelPaint.measureText(displayLabel)
                if (measuredW > safeW && measuredW > 0f) {
                    fontSizePx *= (safeW / measuredW)
                    labelPaint.textSize = fontSizePx
                }

                labelPaint.color = if (isHighlighted || isShiftActive) {
                    KeyTextAccent.toArgb()
                } else {
                    KeyTextPrimary.toArgb()
                }

                val fm = labelPaint.fontMetrics
                val baselineY = key.center.y - (fm.ascent + fm.descent) * 0.5f
                drawContext.canvas.nativeCanvas.drawText(
                    displayLabel,
                    key.center.x,
                    baselineY,
                    labelPaint
                )
            }

            // Glowing cyan swipe-to-type trail
            if (activeSwipePoints.size >= 2) {
                val trailPath = Path().apply {
                    moveTo(activeSwipePoints[0].x, activeSwipePoints[0].y)
                    for (i in 1 until activeSwipePoints.size) {
                        lineTo(activeSwipePoints[i].x, activeSwipePoints[i].y)
                    }
                }
                drawPath(
                    path = trailPath,
                    color = KeyBorderAccent.copy(alpha = 0.28f),
                    style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawPath(
                    path = trailPath,
                    color = KeyBorderAccent.copy(alpha = 0.92f),
                    style = Stroke(width = 2.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }
    }
}

private fun buildRoundedDomeKeyPath(key: DomeKey, roundFrac: Float): Path {
    val c0 = key.corners[0]
    val c1 = key.corners[1]
    val c2 = key.corners[2]
    val c3 = key.corners[3]

    fun lerp(a: KeyPoint, b: KeyPoint, t: Float): Offset =
        Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)

    val pTLIn = lerp(c0, c3, roundFrac)
    val pTLOut = lerp(c0, c1, roundFrac)
    val pTRIn = lerp(c1, c0, roundFrac)
    val pTROut = lerp(c1, c2, roundFrac)
    val pBRIn = lerp(c2, c1, roundFrac)
    val pBROut = lerp(c2, c3, roundFrac)
    val pBLIn = lerp(c3, c2, roundFrac)
    val pBLOut = lerp(c3, c0, roundFrac)

    return Path().apply {
        moveTo(pTLOut.x, pTLOut.y)
        quadraticTo(key.topMid.x, key.topMid.y, pTRIn.x, pTRIn.y)
        quadraticTo(c1.x, c1.y, pTROut.x, pTROut.y)
        quadraticTo(key.rightMid.x, key.rightMid.y, pBRIn.x, pBRIn.y)
        quadraticTo(c2.x, c2.y, pBROut.x, pBROut.y)
        quadraticTo(key.botMid.x, key.botMid.y, pBLIn.x, pBLIn.y)
        quadraticTo(c3.x, c3.y, pBLOut.x, pBLOut.y)
        quadraticTo(key.leftMid.x, key.leftMid.y, pTLIn.x, pTLIn.y)
        quadraticTo(c0.x, c0.y, pTLOut.x, pTLOut.y)
        close()
    }
}
