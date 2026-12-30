package dev.ondt.zulix.ui.compose

import android.view.MotionEvent
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastFirstOrNull
import androidx.compose.ui.util.fastForEach
import kotlin.math.abs

/** The parts of the way up to which the parts of the small box show, from which the page's do, and from which they show in full. */
internal const val BOX_UNTIL = 0.3f
private const val PAGE_FROM = 0.35f
private const val PAGE_FULL = 0.7f

/**
 * The way of a message box between the pill and the whole screen, by a finger or by itself.
 *
 * The text has another width on the page, and is never measured on the way. So what the two have in common moves, the rest
 * of the small box fades out, the layout changes once while nothing of either shows, and the rest of the page fades in.
 */
@Stable
class BoxExpansion {
    /** Where it goes, or is, unless a finger has it. */
    var isExpanded by mutableStateOf(false)

    /** From 0 for the small box to 1. */
    var part by mutableFloatStateOf(0f)
        private set

    /** Whether the box is laid out for the page. It turns true at a later part than false, so that a finger resting there doesn't change it with every event. */
    var hasPage by mutableStateOf(false)
        private set

    /** Whether a finger has it. */
    var isHeld by mutableStateOf(false)
        private set

    val isMoving by derivedStateOf { part > 0f && part < 1f }

    /** How much shows of what only the layout of now has. */
    val shown: Float
        get() = (if (hasPage) (part - PAGE_FROM) / (PAGE_FULL - PAGE_FROM) else 1f - part / BOX_UNTIL).coerceIn(0f, 1f)

    /** How much higher the page is than the small box, in pixels. */
    internal var rise by mutableIntStateOf(0)

    /** How far its upper edge goes on the screen for that. */
    internal var travel = 0

    /** Not while the box itself opens or closes, as the layout can't change then without a jump. */
    internal var canMove = false

    /** The height of the small box without the keyboard or the navigation bar under it, as it last was. */
    internal var own = 0

    /** How often a finger let go of it. */
    internal var releases by mutableIntStateOf(0)
        private set

    /** What a finger left it with, in parts of the way per second. */
    private var velocity = 0f

    internal fun snapTo(to: Float) {
        part = to.coerceIn(0f, 1f)
        if (part >= PAGE_FROM) {
            hasPage = true
        } else if (part <= BOX_UNTIL) {
            hasPage = false
        }
    }

    /** For one finger at a time. Returns whether this one has it. */
    internal fun hold(): Boolean {
        if (isHeld) return false
        velocity = 0f
        isHeld = true
        return true
    }

    /** Up by [by] pixels. */
    internal fun drag(by: Float) {
        if (travel > 0) snapTo(part + by / travel)
    }

    /** The finger is gone, at a [speed] in pixels per second upwards. As a [fling], that alone says where to, and otherwise it's the nearer end. */
    internal fun letGo(speed: Float, fling: Float) {
        isExpanded = if (abs(speed) >= fling) speed > 0 else part >= 0.5f
        velocity = if (travel > 0) speed / travel else 0f
        letGo()
    }

    /** The finger is gone without having moved it. */
    internal fun letGo() {
        isHeld = false
        releases++
    }

    /** Goes the rest of the way. */
    internal suspend fun settle(toPage: Boolean, spec: AnimationSpec<Float>) {
        val from = velocity
        velocity = 0f
        val end = if (toPage) 1f else 0f
        if (part != end) animate(part, end, from, spec) { now, _ -> if (!isHeld) snapTo(now) }
    }
}

/** Where the way of a box can start: at a small one, up, or on a page, down. */
internal enum class BoxDrag { UP, DOWN }

/** How fast a drag has to end to go on its way from anywhere, as for Compose's anchored draggables and Material's sheets. Slower, it's the nearer end. */
private val FlingSpeed = 125.dp

/** Where something is now, for reading outside of composition. */
private class Place {
    var coordinates: LayoutCoordinates? = null

