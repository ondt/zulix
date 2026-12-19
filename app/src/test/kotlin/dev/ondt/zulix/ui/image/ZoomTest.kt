package dev.ondt.zulix.ui.image

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Test

class ZoomTest {
    private val size = Size(1000f, 2000f)

    private fun assertOffset(expected: Offset, actual: Offset) {
        assertEquals("x", expected.x, actual.x, 0.01f)
        assertEquals("y", expected.y, actual.y, 0.01f)
    }

    /** The point of the fitted picture that shows at [screen]. */
    private fun Zoom.pictureAt(screen: Offset) = size.center + (screen - size.center - offset) / scale

    private val Size.center get() = Offset(width / 2, height / 2)

    @Test fun thePictureMovesAsFarAsTheFingerAtAnyZoom() {
        val zoomed = Zoom(3f, Offset(-200f, 300f))
        val point = Offset(450f, 1200f)
        val moved = zoomed.transformed(size, size, Offset(500f, 900f), Offset(100f, -60f), 1f)
        assertEquals(3f, moved.scale)
        assertOffset(zoomed.onScreen(point, size) + Offset(100f, -60f), moved.onScreen(point, size))
    }

    @Test fun thePointBetweenTheFingersStaysUnderThem() {
        val centroid = Offset(800f, 400f)
        listOf(Zoom(), Zoom(2f, Offset(50f, -30f)), Zoom(5f, Offset(-1000f, 2000f))).forEach { before ->
            val point = before.pictureAt(centroid)
            listOf(1.5f, 0.8f, 1.02f).forEach { change ->
                val after = before.transformed(size, size, centroid, Offset.Zero, change)
                if (after.scale > 1f) assertOffset(centroid, after.onScreen(point, size))
            }
        }
    }

    @Test fun thePointBetweenTheFingersMovesWithThem() {
        val before = Zoom(2f, Offset(100f, 100f))
        val centroid = Offset(600f, 1100f)
        val point = before.pictureAt(centroid)
        val after = before.transformed(size, size, centroid, Offset(20f, 30f), 1.25f)
        assertEquals(2.5f, after.scale, 0.001f)
        assertOffset(centroid + Offset(20f, 30f), after.onScreen(point, size))
    }

    @Test fun theZoomStaysWithinItsBoundsAndKeepsTheCentroidAtTheTop() {
        val centroid = Offset(300f, 300f)
        val before = Zoom(6f, Offset(400f, 1000f))
        val point = before.pictureAt(centroid)
        val after = before.transformed(size, size, centroid, Offset.Zero, 3f)
        assertEquals(Zoom.MAX, after.scale)
        assertOffset(centroid, after.onScreen(point, size))
        val out = Zoom(1.2f, Offset(50f, 50f)).transformed(size, size, centroid, Offset(10f, 10f), 0.5f)
        assertEquals(Zoom(), out)
    }

    @Test fun thePictureDoesNotLeaveTheEdges() {
        val zoomed = Zoom(2f)
        assertOffset(Offset(500f, 1000f), zoomed.transformed(size, size, size.center, Offset(5000f, 5000f), 1f).offset)
        assertOffset(Offset(-500f, -1000f), zoomed.transformed(size, size, size.center, Offset(-5000f, -5000f), 1f).offset)
        // Zooming out near an edge pulls the picture back to it.
        val atEdge = Zoom(4f, Offset(1500f, 0f))
        val out = atEdge.transformed(size, size, Offset(1000f, 1000f), Offset.Zero, 0.5f)
        assertEquals(2f, out.scale)
        assertOffset(Offset(500f, 0f), out.offset)
        // Fitted, it doesn't move at all.
        assertEquals(Zoom(), Zoom().transformed(size, size, size.center, Offset(100f, 100f), 1f))
    }

    @Test fun aDoubleTapZoomsInAroundTheTapAndBackOut() {
        val tap = Offset(800f, 1500f)
        val inAt = Zoom().toggled(size, size, tap)
        assertEquals(Zoom.DOUBLE_TAP, inAt.scale)
        assertOffset(Offset(-450f, -750f), inAt.offset)
        assertOffset(tap, inAt.onScreen(tap, size))
        // At a corner, the corner stays there.
        val corner = Zoom().toggled(size, size, Offset.Zero)
        assertOffset(Offset(750f, 1500f), corner.offset)
        assertOffset(Offset.Zero, corner.onScreen(Offset.Zero, size))
        assertEquals(Zoom(), inAt.toggled(size, size, tap))
        assertEquals(Zoom(), Zoom(7f, Offset(10f, 10f)).toggled(size, size, tap))
    }

    /** A picture twice as wide as high on a screen twice as high as wide: 1000 x 500, centered. */
    private val wide = fit(Size(4000f, 2000f), size).size

