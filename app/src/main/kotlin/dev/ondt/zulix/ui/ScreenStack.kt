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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
    entryProvider: (T) -> NavEntry<T>,
) {
    val entries = rememberDecoratedNavEntries(backStack, decorators, entryProvider)
    val keys = entries.map { it.contentKey }
    val top = keys.last()
    val below = keys.getOrNull(keys.lastIndex - 1)

    val backState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(backState, isBackEnabled = below != null, onBackCompleted = onBack)
    val isInGesture = backState.transitionState is NavigationEventTransitionState.InProgress && below != null

    val state = remember { SeekableTransitionState(top) }
    val transition = rememberTransition(state, label = "screens")
    val stack = remember { Stack(top) }
    stack.follow(keys)

    val from = transition.currentState
    val to = transition.targetState
    // Those on their way out aren't in the back stack any more.
    for (entry in entries) stack.latest[entry.contentKey] = entry
    val step = when {
        isInGesture -> ScreenStep.GESTURE
        stack.isPop -> ScreenStep.BACK
        else -> ScreenStep.FORWARD
    }
    val move = remember(from, to) {
        if (from != to) stack.move = moveOf(stack.latest.getValue(from), stack.latest.getValue(to), step)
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
    val keep = keys.dropLast(1).takeLast(KEPT).filter { stack.latest[it]?.metadata?.containsKey(Kept.KEY) == true } + top
    // The entries are new ones with every step. A screen takes its own when it's built and when it comes back from rest, but
    // not while it moves, as that would compose all of it again. So this has to be the same each time.
    val content = remember(transition) {
        fun(key: Any): @Composable () -> Unit {
            val entry = stack.latest.getValue(key)
            return { Screen(entry, transition, stack) }
        }
    }
    places.show(stack.visible, keep, content)
    for (key in stack.visible) {
        places[key].limit = when {
            key !in keys -> Lifecycle.State.CREATED
            isSettled -> Lifecycle.State.RESUMED
            else -> Lifecycle.State.STARTED
        }
    }
    stack.latest.keys.retainAll { it in keys || it in stack.visible }
    places.below = below

    if (isInGesture) {
        LaunchedEffect(below) { state.seekTo(0f, below) }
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
        LaunchedEffect(keep, isSettled, lifecycle) {
            if (!isSettled) return@LaunchedEffect
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                delay(BUILD_AFTER)
                keep.asReversed().forEach { places.build(it, still) }
            }
        }
    }

    PlacesLayout(places, modifier.nestedScroll(still))
}

@Composable
private fun Screen(entry: NavEntry<*>, transition: Transition<Any>, stack: Stack) {
    val contentKey = entry.contentKey
    val its = transition.createChildTransition(label = "screen") { shown ->
        when (contentKey) {
            shown -> EnterExitState.Visible
            transition.currentState -> EnterExitState.PostExit
            else -> EnterExitState.PreEnter
        }
    }
    val width = LocalWindowInfo.current.containerSize.width
    CompositionLocalProvider(LocalEntryTransition provides its) {
        // Kept from the last time, they'd start from where that has ended.
        val moved = key(LocalPlace.current?.shows) { Modifier.moved(its, stack.move, width) }
        Box(moved, propagateMinConstraints = true) { entry.Content() }
    }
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

internal enum class ScreenStep { FORWARD, BACK, GESTURE }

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
private fun Modifier.moved(transition: Transition<EnterExitState>, move: ScreenMove, width: Int): Modifier {
    val offset = transition.animateIntOffset({ ScreenMotion.SlideSpec }, label = "slide") {
        when (it) {
            EnterExitState.PreEnter -> IntOffset((width * move.enterFrom).toInt(), 0)
            EnterExitState.Visible -> IntOffset.Zero
            EnterExitState.PostExit -> IntOffset((width * move.leaveTo).toInt(), 0)
        }
    }
    val alpha = transition.animateFloat({ ScreenMotion.SharedAxisFade }, label = "fade") {
        when (it) {
            EnterExitState.PreEnter -> if (move.enterFades) 0f else 1f
            EnterExitState.Visible -> 1f
            EnterExitState.PostExit -> if (move.leaveFades) 0f else 1f
        }
    }
    return offset { offset.value }.graphicsLayer { this.alpha = alpha.value }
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

    fun follow(new: List<Any>) {
        if (new == keys) return
        isPop = new.size < keys.size && new == keys.take(new.size)
        keys = new
    }
}
