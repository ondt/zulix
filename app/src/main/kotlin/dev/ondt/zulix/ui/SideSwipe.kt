package dev.ondt.zulix.ui

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateTo
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.ui.components.SteadyMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/**
 * A drag of the open screen's top bar that goes to the screen beside it, as between the tabs of a browser: the whole screen
 * follows the finger with its neighbor right beside it.
 *
 * [ScreenStack] draws both. It has the neighbor built, out of sight, before anyone swipes, so that it's there at once. Until the
 * swipe is over, neither of the two is resumed, so nothing in the neighbor counts as seen while it only peeks in.
 */
@Stable
internal class SideSwipe(private val scope: CoroutineScope) {
    /** To the right of the open screen, or null if nothing is. */
    var next: Screen? by mutableStateOf(null)

    /** For a swipe that begins before [next] is known. */
    var findNext: () -> Screen? = { null }

    /** To the left of it, or null. */
    var previous: Screen? by mutableStateOf(null)

    /** Changes the back stack once a screen has come in. */
    var onGo: (to: Screen, isNext: Boolean) -> Unit = { _, _ -> }

    /** Of the screens, in pixels. */
    var width = 0

    /** The neighbors as they were when the swipe began. They stay, whatever is read or arrives meanwhile. */
    private class Around(val next: Screen?, val previous: Screen?)
    private var around: Around? by mutableStateOf(null)

    /** How many times a finger came down where a swipe can start. */
    var touches by mutableIntStateOf(0)
        private set

    /** From the start of a swipe until its screens are in place. */
    val isActive: Boolean get() = around != null

    /** The one that's being dragged in. */
    var target: Screen? by mutableStateOf(null)
        private set

    /** Whether the swipe is over, and [ScreenStack] is to show only the screen on top of the back stack again. */
    var isOver by mutableStateOf(false)
        private set

    /** The [target] once it shows. */
    var shown: Screen? by mutableStateOf(null)

    private var offset by mutableFloatStateOf(0f)
    private var pulled = 0f
    private var isDragging = false
    private var settling: Job? = null

    /** What has to be there besides the back stack. */
    val beside: List<Screen> get() =
        (if (isActive) listOfNotNull(target, around?.next, around?.previous) else listOfNotNull(previous, next)).distinct()

    fun touch() {
        touches++
    }

    fun start() {
        // One that slides into place gets there first.
        if (isActive && target != null) return
        settling?.cancel()
        around = Around(next ?: findNext(), previous)
        pulled = offset / RESISTED
        isDragging = true
    }

    fun drag(by: Float) {
        if (!isDragging) return
        pulled += by
        target = if (pulled < 0) around?.next else around?.previous
        offset = if (target == null) pulled * RESISTED else pulled.coerceIn(-width.toFloat(), width.toFloat())
    }

    /** Let go at [velocity], where [flick] is the least that goes on by itself. */
    fun stop(velocity: Float, flick: Float) {
        if (!isDragging) return
        isDragging = false
        val to = target
        val goes = to != null && if (abs(velocity) >= flick) velocity.sign == offset.sign else abs(offset) > width / 2
        val isNext = offset < 0
        settling = scope.launch {
            val end = if (goes) width * offset.sign else 0f
            val from = sign(end - offset)
            AnimationState(offset, velocity).animateTo(end, SteadyMotion.defaultSpatialSpec()) {
                offset = value
                // The rest of it can't be seen, and the next swipe would have to wait for it.
                if ((end - value) * from < 1) cancelAnimation()
            }
            offset = end
            if (goes) {
                snapshotFlow { shown }.first { it == to }
                onGo(to, isNext)
            }
            isOver = true
        }
    }

    /** The back stack changed under it. */
    fun abandon() {
        settling?.cancel()
        isDragging = false
        isOver = true
    }

    /** Only the open screen shows again. */
    fun clear() {
        around = null
        target = null
        shown = null
        offset = 0f
        isOver = false
    }

    /** How far to the side a screen of this [width] is, in pixels. */
    fun shift(place: SidePlace, width: Float): Float = when (place) {
        SidePlace.OPEN -> offset
        SidePlace.TARGET -> offset + if (offset < 0) width else -width
        SidePlace.HIDDEN -> 2 * width
    }

    private companion object {
        /** How much of a drag the screen follows where nothing is beside it. */
        const val RESISTED = 0.15f
    }
}

internal enum class SidePlace { OPEN, TARGET, HIDDEN }

/** Null where screens have none beside them, as in a bubble. */
internal val LocalSideSwipe = staticCompositionLocalOf<SideSwipe?> { null }

/** For the top bar of a screen with others beside it. A tap or a hold on what's in the bar stays that, as it's no drag. */
@Composable
internal fun Modifier.swipesToSide(): Modifier {
    val swipe = LocalSideSwipe.current ?: return this
    val flick = with(LocalDensity.current) { Flick.toPx() }
    return pointerInput(swipe) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            swipe.touch()
        }
    }.draggable(
        rememberDraggableState(swipe::drag),
        Orientation.Horizontal,
        onDragStarted = { swipe.start() },
        onDragStopped = { swipe.stop(it, flick) },
    )
}

/** In a second, as Compose's pager has it. */
private val Flick = 400.dp
