package com.watchpad.wear.gesture

import com.watchpad.wear.protocol.EdgeFlickAction
import com.watchpad.wear.protocol.Sensitivity
import com.watchpad.wear.protocol.TwoFingerTapAction
import com.watchpad.wear.protocol.WatchPadProtocol
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

data class TouchPoint(
    val id: Long,
    val x: Float,
    val y: Float
)

data class GestureConfig(
    val screenWidthPx: Float,
    val screenHeightPx: Float,
    val deadZonePx: Float,
    val touchSlopPx: Float = 10f,
    val sensitivity: Sensitivity = Sensitivity.MEDIUM,
    val twoFingerTapAction: TwoFingerTapAction = TwoFingerTapAction.LEFT_CLICK,
    val longPressTimeoutMs: Long = 450L,
    val doubleTapWindowMs: Long = 260L,
    val doubleTapMaxDistancePx: Float = 42f,
    val bezelOuterRimFraction: Float = 0.12f,
    val bezelStepAngleRad: Float = (18.0 * PI / 180.0).toFloat(),
    val flickInwardFraction: Float = 0.20f,
    val flickMaxDurationMs: Long = 350L,
    val rotaryPixelsPerStep: Float = 48f
) {
    val centerX: Float get() = screenWidthPx * 0.5f
    val centerY: Float get() = screenHeightPx * 0.5f
    val radius: Float get() = minOf(screenWidthPx, screenHeightPx) * 0.5f
}

enum class HapticCue {
    CLICK,
    LONG_PRESS,
    BEZEL_TICK,
    FLICK
}

data class GestureOutput(
    val commands: List<String> = emptyList(),
    val haptics: List<HapticCue> = emptyList(),
    val bezelGlowAngleDeg: Float? = null
)

/**
 * Pure Kotlin state machine for WatchPad touch, circular outer-ring bezel,
 * 4-way edge inward flicks, 2-finger scroll/tap, double-tap-and-hold drag, and rotary scroll.
 */
