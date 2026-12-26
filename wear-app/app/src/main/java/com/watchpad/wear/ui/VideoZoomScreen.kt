package com.watchpad.wear.ui

import android.app.Activity
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Text
import com.watchpad.wear.protocol.EdgeFlickAction
import com.watchpad.wear.protocol.WatchPadProtocol
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val ZOOM_MIN = 1.0f
private const val ZOOM_MAX = 1.75f
private const val ZOOM_SPAN = ZOOM_MAX - ZOOM_MIN
private const val ZOOM_STEP = 0.05f
private const val EMIT_THROTTLE_MS = 60L

private val ZoomCyan = Color(0xFF38BDF8)
private val ZoomCyanFill = Color(0xFF0C2A3B)
private val ZoomBoxBg = Color(0xFF070B12)
private val ZoomTrackBg = Color(0xFF1E293B)
private val ZoomText = Color(0xFFF1F5F9)
private val ZoomMuted = Color(0xFF94A3B8)

@Composable
fun VideoZoomScreen(
    initialZoomFactor: Float,
    onZoomFactorChanged: (Float) -> Unit,
    onSendCommands: (List<String>) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val focusRequester = remember { FocusRequester() }
    val latestSend by rememberUpdatedState(onSendCommands)
    val latestZoomChanged by rememberUpdatedState(onZoomFactorChanged)

    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    var zoomFactor by remember { mutableFloatStateOf(initialZoomFactor.coerceIn(ZOOM_MIN, ZOOM_MAX)) }
    var isCropFill by remember { mutableStateOf(false) }
    var canvasSize by remember { mutableStateOf(IntSize(450, 450)) }
    var sliderWidthPx by remember { mutableFloatStateOf(1f) }
    var lastEmittedZoom by remember { mutableFloatStateOf(zoomFactor) }
    var lastEmitTimeMs by remember { mutableLongStateOf(0L) }
    var lastHapticStep by remember { mutableFloatStateOf((zoomFactor / ZOOM_STEP).roundToInt() * ZOOM_STEP) }

    fun applyZoom(nextRaw: Float, forceEmit: Boolean = false) {
        val clamped = nextRaw.coerceIn(ZOOM_MIN, ZOOM_MAX)
        val wasCrop = isCropFill
        isCropFill = false
        zoomFactor = clamped
        latestZoomChanged(clamped)

        val quantized = ((clamped / ZOOM_STEP).roundToInt() * ZOOM_STEP).coerceIn(ZOOM_MIN, ZOOM_MAX)
        if (abs(quantized - lastHapticStep) >= ZOOM_STEP * 0.9f) {
            lastHapticStep = quantized
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }

        val now = SystemClock.uptimeMillis()
        val movedEnough = abs(clamped - lastEmittedZoom) >= ZOOM_STEP - 0.001f
        val timeOk = now - lastEmitTimeMs >= EMIT_THROTTLE_MS
        if (forceEmit || wasCrop || (movedEnough && timeOk)) {
            lastEmittedZoom = clamped
            lastEmitTimeMs = now
            latestSend(listOf(WatchPadProtocol.zoom(clamped)))
        }
    }

    val targetFraction = ((zoomFactor - ZOOM_MIN) / ZOOM_SPAN).coerceIn(0f, 1f)
    val animatedZoom by animateFloatAsState(
        targetValue = if (isCropFill) 1.56f else zoomFactor,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium),
        label = "vfZoom"
    )
    val animatedArc by animateFloatAsState(
        targetValue = if (isCropFill) 1f else targetFraction,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
        label = "bezelArc"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { canvasSize = it }
            .focusRequester(focusRequester)
            .onRotaryScrollEvent { event ->
                val delta = (event.verticalScrollPixels / 44f) * 0.03f
                if (abs(delta) > 0.001f) {
                    applyZoom(zoomFactor + delta)
                }
                true
            }
            .focusable()
    ) {
        // Outer bezel progress arc + 18% circular touch-bezel scrubber
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(canvasSize) {
                    val cx = canvasSize.width * 0.5f
                    val cy = canvasSize.height * 0.5f
                    val outerR = minOf(cx, cy)
                    val rimInnerR = outerR * 0.82f

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (hypot(down.position.x - cx, down.position.y - cy) < rimInnerR) {
                            return@awaitEachGesture
                        }
                        down.consume()
                        var lastAngle = atan2((down.position.y - cy).toDouble(), (down.position.x - cx).toDouble()).toFloat()
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                applyZoom(zoomFactor, forceEmit = true)
                                change.consume()
                                break
                            }
                            val angle = atan2((change.position.y - cy).toDouble(), (change.position.x - cx).toDouble()).toFloat()
                            var diff = angle - lastAngle
                            while (diff > PI) diff -= (2.0 * PI).toFloat()
                            while (diff < -PI) diff += (2.0 * PI).toFloat()
                            lastAngle = angle
                            applyZoom(zoomFactor + diff * (ZOOM_SPAN / (1.35f * PI.toFloat())))
                            change.consume()
                        }
                    }
                }
        ) {
            val strokeW = 2.6.dp.toPx()
            val inset = strokeW * 0.5f + 2.5.dp.toPx()
            val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
            // Subtle full-rim background track
            drawArc(
                color = ZoomTrackBg.copy(alpha = 0.65f),
                startAngle = 140f,
                sweepAngle = 260f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokeW, cap = StrokeCap.Round)
            )
            // Active cyan progress arc
            if (animatedArc > 0.005f) {
                drawArc(
                    color = ZoomCyan,
                    startAngle = 140f,
                    sweepAngle = 260f * animatedArc.coerceIn(0f, 1f),
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokeW, cap = StrokeCap.Round)
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 20.dp, bottom = 6.dp, start = 22.dp, end = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // 1. Upper aesthetic live viewfinder preview
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.78f)
                    .height(64.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(ZoomBoxBg)
                    .border(
                        width = 1.dp,
                        color = if (isCropFill) ZoomCyan.copy(alpha = 0.85f) else ZoomTrackBg,
                        shape = RoundedCornerShape(12.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val cx = w * 0.5f
                    val cy = h * 0.5f
                    val norm = ((animatedZoom - ZOOM_MIN) / ZOOM_SPAN).coerceIn(0f, 1f)

                    // Inner animated cinema grid frame scaled by zoom factor
                    val scale = 0.62f + norm * 0.34f
                    val fw = w * scale
                    val fh = h * scale
                    val fl = cx - fw * 0.5f
                    val ft = cy - fh * 0.5f
                    drawRoundRect(
                        color = ZoomCyan.copy(alpha = 0.08f + norm * 0.09f),
                        topLeft = Offset(fl, ft),
                        size = Size(fw, fh),
                        cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                    )
                    // Rule-of-thirds micro grid lines inside viewfinder
                    val gridColor = ZoomCyan.copy(alpha = 0.16f + norm * 0.14f)
                    val gStroke = 0.8.dp.toPx()
                    drawLine(gridColor, Offset(fl + fw / 3f, ft), Offset(fl + fw / 3f, ft + fh), gStroke)
                    drawLine(gridColor, Offset(fl + fw * 2f / 3f, ft), Offset(fl + fw * 2f / 3f, ft + fh), gStroke)
                    drawLine(gridColor, Offset(fl, ft + fh / 3f), Offset(fl + fw, ft + fh / 3f), gStroke)
                    drawLine(gridColor, Offset(fl, ft + fh * 2f / 3f), Offset(fl + fw, ft + fh * 2f / 3f), gStroke)

                    // Subtle center pulse ring
                    drawCircle(
                        color = ZoomCyan.copy(alpha = 0.22f + norm * 0.22f),
                        radius = (11f + norm * 14f).dp.toPx(),
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.dp.toPx())
                    )

                    // 4 cyan corner crop brackets
                    val b = 9.dp.toPx()
                    val pad = 5.dp.toPx()
                    val s = 1.6.dp.toPx()
                    drawLine(ZoomCyan, Offset(pad, pad + b), Offset(pad, pad), s, StrokeCap.Round)
                    drawLine(ZoomCyan, Offset(pad, pad), Offset(pad + b, pad), s, StrokeCap.Round)
                    drawLine(ZoomCyan, Offset(w - pad - b, pad), Offset(w - pad, pad), s, StrokeCap.Round)
                    drawLine(ZoomCyan, Offset(w - pad, pad), Offset(w - pad, pad + b), s, StrokeCap.Round)
                    drawLine(ZoomCyan, Offset(pad, h - pad - b), Offset(pad, h - pad), s, StrokeCap.Round)
                    drawLine(ZoomCyan, Offset(pad, h - pad), Offset(pad + b, h - pad), s, StrokeCap.Round)
                    drawLine(ZoomCyan, Offset(w - pad - b, h - pad), Offset(w - pad, h - pad), s, StrokeCap.Round)
                    drawLine(ZoomCyan, Offset(w - pad, h - pad), Offset(w - pad, h - pad - b), s, StrokeCap.Round)
                }

                Text(
                    text = if (isCropFill) "FILL" else String.format(Locale.US, "%.2f×", zoomFactor),
                    color = ZoomText,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            // 2. Middle precision slider (1.00x – 1.75x) + micro tick marks
            Column(
                modifier = Modifier.fillMaxWidth(0.92f),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                        .onSizeChanged { sliderWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                val frac = (offset.x / sliderWidthPx).coerceIn(0f, 1f)
                                applyZoom(ZOOM_MIN + frac * ZOOM_SPAN, forceEmit = true)
                            }
                        }
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragStart = { offset ->
                                    val frac = (offset.x / sliderWidthPx).coerceIn(0f, 1f)
                                    applyZoom(ZOOM_MIN + frac * ZOOM_SPAN)
                                },
                                onDragEnd = { applyZoom(zoomFactor, forceEmit = true) },
                                onDragCancel = { applyZoom(zoomFactor, forceEmit = true) },
                                onHorizontalDrag = { change, _ ->
                                    change.consume()
                                    val frac = (change.position.x / sliderWidthPx).coerceIn(0f, 1f)
                                    applyZoom(ZOOM_MIN + frac * ZOOM_SPAN)
                                }
                            )
                        }
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val cy = size.height * 0.42f
                        val thumbR = 7.dp.toPx()
                        val trackH = 4.dp.toPx()
                        val usableW = (size.width - thumbR * 2f).coerceAtLeast(1f)
                        val knobX = thumbR + usableW * targetFraction

                        // Background track
                        drawLine(
                            color = ZoomTrackBg,
                            start = Offset(thumbR, cy),
                            end = Offset(thumbR + usableW, cy),
                            strokeWidth = trackH,
                            cap = StrokeCap.Round
                        )
                        // Active cyan glow fill
                        if (targetFraction > 0.002f) {
                            drawLine(
                                color = ZoomCyan.copy(alpha = 0.28f),
                                start = Offset(thumbR, cy),
                                end = Offset(knobX, cy),
                                strokeWidth = trackH * 2.2f,
                                cap = StrokeCap.Round
                            )
                            drawLine(
                                color = ZoomCyan,
                                start = Offset(thumbR, cy),
                                end = Offset(knobX, cy),
                                strokeWidth = trackH,
                                cap = StrokeCap.Round
                            )
                        }
                        // Micro tick marks underneath
                        val tickY = cy + 9.dp.toPx()
                        val tickCount = 15
                        for (i in 0..tickCount) {
                            val x = thumbR + usableW * (i.toFloat() / tickCount)
                            val major = i % 5 == 0
                            drawLine(
                                color = if (major) ZoomMuted else ZoomTrackBg,
                                start = Offset(x, tickY),
                                end = Offset(x, tickY + if (major) 4.dp.toPx() else 2.2.dp.toPx()),
                                strokeWidth = 1.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                        }
                        // White-rimmed cyan thumb knob
                        drawCircle(color = ZoomCyan, radius = thumbR, center = Offset(knobX, cy))
                        drawCircle(
                            color = Color.White,
                            radius = thumbR,
                            center = Offset(knobX, cy),
                            style = Stroke(width = 1.8.dp.toPx())
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = "1.00×", color = ZoomMuted, fontSize = 9.sp, fontWeight = FontWeight.Medium)
                    Text(text = "1.75×", color = ZoomMuted, fontSize = 9.sp, fontWeight = FontWeight.Medium)
                }
            }

            // 3. Crop to Fit pill button
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (isCropFill) ZoomCyan.copy(alpha = 0.24f) else ZoomCyanFill)
                    .border(1.dp, ZoomCyan, RoundedCornerShape(50))
                    .clickable {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        if (isCropFill) {
                            isCropFill = false
                            latestSend(listOf(WatchPadProtocol.zoom(zoomFactor)))
                        } else {
                            isCropFill = true
                            latestSend(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_FS_FILL)))
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Canvas(modifier = Modifier.size(12.dp)) {
                    val s = 1.4.dp.toPx()
                    val w = size.width
                    val h = size.height
                    drawLine(ZoomCyan, Offset(w * 0.2f, 0f), Offset(w * 0.2f, h * 0.8f), s, StrokeCap.Round)
                    drawLine(ZoomCyan, Offset(w * 0.2f, h * 0.8f), Offset(w, h * 0.8f), s, StrokeCap.Round)
                    drawLine(ZoomCyan, Offset(0f, h * 0.2f), Offset(w * 0.8f, h * 0.2f), s, StrokeCap.Round)
                    drawLine(ZoomCyan, Offset(w * 0.8f, h * 0.2f), Offset(w * 0.8f, h), s, StrokeCap.Round)
                }
                Text(
                    text = "Crop to Fit",
                    color = ZoomText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            // 4. Bottom rim — User's sweeping curved Back arrow (no box, no hook)
            Box(
                modifier = Modifier
                    .width(74.dp)
                    .height(22.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        onBack()
                    },
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawMinimalSweepBackArrow(
                        left = size.width * 0.10f,
                        top = size.height * 0.14f,
                        width = size.width * 0.80f,
                        height = size.height * 0.72f,
                        color = ZoomMuted,
                        strokeWidthPx = 1.7.dp.toPx()
                    )
                }
            }
        }
    }
}
