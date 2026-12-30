package dev.ondt.zulix.ui

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateIntOffset
import androidx.compose.animation.core.createChildTransition
import androidx.compose.animation.core.rememberTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlin.time.Duration.Companion.milliseconds

/**
 * The screens of a back stack, the last one on top: what Navigation 3's NavDisplay does for one screen at a time, with the
 * same entries, decorators, saved state and transitions. But NavDisplay drops the screen under the open one, and going back
 * has to build it whole in the first frame of the movement, which takes the time of several. Here the
 * [KEPT] screens under the open one stay built, at rest ([Place]), if their entry has [Kept] in its metadata.
 */
@Composable
internal fun <T : Any> ScreenStack(
    backStack: List<T>,
    onBack: () -> Unit,
    places: Places<Any>,
    decorators: List<NavEntryDecorator<T>>,
    /** How the screens move from one to another, for each that begins. */
    moveOf: (from: NavEntry<*>, to: NavEntry<*>, ScreenStep) -> ScreenMove,
    modifier: Modifier = Modifier,
    /** The screens beside the open one. */
    side: SideSwipe? = null,
    /** Whether a screen that takes the place of the one on top is one to go back to. */
    isReturn: (T) -> Boolean = { false },
    entryProvider: (T) -> NavEntry<T>,
) {
    @Suppress("UNCHECKED_CAST") // the screens are of the same kind
    val beside = side?.beside.orEmpty().map { it as T }
    val besideOnly = beside.filter { it !in backStack }
    val entries = rememberDecoratedNavEntries(backStack + besideOnly, decorators, entryProvider)
    val keys = entries.take(backStack.size).map { it.contentKey }
    val extra = entries.drop(backStack.size).map { it.contentKey }
    val top = keys.last()
    val below = keys.getOrNull(keys.lastIndex - 1)

    val backState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(backState, isBackEnabled = below != null, onBackCompleted = onBack)
    val isInGesture = backState.transitionState is NavigationEventTransitionState.InProgress && below != null

    val state = remember { SeekableTransitionState(top) }
    val transition = rememberTransition(state, label = "screens")
    val stack = remember { Stack(top) }
    stack.follow(keys, isReturn(backStack.last()))
    val openAtSwipe = remember(side, side?.isActive, side?.swipes) { top }
    if (side != null && side.isActive && !side.isOver && top != openAtSwipe) SideEffect(side::abandon)
    // The screens are data, so one in the back stack is the same as one beside it.
    val target = side?.target?.let { target -> entries[(backStack + besideOnly).lastIndexOf<Any>(target)].contentKey }

    val from = transition.currentState
    val to = transition.targetState
    // Those on their way out aren't in the back stack any more.
    for (entry in entries) stack.latest[entry.contentKey] = entry
    val step = when {
        isInGesture -> ScreenStep.GESTURE
        side?.isActive == true -> ScreenStep.SIDE
        stack.isPop -> ScreenStep.BACK
        else -> ScreenStep.FORWARD
    }
    val move = remember(from, to) {
        if (from != to) {
            stack.move = if (step == ScreenStep.SIDE) {
                ScreenMove.None
            } else {
                moveOf(stack.latest.getValue(from), stack.latest.getValue(to), step)
            }
        }
        stack.move
    }
    if (to !in stack.visible) stack.visible = if (step == ScreenStep.FORWARD) stack.visible + to else listOf(to) + stack.visible
    // Left while still going to one that was left as well, a screen has no part in the movement any more.
    if (stack.visible.any {
            it != from && it != to && it !in keys
        }
    ) {
        stack.visible = stack.visible.filter { it == from || it == to || it in keys }
    }
    val isSettled = from == to
    // What's beside the open one is built after those under it.
    val keep = extra + keys.dropLast(1).takeLast(KEPT).filter { stack.latest[it]?.metadata?.containsKey(Kept.KEY) == true } + top
    // The entries are new ones with every step. A screen takes its own when it's built and when it comes back from rest, but
    // not while it moves, as that would compose all of it again. So this has to be the same each time.
    val content = remember(transition, side) {
        fun(key: Any): @Composable () -> Unit {
            val entry = stack.latest.getValue(key)
            return { Screen(entry, transition, stack, side) }
        }
    }
    places.show(stack.visible, keep, content)
    for (key in stack.visible) {
        places[key].limit = when {
            key !in keys -> Lifecycle.State.CREATED

            // One that's only passed by in several quick swipes doesn't count as seen.
            isSettled && side?.target == null -> Lifecycle.State.RESUMED

            else -> Lifecycle.State.STARTED
        }
    }
    stack.latest.keys.retainAll { it in keys || it in extra || it in stack.visible }
    places.below = below

    if (side != null) {
        val latest = rememberUpdatedState(beside.map { entries[(backStack + besideOnly).lastIndexOf<Any>(it)].contentKey })
        LaunchedEffect(side) {
            // A finger on the bar may be about to swipe: they're up to date by then.
            snapshotFlow { side.touches }.drop(1).collectLatest { latest.value.forEach { places.wake(it) } }
        }
    }
    if (isInGesture) {
        LaunchedEffect(below) { state.seekTo(0f, below) }
    } else if (side != null && side.isActive) {
        if (side.isOver) {
            LaunchedEffect(top) {
                state.snapTo(top)
                stack.visible = listOf(top)
                side.clear()
            }
        } else {
            LaunchedEffect(target) {
                if (target == null) return@LaunchedEffect
                if (!places.isBuilt(target)) {
                    places.build(target, still = null)
                } else if (!places[target].isAwake) {
                    places.wake(target)
                    // What it got on waking is laid out in a frame of its own.
                    repeat(2) { withFrameNanos {} }
                }
                state.seekTo(0f, target)
                side.shown = side.target
            }
        }
    } else {
        LaunchedEffect(top) {
            // Left before it had come in, a screen goes back from where it got to.
            if (state.currentState != top || state.targetState !in keys) {
                // The movement starts only once the screen is there, and doesn't stand still while it's built.
                if (places.isBuilt(top)) places.wake(top) else places.build(top, still = null)
                state.animateTo(top)
            } else if (state.targetState != top) {
                // A gesture was let go early. ScreenBack has already put the screens back.
                state.snapTo(top)
            }
        }
    }
    LaunchedEffect(transition) {
        snapshotFlow { transition.isRunning }.filter { !it }.collect { stack.visible = listOf(transition.targetState) }
    }

    val still = remember { Stillness() }
    if (places.canBuildAhead) {
        // Those that Android had to end, or that were too far down.
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(keep, isSettled, side?.isActive, lifecycle) {
            if (!isSettled || side?.isActive == true) return@LaunchedEffect
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                delay(BUILD_AFTER)
                keep.asReversed().forEach { places.build(it, still, isBeside = it in extra) }
            }
        }
    }

    val swipes = if (side == null) Modifier else Modifier.onSizeChanged { side.width = it.width }.followsSwipes(side)
    PlacesLayout(places, modifier.nestedScroll(still).then(swipes))
}

