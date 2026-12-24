package dev.ondt.zulix.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.currentCompositeKeyHashCode
import androidx.compose.runtime.currentCompositionLocalContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.util.lerp
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import dev.ondt.zulix.ui.ScreenMotion
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.person.SheetPeople
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/*
 * There's only ever one sheet. What a sheet leads to is a step in it: an [AppBottomSheet] in the content of another one.
 *
 * - Going to a step, the sheet stays where it is. Its content goes to the left as a screen does, the step's comes in from the
 *   right, and the top edge moves to the height the step needs. Back does the reverse.
 * - Back calls a step's onDismissRequest, which takes it out of the composition, and so does the step itself once
 *   something is chosen in it. Hiding the sheet with the state from [rememberFullSheetState] closes all of it, as a swipe down and
 *   a tap outside do. Then every step's onDismissRequest is called, the last one's first.
 * - The steps before stay in the composition and keep their size, out of sight. So they come back as they were, and what
 *   opens a step only has to be saved where it's kept, for the step to be there again after the screen has turned.
 */

/** A sheet's content, the steps it has come to, and the way from one to another. */
@OptIn(ExperimentalMaterial3Api::class)
@Stable
internal open class SheetSteps(
    private val scope: CoroutineScope,
    private val firstState: SheetState,
    /** The state on any step but the first. It's another one for a sheet that opens half way: a step opens in full. */
    val stepState: SheetState,
    /** How many steps there were before the screen turned. They come back one after another, and only then the sheet shows any. */
    private val restored: Int,
) {
    /** One content of the sheet. [id] is the same after the screen has turned, and what's saved in the content goes by it. */
    @Stable
    class Step(private val id: Int, isWaiting: Boolean, content: @Composable ColumnScope.() -> Unit) {
        var content by mutableStateOf(content)

        /** What the content would have where it's written. */
        var locals by mutableStateOf<CompositionLocalContext?>(null)

        /** TalkBack says it as the step comes. */
        var title by mutableStateOf<String?>(null)

        /** It's laid out, but the sheet doesn't go to it yet. */
        var isWaiting by mutableStateOf(isWaiting)
        var isLeaving by mutableStateOf(false)
        var onDismiss: () -> Unit = {}

        /** As last laid out, or -1 before that. */
        var height = -1

        override fun hashCode() = id
        override fun equals(other: Any?) = this === other
    }

    val first = Step(0, isWaiting = false) {}
    private val later = mutableStateListOf<Step>()
    val all: List<Step> get() = listOf(first) + later

    /** The step to be at. */
    val top: Step get() = later.lastOrNull { it.isLive } ?: first
    private val Step.isLive get() = !isLeaving && !isWaiting

    /** How many there are after the first. */
    val count: Int get() = later.count { it.isLive }

    /** A way from one step to another, from how they looked as it started, which may be in the middle of another way. */
    protected class Move(
        val from: Step,
        val to: Step,
        val isBack: Boolean,
        /** A finger moves it, with a back gesture. */
        val isFollowing: Boolean,
        val fromAlpha: Float,
        val toAlpha: Float,
        val fromX: Float,
        val toX: Float,
        val height: Int,
    ) {
        var isDone by mutableStateOf(from === to)
    }

    protected var move by mutableStateOf(stay(first))
        private set

    /** Changes with each move, for [play]. */
    val playing: Any get() = move

    /** How much of [move] is done of the slide, the fades and the height, from 0 to 1. */
    protected var slid by mutableFloatStateOf(1f)
        private set
    private var faded by mutableFloatStateOf(1f)

    /** It stops where it is as the sheet closes: the way down would start over with each change. */
    private var grown by mutableFloatStateOf(1f)

    var isRestoring by mutableStateOf(restored > 0)
        private set

    /** Whether the sheet has [stepState], from the start of the way to the second step until it's all the way back. */
    var isStepped by mutableStateOf(restored > 0)
        private set
    val state: SheetState get() = if (isStepped) stepState else firstState
    val isClosing: Boolean get() = state.targetValue == SheetValue.Hidden
    val isMoving: Boolean get() = !move.isDone

    /** Of what's in the sheet now, as last laid out. */
    protected var contentHeight = 0
        private set

    /** Where the sheet's top edge is, from the top of the window. Its state doesn't know before the first layout. */
    open val edge: Float get() = if (first.height < 0 || !state.hasExpandedState) 0f else state.requireOffset()

    /** How much shows of the first content, and how much will once the sheet is back at it. */
    protected open val firstShown: Int get() = contentHeight
    protected open val firstGoal: Int get() = first.height

    /** Whether the sheet stands where it can take [firstState] again. */
    protected open val isBackInPlace: Boolean get() = true

    protected open fun onStart() = Unit

    private fun stay(at: Step) = Move(at, at, isBack = false, isFollowing = false, 1f, 1f, 0f, 0f, 0)

    fun isTop(step: Step) = move.to === step

    fun alpha(step: Step): Float = when {
        isRestoring -> 0f
        step === move.to -> lerp(move.toAlpha, 1f, faded)
        step === move.from -> lerp(move.fromAlpha, 0f, faded)
        else -> 0f
    }

    /** How far to the side it is, in widths of the sheet. */
    fun shift(step: Step): Float = when {
        step === move.to -> lerp(move.toX, 0f, slid)
        step === move.from -> lerp(move.fromX, if (move.isBack) ScreenMotion.SLIDE_FRACTION else -ScreenMotion.SLIDE_FRACTION, slid)
        else -> 0f
    }

    /** What doesn't show keeps the size it had, whatever the keyboard does meanwhile. */
    fun isLaidOut(step: Step) = isRestoring || step === top || step.isWaiting || step.height < 0 || shows(step)
    fun shows(step: Step) = step === move.to || (step === move.from && !move.isDone)

    /**
     * How tall the content is. [isStepped] is what the sheet was composed with. It may be laid out once more between a change
     * of that and the next composition, and a sheet that stood half way would take a lower height then for its full one.
     */
    fun height(isStepped: Boolean): Int {
        val goal = if (move.to === first) firstGoal else move.to.height.coerceAtLeast(0)
        val height = if (!isStepped) {
            first.height
        } else if (move.isDone) {
            goal
        } else {
            lerp(move.height, goal, grown)
        }
        return height.coerceAtLeast(0).also { contentHeight = it }
    }

    fun add(step: Step) {
        later += step
    }

    fun leave(step: Step) {
        step.isLeaving = true
        putAway()
    }

    /** Lets go of the steps that were left, once they're out of sight. One with another after it stays, as that one is written in it. */
    private fun putAway() {
        while (later.lastOrNull()?.let { it.isLeaving && !shows(it) } == true) later.removeAt(later.lastIndex)
    }

    private fun before(step: Step): Step = later.subList(0, later.indexOf(step).coerceAtLeast(0)).lastOrNull { it.isLive } ?: first

    private fun start(to: Step, isBack: Boolean, isFollowing: Boolean = false) {
        // Halfway back with a finger, it's on its way to that step already.
        val from = if (to === move.to) move.from else move.to
        val isComing = alpha(to) == 0f
        val side = if (isBack) -ScreenMotion.SLIDE_FRACTION else ScreenMotion.SLIDE_FRACTION
        // It starts as tall as what shows of it.
        val height = if (isStepped) contentHeight else firstShown
        onStart()
        move = Move(from, to, isBack, isFollowing, alpha(from), alpha(to), shift(from), if (isComing) side else shift(to), height)
        slid = 0f
        faded = 0f
        grown = 0f
        isStepped = true
    }

    /** Goes to [to], if the sheet isn't there or on its way. [leaveFields] takes the focus from a field of the step it leaves. */
    fun goTo(to: Step, leaveFields: () -> Unit) {
        if ((isClosing && !isRestoring) || (to === move.to && !move.isFollowing)) return
        if (isRestoring) {
            move = stay(to)
            return
        }
        val isBack = move.isFollowing || later.indexOf(to) < later.indexOf(move.to)
        if (isBack) leaveFields()
        start(to, isBack)
    }

    /** Plays [move] to its end, unless a finger does. */
    suspend fun play(edge: FiniteAnimationSpec<Float>) {
        val move = move
        if (move.isDone || move.isFollowing) return
        coroutineScope {
            suspend fun run(spec: FiniteAnimationSpec<Float>, go: (Float) -> Unit) = animate(0f, 1f, animationSpec = spec) { value, _ ->
                // Another move ends this one only with the next composition.
                if (move === this@SheetSteps.move) go(value.coerceIn(0f, 1f))
            }
            launch { run(ScreenMotion.SharedAxisSlide) { slid = it } }
            launch { run(ScreenMotion.SharedAxisFade) { faded = it } }
            launch { run(edge) { if (!isClosing) grown = it } }
        }
        // A finger may still keep it from closing.
        snapshotFlow { isClosing }.first { !it }
        if (move !== this.move) return
        grown = 1f
        move.isDone = true
        putAway()
        if (move.to !== first) return
        snapshotFlow { isBackInPlace }.first { it }
        if (move === this.move) isStepped = false
    }

    /** Ends [isRestoring] once every step is back, or doesn't seem to come. */
    suspend fun restore() {
        var frames = 0
        while (count < restored && frames++ < RESTORED_WITHIN) withFrameNanos {}
        move = stay(top)
        isStepped = top !== first
        isRestoring = false
    }

    /** Back, on any step but the first. The back button only ever completes it. */
    val back = object : NavigationEventHandler<NavigationEventInfo>(NavigationEventInfo.None, false) {
        override fun onBackStarted(event: NavigationEvent) {
            if (!isClosing) start(before(top), isBack = true, isFollowing = true)
        }

        override fun onBackProgressed(event: NavigationEvent) {
            if (!move.isFollowing) return
            val part = ScreenMotion.GestureEasing.transform(event.progress)
            slid = part
            faded = part
            if (!isClosing) grown = part
        }

        override fun onBackCompleted() {
            if (isClosing) return
            val step = top
            step.onDismiss()
            scope.launch {
                repeat(FRAMES_TO_LEAVE) { withFrameNanos {} }
                // It didn't go.
                if (move.isFollowing && !isClosing && step === top) start(step, isBack = false)
            }
        }

        override fun onBackCancelled() {
            if (move.isFollowing) start(move.from, isBack = false)
        }
    }

    private var isOver = false

    /** The sheet is out of sight: every step ends what it was doing, and then the sheet goes. */
    fun dismiss() {
        if (isOver) return
        isOver = true
        later.asReversed().filter { !it.isLeaving }.fastForEach { it.onDismiss() }
        first.onDismiss()
    }

    /** Waits for a step to hide the whole sheet. */
    suspend fun awaitHidden() {
        snapshotFlow { isStepped && state.currentValue == SheetValue.Hidden && !state.isAnimationRunning }.first { it }
        // The step goes first, and may have something to do then.
        repeat(FRAMES_TO_LEAVE) { withFrameNanos {} }
        dismiss()
    }

    private var closing: Job? = null

    /** See [rememberSheetCloser]. */
    fun close(then: () -> Unit) {
        if (closing?.isActive == true) return
        closing = scope.launch {
            state.hide()
            dismiss()
            then()
        }
    }

    private companion object {
        /** From a change of state to the composition that has it, and its effects. */
        const val FRAMES_TO_LEAVE = 2

        /** In frames. Each step takes two: one is written in the content of the one before. */
        const val RESTORED_WITHIN = 20
    }
}

