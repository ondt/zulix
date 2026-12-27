package dev.ondt.zulix.ui.media

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.only
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlinx.coroutines.flow.first
import kotlin.math.abs

/** What a gesture does, from the first finger down to the last one up. */
internal enum class GestureOwner {
    /** Not yet known: the fingers haven't moved far enough, and there's one. */
    UNDECIDED,

    /** Swipes between the pages: the pager's own handling, which sees the touches untouched. */
    PAGER,

    /** Zooms and pans the picture shown. */
    ZOOM,

    /** Drags the picture to close the viewer. */
    CLOSE,

    /** Nothing, such as a drag up or down while closing is not possible, or one that shows Android's hidden bars. */
    NOBODY,
}

/** The zoom of one page, for a gesture that zooms it. */
internal class PageZoom(val isZoomed: () -> Boolean, val onZoom: (centroid: Offset, pan: Offset, zoom: Float) -> Unit)

/** What [detectViewerGestures] needs of the viewer, as it is when it's asked. */
internal class ViewerGestures(
    /** The first finger came down, or the last one went up. */
    val onTouch: (isDown: Boolean) -> Unit,
    /** Whether the pager is moving, as it is while it settles on a page. */
    val isPaging: () -> Boolean,
    /** Who takes a drag of one finger that started at [from] and has gone [pan] so far; never [GestureOwner.UNDECIDED]. */
    val ownerOf: (from: Offset, pan: Offset) -> GestureOwner,
    /** The zoom of the page shown, or null on a page without a picture. */
    val zoomer: () -> PageZoom?,
    val drag: DragToClose,
)

/**
 * The viewer's drags and pinches. Each gesture has one owner, decided once, and only the owner
 * moves anything:
 * - Any touch first stops the filmstrip ([ViewerGestures.onTouch]), so what follows is for the item shown then.
 * - A touch while the pager still moves is the pager's: it catches the page.
 * - Two fingers, whenever the second lands, are the zoom's to the end, even when one lifts first.
 *   A drag to close under way springs back, and a swipe between pages under way settles back on
 *   the page shown. It zooms only once the fingers have pinched or (zoomed) moved past the touch
 *   slop, so landing them never nudges a fitted picture.
 * - One finger past the touch slop goes to [ViewerGestures.ownerOf]: sideways it's the pager's,
 *   on a zoomed picture only where the drag starts at the edge it moves away from. Zoomed,
 *   anything else pans, stopping at the edges. Fitted, up or down closes.
 * All but the pager's take every change of every finger before the pager sees them, also those
 * of fingers that didn't move, so the pager never starts a drag of its own on them.
 */
internal suspend fun PointerInputScope.detectViewerGestures(gestures: () -> ViewerGestures) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    gestures().onTouch(true)
    val slop = viewConfiguration.touchSlop
    var owner = if (gestures().isPaging()) GestureOwner.PAGER else GestureOwner.UNDECIDED
    var drag: DragToClose? = null
    var zoom: PageZoom? = null
    // Before the slop is passed.
    var panned = Offset.Zero
    var pinched = 1f
    var isTransforming = false
    val velocity = VelocityTracker()
    velocity.addPosition(down.uptimeMillis, down.position)
    var ended = false
    try {
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pan = event.calculatePan()
            val change = event.calculateZoom()
            event.changes.firstOrNull { it.id == down.id }?.let { velocity.addPosition(it.uptimeMillis, it.position) }
            if (event.changes.count { it.pressed } > 1 && owner != GestureOwner.ZOOM) {
                drag?.onEnd(Offset.Zero, true)
                drag = null
                owner = GestureOwner.ZOOM
                zoom = gestures().zoomer()
                panned = Offset.Zero
            } else if (owner == GestureOwner.UNDECIDED) {
                panned += pan
                if (panned.getDistance() > slop) {
                    val current = gestures()
                    owner = current.ownerOf(down.position, panned)
                    if (owner == GestureOwner.ZOOM) {
                        zoom = current.zoomer()
                        isTransforming = true
                    } else if (owner == GestureOwner.CLOSE) {
                        drag = current.drag.also { it.onStart() }
                    }
                }
            }
            when (owner) {
                GestureOwner.ZOOM -> {
                    val target = zoom
                    if (!isTransforming && target != null) {
                        pinched *= change
                        panned += pan
                        isTransforming = abs(1 - pinched) * event.calculateCentroidSize(useCurrent = false) > slop ||
                            (target.isZoomed() && panned.getDistance() > slop)
                    }
                    if (isTransforming && target != null && (change != 1f || pan != Offset.Zero)) {
                        target.onZoom(event.calculateCentroid(useCurrent = false), pan, change)
                    }
                }

                GestureOwner.CLOSE -> if (pan != Offset.Zero) drag?.onMove(pan)

                GestureOwner.PAGER, GestureOwner.UNDECIDED, GestureOwner.NOBODY -> Unit
            }
            if (owner != GestureOwner.PAGER && owner != GestureOwner.UNDECIDED) event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
        ended = true
    } finally {
        gestures().onTouch(false)
        // Also when the gesture is cut short, so the picture never stays half dragged.
        drag?.onEnd(if (ended) velocity.calculateVelocity().let { Offset(it.x, it.y) } else Offset.Zero, !ended)
    }
}

/**
 * Taps that stopped the filmstrip ([hasStopped]). Until then another page was under the finger, which goes with the first tap, so
 * neither page would see both taps of a double tap. They see none of these.
 */
internal suspend fun PointerInputScope.detectStoppingTaps(hasStopped: () -> Boolean, onTap: () -> Unit, onDoubleTap: (Offset) -> Unit) =
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (!hasStopped()) return@awaitEachGesture
        val first = waitForUpOrCancellation(PointerEventPass.Initial) ?: return@awaitEachGesture
        first.consume()
        val again = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        }
        val second = again?.let { waitForUpOrCancellation(PointerEventPass.Initial) }
        second?.consume()
        if (second != null) onDoubleTap(second.position) else onTap()
    }
