package com.watchpad.wear

import com.watchpad.wear.gesture.GestureConfig
import com.watchpad.wear.gesture.HapticCue
import com.watchpad.wear.gesture.TouchPoint
import com.watchpad.wear.gesture.TrackpadGestureEngine
import com.watchpad.wear.protocol.BezelMode
import com.watchpad.wear.protocol.Sensitivity
import com.watchpad.wear.protocol.TwoFingerTapAction
import com.watchpad.wear.protocol.WatchPadProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class TrackpadGestureEngineTest {

    private fun defaultConfig(
        twoFingerTapAction: TwoFingerTapAction = TwoFingerTapAction.LEFT_CLICK,
        sensitivity: Sensitivity = Sensitivity.MEDIUM
    ) = GestureConfig(
        screenWidthPx = 400f,
        screenHeightPx = 400f,
        deadZonePx = 12f,
        touchSlopPx = 8f,
        sensitivity = sensitivity,
        twoFingerTapAction = twoFingerTapAction
    )

    @Test
    fun protocolFormattingAndHeartbeatParsing() {
        assertEquals("7b5c9f10-4e2a-4d88-9c31-6a1f0e8b2d40", WatchPadProtocol.SERVICE_UUID.toString())
        assertEquals("7b5c9f10-4e2a-4d88-9c31-6a1f0e8b2d41", WatchPadProtocol.AUDIO_SERVICE_UUID.toString())
        assertEquals("M 12 -5\n", WatchPadProtocol.move(12, -5))
        assertEquals("C L\n", WatchPadProtocol.clickLeft())
        assertEquals("C R\n", WatchPadProtocol.clickRight())
        assertEquals("D L\n", WatchPadProtocol.downLeft())
        assertEquals("U L\n", WatchPadProtocol.upLeft())
        assertEquals("S -120\n", WatchPadProtocol.scroll(-120))
        assertEquals("B 1\n", WatchPadProtocol.bezel(1))
        assertEquals("A VOLUME\n", WatchPadProtocol.bezelMode(BezelMode.VOLUME))
        assertEquals("H\n", WatchPadProtocol.heartbeat())

        assertEquals("CHROME", WatchPadProtocol.parseHeartbeatReply("OK CHROME\n"))
        assertEquals("DEFAULT", WatchPadProtocol.parseHeartbeatReply("OK"))
        assertEquals(null, WatchPadProtocol.parseHeartbeatReply("ERR"))
    }

    @Test
    fun oneFingerTapEmitsLeftClick() {
        val engine = TrackpadGestureEngine(defaultConfig())
        engine.onPointerEvent(listOf(TouchPoint(1, 200f, 200f)), 1000L)
        val up = engine.onPointerEvent(emptyList(), 1090L)
        assertEquals(listOf("C L\n"), up.commands)
    }

    @Test
    fun twoFingerTapDefaultsToLeftClickAndRespectsToggle() {
        val leftEngine = TrackpadGestureEngine(defaultConfig(TwoFingerTapAction.LEFT_CLICK))
        leftEngine.onPointerEvent(listOf(TouchPoint(1, 180f, 200f), TouchPoint(2, 220f, 200f)), 1000L)
        val leftUp = leftEngine.onPointerEvent(emptyList(), 1100L)
        assertEquals(listOf("C L\n"), leftUp.commands)

        val rightEngine = TrackpadGestureEngine(defaultConfig(TwoFingerTapAction.RIGHT_CLICK))
        rightEngine.onPointerEvent(listOf(TouchPoint(1, 180f, 200f), TouchPoint(2, 220f, 200f)), 1000L)
        val rightUp = rightEngine.onPointerEvent(emptyList(), 1100L)
        assertEquals(listOf("C R\n"), rightUp.commands)

        val altTabEngine = TrackpadGestureEngine(defaultConfig(TwoFingerTapAction.ALT_TAB))
        altTabEngine.onPointerEvent(listOf(TouchPoint(1, 180f, 200f), TouchPoint(2, 220f, 200f)), 1000L)
        val altTabUp = altTabEngine.onPointerEvent(emptyList(), 1100L)
        assertEquals(listOf("K ALTTAB\n"), altTabUp.commands)
    }

    @Test
    fun oneFingerLongPressEmitsRightClickAndSuppressesUpClick() {
        val engine = TrackpadGestureEngine(defaultConfig())
        engine.onPointerEvent(listOf(TouchPoint(1, 200f, 200f)), 1000L)
        val beforeTimeout = engine.onTimerTick(1400L)
        assertTrue(beforeTimeout.commands.isEmpty())

        val atTimeout = engine.onTimerTick(1450L)
        assertEquals(listOf("C R\n"), atTimeout.commands)
        assertEquals(listOf(HapticCue.LONG_PRESS), atTimeout.haptics)

        val up = engine.onPointerEvent(emptyList(), 1550L)
        assertTrue(up.commands.isEmpty())
    }

    @Test
    fun doubleTapAndHoldDragEmitsDownMoveUp() {
        val engine = TrackpadGestureEngine(defaultConfig())
        // First tap
        engine.onPointerEvent(listOf(TouchPoint(1, 200f, 200f)), 1000L)
        val tap1Up = engine.onPointerEvent(emptyList(), 1060L)
        assertEquals(listOf("C L\n"), tap1Up.commands)

        // Second tap down within window + move
        engine.onPointerEvent(listOf(TouchPoint(2, 202f, 201f)), 1180L)
        val dragMove = engine.onPointerEvent(listOf(TouchPoint(2, 225f, 201f)), 1210L)
        assertTrue(dragMove.commands.first() == "D L\n")
        assertTrue(dragMove.commands.any { it.startsWith("M ") })

        val dragUp = engine.onPointerEvent(emptyList(), 1260L)
        assertEquals(listOf("U L\n"), dragUp.commands)
    }

    @Test
    fun twoFingerScrollSignRuleIsStrictlyEnforced() {
        val engine = TrackpadGestureEngine(defaultConfig())

        // 2-finger swipe UP (dy < 0) MUST send NEGATIVE delta so Windows scrollbar moves DOWN
        engine.onPointerEvent(listOf(TouchPoint(1, 180f, 240f), TouchPoint(2, 220f, 240f)), 1000L)
        val swipeUp = engine.onPointerEvent(listOf(TouchPoint(1, 180f, 210f), TouchPoint(2, 220f, 210f)), 1020L)
        assertTrue("Expected scroll command on swipe up", swipeUp.commands.isNotEmpty())
        val upDelta = swipeUp.commands.first().trim().removePrefix("S ").toInt()
        assertTrue("2-finger swipe UP (dy < 0) must emit NEGATIVE delta, got $upDelta", upDelta < 0)

        engine.onPointerEvent(emptyList(), 1050L)

        // 2-finger swipe DOWN (dy > 0) MUST send POSITIVE delta so Windows scrollbar moves UP
        engine.onPointerEvent(listOf(TouchPoint(3, 180f, 160f), TouchPoint(4, 220f, 160f)), 2000L)
        val swipeDown = engine.onPointerEvent(listOf(TouchPoint(3, 180f, 195f), TouchPoint(4, 220f, 195f)), 2020L)
        assertTrue("Expected scroll command on swipe down", swipeDown.commands.isNotEmpty())
        val downDelta = swipeDown.commands.first().trim().removePrefix("S ").toInt()
        assertTrue("2-finger swipe DOWN (dy > 0) must emit POSITIVE delta, got $downDelta", downDelta > 0)
    }

    @Test
    fun velocityCurvedAccelerationScalesFastSwipesHigherThanSlowDrags() {
        val slowEngine = TrackpadGestureEngine(defaultConfig())
        slowEngine.onPointerEvent(listOf(TouchPoint(1, 150f, 200f)), 1000L)
        slowEngine.onPointerEvent(listOf(TouchPoint(1, 160f, 200f)), 1050L) // exit slop
        val slowMove = slowEngine.onPointerEvent(listOf(TouchPoint(1, 164f, 200f)), 1100L) // 4px in 50ms
        val slowDx = slowMove.commands.first().trim().split(" ")[1].toInt()

        val fastEngine = TrackpadGestureEngine(defaultConfig())
        fastEngine.onPointerEvent(listOf(TouchPoint(1, 150f, 200f)), 1000L)
        fastEngine.onPointerEvent(listOf(TouchPoint(1, 160f, 200f)), 1010L) // exit slop
        val fastMove = fastEngine.onPointerEvent(listOf(TouchPoint(1, 184f, 200f)), 1020L) // 24px in 10ms
        val fastDx = fastMove.commands.first().trim().split(" ")[1].toInt()

        val slowGain = slowDx / 4f
        val fastGain = fastDx / 24f
        assertTrue("Fast gain ($fastGain) should significantly exceed slow gain ($slowGain)", fastGain > slowGain * 2f)
    }

    @Test
    fun fourWayBezelEdgeInwardFlicks() {
        val engine = TrackpadGestureEngine(defaultConfig())

        // 9 o'clock (left edge, x=8, y=200) -> inward = K BACK
        engine.onPointerEvent(listOf(TouchPoint(1, 8f, 200f)), 1000L)
        val back = engine.onPointerEvent(listOf(TouchPoint(1, 75f, 200f)), 1080L)
        assertEquals(listOf("K BACK\n"), back.commands)
        engine.onPointerEvent(emptyList(), 1100L)

        // 3 o'clock (right edge, x=392, y=200) -> inward = K FWD
        engine.onPointerEvent(listOf(TouchPoint(2, 392f, 200f)), 2000L)
        val fwd = engine.onPointerEvent(listOf(TouchPoint(2, 320f, 200f)), 2080L)
        assertEquals(listOf("K FWD\n"), fwd.commands)
        engine.onPointerEvent(emptyList(), 2100L)

        // 12 o'clock (top edge, x=200, y=8) -> inward = K ALTTAB
        engine.onPointerEvent(listOf(TouchPoint(3, 200f, 8f)), 3000L)
        val alttab = engine.onPointerEvent(listOf(TouchPoint(3, 200f, 80f)), 3080L)
        assertEquals(listOf("K ALTTAB\n"), alttab.commands)
        engine.onPointerEvent(emptyList(), 3100L)

        // 6 o'clock (bottom edge, x=200, y=392) -> inward = K PLAYPAUSE
        engine.onPointerEvent(listOf(TouchPoint(4, 200f, 392f)), 4000L)
        val playPause = engine.onPointerEvent(listOf(TouchPoint(4, 200f, 320f)), 4080L)
        assertEquals(listOf("K PLAYPAUSE\n"), playPause.commands)
    }

    @Test
    fun circularOuterRingBezelAndRotaryEmitSignedStepsWithHaptics() {
        val engine = TrackpadGestureEngine(defaultConfig())
        val radius = 190f // within outer 12% rim of R=200
        val startAngle = 0.0
        engine.onPointerEvent(
            listOf(TouchPoint(1, 200f + (radius * cos(startAngle)).toFloat(), 200f + (radius * sin(startAngle)).toFloat())),
            1000L
        )
        // Move clockwise by 25 degrees
        val cwAngle = 25.0 * PI / 180.0
        val cwOut = engine.onPointerEvent(
            listOf(TouchPoint(1, 200f + (radius * cos(cwAngle)).toFloat(), 200f + (radius * sin(cwAngle)).toFloat())),
            1040L
        )
        assertEquals(listOf("B 1\n"), cwOut.commands)
        assertEquals(listOf(HapticCue.BEZEL_TICK), cwOut.haptics)
        engine.onPointerEvent(emptyList(), 1060L)

        // Rotary hardware/bezel input CCW
        val rotaryOut = engine.onRotaryDelta(-60f)
        assertEquals(listOf("B -1\n"), rotaryOut.commands)
        assertEquals(listOf(HapticCue.BEZEL_TICK), rotaryOut.haptics)
    }

    @Test
    fun outerDeadZoneRejectsAccidentalPalmGraze() {
        val engine = TrackpadGestureEngine(defaultConfig())
        // Touch inside outer 6dp (12px) dead zone at r=196 (R=200) and lift without flick/bezel
        engine.onPointerEvent(listOf(TouchPoint(1, 396f, 200f)), 1000L)
        val up = engine.onPointerEvent(emptyList(), 1080L)
        assertTrue("Palm/sleeve touch in outer dead-zone must be ignored", up.commands.isEmpty())
    }
}
