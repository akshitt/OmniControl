package com.watchpad.wear

import com.watchpad.wear.keyboard.ConvexDomeLayout
import com.watchpad.wear.keyboard.DomeKeyKind
import com.watchpad.wear.keyboard.KeyPoint
import com.watchpad.wear.keyboard.SwipeWordMatcher
import com.watchpad.wear.protocol.EdgeFlickAction
import com.watchpad.wear.protocol.WatchPadProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot
import kotlin.math.min

class SwipeKeyboardDecoderTest {

    @Test
    fun textAndKeyboardHotkeysEncodeCleanly() {
        assertEquals("T aGVsbG8g\n", WatchPadProtocol.text("hello "))
        assertEquals("K BACKSPACE\n", WatchPadProtocol.keyAction(EdgeFlickAction.BACKSPACE))
        assertEquals("K ENTER\n", WatchPadProtocol.keyAction(EdgeFlickAction.ENTER))
        assertEquals("K VID_PLAY\n", WatchPadProtocol.keyAction(EdgeFlickAction.VID_PLAY))
        assertEquals("K VID_SUBTITLES\n", WatchPadProtocol.keyAction(EdgeFlickAction.VID_SUBTITLES))
        assertEquals("K VID_FS_FIT\n", WatchPadProtocol.keyAction(EdgeFlickAction.VID_FS_FIT))
        assertEquals("K VID_FS_MID\n", WatchPadProtocol.keyAction(EdgeFlickAction.VID_FS_MID))
        assertEquals("K VID_FS_FILL\n", WatchPadProtocol.keyAction(EdgeFlickAction.VID_FS_FILL))
        assertEquals("K VID_FS_EXIT\n", WatchPadProtocol.keyAction(EdgeFlickAction.VID_FS_EXIT))
    }

    @Test
    fun zoomProtocolFormatsAndClamps() {
        assertEquals("Z 1.38\n", WatchPadProtocol.zoom(1.38f))
        assertEquals("Z 1.00\n", WatchPadProtocol.zoom(0.5f))
        assertEquals("Z 1.75\n", WatchPadProtocol.zoom(2.5f))
    }

    @Test
    fun convexDomeLayoutStaysInsideCircleAndPlacesBackBelowEnter() {
        val keys = ConvexDomeLayout.buildKeys(450f, 450f)
        val cx = 225f
        val cy = 225f
        val r = 225f

        for (key in keys) {
            assertTrue("${key.id} inscribedWidth must be positive", key.inscribedWidth > 14f)
            assertTrue("${key.id} inscribedHeight must be positive", key.inscribedHeight > 14f)
            for (corner in key.corners) {
                val dist = hypot(corner.x - cx, corner.y - cy)
                assertTrue("${key.id} corner ($dist) must stay inside watch radius ($r)", dist <= r)
            }
        }

        val enterKey = keys.first { it.kind == DomeKeyKind.ENTER }
        val micKey = keys.first { it.kind == DomeKeyKind.MIC }
        val backKey = keys.first { it.kind == DomeKeyKind.BACK }
        assertTrue("Mic button must sit below Enter on left", micKey.center.y > enterKey.center.y && micKey.center.x < cx)
        assertTrue("Back button must sit below Enter on right", backKey.center.y > enterKey.center.y && backKey.center.x > cx)
        assertNotNull(ConvexDomeLayout.hitTest(keys, micKey.center.x, micKey.center.y))
        assertEquals(DomeKeyKind.MIC, ConvexDomeLayout.hitTest(keys, micKey.center.x, micKey.center.y)?.kind)
        assertNotNull(ConvexDomeLayout.hitTest(keys, backKey.center.x, backKey.center.y))
        assertEquals(DomeKeyKind.BACK, ConvexDomeLayout.hitTest(keys, backKey.center.x, backKey.center.y)?.kind)
    }

    @Test
    fun swipeDecoderMatchesIntendedWordsOnDomeKeys() {
        val keys = ConvexDomeLayout.buildKeys(450f, 450f)
        val centers = keys.mapNotNull { k -> k.letter?.lowercaseChar()?.let { it to k.center } }.toMap()
        val avgRadius = keys.filter { it.kind == DomeKeyKind.LETTER }
            .map { min(it.inscribedWidth, it.inscribedHeight) * 0.5f }
            .average().toFloat()

        val matcher = SwipeWordMatcher(
            listOf("the", "and", "hello", "world", "watch", "swipe", "keyboard", "help", "hold", "hero")
        )

        fun buildSyntheticStroke(vararg chars: Char): List<KeyPoint> {
            val pts = mutableListOf<KeyPoint>()
            for (i in 0 until chars.size - 1) {
                val a = centers.getValue(chars[i])
                val b = centers.getValue(chars[i + 1])
                for (step in 0..4) {
                    val t = step / 5f
                    pts.add(KeyPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
                }
            }
            pts.add(centers.getValue(chars.last()))
            return pts
        }

        assertEquals("hello", matcher.decode(buildSyntheticStroke('h', 'e', 'l', 'o'), centers, avgRadius))
        assertEquals("watch", matcher.decode(buildSyntheticStroke('w', 'a', 't', 'c', 'h'), centers, avgRadius))
        assertEquals("swipe", matcher.decode(buildSyntheticStroke('s', 'w', 'i', 'p', 'e'), centers, avgRadius))

        // Noisy / slightly off-center swipe (shifted by ~10px) should still match "hello"
        val noisyHello = buildSyntheticStroke('h', 'e', 'l', 'o').map { KeyPoint(it.x + 10f, it.y - 8f) }
        assertEquals("hello", matcher.decode(noisyHello, centers, avgRadius))
    }
}
