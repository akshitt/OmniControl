package com.watchpad.phone.ui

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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchpad.phone.protocol.EdgeFlickAction
import com.watchpad.phone.protocol.WatchPadProtocol
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private const val ZOOM_MIN = 1.0f
private const val ZOOM_MAX = 1.75f
private const val ZOOM_SPAN = 0.75f
private const val ZOOM_STEP = 0.05f
private const val EMIT_THROTTLE_MS = 60L

@Composable
fun VideoZoomScreen(
    initialZoomFactor: Float,
    onZoomFactorChanged: (Float) -> Unit,
    onSendCommands: (List<String>) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val latestSend by rememberUpdatedState(onSendCommands)
    val latestChanged by rememberUpdatedState(onZoomFactorChanged)

    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    var zoomFactor by remember { mutableFloatStateOf(initialZoomFactor.coerceIn(ZOOM_MIN, ZOOM_MAX)) }
    var isCropFill by remember { mutableStateOf(false) }
    var sliderWidthPx by remember { mutableFloatStateOf(600f) }
    var lastEmittedZoom by remember { mutableFloatStateOf(zoomFactor) }
    var lastEmitTimeMs by remember { mutableLongStateOf(0L) }
    var lastHapticStep by remember { mutableFloatStateOf(zoomFactor) }

    fun applyZoom(raw: Float, forceEmit: Boolean = false) {
        val clamped = raw.coerceIn(ZOOM_MIN, ZOOM_MAX)
        val wasCrop = isCropFill
        isCropFill = false
        zoomFactor = clamped
        latestChanged(clamped)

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

    val frac = ((zoomFactor - ZOOM_MIN) / ZOOM_SPAN).coerceIn(0f, 1f)
    val animatedZoom by animateFloatAsState(
        targetValue = if (isCropFill) 1.56f else zoomFactor,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium),
        label = "phoneVfZoom"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AmoledBlack)
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Text("VIDEO ZOOM", color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.6.sp)

        // Large cinema viewfinder preview with expanding grid & corner brackets
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(190.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF070B12))
                .border(1.dp, if (isCropFill) SkyCyan else BorderDark, RoundedCornerShape(18.dp)),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width; val h = size.height; val cx = w * 0.5f; val cy = h * 0.5f
                val norm = ((animatedZoom - ZOOM_MIN) / ZOOM_SPAN).coerceIn(0f, 1f)
                val sc = 0.60f + norm * 0.36f
                val fw = w * sc; val fh = h * sc
                val fx = cx - fw * 0.5f; val fy = cy - fh * 0.5f

                drawRoundRect(
                    color = Color(0xFF0C2A3B).copy(alpha = 0.38f + norm * 0.22f),
                    topLeft = Offset(fx, fy),
                    size = Size(fw, fh),
                    cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx())
                )
                drawRoundRect(
                    color = SkyCyan.copy(alpha = 0.55f),
                    topLeft = Offset(fx, fy),
                    size = Size(fw, fh),
                    cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
                    style = Stroke(1.2.dp.toPx())
                )

                val gridColor = SkyCyan.copy(alpha = 0.16f)
                for (i in 1..2) {
                    val gx = fx + fw * (i / 3f)
                    val gy = fy + fh * (i / 3f)
                    drawLine(gridColor, Offset(gx, fy), Offset(gx, fy + fh), 1.dp.toPx())
                    drawLine(gridColor, Offset(fx, gy), Offset(fx + fw, gy), 1.dp.toPx())
                }
                drawCircle(
                    color = SkyCyan.copy(alpha = 0.28f),
                    radius = (26.dp.toPx() + norm * 24.dp.toPx()),
                    center = Offset(cx, cy),
                    style = Stroke(1.4.dp.toPx())
                )

                val s = 2.dp.toPx(); val pad = 10.dp.toPx(); val b = 16.dp.toPx()
                drawLine(SkyCyan, Offset(pad, pad), Offset(pad, pad + b), s, StrokeCap.Round)
                drawLine(SkyCyan, Offset(pad, pad), Offset(pad + b, pad), s, StrokeCap.Round)
                drawLine(SkyCyan, Offset(w - pad - b, pad), Offset(w - pad, pad), s, StrokeCap.Round)
                drawLine(SkyCyan, Offset(w - pad, pad), Offset(w - pad, pad + b), s, StrokeCap.Round)
                drawLine(SkyCyan, Offset(pad, h - pad - b), Offset(pad, h - pad), s, StrokeCap.Round)
                drawLine(SkyCyan, Offset(pad, h - pad), Offset(pad + b, h - pad), s, StrokeCap.Round)
                drawLine(SkyCyan, Offset(w - pad - b, h - pad), Offset(w - pad, h - pad), s, StrokeCap.Round)
                drawLine(SkyCyan, Offset(w - pad, h - pad), Offset(w - pad, h - pad - b), s, StrokeCap.Round)
            }
            Text(
                text = if (isCropFill) "FILL" else String.format(Locale.US, "%.2f×", zoomFactor),
                color = TextPrimary,
                fontSize = 32.sp,
                fontWeight = FontWeight.Bold
            )
        }

        // Precision Horizontal Slider (1.00x - 1.75x)
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .onSizeChanged { sliderWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            applyZoom(ZOOM_MIN + (offset.x / sliderWidthPx).coerceIn(0f, 1f) * ZOOM_SPAN, forceEmit = true)
                        }
                    }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset -> applyZoom(ZOOM_MIN + (offset.x / sliderWidthPx).coerceIn(0f, 1f) * ZOOM_SPAN) },
                            onDragEnd = { applyZoom(zoomFactor, forceEmit = true) },
                            onDragCancel = { applyZoom(zoomFactor, forceEmit = true) },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                applyZoom(ZOOM_MIN + (change.position.x / sliderWidthPx).coerceIn(0f, 1f) * ZOOM_SPAN)
                            }
                        )
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cy = size.height * 0.40f
                    val thumbR = 10.dp.toPx()
                    val trackH = 5.dp.toPx()
                    val usableW = (size.width - thumbR * 2f).coerceAtLeast(1f)
                    val knobX = thumbR + usableW * frac

                    drawLine(Color(0xFF1E293B), Offset(thumbR, cy), Offset(thumbR + usableW, cy), trackH, StrokeCap.Round)
                    if (frac > 0.002f) {
                        drawLine(SkyCyan.copy(alpha = 0.25f), Offset(thumbR, cy), Offset(knobX, cy), trackH * 2.4f, StrokeCap.Round)
                        drawLine(SkyCyan, Offset(thumbR, cy), Offset(knobX, cy), trackH, StrokeCap.Round)
                    }
                    val tickY = cy + 13.dp.toPx()
                    for (i in 0..15) {
                        val x = thumbR + usableW * (i / 15f)
                        val major = i % 5 == 0
                        drawLine(
                            if (major) TextMuted else BorderDark,
                            Offset(x, tickY),
                            Offset(x, tickY + if (major) 6.dp.toPx() else 3.dp.toPx()),
                            1.2.dp.toPx(),
                            StrokeCap.Round
                        )
                    }
                    drawCircle(SkyCyan, thumbR, Offset(knobX, cy))
                    drawCircle(Color.White, thumbR, Offset(knobX, cy), style = Stroke(2.dp.toPx()))
                }
            }

            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("1.00×", color = TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text("1.75×", color = TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }

        // Crop to Fit button (below slider)
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(if (isCropFill) SkyCyan.copy(alpha = 0.24f) else Color(0xFF0C2A3B))
                .border(1.2.dp, SkyCyan, RoundedCornerShape(50))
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
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Canvas(modifier = Modifier.size(16.dp)) {
                val s = 1.8.dp.toPx(); val w = size.width; val h = size.height
                drawLine(SkyCyan, Offset(w * 0.2f, 0f), Offset(w * 0.2f, h * 0.8f), s, StrokeCap.Round)
                drawLine(SkyCyan, Offset(w * 0.2f, h * 0.8f), Offset(w, h * 0.8f), s, StrokeCap.Round)
                drawLine(SkyCyan, Offset(0f, h * 0.2f), Offset(w * 0.8f, h * 0.2f), s, StrokeCap.Round)
                drawLine(SkyCyan, Offset(w * 0.8f, h * 0.2f), Offset(w * 0.8f, h), s, StrokeCap.Round)
            }
            Text("Crop to Fit", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }

        // User's minimal sweeping curved Back arrow
        Box(
            modifier = Modifier
                .width(86.dp)
                .height(34.dp)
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
