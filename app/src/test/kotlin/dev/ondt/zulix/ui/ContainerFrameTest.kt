package dev.ondt.zulix.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Test

class ContainerFrameTest {
    private val screen = Rect(Offset.Zero, Size(400f, 900f))
    private val fab = Rect(Offset(328f, 800f), Size(56f, 56f))

    private fun assertRect(expected: Rect, actual: Rect) {
        assertEquals("left", expected.left, actual.left, 0.01f)
        assertEquals("top", expected.top, actual.top, 0.01f)
        assertEquals("right", expected.right, actual.right, 0.01f)
        assertEquals("bottom", expected.bottom, actual.bottom, 0.01f)
    }

    @Test fun openingStartsAsTheButtonAndEndsAsTheScreen() {
        val start = ContainerFrame.of(fab, screen, 0f, entering = true)
        assertRect(fab, start.mask)
        assertRect(fab, start.from)
        assertEquals(0f, start.incomingAlpha)
        val end = ContainerFrame.of(fab, screen, 1f, entering = true)
        assertRect(screen, end.mask)
        assertRect(screen, end.to)
        assertEquals(1f, end.incomingAlpha)
        assertEquals(1f, end.shape)
    }

    @Test fun goingBackStartsAsTheScreenAndEndsAsTheButton() {
        val start = ContainerFrame.of(screen, fab, 0f, entering = false)
        assertRect(screen, start.mask)
        assertEquals(0f, start.incomingAlpha)
        assertEquals(0f, start.shape)
        val end = ContainerFrame.of(screen, fab, 1f, entering = false)
        assertRect(fab, end.mask)
        assertRect(fab, end.to)
        assertEquals(1f, end.incomingAlpha)
    }

    /** Fit mode "auto" picks the width here: both contents are as wide as the container, top aligned. */
    @Test fun halfwayBothAreScaledToTheContainersWidth() {
        val frame = ContainerFrame.of(fab, screen, 0.5f, entering = true)
        val width = (56f + 400f) / 2f
        assertEquals(width, frame.from.width, 0.01f)
        assertEquals(width, frame.to.width, 0.01f)
        assertEquals(width * 900f / 400f, frame.to.height, 0.01f)
        assertEquals(frame.from.top, frame.to.top, 0.01f)
        assertEquals(frame.mask.width, width, 0.01f)
        // The mask's height goes from the button's (scaled) to the screen's (scaled) with the progress.
        assertEquals(width + (width * 900f / 400f - width) * 0.5f, frame.mask.height, 0.01f)
    }

    @Test fun theIncomingContentFadesInEarlyOpeningAndLateGoingBack() {
        assertEquals(1f, ContainerFrame.of(fab, screen, 0.25f, entering = true).incomingAlpha)
        assertEquals(0f, ContainerFrame.of(screen, fab, 0.6f, entering = false).incomingAlpha)
        assertEquals(0.5f, ContainerFrame.of(screen, fab, 0.75f, entering = false).incomingAlpha, 0.001f)
    }
}