@Composable
private fun Screen(entry: NavEntry<*>, transition: Transition<Any>, stack: Stack, side: SideSwipe?) {
    val contentKey = entry.contentKey
    val its = transition.createChildTransition(label = "screen") { shown ->
        when (contentKey) {
            shown -> EnterExitState.Visible
            transition.currentState -> EnterExitState.PostExit
            else -> EnterExitState.PreEnter
        }
    }
    val width = LocalWindowInfo.current.containerSize.width
    // Kept from the last time, they'd start from where that has ended.
    val shows = LocalPlace.current?.shows
    val slide = key(shows) { its.slide(stack.move, width) }
    CompositionLocalProvider(LocalEntryTransition provides its, LocalScreenSlide provides slide) {
        val moved = key(shows) { Modifier.moved(its, stack.move, slide) }
        val aside = when (side) {
            null -> Modifier
            else -> Modifier.aside(side, { transition.currentState == contentKey }, { transition.targetState == contentKey })
        }
        Box(moved.then(aside), propagateMinConstraints = true) { entry.Content() }
    }
}

/** Where [side] has a screen that's the open one, the one that comes in, or neither. */
private fun Modifier.aside(side: SideSwipe, isOpen: () -> Boolean, isTarget: () -> Boolean) = graphicsLayer {
    if (!side.isActive) return@graphicsLayer
    val place = when {
        isOpen() -> SidePlace.OPEN
        isTarget() -> SidePlace.TARGET
        else -> SidePlace.HIDDEN
    }
    translationX = side.shift(place, size.width)
}

/** How many screens under the open one stay built. */
private const val KEPT = 2

/** From when a screen has opened until those under it are built that aren't. */
private val BUILD_AFTER = 500.milliseconds

/** For the metadata of screens that take long to build. */
internal object Kept {
    const val KEY = "dev.ondt.zulix.ui.kept"
    val metadata: Map<String, Any> = mapOf(KEY to true)
}

/** [SIDE] is from one to another beside it ([SideSwipe]). */
internal enum class ScreenStep { FORWARD, BACK, GESTURE, SIDE }

/**
 * How two screens change places. The one coming in starts at [enterFrom] of the width, and the one leaving goes to
 * [leaveTo].
 */
internal class ScreenMove(val enterFrom: Float, val enterFades: Boolean, val leaveTo: Float, val leaveFades: Boolean) {
    companion object {
        val None = ScreenMove(0f, enterFades = false, 0f, leaveFades = false)
    }
}

@Composable
private fun Transition<EnterExitState>.slide(move: ScreenMove, width: Int): State<IntOffset> =
    animateIntOffset({ ScreenMotion.SlideSpec }, label = "slide") {
        when (it) {
            EnterExitState.PreEnter -> IntOffset((width * move.enterFrom).toInt(), 0)
            EnterExitState.Visible -> IntOffset.Zero
            EnterExitState.PostExit -> IntOffset((width * move.leaveTo).toInt(), 0)
        }
    }

@Composable
private fun Modifier.moved(transition: Transition<EnterExitState>, move: ScreenMove, slide: State<IntOffset>): Modifier {
    val alpha = transition.animateFloat({ ScreenMotion.SharedAxisFade }, label = "fade") {
        when (it) {
            EnterExitState.PreEnter -> if (move.enterFades) 0f else 1f
            EnterExitState.Visible -> 1f
            EnterExitState.PostExit -> if (move.leaveFades) 0f else 1f
        }
    }
    return offset { slide.value }.graphicsLayer { this.alpha = alpha.value }
}

/** What [ScreenStack] remembers from one change to the next. */
@Stable
private class Stack(top: Any) {
    private var keys = listOf(top)

    /** Whether the last change of the back stack was a step back. */
    var isPop = false
        private set

    /** The screens on their way in or out, and the one that's open, from the bottom up. */
    var visible by mutableStateOf(listOf(top))

    /** How they move, also until the next time. */
    var move by mutableStateOf(ScreenMove.None)

    val latest = HashMap<Any, NavEntry<*>>()

    fun follow(new: List<Any>, isReturn: Boolean) {
        if (new == keys) return
        isPop = (new.size < keys.size && new == keys.take(new.size)) || (isReturn && new.last() != keys.last())
        keys = new
    }
}