class TrackpadGestureEngine(
    private var config: GestureConfig
) {
    private enum class Mode {
        IDLE,
        ONE_FINGER_PENDING,
        ONE_FINGER_DRAG,
        DOUBLE_TAP_HOLD_PENDING,
        DOUBLE_TAP_DRAGGING,
        LONG_PRESS_CONSUMED,
        RIM_CANDIDATE,
        BEZEL_RING_SCROLL,
        RIM_CONSUMED,
        TWO_FINGER_PENDING,
        TWO_FINGER_SCROLL,
        TWO_FINGER_PINCH,
        DEAD_ZONE_IGNORED
    }

    private var mode: Mode = Mode.IDLE

    // Single-finger tracking
    private var primaryId: Long = -1L
    private var downX: Float = 0f
    private var downY: Float = 0f
    private var lastX: Float = 0f
    private var lastY: Float = 0f
    private var downTimeMs: Long = 0L
    private var lastMoveTimeMs: Long = 0L
    private var accDx: Float = 0f
    private var accDy: Float = 0f

    // Double-tap tracking
    private var lastSingleTapUpTimeMs: Long = -10_000L
    private var lastSingleTapX: Float = 0f
    private var lastSingleTapY: Float = 0f

    // Rim / bezel / edge-flick tracking
    private var rimStartAngleRad: Float = 0f
    private var rimLastAngleRad: Float = 0f
    private var rimAccumAngleRad: Float = 0f
    private var rimStartRadius: Float = 0f

    // Two-finger tracking
    private var twoFingerDownTimeMs: Long = 0L
    private var twoFingerStartCentroidX: Float = 0f
    private var twoFingerStartCentroidY: Float = 0f
    private var twoFingerLastCentroidY: Float = 0f
    private var twoFingerStartSpan: Float = 0f
    private var twoFingerLastSpan: Float = 0f
    private var scrollAccum: Float = 0f
    private var pinchAccum: Float = 0f

    // Rotary hardware/bezel accumulator
    private var rotaryAccumPx: Float = 0f

    fun updateConfig(newConfig: GestureConfig) {
        config = newConfig
    }

    fun onPointerEvent(pointers: List<TouchPoint>, timeMs: Long): GestureOutput {
        val commands = mutableListOf<String>()
        val haptics = mutableListOf<HapticCue>()
        var bezelAngleDeg: Float? = null

        when (pointers.size) {
            0 -> handleAllUp(timeMs, commands, haptics)
            1 -> bezelAngleDeg = handleSinglePointer(pointers[0], timeMs, commands, haptics)
            else -> handleMultiPointer(pointers, timeMs, commands, haptics)
        }

        return GestureOutput(commands, haptics, bezelAngleDeg)
    }

    /**
     * Call periodically (or at downTimeMs + longPressTimeoutMs) to trigger 450ms right-click long press.
     */
    fun onTimerTick(nowMs: Long): GestureOutput {
        if (mode == Mode.ONE_FINGER_PENDING && (nowMs - downTimeMs) >= config.longPressTimeoutMs) {
            mode = Mode.LONG_PRESS_CONSUMED
            return GestureOutput(
                commands = listOf(WatchPadProtocol.clickRight()),
                haptics = listOf(HapticCue.LONG_PRESS)
            )
        }
        if (mode == Mode.DOUBLE_TAP_HOLD_PENDING && (nowMs - downTimeMs) >= 140L) {
            mode = Mode.DOUBLE_TAP_DRAGGING
            return GestureOutput(
                commands = listOf(WatchPadProtocol.downLeft()),
                haptics = listOf(HapticCue.CLICK)
            )
        }
        return GestureOutput()
    }

    /**
     * Handles Wear OS rotary input (`onRotaryScrollEvent`).
     * Positive `verticalScrollPixels` = clockwise (+1), negative = counter-clockwise (-1).
     */
    fun onRotaryDelta(verticalScrollPixels: Float): GestureOutput {
        if (verticalScrollPixels == 0f) return GestureOutput()
        rotaryAccumPx += verticalScrollPixels
        val stepPx = config.rotaryPixelsPerStep.coerceAtLeast(1f)
        val steps = (rotaryAccumPx / stepPx).toInt()
        if (steps == 0) return GestureOutput()
        rotaryAccumPx -= steps * stepPx
        val commands = mutableListOf<String>()
        val haptics = mutableListOf<HapticCue>()
        val unit = if (steps > 0) 1 else -1
        repeat(abs(steps)) {
            commands.add(WatchPadProtocol.bezel(unit))
            haptics.add(HapticCue.BEZEL_TICK)
        }
        return GestureOutput(
            commands = commands,
            haptics = haptics,
            bezelGlowAngleDeg = if (unit > 0) 0f else 180f
        )
    }

    fun isLongPressPending(): Boolean =
        mode == Mode.ONE_FINGER_PENDING || mode == Mode.DOUBLE_TAP_HOLD_PENDING

    private fun handleSinglePointer(
        p: TouchPoint,
        timeMs: Long,
        commands: MutableList<String>,
        haptics: MutableList<HapticCue>
    ): Float? {
        if (mode == Mode.IDLE) {
            startSinglePointer(p, timeMs)
            return null
        }

        // If we were in 2-finger mode and one finger lifted, wait for full release before starting 1-finger move
        if (mode == Mode.TWO_FINGER_PENDING || mode == Mode.TWO_FINGER_SCROLL || mode == Mode.TWO_FINGER_PINCH) {
            return null
        }

        if (mode == Mode.DEAD_ZONE_IGNORED || mode == Mode.LONG_PRESS_CONSUMED || mode == Mode.RIM_CONSUMED) {
            return null
        }

        if (p.id != primaryId) {
            return null
        }

        val dx = p.x - lastX
        val dy = p.y - lastY
        val dtMs = (timeMs - lastMoveTimeMs).coerceAtLeast(1L)
        val totalTravel = hypot(p.x - downX, p.y - downY)

        when (mode) {
            Mode.RIM_CANDIDATE -> {
                val r = radiusFromCenter(p.x, p.y)
                val angle = angleFromCenter(p.x, p.y)
                val inwardDelta = rimStartRadius - r
                val angularSweep = abs(normalizeAngleDiff(angle - rimStartAngleRad))

                val flickThresholdPx = config.radius * config.flickInwardFraction
                if (inwardDelta >= flickThresholdPx && (timeMs - downTimeMs) <= config.flickMaxDurationMs) {
                    val action = edgeFlickForStartAngle(rimStartAngleRad)
                    if (action != null) {
                        commands.add(WatchPadProtocol.keyAction(action))
                        haptics.add(HapticCue.FLICK)
                    }
                    mode = Mode.RIM_CONSUMED
                    return null
                }

                if (angularSweep >= config.bezelStepAngleRad * 0.7f) {
                    mode = Mode.BEZEL_RING_SCROLL
                    rimLastAngleRad = rimStartAngleRad
                    rimAccumAngleRad = 0f
                    return processBezelRingMove(angle, commands, haptics)
                }

                // If pointer started inside active pad rim (outside deadzone) and moved slowly inward past slop, fall back to drag
                if (rimStartRadius <= config.radius - config.deadZonePx && totalTravel >= config.touchSlopPx * 1.5f && (timeMs - downTimeMs) > config.flickMaxDurationMs) {
                    mode = Mode.ONE_FINGER_DRAG
                    lastX = p.x
                    lastY = p.y
                    lastMoveTimeMs = timeMs
                }
            }

            Mode.BEZEL_RING_SCROLL -> {
                val angle = angleFromCenter(p.x, p.y)
                return processBezelRingMove(angle, commands, haptics)
            }

            Mode.ONE_FINGER_PENDING -> {
                if (totalTravel >= config.touchSlopPx) {
                    mode = Mode.ONE_FINGER_DRAG
                    emitAcceleratedMove(p.x - downX, p.y - downY, dtMs, commands)
                }
            }

            Mode.ONE_FINGER_DRAG -> {
                emitAcceleratedMove(dx, dy, dtMs, commands)
            }

            Mode.DOUBLE_TAP_HOLD_PENDING -> {
                if (totalTravel >= config.touchSlopPx) {
                    mode = Mode.DOUBLE_TAP_DRAGGING
                    commands.add(WatchPadProtocol.downLeft())
                    haptics.add(HapticCue.CLICK)
                    emitAcceleratedMove(p.x - downX, p.y - downY, dtMs, commands)
                }
            }

            Mode.DOUBLE_TAP_DRAGGING -> {
                emitAcceleratedMove(dx, dy, dtMs, commands)
            }

            else -> Unit
        }

        lastX = p.x
        lastY = p.y
        lastMoveTimeMs = timeMs
        return null
    }

    private fun startSinglePointer(p: TouchPoint, timeMs: Long) {
        primaryId = p.id
        downX = p.x
        downY = p.y
        lastX = p.x
        lastY = p.y
        downTimeMs = timeMs
        lastMoveTimeMs = timeMs
        accDx = 0f
        accDy = 0f

        val r = radiusFromCenter(p.x, p.y)
        val rimInnerRadius = config.radius * (1f - config.bezelOuterRimFraction)
        val deadZoneInnerRadius = (config.radius - config.deadZonePx).coerceAtLeast(0f)

        if (r >= rimInnerRadius) {
            // Outer 12% rim: eligible for circular bezel scroll OR 4-way inward edge flick.
            // If neither triggers and r > deadZoneInnerRadius, lifting silently drops it (palm/sleeve rejection).
            mode = Mode.RIM_CANDIDATE
            rimStartRadius = r
            rimStartAngleRad = angleFromCenter(p.x, p.y)
            rimLastAngleRad = rimStartAngleRad
            rimAccumAngleRad = 0f
            return
        }

        if (r > deadZoneInnerRadius) {
            mode = Mode.DEAD_ZONE_IGNORED
            return
        }

        val isDoubleTap = (timeMs - lastSingleTapUpTimeMs) <= config.doubleTapWindowMs &&
            hypot(p.x - lastSingleTapX, p.y - lastSingleTapY) <= config.doubleTapMaxDistancePx

        mode = if (isDoubleTap) Mode.DOUBLE_TAP_HOLD_PENDING else Mode.ONE_FINGER_PENDING
    }

    private fun handleMultiPointer(
        pointers: List<TouchPoint>,
        timeMs: Long,
        commands: MutableList<String>,
        haptics: MutableList<HapticCue>
    ) {
        // Release active double-tap drag if a second finger joins
        if (mode == Mode.DOUBLE_TAP_DRAGGING) {
            commands.add(WatchPadProtocol.upLeft())
        }

        val cx = (pointers[0].x + pointers[1].x) * 0.5f
        val cy = (pointers[0].y + pointers[1].y) * 0.5f
        val span = hypot(pointers[1].x - pointers[0].x, pointers[1].y - pointers[0].y)

        if (mode != Mode.TWO_FINGER_PENDING && mode != Mode.TWO_FINGER_SCROLL && mode != Mode.TWO_FINGER_PINCH) {
            mode = Mode.TWO_FINGER_PENDING
            twoFingerDownTimeMs = timeMs
            twoFingerStartCentroidX = cx
            twoFingerStartCentroidY = cy
            twoFingerLastCentroidY = cy
            twoFingerStartSpan = span
            twoFingerLastSpan = span
            scrollAccum = 0f
            pinchAccum = 0f
            return
        }

        val dy = cy - twoFingerLastCentroidY
        val dSpan = span - twoFingerLastSpan
        twoFingerLastCentroidY = cy
        twoFingerLastSpan = span

        val totalCentroidTravel = hypot(cx - twoFingerStartCentroidX, cy - twoFingerStartCentroidY)
        val totalSpanDelta = span - twoFingerStartSpan
        if (mode == Mode.TWO_FINGER_PENDING) {
            val pinchSlopPx = config.touchSlopPx * 2.0f
            if (abs(totalSpanDelta) >= pinchSlopPx && abs(totalSpanDelta) > totalCentroidTravel * 1.1f) {
                mode = Mode.TWO_FINGER_PINCH
                accumulateAndEmitPinch(totalSpanDelta, commands)
                return
            }
            if (totalCentroidTravel >= config.touchSlopPx) {
                mode = Mode.TWO_FINGER_SCROLL
                // Include initial displacement so scroll feels immediate
                accumulateAndEmitScroll(cy - twoFingerStartCentroidY, commands)
                return
            }
            return
        }

        if (mode == Mode.TWO_FINGER_SCROLL) {
            accumulateAndEmitScroll(dy, commands)
        } else if (mode == Mode.TWO_FINGER_PINCH) {
            accumulateAndEmitPinch(dSpan, commands)
        }
    }

    private fun handleAllUp(
        timeMs: Long,
        commands: MutableList<String>,
        haptics: MutableList<HapticCue>
    ) {
        when (mode) {
            Mode.ONE_FINGER_PENDING -> {
                if ((timeMs - downTimeMs) < config.longPressTimeoutMs) {
                    commands.add(WatchPadProtocol.clickLeft())
                    haptics.add(HapticCue.CLICK)
                    lastSingleTapUpTimeMs = timeMs
                    lastSingleTapX = downX
                    lastSingleTapY = downY
                }
            }

            Mode.DOUBLE_TAP_HOLD_PENDING -> {
                // Quick second tap -> standard double-click (second C L)
                commands.add(WatchPadProtocol.clickLeft())
                haptics.add(HapticCue.CLICK)
                lastSingleTapUpTimeMs = -10_000L
            }

            Mode.DOUBLE_TAP_DRAGGING -> {
                commands.add(WatchPadProtocol.upLeft())
                lastSingleTapUpTimeMs = -10_000L
            }

            Mode.TWO_FINGER_PENDING -> {
                if ((timeMs - twoFingerDownTimeMs) <= 320L) {
                    val cmd = when (config.twoFingerTapAction) {
                        TwoFingerTapAction.LEFT_CLICK -> WatchPadProtocol.clickLeft()
                        TwoFingerTapAction.RIGHT_CLICK -> WatchPadProtocol.clickRight()
                        TwoFingerTapAction.ALT_TAB -> WatchPadProtocol.keyAction(EdgeFlickAction.ALTTAB)
                    }
                    commands.add(cmd)
                    haptics.add(
                        if (config.twoFingerTapAction == TwoFingerTapAction.ALT_TAB) {
                            HapticCue.FLICK
                        } else {
                            HapticCue.CLICK
                        }
                    )
                }
            }

            Mode.RIM_CANDIDATE -> {
                // Only treat as a tap if it was strictly inside the 6dp dead zone;
                // touches in the outer 6dp dead zone are rejected as palm/sleeve grazes.
                val deadZoneInnerRadius = (config.radius - config.deadZonePx).coerceAtLeast(0f)
                if (rimStartRadius <= deadZoneInnerRadius && (timeMs - downTimeMs) < config.longPressTimeoutMs) {
                    commands.add(WatchPadProtocol.clickLeft())
                    haptics.add(HapticCue.CLICK)
                }
            }

            else -> Unit
        }

        mode = Mode.IDLE
        primaryId = -1L
        accDx = 0f
        accDy = 0f
        scrollAccum = 0f
        pinchAccum = 0f
    }

    /**
     * Two-finger pinch-to-zoom: spreading fingers apart (dSpan > 0) emits positive P 120 (Ctrl+Wheel UP / zoom IN),
     * pinching together (dSpan < 0) emits negative P -120 (Ctrl+Wheel DOWN / zoom OUT).
     */
    private fun accumulateAndEmitPinch(dSpan: Float, commands: MutableList<String>) {
        if (dSpan == 0f) return
        pinchAccum += dSpan
        val stepPx = 28f
        while (abs(pinchAccum) >= stepPx) {
            val notch = if (pinchAccum > 0f) 120 else -120
            commands.add(WatchPadProtocol.pinchZoom(notch))
            pinchAccum -= if (pinchAccum > 0f) stepPx else -stepPx
        }
    }

    /**
     * CRITICAL SIGN RULE:
     * 2-finger swipe UP (`dy < 0`) MUST send NEGATIVE `<delta>` (e.g. `S -120`) so Windows scrollbar moves DOWN.
     * 2-finger swipe DOWN (`dy > 0`) MUST send POSITIVE `<delta>` (e.g. `S 120`) so Windows scrollbar moves UP.
     */
    private fun accumulateAndEmitScroll(dy: Float, commands: MutableList<String>) {
        if (dy == 0f) return
        scrollAccum += dy * config.sensitivity.scrollGain
        val emitInt = scrollAccum.roundToInt()
        if (abs(emitInt) >= 6) {
            commands.add(WatchPadProtocol.scroll(emitInt))
            scrollAccum -= emitInt
        }
    }

    /**
     * Velocity-curved pointer acceleration so a 44mm watch screen crosses a 1080p monitor effortlessly
     * while preserving sub-pixel precision for slow targeting.
     */
    private fun emitAcceleratedMove(rawDx: Float, rawDy: Float, dtMs: Long, commands: MutableList<String>) {
        val dist = hypot(rawDx, rawDy)
        if (dist <= 0.001f) return

        val velocityPxPerMs = dist / dtMs.coerceIn(4L, 50L).toFloat()
        // Smooth nonlinear ramp: slow (~0.05 px/ms) -> baseGain, fast (~1.2 px/ms) -> maxGain
        val normalizedSpeed = (velocityPxPerMs / 1.1f).coerceIn(0f, 1.4f)
        val curve = normalizedSpeed.toDouble().pow(1.45).toFloat().coerceIn(0f, 1f)
        val gain = config.sensitivity.baseGain + (config.sensitivity.maxGain - config.sensitivity.baseGain) * curve

        accDx += rawDx * gain
        accDy += rawDy * gain

        val outX = accDx.roundToInt()
        val outY = accDy.roundToInt()
        if (outX != 0 || outY != 0) {
            accDx -= outX
            accDy -= outY
            commands.add(WatchPadProtocol.move(outX, outY))
        }
    }

    private fun processBezelRingMove(
        currentAngleRad: Float,
        commands: MutableList<String>,
        haptics: MutableList<HapticCue>
    ): Float {
        val diff = normalizeAngleDiff(currentAngleRad - rimLastAngleRad)
        rimLastAngleRad = currentAngleRad
        rimAccumAngleRad += diff

        val step = config.bezelStepAngleRad
        val steps = (rimAccumAngleRad / step).toInt()
        if (steps != 0) {
            rimAccumAngleRad -= steps * step
            val unit = if (steps > 0) 1 else -1
            repeat(abs(steps)) {
                commands.add(WatchPadProtocol.bezel(unit))
                haptics.add(HapticCue.BEZEL_TICK)
            }
        }
        return Math.toDegrees(currentAngleRad.toDouble()).toFloat()
    }

    private fun radiusFromCenter(x: Float, y: Float): Float =
        hypot(x - config.centerX, y - config.centerY)

    /**
     * Screen coordinates: +x is right (3 o'clock = 0 rad), +y is down (6 o'clock = +PI/2),
     * -x is left (9 o'clock = +-PI), -y is up (12 o'clock = -PI/2).
     */
    private fun angleFromCenter(x: Float, y: Float): Float =
        atan2((y - config.centerY).toDouble(), (x - config.centerX).toDouble()).toFloat()

    private fun normalizeAngleDiff(diff: Float): Float {
        var d = diff
        while (d > PI) d -= (2.0 * PI).toFloat()
        while (d < -PI) d += (2.0 * PI).toFloat()
        return d
    }

    private fun edgeFlickForStartAngle(startAngleRad: Float): EdgeFlickAction? {
        val deg = Math.toDegrees(startAngleRad.toDouble()) // -180..180
        return when {
            // 3 o'clock (right edge) -> inward = FWD
            deg in -40.0..40.0 -> EdgeFlickAction.FWD
            // 6 o'clock (bottom edge) -> inward = PLAYPAUSE
            deg in 50.0..130.0 -> EdgeFlickAction.PLAYPAUSE
            // 12 o'clock (top edge) -> inward = ALTTAB
            deg in -130.0..-50.0 -> EdgeFlickAction.ALTTAB
            // 9 o'clock (left edge) -> inward = BACK
            deg >= 140.0 || deg <= -140.0 -> EdgeFlickAction.BACK
            else -> null
        }
    }
}
