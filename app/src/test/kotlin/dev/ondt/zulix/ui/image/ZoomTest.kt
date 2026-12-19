package dev.ondt.zulix.ui.image

import androidx.compose.ui.geometry.Offset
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
        val moved = zoomed.transformed(size, Offset(500f, 900f), Offset(100f, -60f), 1f)
        assertEquals(3f, moved.scale)
        assertOffset(zoomed.onScreen(point, size) + Offset(100f, -60f), moved.onScreen(point, size))
    }

    @Test fun thePointBetweenTheFingersStaysUnderThem() {
        val centroid = Offset(800f, 400f)
        listOf(Zoom(), Zoom(2f, Offset(50f, -30f)), Zoom(5f, Offset(-1000f, 2000f))).forEach { before ->
            val point = before.pictureAt(centroid)
            listOf(1.5f, 0.8f, 1.02f).forEach { change ->
                val after = before.transformed(size, centroid, Offset.Zero, change)
                if (after.scale > 1f) assertOffset(centroid, after.onScreen(point, size))
            }
        }
    }

    @Test fun thePointBetweenTheFingersMovesWithThem() {
        val before = Zoom(2f, Offset(100f, 100f))
        val centroid = Offset(600f, 1100f)
        val point = before.pictureAt(centroid)
        val after = before.transformed(size, centroid, Offset(20f, 30f), 1.25f)
        assertEquals(2.5f, after.scale, 0.001f)
        assertOffset(centroid + Offset(20f, 30f), after.onScreen(point, size))
    }

    @Test fun theZoomStaysWithinItsBoundsAndKeepsTheCentroidAtTheTop() {
        val centroid = Offset(300f, 300f)
        val before = Zoom(6f, Offset(400f, 1000f))
        val point = before.pictureAt(centroid)
        val after = before.transformed(size, centroid, Offset.Zero, 3f)
        assertEquals(Zoom.MAX, after.scale)
        assertOffset(centroid, after.onScreen(point, size))
        val out = Zoom(1.2f, Offset(50f, 50f)).transformed(size, centroid, Offset(10f, 10f), 0.5f)
        assertEquals(Zoom(), out)
    }

    @Test fun thePictureDoesNotLeaveTheEdges() {
        val zoomed = Zoom(2f)
        assertOffset(Offset(500f, 1000f), zoomed.transformed(size, size.center, Offset(5000f, 5000f), 1f).offset)
        assertOffset(Offset(-500f, -1000f), zoomed.transformed(size, size.center, Offset(-5000f, -5000f), 1f).offset)
        // Zooming out near an edge pulls the picture back to it.
        val atEdge = Zoom(4f, Offset(1500f, 0f))
        val out = atEdge.transformed(size, Offset(1000f, 1000f), Offset.Zero, 0.5f)
        assertEquals(2f, out.scale)
        assertOffset(Offset(500f, 0f), out.offset)
        // Fitted, it doesn't move at all.
        assertEquals(Zoom(), Zoom().transformed(size, size.center, Offset(100f, 100f), 1f))
    }

    @Test fun aDoubleTapZoomsInAroundTheTapAndBackOut() {
        val tap = Offset(800f, 1500f)
        val inAt = Zoom().toggled(size, tap)
        assertEquals(Zoom.DOUBLE_TAP, inAt.scale)
        assertOffset(Offset(-450f, -750f), inAt.offset)
        assertOffset(tap, inAt.onScreen(tap, size))
        // At a corner, the corner stays there.
        val corner = Zoom().toggled(size, Offset.Zero)
        assertOffset(Offset(750f, 1500f), corner.offset)
        assertOffset(Offset.Zero, corner.onScreen(Offset.Zero, size))
        assertEquals(Zoom(), inAt.toggled(size, tap))
        assertEquals(Zoom(), Zoom(7f, Offset(10f, 10f)).toggled(size, tap))
    }
}
