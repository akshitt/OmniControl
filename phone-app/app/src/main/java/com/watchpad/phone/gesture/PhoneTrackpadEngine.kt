package com.watchpad.phone.gesture

import com.watchpad.phone.protocol.Sensitivity
import com.watchpad.phone.protocol.TwoFingerTapAction
import com.watchpad.phone.protocol.WatchPadProtocol
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

data class TouchPoint(
    val id: Long,
    val x: Float,
    val y: Float
)

data class PhoneGestureConfig(
    val screenWidthPx: Float,
    val screenHeightPx: Float,
    val leftEdgeGuardPx: Float,
    val touchSlopPx: Float = 12f,
    val sensitivity: Sensitivity = Sensitivity.MEDIUM,
    val twoFingerTapAction: TwoFingerTapAction = TwoFingerTapAction.LEFT_CLICK,
    val longPressTimeoutMs: Long = 450L,
    val doubleTapWindowMs: Long = 260L,
    val doubleTapMaxDistancePx: Float = 56f
)

enum class HapticCue {
    CLICK,
    LONG_PRESS,
    TICK
}

data class GestureOutput(
    val commands: List<String> = emptyList(),
    val haptics: List<HapticCue> = emptyList()
)

/**
 * Pure Kotlin trackpad state machine optimized for Android touchscreens (curved-edge friendly).
 * Enforces identical WatchPad invariants:
 * - 1-finger tap -> C L (Left Click)
 * - 2-finger tap -> C L by default (cycles Left / Right / Alt+Tab)
 * - 2-finger swipe UP (dy < 0) -> NEGATIVE S -<delta> (scrollbar moves DOWN)
 * - Curved left-edge palm guard ignores accidental grip touches
 */