/** The sheet that an [AppBottomSheet] composed here is a step of. */
internal val LocalSheetSteps = staticCompositionLocalOf<SheetSteps?> { null }

private val LocalSheetStep = staticCompositionLocalOf<SheetSteps.Step?> { null }

/** Keeps a step that's composed here from showing: it's only prepared, so that composing it doesn't hold up the way to it. */
internal val LocalStepWaits = staticCompositionLocalOf { false }

/** How many steps the sheet had when it was last composed, for after the screen has turned. */
@Composable
internal fun rememberStepCount() = rememberSaveable { mutableIntStateOf(0) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun rememberSheetSteps(state: SheetState): SheetSteps {
    val scope = rememberCoroutineScope()
    val count = rememberStepCount()
    val steps = remember(state) { SheetSteps(scope, state, state, count.intValue) }
    SideEffect { if (!steps.isRestoring) count.intValue = steps.count }
    return steps
}

/** The state for an [AppBottomSheet] that opens in full. Hiding it closes all of the sheet, also from a step. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberFullSheetState(): SheetState = LocalSheetSteps.current?.stepState ?: rememberModalBottomSheetState(skipPartiallyExpanded = true)

/**
 * For what's in a sheet: closes all of the sheet, also from a step, and then does the rest. Only once, however often you tap.
 */
@Composable
fun rememberSheetCloser(): (then: () -> Unit) -> Unit {
    val steps = checkNotNull(LocalSheetSteps.current) { "Not in a sheet" }
    return remember(steps) { steps::close }
}

/** For what's in a sheet: goes back to the step before this one, which closes the sheet if it's the first. */
@Composable
fun rememberStepBack(): () -> Unit {
    val steps = checkNotNull(LocalSheetSteps.current) { "Not in a sheet" }
    val step = checkNotNull(LocalSheetStep.current) { "Not in a step" }
    return remember(steps, step) { { if (step === steps.first) steps.close {} else step.onDismiss() } }
}

/**
 * Whether the sheet is at the step this is composed in, and not on its way to another. What stands in a window of its own,
 * such as the handles of a selection, doesn't fade out with the step. A back gesture that's let go makes it true again.
 */
@Composable
fun isSheetStepOpen(): Boolean {
    val step = LocalSheetStep.current ?: return true
    return LocalSheetSteps.current?.isTop(step) ?: true
}

/** For what's in a sheet: whether no step has come after the one this is composed in, or that one was left. */
@Composable
fun isLastSheetStep(): Boolean = LocalSheetSteps.current?.top.let { it == null || it === LocalSheetStep.current }

/** For what's in a sheet: waits until it's at a step and nothing in it moves. */
@Composable
fun rememberSheetArrival(): suspend () -> Unit {
    val steps = checkNotNull(LocalSheetSteps.current) { "Not in a sheet" }
    return remember(steps) { { snapshotFlow { steps.isMoving }.first { !it } } }
}

/** Grows smoothly as something comes in, but not before the sheet is at the step: then it goes to the right height at once. */
@Composable
fun Modifier.growingLater(): Modifier = if (isSheetStepOpen()) animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec()) else this

