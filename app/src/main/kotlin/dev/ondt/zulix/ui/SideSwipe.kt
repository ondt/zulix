package dev.ondt.zulix.ui

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateTo
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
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
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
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

    /** A swipe that began before the one before it was over: how far it has pulled, and its velocity once it's let go. */
    private class Waiting(var pulled: Float = 0f, var velocity: Float? = null, var flick: Float = 0f)
    private val waiting = ArrayDeque<Waiting>()

    /** The one of them that the finger is still at. */
    private var held: Waiting? = null

    /** Counts the swipes, as one may follow another without a frame between them. */
    var swipes by mutableIntStateOf(0)
        private set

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

    /** Whether the finger that came down last did so where a swipe can start. */
    private var isTouched = false

    /** From the top of the screen to the bottom of the bar that was touched last. */
    private var barHeight = 0

    /** On a bar that's this [height]. */
    fun touch(height: Int) {
        touches++
        isTouched = true
        barHeight = height
    }

    fun forgetTouch() {
        isTouched = false
    }

    /** Whether a swipe can start with the finger that came down at [y]. */
    fun takeTouch(y: Float): Boolean {
        // While one slides into place, the next screen may not be there yet, and so has no bar to touch.
        val isBetween = settling?.isActive == true && y < barHeight
        return isTouched || isBetween
    }

    fun start() {
        // One that slides into place gets there at once, and only then it's known what's beside that.
        if (isActive && (target != null || isOver || waiting.isNotEmpty())) {
            held = Waiting().also(waiting::add)
        } else {
            settling?.cancel()
            begin()
        }
    }

    private fun begin() {
        swipes++
        around = Around(next ?: findNext(), previous)
        pulled = offset / RESISTED
        isDragging = true
    }

    fun drag(by: Float) {
        held?.let { it.pulled += by }
        if (isDragging) pull(by)
    }

    private fun pull(by: Float) {
        pulled += by
        target = if (pulled < 0) around?.next else around?.previous
        offset = if (target == null) pulled * RESISTED else pulled.coerceIn(-width.toFloat(), width.toFloat())
    }

    /** Let go at [velocity], where [flick] is the least that goes on by itself. */
    fun stop(velocity: Float, flick: Float) {
        held?.let {
            it.velocity = velocity
            it.flick = flick
            held = null
        }
        if (isDragging) settle(velocity, flick)
    }

    private fun settle(velocity: Float, flick: Float) {
        isDragging = false
        val to = target
        val goes = to != null && if (abs(velocity) >= flick) velocity.sign == offset.sign else abs(offset) > width / 2
        val isNext = offset < 0
        settling = scope.launch {
            val end = if (goes) width * offset.sign else 0f
            val from = sign(end - offset)
            AnimationState(offset, velocity).animateTo(end, SteadyMotion.defaultSpatialSpec()) {
                offset = value
                // The rest of it can't be seen, and the next swipe doesn't wait for any of it.
                if ((end - value) * from < 1 || waiting.isNotEmpty()) cancelAnimation()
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
        waiting.clear()
        held = null
        isOver = true
    }

    /** Only the open screen shows again, or the swipe that waited for that begins. */
    fun clear() {
        around = null
        target = null
        shown = null
        offset = 0f
        isOver = false
        val now = waiting.removeFirstOrNull() ?: return
        if (now === held) held = null
        begin()
        pull(now.pulled)
        now.velocity?.let { settle(it, now.flick) }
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

/** For the top bar of a screen with others beside it. */
@Composable
internal fun Modifier.swipesToSide(): Modifier {
    val swipe = LocalSideSwipe.current ?: return this
    return pointerInput(swipe) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            swipe.touch(size.height)
        }
    }
}

/**
 * For what holds the screens: follows a finger that came down on one with [swipesToSide]. The bar can't do that itself, as it goes
 * with its screen, which may be on its way out under the finger. A tap or a hold on what's in the bar stays that, as it's no drag.
 */
@Composable
internal fun Modifier.followsSwipes(swipe: SideSwipe): Modifier {
    val flick = with(LocalDensity.current) { Flick.toPx() }
    return pointerInput(swipe, flick) {
        awaitEachGesture {
            // This sees it before the bar does, and then again after that.
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            swipe.forgetTouch()
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!swipe.takeTouch(down.position.y)) return@awaitEachGesture
            val speed = VelocityTracker()
            speed.addPointerInputChange(down)
            val first = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                change.consume()
                swipe.start()
                swipe.drag(over)
            } ?: return@awaitEachGesture
            speed.addPointerInputChange(first)
            val isDone = horizontalDrag(first.id) {
                speed.addPointerInputChange(it)
                swipe.drag(it.positionChange().x)
                it.consume()
            }
            swipe.stop(if (isDone) speed.calculateVelocity().x else 0f, flick)
        }
    }
}

/** In a second, as Compose's pager has it. */
private val Flick = 400.dp
