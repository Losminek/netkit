package cz.netkit.app.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScrollingHeaderTest {
    @Test fun endRemainsReachableWhenCompactViewportGrows() {
        val expandedViewport = 400
        val compactViewport = 480
        for (height in listOf(401, 479, 480, 481, 900)) {
            val expandedEnd = height - expandedViewport
            val collapsed = headerAfterScroll(false, expandedEnd > 0, false, towardStart = false)
            assertTrue(collapsed)

            // LazyColumn clamps the old end offset after its viewport grows.
            val compactEnd = (height - compactViewport).coerceAtLeast(0)
            val afterMeasure = headerAfterScroll(collapsed, compactEnd > 0, false, towardStart = false)
            assertTrue(afterMeasure, "content height $height")
            assertTrue(height <= compactEnd + if (afterMeasure) compactViewport else expandedViewport)

            // A downward drag still reaches the header when the list now consumes zero pixels.
            assertFalse(headerAfterScroll(afterMeasure, false, false, towardStart = true))
        }
    }

    @Test fun bothPanesMustReturnToStart() {
        for (right in listOf(true, false)) {
            assertTrue(headerAfterScroll(false, !right, right, towardStart = false))
            assertTrue(headerAfterScroll(true, !right, right, towardStart = true))
        }
        assertFalse(headerAfterScroll(true, false, false, towardStart = true))
        assertFalse(headerAfterScroll(false, false, false, towardStart = false))
    }
}