class PhoneTrackpadEngine(
    private var config: PhoneGestureConfig
) {
    private enum class Mode {
        IDLE,
        ONE_FINGER_PENDING,
        ONE_FINGER_DRAG,
        DOUBLE_TAP_HOLD_PENDING,
        DOUBLE_TAP_DRAGGING,
        LONG_PRESS_CONSUMED,
        TWO_FINGER_PENDING,
        TWO_FINGER_SCROLL,
        TWO_FINGER_PINCH,
        EDGE_GUARD_IGNORED
    }

    private var mode: Mode = Mode.IDLE
    private var primaryId: Long = -1L
    private var downX: Float = 0f
    private var downY: Float = 0f
    private var lastX: Float = 0f
    private var lastY: Float = 0f
    private var downTimeMs: Long = 0L
    private var lastMoveTimeMs: Long = 0L
    private var accDx: Float = 0f
    private var accDy: Float = 0f

    private var lastSingleTapUpTimeMs: Long = -10_000L
    private var lastSingleTapX: Float = 0f
    private var lastSingleTapY: Float = 0f

    private var twoFingerDownTimeMs: Long = 0L
    private var twoFingerStartCentroidX: Float = 0f
    private var twoFingerStartCentroidY: Float = 0f
    private var twoFingerLastCentroidY: Float = 0f
    private var twoFingerStartSpan: Float = 0f
    private var twoFingerLastSpan: Float = 0f
    private var scrollAccum: Float = 0f
    private var pinchAccum: Float = 0f

    fun updateConfig(newConfig: PhoneGestureConfig) {
        config = newConfig
    }

    fun isLongPressPending(): Boolean =
        mode == Mode.ONE_FINGER_PENDING || mode == Mode.DOUBLE_TAP_HOLD_PENDING

    fun onPointerEvent(pointers: List<TouchPoint>, timeMs: Long): GestureOutput {
        val commands = mutableListOf<String>()
        val haptics = mutableListOf<HapticCue>()

        when (pointers.size) {
            0 -> handleAllUp(timeMs, commands, haptics)
            1 -> handleSinglePointer(pointers[0], timeMs, commands, haptics)
            else -> handleMultiPointer(pointers, timeMs, commands)
        }
        return GestureOutput(commands, haptics)
    }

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
     * One-handed right-edge thumb scroll rail.
     * Same strict sign rule: drag UP (dy < 0) emits NEGATIVE S (scrollbar DOWN).
     */
    fun onScrollRailDelta(dy: Float): GestureOutput {
        val commands = mutableListOf<String>()
        accumulateAndEmitScroll(dy, commands)
        return GestureOutput(commands = commands)
    }

    fun resetScrollRail() {
        scrollAccum = 0f
    }

    private fun handleSinglePointer(
        pt: TouchPoint,
        timeMs: Long,
        commands: MutableList<String>,
        haptics: MutableList<HapticCue>
    ) {
        if (mode == Mode.IDLE || mode == Mode.TWO_FINGER_PENDING || mode == Mode.TWO_FINGER_SCROLL || mode == Mode.TWO_FINGER_PINCH) {
            if (mode != Mode.IDLE) {
                // Lifting second finger ends multi-touch cleanly without jumping cursor
                return
            }
            if (pt.x < config.leftEdgeGuardPx) {
                mode = Mode.EDGE_GUARD_IGNORED
                primaryId = pt.id
                return
            }

            primaryId = pt.id
            downX = pt.x
            downY = pt.y
            lastX = pt.x
            lastY = pt.y
            downTimeMs = timeMs
            lastMoveTimeMs = timeMs
            accDx = 0f
            accDy = 0f

            val dtSinceTap = timeMs - lastSingleTapUpTimeMs
            val distSinceTap = hypot(pt.x - lastSingleTapX, pt.y - lastSingleTapY)
            mode = if (dtSinceTap in 0L..config.doubleTapWindowMs && distSinceTap <= config.doubleTapMaxDistancePx) {
                Mode.DOUBLE_TAP_HOLD_PENDING
            } else {
                Mode.ONE_FINGER_PENDING
            }
            return
        }

        if (mode == Mode.EDGE_GUARD_IGNORED || mode == Mode.LONG_PRESS_CONSUMED) {
            return
        }

        if (pt.id != primaryId) {
            primaryId = pt.id
            lastX = pt.x
            lastY = pt.y
            lastMoveTimeMs = timeMs
            return
        }

        val dx = pt.x - lastX
        val dy = pt.y - lastY
        val dtMs = (timeMs - lastMoveTimeMs).coerceAtLeast(1L)
        lastX = pt.x
        lastY = pt.y
        lastMoveTimeMs = timeMs

        val totalMoved = hypot(pt.x - downX, pt.y - downY)

        when (mode) {
            Mode.ONE_FINGER_PENDING -> {
                if (totalMoved >= config.touchSlopPx) {
                    mode = Mode.ONE_FINGER_DRAG
                    emitAcceleratedMove(pt.x - downX, pt.y - downY, dtMs, commands)
                }
            }

            Mode.ONE_FINGER_DRAG -> emitAcceleratedMove(dx, dy, dtMs, commands)

            Mode.DOUBLE_TAP_HOLD_PENDING -> {
                if (totalMoved >= config.touchSlopPx) {
                    mode = Mode.DOUBLE_TAP_DRAGGING
                    commands.add(WatchPadProtocol.downLeft())
                    haptics.add(HapticCue.CLICK)
                    emitAcceleratedMove(dx, dy, dtMs, commands)
                }
            }

            Mode.DOUBLE_TAP_DRAGGING -> emitAcceleratedMove(dx, dy, dtMs, commands)

            else -> Unit
        }
    }

    private fun handleMultiPointer(
        pointers: List<TouchPoint>,
        timeMs: Long,
        commands: MutableList<String>
    ) {
        val cx = (pointers[0].x + pointers[1].x) * 0.5f
        val cy = (pointers[0].y + pointers[1].y) * 0.5f
        val span = hypot(pointers[1].x - pointers[0].x, pointers[1].y - pointers[0].y)

        if (mode != Mode.TWO_FINGER_PENDING && mode != Mode.TWO_FINGER_SCROLL && mode != Mode.TWO_FINGER_PINCH) {
            if (mode == Mode.DOUBLE_TAP_DRAGGING) {
                commands.add(WatchPadProtocol.upLeft())
            }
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

        if (mode == Mode.TWO_FINGER_PENDING) {
            val totalMove = hypot(cx - twoFingerStartCentroidX, cy - twoFingerStartCentroidY)
            val totalSpanDelta = span - twoFingerStartSpan
            val pinchSlopPx = config.touchSlopPx * 2.2f
            if (abs(totalSpanDelta) >= pinchSlopPx && abs(totalSpanDelta) > totalMove * 1.15f) {
                mode = Mode.TWO_FINGER_PINCH
                accumulateAndEmitPinch(totalSpanDelta, commands)
                return
            }
            if (totalMove >= config.touchSlopPx * 0.8f) {
                mode = Mode.TWO_FINGER_SCROLL
                accumulateAndEmitScroll(cy - twoFingerStartCentroidY, commands)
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
                        TwoFingerTapAction.ALT_TAB -> WatchPadProtocol.keyAction(
                            com.watchpad.phone.protocol.EdgeFlickAction.ALTTAB
                        )
                    }
                    commands.add(cmd)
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
        val stepPx = 38f
        while (abs(pinchAccum) >= stepPx) {
            val notch = if (pinchAccum > 0f) 120 else -120
            commands.add(WatchPadProtocol.pinchZoom(notch))
            pinchAccum -= if (pinchAccum > 0f) stepPx else -stepPx
        }
    }

    private fun accumulateAndEmitScroll(dy: Float, commands: MutableList<String>) {
        if (dy == 0f) return
        scrollAccum += dy * config.sensitivity.scrollGain * 0.72f
        val emitInt = scrollAccum.roundToInt()
        if (abs(emitInt) >= 6) {
            commands.add(WatchPadProtocol.scroll(emitInt))
            scrollAccum -= emitInt
        }
    }

    private fun emitAcceleratedMove(rawDx: Float, rawDy: Float, dtMs: Long, commands: MutableList<String>) {
        val dist = hypot(rawDx, rawDy)
        if (dist <= 0.001f) return

        val velocityPxPerMs = dist / dtMs.coerceIn(4L, 50L).toFloat()
        val normalizedSpeed = (velocityPxPerMs / 1.4f).coerceIn(0f, 1.4f)
        val curve = normalizedSpeed.toDouble().pow(1.40).toFloat().coerceIn(0f, 1f)
        val base = config.sensitivity.baseGain * 1.1f * 0.75f
        val max = config.sensitivity.maxGain * 1.0f * 0.75f
        val gain = base + (max - base) * curve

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
}
