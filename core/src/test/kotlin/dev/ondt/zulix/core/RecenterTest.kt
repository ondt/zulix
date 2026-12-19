package dev.ondt.zulix.core

import dev.ondt.zulix.core.content.recenteredTop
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
}