    /** The box itself moves with the keyboard, which isn't the finger moving. */
    fun inRoot(position: Offset) = coordinates?.takeIf { it.isAttached }?.localToRoot(position) ?: position
}

/** A finger that goes down where [startsAt] says so moves the box, and anywhere while it's on its way. All else stays with what's inside. */
@Composable
internal fun Modifier.dragsBox(expansion: BoxExpansion, startsAt: (Offset) -> BoxDrag? = { null }): Modifier {
    val start by rememberUpdatedState(startsAt)
    val place = remember { Place() }
    return onPlaced { place.coordinates = it }.pointerInput(expansion) {
        var last: PointerInputChange? = null
        awaitEachGesture {
            // In the pass before the text field's own, which takes every drag, even with nothing to scroll.
            val down = awaitFirstDown(pass = PointerEventPass.Initial)
            // Dragged on, the second tap selects text.
            val isSecondTap = last?.let {
                down.uptimeMillis - it.uptimeMillis < viewConfiguration.doubleTapTimeoutMillis &&
                    (down.position - it.position).getDistance() < viewConfiguration.touchSlop
            } == true
            last = down
            if (down.type != PointerType.Touch || !expansion.canMove) return@awaitEachGesture
            // It stops under the finger, and goes on after a tap.
            val isCaught = expansion.isMoving
            val drag = if (isCaught || isSecondTap) null else start(down.position)
            if (!isCaught && drag == null) return@awaitEachGesture
            if (isCaught && !expansion.hold()) return@awaitEachGesture
            var isOurs = isCaught
            var speed: Float? = null
            try {
                speed = dragBox(down, drag, expansion, place, onHold = {
                    isOurs = isOurs || expansion.hold()
                    isOurs
                })
            } finally {
                if (speed != null) {
                    expansion.letGo(speed, FlingSpeed.toPx())
                } else if (isOurs) {
                    expansion.letGo()
                }
            }
        }
    }
}

/**
 * Follows the finger that went [down], if it goes the way of [drag], or either way without one. From the touch slop on,
 * what's inside gets no more of it. Returns its speed upwards at the end, or null if it wasn't for the box.
 */
private suspend fun AwaitPointerEventScope.dragBox(
    down: PointerInputChange,
    drag: BoxDrag?,
    expansion: BoxExpansion,
    place: Place,
    onHold: () -> Boolean,
): Float? {
    val slop = viewConfiguration.touchSlop
    val start = place.inRoot(down.position)
    val tracker = VelocityTracker()
    tracker.addPointerInputChange(down)
    var last: Float? = null
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val change = event.changes.fastFirstOrNull { it.id == down.id }
        // Consumed when the system takes the gesture. The box may also close under the finger.
        if (change == null || change.isConsumed || !expansion.canMove) return null
        val now = place.inRoot(change.position)
        val moved = now - start
        tracker.addPointerInputChange(change)
        if (last == null) {
            // Text and buttons take a firm press as a long one.
            val isLong = change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis ||
                event.classification == MotionEvent.CLASSIFICATION_DEEP_PRESS
            val isSideways = abs(moved.x) >= slop && abs(moved.x) >= abs(moved.y)
            val isWrongWay = (drag == BoxDrag.UP && moved.y >= slop) || (drag == BoxDrag.DOWN && moved.y <= -slop)
            if (!change.pressed || event.changes.size > 1 || (isLong && drag != null) || isSideways || isWrongWay) return null
            if (abs(moved.y) < slop) continue
            if (!onHold()) return null
            // What a fast finger went past the slop with its first event counts.
            last = start.y + if (moved.y < 0) -slop else slop
        }
        // Other fingers do nothing meanwhile.
        event.changes.fastForEach { it.consume() }
        expansion.drag(last - now.y)
        last = now.y
        if (!change.pressed) return -tracker.calculateVelocity().y
    }
}
