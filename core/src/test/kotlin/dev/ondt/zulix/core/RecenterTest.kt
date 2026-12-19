package dev.ondt.zulix.core

import dev.ondt.zulix.core.content.longMessageHeight
import dev.ondt.zulix.core.content.recenteredTop
import dev.ondt.zulix.core.content.topAfterCondensing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Where a message goes after Show more or Show less, as the web app's recenter_view puts it. */
class RecenterTest {
    @Test fun aMessageInViewStays() {
        assertNull(recenteredTop(top = 0f, height = 300f, visibleHeight = 700f))
        assertNull(recenteredTop(top = 400f, height = 300f, visibleHeight = 700f))
    }

    @Test fun oneAboveGoesHalfWayDown() =
        assertEquals(350f, recenteredTop(top = -50f, height = 200f, visibleHeight = 700f))

    @Test fun oneBelowGoesASeventhOfTheWayDown() =
        assertEquals(100f, recenteredTop(top = 600f, height = 200f, visibleHeight = 700f)!!, 0.001f)

    @Test fun itStaysWhollyInViewWhereItFits() =
        assertEquals(200f, recenteredTop(top = -10f, height = 500f, visibleHeight = 700f))

    @Test fun oneTallerThanTheAreaGoesToItsTop() {
        assertEquals(0f, recenteredTop(top = -900f, height = 2000f, visibleHeight = 700f))
        assertEquals(0f, recenteredTop(top = 300f, height = 2000f, visibleHeight = 700f))
    }

    @Test fun afterCondensingOnlyATopAboveComesBack() {
        assertNull(topAfterCondensing(top = 100f, height = 200f, visibleHeight = 700f))
        // Its bottom below the area doesn't move it.
        assertNull(topAfterCondensing(top = 600f, height = 200f, visibleHeight = 700f))
        assertEquals(350f, topAfterCondensing(top = -900f, height = 200f, visibleHeight = 700f))
    }

    @Test fun aLongMessageOpensFromItsCondensedHeightToItsWholeOne() {
        assertEquals(136, longMessageHeight(136, 2000, 0f))
        assertEquals(1068, longMessageHeight(136, 2000, 0.5f))
        assertEquals(2000, longMessageHeight(136, 2000, 1f))
        assertEquals(136, longMessageHeight(136, 2000, -0.1f))
        // The emphasized easing doesn't overshoot, but a value past the end still stops there.
        assertEquals(2000, longMessageHeight(136, 2000, 1.2f))
    }
}
