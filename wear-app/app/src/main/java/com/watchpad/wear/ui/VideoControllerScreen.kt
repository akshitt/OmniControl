package com.watchpad.wear.ui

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
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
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
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

private enum class BezelVideoMode(val label: String) {
    VOL("VOL"),
    SCRUB("SCRUB");

    fun toggle(): BezelVideoMode = if (this == VOL) SCRUB else VOL
}

private enum class FullscreenZoomMode(val action: EdgeFlickAction) {
    FIT(EdgeFlickAction.VID_FS_FIT),
    MID(EdgeFlickAction.VID_FS_MID),
    FILL(EdgeFlickAction.VID_FS_FILL);

    fun next(): FullscreenZoomMode = when (this) {
        FIT -> MID
        MID -> FILL
        FILL -> FIT
    }
}

private val VidSurface = Color(0xFF141820)
private val VidBorder = Color(0xFF283346)
private val VidCyan = Color(0xFF38BDF8)
private val VidText = Color(0xFFF1F5F9)
private val VidMuted = Color(0xFF94A3B8)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoControllerScreen(
    stealthDimEnabled: Boolean,
    isZoomActive: Boolean = false,
    onOpenZoomScreen: () -> Unit,
    onSendCommands: (List<String>) -> Unit,
    onBackToTrackpad: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val focusRequester = remember { FocusRequester() }

    val latestSendCommands by rememberUpdatedState(onSendCommands)

    var keepScreenOn by remember { mutableStateOf(true) }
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

    var bezelMode by remember { mutableStateOf(BezelVideoMode.VOL) }
    var fsZoomMode by remember { mutableStateOf<FullscreenZoomMode?>(null) }
    var speedTenths by remember { mutableIntStateOf(10) } // 1.0x
    var frameAnalyzePulse by remember { mutableStateOf(false) }
    var canvasSize by remember { mutableStateOf(IntSize(450, 450)) }
    var lastInteractionMs by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    var isDimmed by remember { mutableStateOf(false) }
    var rotaryAccumPx by remember { mutableFloatStateOf(0f) }

    fun markActive() {
        lastInteractionMs = SystemClock.uptimeMillis()
        isDimmed = false
        keepScreenOn = true
    }

    fun emitBezelSteps(steps: Int) {
        if (steps == 0) return
        val action = when (bezelMode) {
            BezelVideoMode.VOL -> if (steps > 0) EdgeFlickAction.VOL_UP else EdgeFlickAction.VOL_DOWN
            BezelVideoMode.SCRUB -> if (steps > 0) EdgeFlickAction.VID_SEEK_FWD else EdgeFlickAction.VID_SEEK_BACK
        }
        val cmds = List(kotlin.math.abs(steps).coerceAtMost(8)) {
            WatchPadProtocol.keyAction(action)
        }
        latestSendCommands(cmds)
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    LaunchedEffect(frameAnalyzePulse) {
        if (frameAnalyzePulse) {
            delay(1_200L)
            frameAnalyzePulse = false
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

    val contentAlpha by animateFloatAsState(
        targetValue = if (stealthDimEnabled && isDimmed) 0.18f else 1.0f,
        animationSpec = tween(durationMillis = 350),
        label = "videoContentAlpha"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { canvasSize = it }
            .focusRequester(focusRequester)
            .onRotaryScrollEvent { rotaryEvent ->
                markActive()
                rotaryAccumPx += rotaryEvent.verticalScrollPixels
                val steps = (rotaryAccumPx / 44f).toInt()
                if (steps != 0) {
                    rotaryAccumPx -= steps * 44f
                    emitBezelSteps(steps)
                }
                true
            }
            .focusable()
    ) {
        // Outer circular touch-bezel ring for Volume / Scrub + subtle cyan arc indicator
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .alpha(contentAlpha)
                .pointerInput(canvasSize, bezelMode) {
                    val cx = canvasSize.width * 0.5f
                    val cy = canvasSize.height * 0.5f
                    val outerR = minOf(cx, cy)
                    val rimInnerR = outerR * 0.80f

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val startDist = hypot(down.position.x - cx, down.position.y - cy)
                        if (startDist < rimInnerR) {
                            return@awaitEachGesture
                        }

                        markActive()
                        down.consume()
                        var lastAngle = atan2((down.position.y - cy).toDouble(), (down.position.x - cx).toDouble()).toFloat()
                        var accumAngle = 0f
                        val stepRad = (18.0 * PI / 180.0).toFloat()

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            val angle = atan2((change.position.y - cy).toDouble(), (change.position.x - cx).toDouble()).toFloat()
                            var diff = angle - lastAngle
                            while (diff > PI) diff -= (2.0 * PI).toFloat()
                            while (diff < -PI) diff += (2.0 * PI).toFloat()
                            lastAngle = angle
                            accumAngle += diff

                            val steps = (accumAngle / stepRad).toInt()
                            if (steps != 0) {
                                accumAngle -= steps * stepRad
                                emitBezelSteps(steps)
                            }
                            change.consume()
                        }
                    }
                }
        ) {
            val strokeW = 2.6.dp.toPx()
            val inset = strokeW * 0.5f + 3.dp.toPx()
            drawArc(
                color = VidCyan.copy(alpha = 0.75f),
                startAngle = -68f,
                sweepAngle = 46f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = Size(size.width - inset * 2f, size.height - inset * 2f),
                style = Stroke(width = strokeW, cap = StrokeCap.Round)
            )
        }

        // Top-right bezel mode badge (tap to toggle VOL <-> SCRUB)
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 8.dp)
                .alpha(contentAlpha)
                .clip(RoundedCornerShape(50))
                .clickable {
                    markActive()
                    bezelMode = bezelMode.toggle()
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                }
                .padding(horizontal = 8.dp, vertical = 2.dp)
        ) {
            Text(
                text = bezelMode.label,
                color = VidCyan,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }

        // Main Video Controller Stack
        Column(
            modifier = Modifier
                .fillMaxSize()
                .alpha(contentAlpha)
                .padding(top = 26.dp, bottom = 6.dp, start = 16.dp, end = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // 1. Top row: Mute · CC · Fullscreen · Frame Analysis
            Row(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Mute
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(VidSurface)
                        .border(1.dp, VidBorder, CircleShape)
                        .clickable {
                            markActive()
                            latestSendCommands(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_MUTE)))
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(13.dp)) {
                        val w = size.width
                        val h = size.height
                        val speaker = Path().apply {
                            moveTo(w * 0.14f, h * 0.38f)
                            lineTo(w * 0.36f, h * 0.38f)
                            lineTo(w * 0.58f, h * 0.18f)
                            lineTo(w * 0.58f, h * 0.82f)
                            lineTo(w * 0.36f, h * 0.62f)
                            lineTo(w * 0.14f, h * 0.62f)
                            close()
                        }
                        drawPath(path = speaker, color = VidText)
                        val stroke = 1.4.dp.toPx()
                        drawLine(
                            color = VidMuted,
                            start = Offset(w * 0.70f, h * 0.36f),
                            end = Offset(w * 0.92f, h * 0.64f),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round
                        )
                        drawLine(
                            color = VidMuted,
                            start = Offset(w * 0.92f, h * 0.36f),
                            end = Offset(w * 0.70f, h * 0.64f),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round
                        )
                    }
                }

                // CC Subtitles (tap: toggle, long-press: cycle track on mpv)
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(VidSurface)
                        .border(1.dp, VidBorder, CircleShape)
                        .combinedClickable(
                            onClick = {
                                markActive()
                                latestSendCommands(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_SUBTITLES)))
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            },
                            onLongClick = {
                                markActive()
                                latestSendCommands(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_SUB_CYCLE)))
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "CC",
                        color = VidText,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                // Fullscreen zoom button (tap: open VideoZoomScreen, long-press: exit fullscreen)
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(if (isZoomActive) Color(0xFF0C2A3B) else VidSurface)
                        .border(1.dp, if (isZoomActive) VidCyan else VidBorder, CircleShape)
                        .combinedClickable(
                            onClick = {
                                markActive()
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                onOpenZoomScreen()
                            },
                            onLongClick = {
                                markActive()
                                fsZoomMode = null
                                latestSendCommands(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_FS_EXIT)))
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(12.dp)) {
                        val w = size.width
                        val h = size.height
                        val s = 1.4.dp.toPx()
                        val b = w * 0.28f
                        val c = if (isZoomActive) VidCyan else VidText
                        drawLine(c, Offset(0f, b), Offset(0f, 0f), s, StrokeCap.Round)
                        drawLine(c, Offset(0f, 0f), Offset(b, 0f), s, StrokeCap.Round)

                        drawLine(c, Offset(w - b, 0f), Offset(w, 0f), s, StrokeCap.Round)
                        drawLine(c, Offset(w, 0f), Offset(w, b), s, StrokeCap.Round)

                        drawLine(c, Offset(0f, h - b), Offset(0f, h), s, StrokeCap.Round)
                        drawLine(c, Offset(0f, h), Offset(b, h), s, StrokeCap.Round)

                        drawLine(c, Offset(w - b, h), Offset(w, h), s, StrokeCap.Round)
                        drawLine(c, Offset(w, h), Offset(w, h - b), s, StrokeCap.Round)

                        if (isZoomActive) {
                            drawCircle(color = VidCyan, radius = 2.dp.toPx(), center = Offset(w * 0.5f, h * 0.5f))
                        }
                    }
                }

                // Frame Analysis (1-tap screenshot -> ShowSelector Gemini Helium Med)
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(if (frameAnalyzePulse) Color(0xFF0C2A3B) else VidSurface)
                        .border(1.dp, if (frameAnalyzePulse) VidCyan else VidBorder, CircleShape)
                        .clickable {
                            markActive()
                            frameAnalyzePulse = true
                            latestSendCommands(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_FRAME_ANALYZE)))
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(14.dp)) {
                        val w = size.width
                        val h = size.height
                        val s = 1.25.dp.toPx()
                        val b = w * 0.24f
                        val frameC = if (frameAnalyzePulse) VidCyan else VidText
                        // Minimal viewfinder frame
                        drawLine(frameC, Offset(0f, b), Offset(0f, 0f), s, StrokeCap.Round)
                        drawLine(frameC, Offset(0f, 0f), Offset(b, 0f), s, StrokeCap.Round)
                        drawLine(frameC, Offset(w - b, 0f), Offset(w, 0f), s, StrokeCap.Round)
                        drawLine(frameC, Offset(w, 0f), Offset(w, b), s, StrokeCap.Round)
                        drawLine(frameC, Offset(0f, h - b), Offset(0f, h), s, StrokeCap.Round)
                        drawLine(frameC, Offset(0f, h), Offset(b, h), s, StrokeCap.Round)
                        drawLine(frameC, Offset(w - b, h), Offset(w, h), s, StrokeCap.Round)
                        drawLine(frameC, Offset(w, h), Offset(w, h - b), s, StrokeCap.Round)
                        // Minimal 4-point Gemini sparkle centered in frame
                        val cx = w * 0.5f
                        val cy = h * 0.5f
                        val r = w * 0.28f
                        val ir = w * 0.085f
                        val spark = Path().apply {
                            moveTo(cx, cy - r)
                            lineTo(cx + ir, cy - ir)
                            lineTo(cx + r, cy)
                            lineTo(cx + ir, cy + ir)
                            lineTo(cx, cy + r)
                            lineTo(cx - ir, cy + ir)
                            lineTo(cx - r, cy)
                            lineTo(cx - ir, cy - ir)
                            close()
                        }
                        drawPath(spark, VidCyan)
                    }
                }
            }

            // 2. Center row: Rewind (CCW) · Play/Pause · Forward (CW)
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Seek Back (CCW ↺)
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(VidSurface)
                        .border(1.dp, VidBorder, CircleShape)
                        .combinedClickable(
                            onClick = {
                                markActive()
                                latestSendCommands(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_SEEK_BACK)))
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            },
                            onLongClick = {
                                markActive()
                                latestSendCommands(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_SEEK_BIG_BACK)))
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(18.dp)) {
                        val s = 1.7.dp.toPx()
                        val pad = 2.dp.toPx()
                        val arcSize = Size(size.width - pad * 2f, size.height - pad * 2f)
                        drawArc(
                            color = VidText,
                            startAngle = -140f,
                            sweepAngle = 270f,
                            useCenter = false,
                            topLeft = Offset(pad, pad),
                            size = arcSize,
                            style = Stroke(width = s, cap = StrokeCap.Round)
                        )
                        // CCW arrowhead at top-left
                        val tipX = pad + arcSize.width * 0.16f
                        val tipY = pad + arcSize.height * 0.16f
                        val head = Path().apply {
                            moveTo(tipX - 2.dp.toPx(), tipY - 3.dp.toPx())
                            lineTo(tipX, tipY + 1.dp.toPx())
                            lineTo(tipX + 4.dp.toPx(), tipY + 0.5.dp.toPx())
                        }
                        drawPath(head, VidText, style = Stroke(width = s, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }

                // Play / Pause center circle (tap = smart Play/Pause, long-press = Space fallback)
                Box(
                    modifier = Modifier
                        .size(58.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF0C2A3B))
                        .border(2.dp, VidCyan, CircleShape)
                        .combinedClickable(
                            onClick = {
                                markActive()
                                latestSendCommands(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_PLAY)))
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            },
                            onLongClick = {
                                markActive()
                                latestSendCommands(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_PLAY_SPACE)))
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(22.dp)) {
                        val w = size.width
                        val h = size.height
                        val tri = Path().apply {
                            moveTo(w * 0.12f, h * 0.16f)
                            lineTo(w * 0.54f, h * 0.50f)
                            lineTo(w * 0.12f, h * 0.84f)
                            close()
                        }
                        drawPath(path = tri, color = VidText)
                        val barW = w * 0.12f
                        val barH = h * 0.62f
                        drawRect(
                            color = VidText,
                            topLeft = Offset(w * 0.64f, h * 0.19f),
                            size = Size(barW, barH)
                        )
                        drawRect(
                            color = VidText,
                            topLeft = Offset(w * 0.82f, h * 0.19f),
                            size = Size(barW, barH)
                        )
                    }
                }

                // Seek Forward (CW ↻)
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(VidSurface)
                        .border(1.dp, VidBorder, CircleShape)
                        .combinedClickable(
                            onClick = {
                                markActive()
                                latestSendCommands(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_SEEK_FWD)))
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            },
                            onLongClick = {
                                markActive()
                                latestSendCommands(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_SEEK_BIG_FWD)))
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(18.dp)) {
                        val s = 1.7.dp.toPx()
                        val pad = 2.dp.toPx()
                        val arcSize = Size(size.width - pad * 2f, size.height - pad * 2f)
                        drawArc(
                            color = VidText,
                            startAngle = -40f,
                            sweepAngle = -270f,
                            useCenter = false,
                            topLeft = Offset(pad, pad),
                            size = arcSize,
                            style = Stroke(width = s, cap = StrokeCap.Round)
                        )
                        // CW arrowhead at top-right
                        val tipX = pad + arcSize.width * 0.84f
                        val tipY = pad + arcSize.height * 0.16f
                        val head = Path().apply {
                            moveTo(tipX + 2.dp.toPx(), tipY - 3.dp.toPx())
                            lineTo(tipX, tipY + 1.dp.toPx())
                            lineTo(tipX - 4.dp.toPx(), tipY + 0.5.dp.toPx())
                        }
                        drawPath(head, VidText, style = Stroke(width = s, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
            }

            // 3. Speed Pill (− 1.0× +)
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(VidSurface)
                    .border(1.dp, VidBorder, RoundedCornerShape(50))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            markActive()
                            speedTenths = (speedTenths - 1).coerceAtLeast(5)
                            latestSendCommands(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_SPEED_DOWN)))
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        }
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = "−", color = VidText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable {
                            markActive()
                            speedTenths = 10
                            latestSendCommands(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_SPEED_RESET)))
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        }
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = String.format(Locale.US, "%.1f×", speedTenths / 10f),
                        color = VidCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            markActive()
                            speedTenths = (speedTenths + 1).coerceAtMost(20)
                            latestSendCommands(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.VID_SPEED_UP)))
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        }
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = "+", color = VidText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }

            // 4. Single minimal curved-left arrow Back button at bottom rim (long-press: Alt+Tab)
            Box(
                modifier = Modifier
                    .width(74.dp)
                    .height(22.dp)
                    .clip(RoundedCornerShape(50))
                    .combinedClickable(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            onBackToTrackpad()
                        },
                        onLongClick = {
                            markActive()
                            latestSendCommands(listOf(WatchPadProtocol.keyAction(EdgeFlickAction.ALTTAB)))
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawMinimalSweepBackArrow(
                        left = size.width * 0.10f,
                        top = size.height * 0.14f,
                        width = size.width * 0.80f,
                        height = size.height * 0.72f,
                        color = VidMuted,
                        strokeWidthPx = 1.7.dp.toPx()
                    )
                }
            }
        }
    }
}
