package dev.ondt.zulix.core

import dev.ondt.zulix.core.content.ListPosition
import dev.ondt.zulix.core.content.PinnedEdge
import dev.ondt.zulix.core.content.longMessageHeight
import dev.ondt.zulix.core.content.pinnedPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Opening and closing a long message: its height on the way, and the edge that stays in place. */
class LongMessagesTest {
    @Test fun aLongMessageOpensFromItsCondensedHeightToItsWholeOne() {
        assertEquals(136, longMessageHeight(136, 2000, 0f))
        assertEquals(1068, longMessageHeight(136, 2000, 0.5f))
        assertEquals(2000, longMessageHeight(136, 2000, 1f))
        assertEquals(136, longMessageHeight(136, 2000, -0.1f))
        assertEquals(2000, longMessageHeight(136, 2000, 1.2f))
    }

    @Test fun showMoreHoldsTheTopByTheItemAbove() {
        // A row 300px tall whose bottom is 200px above the list's bottom: the item above starts 500px up.
        assertEquals(ListPosition(6, -500), pinnedPosition(PinnedEdge.TOP, index = 5, offset = 200, size = 300, itemCount = 10))
        // The newest message, partly below the bottom edge.
        assertEquals(ListPosition(1, -250), pinnedPosition(PinnedEdge.TOP, index = 0, offset = -50, size = 300, itemCount = 10))
        // The oldest item has nothing above it to hold on to.
        assertNull(pinnedPosition(PinnedEdge.TOP, index = 9, offset = 200, size = 300, itemCount = 10))
    }

    @Test fun showLessHoldsTheBottomByTheRowItself() {
        assertEquals(ListPosition(5, -200), pinnedPosition(PinnedEdge.BOTTOM, index = 5, offset = 200, size = 300, itemCount = 10))
        assertEquals(ListPosition(9, -200), pinnedPosition(PinnedEdge.BOTTOM, index = 9, offset = 200, size = 300, itemCount = 10))
        assertEquals(ListPosition(0, 50), pinnedPosition(PinnedEdge.BOTTOM, index = 0, offset = -50, size = 300, itemCount = 10))
    }
}
