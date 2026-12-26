package com.watchpad.phone.ui

import android.app.Activity
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchpad.phone.protocol.EdgeFlickAction
import com.watchpad.phone.protocol.WatchPadProtocol
import kotlinx.coroutines.delay
import java.util.Locale

private val OmniGold = Color(0xFFE6C16C)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoControllerScreen(
    stealthDimEnabled: Boolean,
    isZoomActive: Boolean,
    onSendCommands: (List<String>) -> Unit,
    onOpenZoomScreen: () -> Unit,
    onBackToTrackpad: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val latestSend by rememberUpdatedState(onSendCommands)

    var keepScreenOn by remember { mutableStateOf(true) }
    DisposableEffect(keepScreenOn) {
        val window = (context as? Activity)?.window
        if (keepScreenOn) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    var speedTenths by remember { mutableIntStateOf(10) }
    var frameAnalyzePulse by remember { mutableStateOf(false) }
    var lastInteractionMs by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    var isDimmed by remember { mutableStateOf(false) }
    var activeEdge by remember { mutableIntStateOf(0) } // -1 = left brightness, +1 = right volume
    var lastEdgeEventMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(frameAnalyzePulse) {
        if (frameAnalyzePulse) {
            delay(1_200L)
            frameAnalyzePulse = false
        }
    }

    LaunchedEffect(lastEdgeEventMs) {
        if (activeEdge != 0) {
            delay(550L)
            activeEdge = 0
        }
    }

    fun markActive() {
        lastInteractionMs = SystemClock.uptimeMillis()
        isDimmed = false
        keepScreenOn = true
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

    val contentAlpha by animateFloatAsState(
        targetValue = if (stealthDimEnabled && isDimmed) 0.22f else 1f,
        animationSpec = tween(320),
        label = "phoneVidAlpha"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AmoledBlack)
            .safeDrawingPadding()
            .alpha(contentAlpha)
    ) {
        // Left-edge vertical drag zone: Brightness (drag up = Bright+, drag down = Bright-)
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight(0.76f)
                .width(42.dp)
                .pointerInput(Unit) {
                    var accumDy = 0f
                    val stepPx = 36f
                    detectVerticalDragGestures(
                        onDragStart = {
                            markActive()
                            accumDy = 0f
                            activeEdge = -1
                            lastEdgeEventMs = SystemClock.uptimeMillis()
                        },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            accumDy -= dragAmount // up is positive
                            val steps = (accumDy / stepPx).toInt()
                            if (steps != 0) {
                                accumDy -= steps * stepPx
                                activeEdge = -1
                                lastEdgeEventMs = SystemClock.uptimeMillis()
                                val action = if (steps > 0) EdgeFlickAction.BRIGHT_UP else EdgeFlickAction.BRIGHT_DOWN
                                latestSend(List(kotlin.math.abs(steps).coerceAtMost(6)) { WatchPadProtocol.keyAction(action) })
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                        }
                    )
                },
            contentAlignment = Alignment.CenterStart
        ) {
            if (activeEdge < 0) {
                Box(
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .width(4.dp)
                        .height(120.dp)
                        .clip(RoundedCornerShape(50))
                        .background(OmniGold)
                )
            }
        }

        // Right-edge vertical drag zone: Volume (drag up = Vol+, drag down = Vol-)
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight(0.76f)
                .width(42.dp)
                .pointerInput(Unit) {
                    var accumDy = 0f
                    val stepPx = 36f
                    detectVerticalDragGestures(
                        onDragStart = {
                            markActive()
                            accumDy = 0f
                            activeEdge = 1
                            lastEdgeEventMs = SystemClock.uptimeMillis()
                        },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            accumDy -= dragAmount // up is positive
                            val steps = (accumDy / stepPx).toInt()
                            if (steps != 0) {
                                accumDy -= steps * stepPx
                                activeEdge = 1
                                lastEdgeEventMs = SystemClock.uptimeMillis()
                                val action = if (steps > 0) EdgeFlickAction.VOL_UP else EdgeFlickAction.VOL_DOWN
                                latestSend(List(kotlin.math.abs(steps).coerceAtMost(6)) { WatchPadProtocol.keyAction(action) })
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                        }
                    )
                },
            contentAlignment = Alignment.CenterEnd
        ) {
            if (activeEdge > 0) {
                Box(
                    modifier = Modifier
                        .padding(end = 6.dp)
                        .width(4.dp)
                        .height(120.dp)
                        .clip(RoundedCornerShape(50))
                        .background(SkyCyan)
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 32.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = "VIDEO REMOTE", color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.6.sp)

            // 1. Above Play/Pause: Speed Pill (− 1.0× +)
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(SurfaceDark)
                    .border(1.dp, BorderDark, RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            markActive()
                            speedTenths = (speedTenths - 1).coerceAtLeast(5)
                            latestSend(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_SPEED_DOWN)))
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        }
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) { Text("−", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold) }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable {
                            markActive()
                            speedTenths = 10
                            latestSend(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_SPEED_RESET)))
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = String.format(Locale.US, "%.1f×", speedTenths / 10f),
                        color = SkyCyan,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            markActive()
                            speedTenths = (speedTenths + 1).coerceAtMost(20)
                            latestSend(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_SPEED_UP)))
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        }
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) { Text("+", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            }

            // 2. Center Hero Playback Controls: Rewind · Play/Pause · Forward
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(SurfaceDark)
                        .border(1.dp, BorderDark, CircleShape)
                        .combinedClickable(
                            onClick = {
                                markActive()
                                latestSend(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_SEEK_BACK)))
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            },
                            onLongClick = {
                                markActive()
                                latestSend(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_SEEK_BIG_BACK)))
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(26.dp)) {
                        val s = 2.dp.toPx(); val pad = 2.dp.toPx()
                        val sz = Size(size.width - pad * 2f, size.height - pad * 2f)
                        drawArc(TextPrimary, -140f, 270f, false, Offset(pad, pad), sz, style = Stroke(s, cap = StrokeCap.Round))
                        val tx = pad + sz.width * 0.16f; val ty = pad + sz.height * 0.16f
                        val head = Path().apply {
                            moveTo(tx - 3.dp.toPx(), ty - 4.dp.toPx())
                            lineTo(tx, ty + 1.dp.toPx())
                            lineTo(tx + 5.dp.toPx(), ty + 0.5.dp.toPx())
                        }
                        drawPath(head, TextPrimary, style = Stroke(s, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }

                Box(
                    modifier = Modifier
                        .size(92.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF0C2A3B))
                        .border(2.5.dp, SkyCyan, CircleShape)
                        .combinedClickable(
                            onClick = {
                                markActive()
                                latestSend(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_PLAY)))
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            },
                            onLongClick = {
                                markActive()
                                latestSend(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_PLAY_SPACE)))
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(34.dp)) {
                        val w = size.width; val h = size.height
                        val tri = Path().apply {
                            moveTo(w * 0.10f, h * 0.15f); lineTo(w * 0.54f, h * 0.50f); lineTo(w * 0.10f, h * 0.85f); close()
                        }
                        drawPath(tri, TextPrimary)
                        drawRect(TextPrimary, Offset(w * 0.64f, h * 0.18f), Size(w * 0.12f, h * 0.64f))
                        drawRect(TextPrimary, Offset(w * 0.83f, h * 0.18f), Size(w * 0.12f, h * 0.64f))
                    }
                }

                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(SurfaceDark)
                        .border(1.dp, BorderDark, CircleShape)
                        .combinedClickable(
                            onClick = {
                                markActive()
                                latestSend(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_SEEK_FWD)))
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            },
                            onLongClick = {
                                markActive()
                                latestSend(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_SEEK_BIG_FWD)))
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(26.dp)) {
                        val s = 2.dp.toPx(); val pad = 2.dp.toPx()
                        val sz = Size(size.width - pad * 2f, size.height - pad * 2f)
                        drawArc(TextPrimary, -40f, -270f, false, Offset(pad, pad), sz, style = Stroke(s, cap = StrokeCap.Round))
                        val tx = pad + sz.width * 0.84f; val ty = pad + sz.height * 0.16f
                        val head = Path().apply {
                            moveTo(tx + 3.dp.toPx(), ty - 4.dp.toPx())
                            lineTo(tx, ty + 1.dp.toPx())
                            lineTo(tx - 5.dp.toPx(), ty + 0.5.dp.toPx())
                        }
                        drawPath(head, TextPrimary, style = Stroke(s, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
            }

            // 3. Below Play/Pause: Zoom (4-corner brackets) · Frame Analyze (frame + magnifying glass)
            Row(
                horizontalArrangement = Arrangement.spacedBy(28.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircleActionButton(
                    highlighted = isZoomActive,
                    onClick = {
                        markActive()
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        onOpenZoomScreen()
                    },
                    onLongClick = {
                        markActive()
                        latestSend(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_FS_EXIT)))
                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    }
                ) {
                    Canvas(modifier = Modifier.size(20.dp)) {
                        val w = size.width; val h = size.height; val s = 1.8.dp.toPx(); val b = w * 0.30f
                        val c = if (isZoomActive) SkyCyan else TextPrimary
                        drawLine(c, Offset(0f, b), Offset(0f, 0f), s, StrokeCap.Round)
                        drawLine(c, Offset(0f, 0f), Offset(b, 0f), s, StrokeCap.Round)
                        drawLine(c, Offset(w - b, 0f), Offset(w, 0f), s, StrokeCap.Round)
                        drawLine(c, Offset(w, 0f), Offset(w, b), s, StrokeCap.Round)
                        drawLine(c, Offset(0f, h - b), Offset(0f, h), s, StrokeCap.Round)
                        drawLine(c, Offset(0f, h), Offset(b, h), s, StrokeCap.Round)
                        drawLine(c, Offset(w - b, h), Offset(w, h), s, StrokeCap.Round)
                        drawLine(c, Offset(w, h), Offset(w, h - b), s, StrokeCap.Round)
                    }
                }

                CircleActionButton(
                    highlighted = frameAnalyzePulse,
                    onClick = {
                        markActive()
                        frameAnalyzePulse = true
                        latestSend(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_FRAME_ANALYZE)))
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    }
                ) {
                    Canvas(modifier = Modifier.size(22.dp)) {
                        val w = size.width; val h = size.height; val s = 1.6.dp.toPx(); val b = w * 0.25f
                        val frameC = if (frameAnalyzePulse) OmniGold else TextPrimary
                        drawLine(frameC, Offset(0f, b), Offset(0f, 0f), s, StrokeCap.Round)
                        drawLine(frameC, Offset(0f, 0f), Offset(b, 0f), s, StrokeCap.Round)
                        drawLine(frameC, Offset(w - b, 0f), Offset(w, 0f), s, StrokeCap.Round)
                        drawLine(frameC, Offset(w, 0f), Offset(w, b), s, StrokeCap.Round)
                        drawLine(frameC, Offset(0f, h - b), Offset(0f, h), s, StrokeCap.Round)
                        drawLine(frameC, Offset(0f, h), Offset(b, h), s, StrokeCap.Round)
                        drawLine(frameC, Offset(w - b, h), Offset(w, h), s, StrokeCap.Round)
                        drawLine(frameC, Offset(w, h), Offset(w, h - b), s, StrokeCap.Round)
                        val lensCenter = Offset(w * 0.45f, h * 0.45f)
                        val lensR = w * 0.19f
                        val glassC = if (frameAnalyzePulse) OmniGold else SkyCyan
                        drawCircle(color = glassC, radius = lensR, center = lensCenter, style = Stroke(width = s))
                        drawLine(
                            color = glassC,
                            start = Offset(lensCenter.x + lensR * 0.72f, lensCenter.y + lensR * 0.72f),
                            end = Offset(w * 0.76f, h * 0.76f),
                            strokeWidth = s * 1.1f,
                            cap = StrokeCap.Round
                        )
                    }
                }
            }

            // Minimal sweeping curved Back arrow
            Box(
                modifier = Modifier
                    .width(86.dp)
                    .height(34.dp)
                    .clip(RoundedCornerShape(50))
                    .combinedClickable(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            onBackToTrackpad()
                        },
                        onLongClick = {
                            markActive()
                            latestSend(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.ALTTAB)))
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        }
                    ),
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CircleActionButton(
    highlighted: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .size(56.dp)
            .clip(CircleShape)
            .background(if (highlighted) Color(0xFF0C2A3B) else SurfaceDark)
            .border(1.2.dp, if (highlighted) SkyCyan else BorderDark, CircleShape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}