/** Puts [content] in the open sheet [steps] is of. It waits until it [isReady], if that doesn't take long. */
@Composable
internal fun SheetStep(
    steps: SheetSteps,
    onDismiss: () -> Unit,
    title: String?,
    isReady: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val id = currentCompositeKeyHashCode.hashCode()
    val locals = currentCompositionLocalContext
    var isLate by remember { mutableStateOf(false) }
    if (!isReady && !isLate) {
        LaunchedEffect(Unit) {
            delay(READY_WITHIN)
            isLate = true
        }
    }
    // Once it's there, it stays.
    var wasReady by remember { mutableStateOf(isReady || steps.isRestoring) }
    if (isReady && !wasReady) SideEffect { wasReady = true }
    val waits = LocalStepWaits.current || !(wasReady || isLate)
    val step = remember(steps) { SheetSteps.Step(id, waits, content) }
    SideEffect {
        step.content = content
        step.locals = locals
        step.title = title
        step.onDismiss = onDismiss
        step.isWaiting = waits
    }
    DisposableEffect(steps, step) {
        steps.add(step)
        onDispose { steps.leave(step) }
    }
}

/** Longer than this, and it would seem that nothing happens. */
private val READY_WITHIN = 200.milliseconds

/** What's in the sheet: [first], or the step it's at. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SheetContent(
    steps: SheetSteps,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    first: @Composable ColumnScope.() -> Unit,
) {
    SideEffect { steps.first.onDismiss = onDismiss }
    // What's in any of the steps opens other screens the way the screen below would.
    val outside = LocalContentEnvironment.current
    val focus = LocalFocusManager.current
    val edge = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val top = steps.top
    LaunchedEffect(steps) { steps.restore() }
    LaunchedEffect(steps) { steps.awaitHidden() }
    LaunchedEffect(steps, top, steps.isRestoring, steps.isClosing) { steps.goTo(top) { focus.clearFocus() } }
    LaunchedEffect(steps, steps.playing) { steps.play(edge) }

    val owner = checkNotNull(LocalNavigationEventDispatcherOwner.current) { "No back dispatcher" }
    // Added after the sheet's own, so that it comes before that.
    DisposableEffect(owner, steps) {
        owner.navigationEventDispatcher.addHandler(steps.back)
        onDispose { steps.back.remove() }
    }
    SideEffect { steps.back.isBackEnabled = top !== steps.first }

    val statusBar = WindowInsets.safeDrawing
    val isStepped = steps.isStepped
    Layout(
        {
            steps.all.fastForEach { step ->
                key(step) {
                    val isTop = steps.isTop(step)
                    val title = step.title
                    val access = when {
                        !isTop || step.isWaiting -> Modifier.clearAndSetSemantics {}
                        title != null -> Modifier.semantics { paneTitle = title }
                        else -> Modifier
                    }
                    Box(Modifier.layoutId(step).then(access).then(if (isTop) Modifier else Modifier.untouchable())) {
                        val content = if (step === steps.first) first else step.content
                        val shown = @Composable {
                            CompositionLocalProvider(
                                LocalSheetSteps provides steps,
                                LocalSheetStep provides step,
                                LocalStepWaits provides false,
                                LocalIsOnSheet provides true,
                            ) {
                                // As Material's modal sheet has it: above the keyboard too. The first one has what the sheet gives it.
                                val insets = if (step === steps.first) {
                                    Modifier
                                } else {
                                    Modifier.windowInsetsPadding(BottomSheetDefaults.standardWindowInsets)
                                }
                                if (!step.isWaiting && step !== steps.first) LeaveFields()
                                SheetPeople(steps, outside) { Column(Modifier.fillMaxWidth().then(insets), content = content) }
                            }
                        }
                        step.locals?.let { CompositionLocalProvider(it, shown) } ?: shown()
                    }
                }
            }
        },
        modifier.nestedScroll(remember { FlickStop() }),
    ) { measurables, constraints ->
        // Below the status bar, the sheet has as much more room as that is high, and loses it again on its way to the top. A step
        // that fills the sheet doesn't get it: a list scrolled to its end would lose its place.
        val spare = steps.edge.toInt().coerceIn(0, statusBar.getTop(this))
        val loose = constraints.copy(minHeight = 0, maxHeight = (constraints.maxHeight - spare).coerceAtLeast(0))
        val laidOut = measurables.mapNotNull { measurable ->
            val step = measurable.layoutId as SheetSteps.Step
            if (steps.isLaidOut(step)) {
                step to
                    measurable.measure(loose).also {
                        step.height = if (it.height <
                            loose.maxHeight
                        ) {
                            it.height
                        } else {
                            constraints.maxHeight
                        }
                    }
            } else {
                null
            }
        }
        layout(constraints.maxWidth, steps.height(isStepped)) {
            laidOut.fastForEach { (step, content) ->
                // The one that comes is on top, where touches go.
                if (steps.shows(step)) {
                    content.placeWithLayer(0, 0, zIndex = if (steps.isTop(step)) 1f else 0f) {
                        alpha = steps.alpha(step)
                        translationX = steps.shift(step) * size.width
                    }
                }
            }
        }
    }
}

/** A field of the step before keeps neither the keyboard nor what's typed next. The step's own may still ask for them. */
@Composable
private fun LeaveFields() {
    val focus = LocalFocusManager.current
    DisposableEffect(Unit) {
        focus.clearFocus()
        onDispose {}
    }
}

/** On its way out, there's nothing in it to press. */
private fun Modifier.untouchable() = pointerInput(Unit) {
    awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.fastForEach { it.consume() } }
}

/**
 * Ends a flick through a list at its top. Material's sheet would get the speed that's left, and close with all of its steps. A
 * finger that drags the list still takes the sheet along from there.
 */
private class FlickStop : NestedScrollConnection {
    /** Whether the list moved after the finger let go. */
    private var hasScrolled = false

    override suspend fun onPreFling(available: Velocity): Velocity {
        hasScrolled = false
        return Velocity.Zero
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.SideEffect && consumed.y > 0f) hasScrolled = true
        return Offset.Zero
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity) = if (hasScrolled) available.copy(x = 0f) else Velocity.Zero
}
