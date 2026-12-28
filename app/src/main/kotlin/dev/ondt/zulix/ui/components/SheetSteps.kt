package dev.ondt.zulix.ui.components

import android.view.WindowManager
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.currentCompositeKeyHashCode
import androidx.compose.runtime.currentCompositionLocalContext
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.util.fastAny
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import dev.ondt.zulix.ui.BuiltInParts
import dev.ondt.zulix.ui.LocalBuiltInParts
import dev.ondt.zulix.ui.LocalScreenChanges
import dev.ondt.zulix.ui.ScreenChanges
import dev.ondt.zulix.ui.ScreenMotion
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.person.SheetPeople
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/*
 * There's only ever one sheet. What a sheet leads to is a step in it: an [AppBottomSheet] in the content of another one.
 *
 * - Going to a step, the sheet stays where it is. Its content fades out while the step's fades in, and the top edge moves to the
 *   height the step needs. Back is the same. Both contents stand still on the screen, each where it is when the sheet is at it,
 *   and only the edge passes over them.
 * - Back calls a step's onDismissRequest, which takes it out of the composition, and so does the step itself once
 *   something is chosen in it. Hiding the sheet with the state from [rememberFullSheetState] closes all of it, as a swipe down and
 *   a tap outside do. Then every step's onDismissRequest is called, the last one's first.
 * - What leads to a screen goes there first, and the sheet leaves as that comes in: see [rememberSheetLeaver].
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
    open val rowPlaces: RowPlaces? get() = null

    /** What a message above the sheet needs, from the top of the window, in pixels, or 0 without one. [leastMessageRoom] still shows something of it. */
    open val messageRoom: Int get() = 0
    open val leastMessageRoom: Int get() = 0

    /** One content of the sheet. [id] is the same after the screen has turned, and what's saved in the content goes by it. */
    @Stable
    class Step(private val id: Int, isWaiting: Boolean, isBuilt: Boolean, content: @Composable ColumnScope.() -> Unit) {
        var content by mutableStateOf(content)

        /** What the content would have where it's written. */
        var locals by mutableStateOf<CompositionLocalContext?>(null)

        /** TalkBack says it as the step comes. */
        var title by mutableStateOf<String?>(null)

        /** The sheet doesn't go to it before it's built. */
        val built = BuiltInParts(isBuilt)

        /** It's laid out, but the sheet doesn't go to it yet. */
        var isWaiting by mutableStateOf(isWaiting)
        var isLeaving by mutableStateOf(false)

        /** A field in it has the focus before the sheet goes to it. */
        var opensKeyboard = false

        /** The message that the sheet is about shows above it. */
        var showsMessage by mutableStateOf(false)
        var onDismiss: () -> Unit = {}

        /** As last laid out, or -1 before that. */
        var height = -1

        override fun hashCode() = id
        override fun equals(other: Any?) = this === other
    }

    val keyboard = SheetKeyboard(isOpen = restored > 0 || firstState.isVisible)

    val first = Step(0, isWaiting = false, isBuilt = restored > 0 || firstState.isVisible) {}
    private val later = mutableStateListOf<Step>()
    val all: List<Step> get() = listOf(first) + later

    /** The step to be at. */
    val top: Step get() = later.lastOrNull { it.isLive } ?: first
    private val Step.isLive get() = !isLeaving && !isWaiting && built.isShown

    /** How many there are after the first. */
    val count: Int get() = later.count { it.isLive }

    /** A way from one step to another, from how they looked as it started, which may be in the middle of another way. */
    protected class Move(
        val from: Step,
        val to: Step,
        /** A finger moves it, with a back gesture. */
        val isFollowing: Boolean,
        val fromAlpha: Float,
        val toAlpha: Float,
        val height: Int,
        /** The height at which the sheet is at [from]. */
        val fromHeight: Int,
    ) {
        var isDone by mutableStateOf(from === to)
    }

    protected var move by mutableStateOf(stay(first))
        private set

    /** Changes with each move, for [play]. */
    val playing: Any get() = move

    /** How much of [move] is done, from 0 to 1. */
    protected var done by mutableFloatStateOf(1f)
        private set

    /** The same for the height. It stops where it is as the sheet closes: the way down would start over with each change. */
    private var grown by mutableFloatStateOf(1f)

    var isRestoring by mutableStateOf(restored > 0)
        private set

    /** Whether the sheet has [stepState], from the start of the way to the second step until it's all the way back. */
    var isStepped by mutableStateOf(restored > 0)
        private set
    val state: SheetState get() = if (isStepped) stepState else firstState
    val isClosing: Boolean get() = state.targetValue == SheetValue.Hidden

    /** It had led to another screen before that turned. */
    val hasLeft: Boolean get() = restored == LEFT

    /** It's closing by itself, not under a finger. */
    val isHiding: Boolean get() = isClosing && state.isAnimationRunning
    val isMoving: Boolean get() = !move.isDone

    /**
     * Whether back closes the sheet itself. Material's would only take it half way down from higher than its half-open stop, and
     * ignores back until the sheet has come up.
     */
    val closesOnBack: Boolean
        get() = top === first &&
            (!state.isVisible || (state.hasPartiallyExpandedState && state.currentValue == SheetValue.Expanded))

    /** Of what's in the sheet now, as last laid out. */
    protected var contentHeight = 0
        private set

    /** Where the sheet's top edge is, from the top of the window. Its state doesn't know before the first layout. */
    open val edge: Float get() = if (first.height < 0 || !state.hasExpandedState) 0f else state.requireOffset()

    /**
     * Whether the sheet's top edge is above [y]. Before the first layout, it's nowhere yet. The state is asked for that first: it
     * tells a snapshotFlow of the layout, which [Step.height] doesn't.
     */
    fun isAbove(y: Int): Boolean = state.hasExpandedState && first.height >= 0 && edge < y

    /** How much shows of the first content, and how much will once the sheet is back at it. */
    protected open val firstShown: Int get() = contentHeight
    protected open val firstGoal: Int get() = first.height

    /** Whether the sheet stands where it can take [firstState] again. */
    protected open val isBackInPlace: Boolean get() = true

    protected open fun onStart() = Unit

    private fun stay(at: Step) = Move(at, at, isFollowing = false, 1f, 1f, 0, 0)

    fun isTop(step: Step) = move.to === step

    /** Whether the sheet is at the same step as when this was asked for, or on its way to it. */
    fun stays(): () -> Boolean = move.to.let { step -> { isTop(step) } }

    fun alpha(step: Step): Float = when {
        isRestoring -> 0f
        step === move.to -> lerp(move.toAlpha, 1f, done)
        step === move.from -> lerp(move.fromAlpha, 0f, done)
        else -> 0f
    }

    /** The height of the content at the end of [move]. */
    private val goal: Int get() = if (move.to === first) firstGoal else move.to.height.coerceAtLeast(0)

    /** The height at which the sheet is at [step], one of those that show. */
    private fun ownHeight(step: Step) = if (step === move.to) goal else move.fromHeight

    /** Where [step] is in a content of [height], to stand still on the screen while that changes. */
    fun topOf(step: Step, height: Int): Int = if (isMoving) height - ownHeight(step) else 0

    /** What doesn't show keeps the size it had, whatever the keyboard does meanwhile. */
    fun isLaidOut(step: Step) = isRestoring || step === top || step.isWaiting || !step.built.isShown || step.height < 0 || shows(step)
    fun shows(step: Step) = step === move.to || (step === move.from && !move.isDone)

    /**
     * How tall the content is. [isStepped] is what the sheet was composed with. It may be laid out once more between a change
     * of that and the next composition, and a sheet that stood half way would take a lower height then for its full one.
     */
    fun height(isStepped: Boolean): Int {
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

    private fun start(to: Step, isFollowing: Boolean = false) {
        // Halfway back with a finger, it's on its way to that step already.
        val from = if (to === move.to) move.from else move.to
        // It starts as tall as what shows of it.
        val height = if (isStepped) contentHeight else firstShown
        onStart()
        move = Move(from, to, isFollowing, alpha(from), alpha(to), height, if (isMoving) ownHeight(from) else height)
        done = 0f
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
        if (move.isFollowing || later.indexOf(to) < later.indexOf(move.to)) leaveFields()
        start(to)
    }

    /** Plays [move] to its end, unless a finger does. */
    suspend fun play(spec: FiniteAnimationSpec<Float>) {
        val move = move
        if (move.isDone || move.isFollowing) return
        animate(0f, 1f, animationSpec = spec) { value, _ ->
            // Another move ends this one only with the next composition.
            if (move === this.move) go(value.coerceIn(0f, 1f))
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

    private fun go(part: Float) {
        done = part
        if (!isClosing) grown = part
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
            if (!isClosing && top !== first) start(before(top), isFollowing = true)
        }

        override fun onBackProgressed(event: NavigationEvent) {
            if (move.isFollowing) go(ScreenMotion.GestureEasing.transform(event.progress))
        }

        override fun onBackCompleted() {
            if (isClosing) return
            val step = top
            step.onDismiss()
            scope.launch {
                repeat(FRAMES_TO_LEAVE) { withFrameNanos {} }
                // It didn't go.
                if (move.isFollowing && !isClosing && step === top) start(step)
            }
        }

        override fun onBackCancelled() {
            if (move.isFollowing) start(move.from)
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

    /** Something in it was chosen that leads to a screen. Nothing in it can be touched any more. */
    var isLeaving by mutableStateOf(false)
        private set

    /** That screen is coming in, and the sheet is on its way down over it. */
    var isGoing by mutableStateOf(false)

    /** See [rememberSheetLeaver]. */
    fun leaveTo(changes: ScreenChanges?, navigate: () -> Unit) {
        if (closing?.isActive == true) return
        isLeaving = true
        // Navigates right in the tap.
        closing = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                if (changes == null) navigate() else changes.go(navigate)
                isGoing = true
                state.hide()
            } finally {
                // Also if the screen it's on goes first, or it would be there again on the way back.
                dismiss()
            }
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

internal val LocalSheetStep = staticCompositionLocalOf<SheetSteps.Step?> { null }

/** Is told where the rows of a sheet that opens half way are, so that it can end within one: that shows that there's more. */
internal fun interface RowPlaces {
    fun onRow(key: Any, row: LayoutCoordinates)
}

private val LocalRowPlaces = staticCompositionLocalOf<RowPlaces?> { null }

/** For a row that a sheet may end within as it opens. */
@Composable
internal fun Modifier.toldToSheet(): Modifier {
    val places = LocalRowPlaces.current ?: return this
    val key = remember { Any() }
    return onPlaced { places.onRow(key, it) }
}

/** Keeps a step that's composed here from showing: it's only prepared, so that composing it doesn't hold up the way to it. */
internal val LocalStepWaits = staticCompositionLocalOf { false }

/** How many steps the sheet had when it was last composed, for after the screen has turned, or [LEFT]. */
@Composable
internal fun rememberStepCount() = rememberSaveable { mutableIntStateOf(0) }

@Composable
internal fun KeepStepCount(steps: SheetSteps, count: MutableIntState) {
    val isLeaving = steps.isLeaving
    SideEffect { if (!steps.isRestoring) count.intValue = if (isLeaving) LEFT else steps.count }
}

/** Instead of the steps of a sheet that was leaving for another screen: it doesn't come back. */
private const val LEFT = -1

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun rememberSheetSteps(state: SheetState): SheetSteps {
    val scope = rememberCoroutineScope()
    val count = rememberStepCount()
    val steps = remember(state) { SheetSteps(scope, state, state, count.intValue) }
    NoteKeyboard(steps)
    KeepStepCount(steps, count)
    return steps
}

/** The state for an [AppBottomSheet] that opens in full. Hiding it closes all of the sheet, also from a step. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberFullSheetState(): SheetState = LocalSheetSteps.current?.stepState ?: rememberModalBottomSheetState(skipPartiallyExpanded = true)

/**
 * The state for a sheet that opens half way. A shorter one opens in full, but still has the stop half way, at the same height.
 * With [rememberModalBottomSheetState] it has none, and Material crashes when a sheet that's opening gets that short, such as
 * when the keyboard closes under it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberHalfSheetState(): SheetState = rememberBottomSheetState(
    SheetValue.Hidden,
    setOf(SheetValue.Hidden, SheetValue.PartiallyExpanded, SheetValue.Expanded),
)

/**
 * For what's in a sheet: closes all of the sheet, also from a step, and then does the rest. Only once, however often you tap.
 */
@Composable
fun rememberSheetCloser(): (then: () -> Unit) -> Unit {
    val steps = checkNotNull(LocalSheetSteps.current) { "Not in a sheet" }
    return remember(steps) { steps::close }
}

/**
 * The same for what leads to a screen, which starts to be built at once. The sheet stays until that comes in, and then goes down
 * over it, in one movement. So the rest is done before the sheet has gone, unlike with [rememberSheetCloser].
 */
@Composable
fun rememberSheetLeaver(): (navigate: () -> Unit) -> Unit {
    val steps = checkNotNull(LocalSheetSteps.current) { "Not in a sheet" }
    val changes = LocalScreenChanges.current
    return remember(steps, changes) { { navigate -> steps.leaveTo(changes, navigate) } }
}

/**
 * Lets the screen that comes in have back and the keyboard while the sheet is still on its way down, and also the one below if
 * something there waits for the keyboard. Touches stay with the sheet: the second one of a double tap would open something on
 * that screen. For what's in the sheet's own window.
 */
@Composable
internal fun GivesWay(steps: SheetSteps) {
    val turn = LocalKeyboardTurn.current
    val view = LocalView.current
    LaunchedEffect(steps, turn, view) {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
        snapshotFlow {
            when {
                steps.isGoing -> true

                // Also once a finger has caught the sheet.
                !steps.isClosing -> false

                steps.isHiding && (turn.isAwaited || steps.keyboard.wasOpen) -> true

                else -> null
            }
        }.filterNotNull().distinctUntilChanged().collect { gives ->
            if (gives) {
                window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            }
        }
    }
}

/**
 * For a sheet in a [SheetWindow], where the status bar's icons are light on the scrim. In the light theme they're dark while the
 * sheet is behind them, and once a screen comes in, as the scrim fades out then. Material's own window has dark ones there anyway.
 */
@Composable
internal fun StatusBarIcons(steps: SheetSteps) {
    val view = LocalView.current
    val isDark = ZulixTheme.colors.isDark
    val statusBar = WindowInsets.statusBars
    val density = LocalDensity.current
    LaunchedEffect(steps, view, isDark, statusBar, density) {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
        val icons = WindowCompat.getInsetsController(window, view)
        snapshotFlow { !isDark && (steps.isGoing || steps.isAbove(statusBar.getTop(density) / 2)) }
            .distinctUntilChanged().collect { icons.isAppearanceLightStatusBars = it }
    }
}

/**
 * The same for what leaves the steps before as they are, such as copying a link: only this step goes. The sheet closes if it's
 * the first one.
 */
@Composable
fun rememberStepCloser(): (then: () -> Unit) -> Unit {
    val steps = checkNotNull(LocalSheetSteps.current) { "Not in a sheet" }
    val step = checkNotNull(LocalSheetStep.current) { "Not in a step" }
    return remember(steps, step) {
        { then ->
            if (step === steps.first) {
                steps.close(then)
            } else if (steps.isTop(step)) {
                step.onDismiss()
                then()
            }
        }
    }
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

/** For what's in a sheet: waits until it's back at the step this is composed in. */
@Composable
internal fun rememberStepReturn(): suspend () -> Unit {
    val steps = checkNotNull(LocalSheetSteps.current) { "Not in a sheet" }
    val step = checkNotNull(LocalSheetStep.current) { "Not in a step" }
    return remember(steps, step) { { snapshotFlow { steps.isTop(step) && !steps.isMoving }.first { it } } }
}

/** Grows smoothly as something comes in, but not before the sheet is at the step: then it goes to the right height at once. */
@Composable
fun Modifier.growingLater(): Modifier = if (isSheetStepOpen()) animateContentSize(SteadyMotion.defaultSpatialSpec()) else this

/**
 * Puts [content] in the open sheet [steps] is of. It waits until it [isReady], and for the keyboard if it [opensKeyboard], if that
 * doesn't take long.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SheetStep(
    steps: SheetSteps,
    onDismiss: () -> Unit,
    title: String?,
    isReady: Boolean,
    opensKeyboard: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val isPrepared = LocalStepWaits.current
    val density = LocalDensity.current
    val keyboard = WindowInsets.imeAnimationTarget
    val hasKeyboard by remember(density, keyboard) { derivedStateOf { keyboard.getBottom(density) > 0 } }
    val isAllReady = isReady && (!opensKeyboard || hasKeyboard)
    val id = currentCompositeKeyHashCode.hashCode()
    val locals = currentCompositionLocalContext
    var isLate by remember { mutableStateOf(false) }
    // Once it's there, it stays.
    var wasReady by remember { mutableStateOf(isAllReady || steps.isRestoring) }
    if (isAllReady && !wasReady) SideEffect { wasReady = true }
    val waits = isPrepared || !(wasReady || isLate)
    val step = remember(steps) { SheetSteps.Step(id, waits, isBuilt = steps.isRestoring, content) }
    if (!isAllReady && !isLate && !isPrepared) {
        LaunchedEffect(step) {
            // The keyboard only opens then.
            if (opensKeyboard) step.built.awaitShown()
            delay(READY_WITHIN)
            isLate = true
        }
    }
    SideEffect {
        step.content = content
        step.locals = locals
        step.title = title
        step.onDismiss = onDismiss
        step.opensKeyboard = opensKeyboard
        step.isWaiting = waits
    }
    DisposableEffect(steps, step) {
        steps.add(step)
        onDispose { steps.leave(step) }
    }
}

/** Longer than this, and it would seem that nothing happens. */
private val READY_WITHIN = 200.milliseconds

/** What's in the sheet: [first], or the step it's at. [close] closes all of the sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SheetContent(
    steps: SheetSteps,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    close: () -> Unit = { steps.close {} },
    /** What the sheet will keep free below the content, but doesn't before that is built. */
    below: WindowInsets? = null,
    first: @Composable ColumnScope.() -> Unit,
) {
    SideEffect { steps.first.onDismiss = onDismiss }
    // What's in any of the steps opens other screens the way the screen below would.
    val outside = LocalContentEnvironment.current
    val focus = LocalFocusManager.current
    val motion = SteadyMotion.defaultSpatialSpec<Float>()
    val top = steps.top
    FollowKeyboard(steps)
    LaunchedEffect(steps) { steps.restore() }
    LaunchedEffect(steps) { steps.awaitHidden() }
    LaunchedEffect(steps, top, steps.isRestoring, steps.isClosing) { steps.goTo(top) { focus.clearFocus() } }
    LaunchedEffect(steps, steps.playing) { steps.play(motion) }

    val owner = checkNotNull(LocalNavigationEventDispatcherOwner.current as? WindowBack) { "Not in a sheet's window" }
    // Added after the sheet's own, so that it comes before that.
    DisposableEffect(owner, steps) {
        owner.navigationEventDispatcher.addHandler(steps.back)
        onDispose { steps.back.remove() }
    }
    SideEffect { owner.closesInstead = { steps.closesOnBack.also { if (it) close() } } }
    LaunchedEffect(steps) {
        snapshotFlow { steps.top !== steps.first || !steps.state.isVisible }.collect { steps.back.isBackEnabled = it }
    }

    val mayCome = rememberKeyboardWait(steps)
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
                                // Not what the step is written in.
                                LocalBuiltInParts provides step.built,
                                LocalSheetSteps provides steps,
                                LocalSheetStep provides step,
                                LocalRowPlaces provides steps.rowPlaces.takeIf { step === steps.first },
                                LocalStepWaits provides false,
                                LocalIsOnSheet provides true,
                            ) {
                                // As Material's modal sheet has it: above the keyboard too. The first one has what the sheet gives it.
                                val insets = if (step === steps.first) {
                                    Modifier
                                } else {
                                    Modifier.windowInsetsPadding(sheetInsets(steps))
                                }
                                if (!step.isWaiting && step !== steps.first && !step.opensKeyboard) LeaveFields()
                                SheetPeople(steps, outside) { Column(it.fillMaxWidth().then(insets), content = content) }
                            }
                        }
                        LaunchedEffect(step) { step.built.buildAndShow(if (step === steps.first) mayCome else ({ true })) }
                        BuiltInParts(step.built) { step.locals?.let { CompositionLocalProvider(it, shown) } ?: shown() }
                    }
                }
            }
        },
        modifier.then(if (steps.isLeaving) Modifier.untouchable() else Modifier).clipToBounds().endsTouchWithStep(steps).nestedScroll(
            remember(steps) { SheetFlings(steps) },
        ),
    ) { measurables, constraints ->
        // Below the status bar, the sheet has as much more room as that is high, and loses it again on its way to the top. A step
        // that fills the sheet doesn't get it: a list scrolled to its end would lose its place.
        val spare = steps.edge.toInt().coerceIn(0, statusBar.getTop(this))
        val missing = if (steps.first.built.isShown) 0 else below?.getBottom(this) ?: 0
        val loose = constraints.copy(minHeight = 0, maxHeight = (constraints.maxHeight - spare - missing).coerceAtLeast(0))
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
        val height = steps.height(isStepped)
        layout(constraints.maxWidth, height) {
            laidOut.fastForEach { (step, content) ->
                // The one that comes is on top, where touches go.
                if (steps.shows(step)) {
                    val top = if (isStepped) steps.topOf(step, height) else 0
                    content.placeWithLayer(0, top, zIndex = if (steps.isTop(step)) 1f else 0f) { alpha = steps.alpha(step) }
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
 * Once the sheet goes to another step, a finger that's still down does nothing more, such as the one that held a row to get there.
 * The sheet moves under it, which Material would take for a drag, and close the sheet. The step it touched can't see to that: it
 * may be out of the layout before the finger is up.
 */
private fun Modifier.endsTouchWithStep(steps: SheetSteps) = pointerInput(steps) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial)
        val stays = steps.stays()
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (!stays()) event.changes.fastForEach { it.consume() }
        } while (event.changes.fastAny { it.pressed })
    }
}

/** What Material's sheet gets of a flick in the sheet, once the finger has let go. */
private class SheetFlings(private val steps: SheetSteps) : NestedScrollConnection {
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

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        // Material 3 1.5.0 settles the sheet at the end of every flick, whatever its speed. That would stop it from closing after
        // back or a tap outside, and take it back up. So the end of the flick waits, unless a finger catches the sheet.
        snapshotFlow { steps.isHiding }.first { !it }
        // A flick through a list ends at its top. The sheet would get the speed that's left, and close with all of its steps. A
        // finger that drags the list still takes the sheet along from there.
        return if (hasScrolled) available.copy(x = 0f) else Velocity.Zero
    }
}