    @Test fun aPictureFitsWithinTheScreenCentered() {
        assertEquals(Rect(0f, 750f, 1000f, 1250f), fit(Size(4000f, 2000f), size))
        assertEquals(Rect(750f, 0f, 1250f, 1000f), fit(Size(600f, 1200f), Size(2000f, 1000f)))
        assertEquals(Rect(Offset.Zero, size), fit(Size(500f, 1000f), size))
        // Not known yet: the whole screen.
        assertEquals(Rect(Offset.Zero, size), fit(Size.Unspecified, size))
        assertEquals(Rect(Offset.Zero, size), fit(Size.Zero, size))
    }

    @Test fun aWidePictureMovesSidewaysOnlyUntilItsHeightOverflows() {
        val far = Offset(5000f, 5000f)
        // At 2x it's 2000 x 1000: 500 to either side, centered up and down.
        assertOffset(Offset(500f, 0f), Zoom(2f).transformed(size, wide, size.center, far, 1f).offset)
        assertOffset(Offset(-500f, 0f), Zoom(2f).transformed(size, wide, size.center, -far, 1f).offset)
        // At 4x it's exactly as high as the screen.
        assertOffset(Offset(1500f, 0f), Zoom(4f).transformed(size, wide, size.center, far, 1f).offset)
        // At 6x it's 6000 x 3000: 500 up and down.
        assertOffset(Offset(2500f, 500f), Zoom(6f).transformed(size, wide, size.center, far, 1f).offset)
        assertOffset(Offset(-2500f, -500f), Zoom(6f).transformed(size, wide, size.center, -far, 1f).offset)
    }

    @Test fun aTallPictureMovesUpAndDownOnlyUntilItsWidthOverflows() {
        val screen = Size(2000f, 1000f)
        val tall = fit(Size(600f, 1200f), screen).size
        val far = Offset(5000f, 5000f)
        assertOffset(Offset(0f, 500f), Zoom(2f).transformed(screen, tall, screen.center, far, 1f).offset)
        assertOffset(Offset(0f, 1500f), Zoom(4f).transformed(screen, tall, screen.center, far, 1f).offset)
        assertOffset(Offset(-500f, -2500f), Zoom(6f).transformed(screen, tall, screen.center, -far, 1f).offset)
    }

    @Test fun aPictureThatFillsTheScreenMovesToItsEdges() {
        val fills = fit(Size(500f, 1000f), size).size
        assertEquals(size, fills)
        assertOffset(Offset(500f, 1000f), Zoom(2f).transformed(size, fills, size.center, Offset(5000f, 5000f), 1f).offset)
    }

    @Test fun zoomingOutPullsTheWidePictureBackToTheMiddle() {
        val zoomedIn = Zoom(6f, Offset(2500f, 500f))
        val out = zoomedIn.transformed(size, wide, Offset(100f, 100f), Offset.Zero, 0.5f)
        assertEquals(3f, out.scale)
        assertEquals(0f, out.offset.y)
        assertOffset(Offset(1000f, 0f), out.offset)
    }

    @Test fun pinchingAWidePictureKeepsTheFingersSidewaysAndCentersItUpAndDown() {
        val centroid = Offset(800f, 1100f)
        val before = Zoom()
        val point = before.pictureAt(centroid)
        val after = before.transformed(size, wide, centroid, Offset.Zero, 2f)
        assertEquals(centroid.x, after.onScreen(point, size).x, 0.01f)
        assertEquals(0f, after.offset.y)
        // Once it overflows the height too, the point stays under the fingers both ways.
        val big = Zoom(5f).transformed(size, wide, centroid, Offset.Zero, 1.5f)
        val bigPoint = Zoom(5f).pictureAt(centroid)
        assertOffset(centroid, big.onScreen(bigPoint, size))
    }

    @Test fun aDoubleTapOnAWidePictureZoomsAroundTheTapSidewaysOnly() {
        val tap = Offset(800f, 1100f)
        val inAt = Zoom().toggled(size, wide, tap)
        assertEquals(Zoom.DOUBLE_TAP, inAt.scale)
        assertOffset(Offset(-450f, 0f), inAt.offset)
        assertEquals(tap.x, inAt.onScreen(tap, size).x, 0.01f)
        // A tap on the black above it stays at the picture's edge.
        assertOffset(Offset(750f, 0f), Zoom().toggled(size, wide, Offset.Zero).offset)
    }

    @Test fun aPictureWhoseSizeArrivesLateIsPulledBack() {
        val onTheScreen = Zoom(3f, Offset(1000f, 2000f)).within(size, size)
        assertEquals(Offset(1000f, 2000f), onTheScreen.offset)
        assertOffset(Offset(1000f, 0f), onTheScreen.within(size, wide).offset)
        assertEquals(Zoom(), Zoom().within(size, wide))
    }
}
