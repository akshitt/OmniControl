package com.watchpad.phone

import com.watchpad.phone.gesture.PhoneGestureConfig
import com.watchpad.phone.gesture.PhoneTrackpadEngine
import com.watchpad.phone.gesture.TouchPoint
import com.watchpad.phone.keyboard.KeyPoint
import com.watchpad.phone.keyboard.PhoneKeyboardLayout
import com.watchpad.phone.keyboard.SwipeWordMatcher
import com.watchpad.phone.protocol.EdgeFlickAction
import com.watchpad.phone.protocol.TwoFingerTapAction
import com.watchpad.phone.protocol.WatchPadProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.min

class PhoneControllerTest {

    private fun cfg(twoFinger: TwoFingerTapAction = TwoFingerTapAction.LEFT_CLICK) =
        PhoneGestureConfig(
            screenWidthPx = 1080f,
            screenHeightPx = 1900f,
            leftEdgeGuardPx = 36f,
            touchSlopPx = 12f,
            twoFingerTapAction = twoFinger
        )

    @Test
    fun protocolParityWithWindowsReceiver() {
        assertEquals("7b5c9f10-4e2a-4d88-9c31-6a1f0e8b2d40", WatchPadProtocol.SERVICE_UUID.toString())
        assertEquals("7b5c9f10-4e2a-4d88-9c31-6a1f0e8b2d41", WatchPadProtocol.AUDIO_SERVICE_UUID.toString())
        assertEquals("Z 1.38\n", WatchPadProtocol.zoom(1.38f))
        assertEquals("Z 1.00\n", WatchPadProtocol.zoom(0.4f))
        assertEquals("Z 1.75\n", WatchPadProtocol.zoom(2.8f))
        assertEquals("T aGVsbG8g\n", WatchPadProtocol.text("hello "))
        assertEquals("K VID_PLAY\n", WatchPadProtocol.keyAction(EdgeFlickAction.VID_PLAY))
        assertEquals("K VID_FS_FILL\n", WatchPadProtocol.keyAction(EdgeFlickAction.VID_FS_FILL))
    }

    @Test
    fun tapClickAndCurvedLeftEdgeGuard() {
        val engine = PhoneTrackpadEngine(cfg())
        engine.onPointerEvent(listOf(TouchPoint(1, 500f, 800f)), 1000L)
        assertEquals(listOf("C L\n"), engine.onPointerEvent(emptyList(), 1080L).commands)

        // Accidental grip on left curved edge must be ignored
        engine.onPointerEvent(listOf(TouchPoint(2, 18f, 900f)), 2000L)
        engine.onPointerEvent(listOf(TouchPoint(2, 140f, 900f)), 2040L)
        assertTrue(engine.onPointerEvent(emptyList(), 2080L).commands.isEmpty())
    }

    @Test
    fun twoFingerTapRespectsOptions() {
        val left = PhoneTrackpadEngine(cfg(TwoFingerTapAction.LEFT_CLICK))
        left.onPointerEvent(listOf(TouchPoint(1, 400f, 800f), TouchPoint(2, 600f, 800f)), 1000L)
        assertEquals(listOf("C L\n"), left.onPointerEvent(emptyList(), 1100L).commands)

        val altTab = PhoneTrackpadEngine(cfg(TwoFingerTapAction.ALT_TAB))
        altTab.onPointerEvent(listOf(TouchPoint(1, 400f, 800f), TouchPoint(2, 600f, 800f)), 1000L)
        assertEquals(listOf("K ALTTAB\n"), altTab.onPointerEvent(emptyList(), 1100L).commands)
    }

    @Test
    fun scrollSignRuleAndRightRail() {
        val engine = PhoneTrackpadEngine(cfg())

        // 2-finger swipe UP (dy < 0) -> NEGATIVE S (scrollbar DOWN)
        engine.onPointerEvent(listOf(TouchPoint(1, 400f, 1000f), TouchPoint(2, 600f, 1000f)), 1000L)
        val up = engine.onPointerEvent(listOf(TouchPoint(1, 400f, 940f), TouchPoint(2, 600f, 940f)), 1030L)
        assertTrue(up.commands.isNotEmpty())
        assertTrue(up.commands.first().trim().removePrefix("S ").toInt() < 0)
        engine.onPointerEvent(emptyList(), 1060L)

        // 2-finger swipe DOWN (dy > 0) -> POSITIVE S (scrollbar UP)
        engine.onPointerEvent(listOf(TouchPoint(3, 400f, 900f), TouchPoint(4, 600f, 900f)), 2000L)
        val down = engine.onPointerEvent(listOf(TouchPoint(3, 400f, 970f), TouchPoint(4, 600f, 970f)), 2030L)
        assertTrue(down.commands.isNotEmpty())
        assertTrue(down.commands.first().trim().removePrefix("S ").toInt() > 0)
        engine.onPointerEvent(emptyList(), 2060L)

        // Right-edge thumb scroll rail
        val railUp = engine.onScrollRailDelta(-45f)
        assertTrue(railUp.commands.first().trim().removePrefix("S ").toInt() < 0)
        engine.resetScrollRail()
        val railDown = engine.onScrollRailDelta(45f)
        assertTrue(railDown.commands.first().trim().removePrefix("S ").toInt() > 0)
    }

    @Test
    fun flatKeyboardLayoutAndSwipeDecoder() {
        val keys = PhoneKeyboardLayout.buildKeys(1080f, 720f, 16f, 14f)
        for (k in keys) {
            assertTrue(k.left >= 15f && k.right <= 1065f)
            assertTrue(k.top >= -1f && k.bottom <= 721f)
        }

        val centers = keys.mapNotNull { k -> k.letter?.lowercaseChar()?.let { it to k.center } }.toMap()
        val avgR = keys.filter { it.letter != null }.map { min(it.width, it.height) * 0.5f }.average().toFloat()
        val matcher = SwipeWordMatcher(listOf("the", "and", "hello", "watch", "swipe", "phone"))

        fun stroke(vararg chars: Char): List<KeyPoint> {
            val pts = mutableListOf<KeyPoint>()
            for (i in 0 until chars.size - 1) {
                val a = centers.getValue(chars[i])
                val b = centers.getValue(chars[i + 1])
                for (s in 0..4) {
                    val t = s / 5f
                    pts.add(KeyPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
                }
            }
            pts.add(centers.getValue(chars.last()))
            return pts
        }

        assertEquals("hello", matcher.decode(stroke('h', 'e', 'l', 'o'), centers, avgR))
        assertEquals("swipe", matcher.decode(stroke('s', 'w', 'i', 'p', 'e'), centers, avgR))
    }
}
