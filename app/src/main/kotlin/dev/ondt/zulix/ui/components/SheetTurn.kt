package dev.ondt.zulix.ui.components

import androidx.annotation.StringRes
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.util.lerp
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import kotlinx.coroutines.flow.first
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** How long a sheet takes to turn into another one, and the parts of that in which one fades out and the other in. */
private const val TURN_MILLIS = 250
private const val FADE_OUT = 0.3f
private const val FADE_IN_START = 0.15f
private const val FADE_IN = 0.45f

/** Material's emphasized decelerate: it sets off at once, as what comes is there already. */
private val TurnEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

/**
 * What an open sheet turns into, in place, instead of closing for another sheet to open. Back turns
 * it into the first one again. A view model keeps it, so that it stays as the screen turns.
 *
 * What it turns into is written as any sheet, with [AppBottomSheet] and the state from
 * [rememberFullSheetState]. Shown by [TurningContent], those two use the sheet that's open already.
 */
@Stable
class SheetTurn {
    internal class Next(@param:StringRes val title: Int, val content: @Composable (dismiss: () -> Unit) -> Unit)

    internal var next by mutableStateOf<Next?>(null)
        private set
    var isTurned by mutableStateOf(false)
        private set

    /** Whether something waits for [turn], rather than still being on its way out after [turnBack]. */
    var isPrepared = false
        private set

    /** Lays [content] out unseen, so that composing it doesn't hold up the turn, if [turn] comes. */
    fun prepare(@StringRes title: Int, content: @Composable (dismiss: () -> Unit) -> Unit) {
        if (isTurned) return
        next = Next(title, content)
        isPrepared = true
    }

    /** Turns the sheet into [content]. TalkBack says [title] for it. */
    fun turn(@StringRes title: Int, content: @Composable (dismiss: () -> Unit) -> Unit) {
        prepare(title, content)
        turn()
    }

    /** Turns the sheet into what was prepared last. */
    fun turn() {
        if (!isPrepared) return
        isPrepared = false
        isTurned = true
    }

    internal fun turnBack() {
        isTurned = false
    }

    /** Lets go of what the sheet has turned back from, once it's out of sight. */
    internal fun putAway() {
        if (!isTurned && !isPrepared) next = null
    }
}

/**
 * An open sheet that can turn into another one and back: the [state] to give it, along with
 * [Modifier.turning], and how far the turn is.
 *
 * It has the second one's state from the start of the turn until it's all the way back. The first
 * one's keeps its place meanwhile, half open or in full.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Stable
class TurningSheet internal constructor(internal val turn: SheetTurn, val first: SheetState, internal val second: SheetState) {
    /** A turn one way or the other, from how the sheet looked as it started, which may be in the middle of another turn. */
    internal class Move(
        val toSecond: Boolean,
        /** A finger moves it, with a back gesture. */
        val isFollowing: Boolean,
        val height: Int,
        val firstAlpha: Float,
        val secondAlpha: Float,
        val progress: Float,
        val lift: Float,
    )

    internal var move by mutableStateOf(
        turn.isTurned.let { Move(it, false, 0, if (it) 0f else 1f, if (it) 1f else 0f, if (it) 1f else 0f, 1f) },
    )
        private set

    /** How much of [move] is done, from 0 to 1. */
    private var moved by mutableFloatStateOf(1f)

    /** The same for the height, which stops where it is as the sheet closes: the way down would start over with each change. */
    private var grown by mutableFloatStateOf(1f)

    var isSecond by mutableStateOf(turn.isTurned)
        private set
    internal val isTurningBack get() = isSecond && !move.toSecond
    private val isClosing get() = second.targetValue == SheetValue.Hidden
    val state: SheetState get() = if (isSecond) second else first

    /** The state the sheet was last laid out with. The one it goes over to has no place, or an old one, before that. */
    internal var laidOut by mutableStateOf(state)

    /** Of the window the sheet is in, and of the sheet, with what's below the window, in pixels. */
    var windowHeight by mutableIntStateOf(0)
    var height by mutableIntStateOf(0)
        internal set

    /** Of the first content, and what the sheet has above either. */
    internal var firstHeight by mutableIntStateOf(0)
    internal var handleHeight by mutableIntStateOf(0)

    /** Of what [TurningContent] shows, as last laid out. */
    internal var contentHeight = 0

    /** From the first content, 0, to the second, 1. */
    val progress: Float get() = lerp(move.progress, if (move.toSecond) 1f else 0f, moved)

    /** For the first content, and what else goes with it. */
    val firstAlpha: Float get() = alpha(move.firstAlpha, comes = !move.toSecond)
    internal val secondAlpha: Float get() = alpha(move.secondAlpha, comes = move.toSecond)
    val showsFirst by derivedStateOf { firstAlpha > 0f }

    private fun alpha(from: Float, comes: Boolean) = if (comes) {
        lerp(from, 1f, ((moved - FADE_IN_START) / FADE_IN).coerceIn(0f, 1f))
    } else {
        from * (1f - moved / FADE_OUT).coerceAtLeast(0f)
    }

    /** The sheet's top edge. Its state has none before the first layout. */
    val edge: Float get() = if (height == 0) windowHeight.toFloat() else laidOut.requireOffset()

    /** Where the edge is once the sheet has opened: halfway, or lower for a shorter sheet, as Material places it. */
    val opened: Float get() = max(windowHeight / 2f, (windowHeight - height).toFloat())

    /** 0 while the sheet is out of sight, 1 once it's open or higher. */
    val lift: Float
        get() {
            val travel = windowHeight - opened
            val lift = if (height == 0 || travel <= 0f) 0f else ((windowHeight - edge) / travel).coerceIn(0f, 1f)
            // A sheet that was still opening gets the rest of the way as it turns.
            return if (isSecond) lift * turnLift else lift
        }
    private val turnLift get() = lerp(move.lift, 1f, moved)

    /** How much of the sheet is below the window. */
    private val hidden get() = (edge + height - windowHeight).roundToInt().coerceAtLeast(0)

    /** How much shows of the first sheet where it stands or comes back to. */
    private val firstShows: Int
        get() {
            val full = firstHeight + handleHeight
            val isHalfOpen = first.targetValue == SheetValue.PartiallyExpanded
            return if (isHalfOpen) min(full, windowHeight - (windowHeight / 2f).roundToInt()) else full
        }

    /** The first sheet's top edge there. */
    val firstEdge: Int get() = windowHeight - firstShows

    /** Of what [TurningContent] shows during a turn, with the second content as tall as [second]. */
    internal fun turnHeight(second: Int): Int {
        // The finger's way is eased already.
        val done = if (move.isFollowing) grown else TurnEasing.transform(grown)
        return lerp(move.height, if (move.toSecond) second else firstShows - handleHeight, done)
    }

    private fun start(toSecond: Boolean, isFollowing: Boolean = false) {
        // It starts as tall as what shows of it.
        val shows = if (isSecond) contentHeight else (contentHeight - hidden).coerceAtLeast(0)
        move = Move(toSecond, isFollowing, shows, firstAlpha, secondAlpha, progress, if (isSecond) turnLift else lift)
        moved = 0f
        grown = 0f
        isSecond = true
    }

    private fun go(to: Float) {
        moved = to
        if (!isClosing) grown = to
    }

    /** Call it with the turn. */
    fun startTurn() = start(toSecond = true)

    /** Whether the sheet stands where the first one will once a turn back is done, without a finger on it. */
    private val isBack get() =
        !isClosing && !second.isAnimationRunning && !first.isAnimationRunning && hidden == 0

    /** Plays [move] to its end, unless a finger does. */
    internal suspend fun play() {
        val move = move
        if (move.isFollowing) return
        if (moved < 1f) {
            animate(moved, 1f, animationSpec = tween(TURN_MILLIS, easing = LinearEasing)) { value, _ ->
                // Another move ends this one only with the next composition.
                if (move === this.move) go(value)
            }
        }
        // A finger may still keep it from closing.
        snapshotFlow { isClosing }.first { !it }
        if (move === this.move) grown = 1f
        if (move.toSecond) return
        if (isSecond) {
            snapshotFlow { isBack }.first { it }
            if (move !== this.move) return
            isSecond = false
        }
        turn.putAway()
    }

    /** Back, while the second one shows. The back button only ever completes it. */
    internal val back = object : NavigationEventHandler<NavigationEventInfo>(NavigationEventInfo.None, turn.isTurned) {
        override fun onBackStarted(event: NavigationEvent) {
            if (!isClosing) start(toSecond = false, isFollowing = true)
        }

        override fun onBackProgressed(event: NavigationEvent) {
            if (move.isFollowing) go(SheetBackEasing.transform(event.progress))
        }

        override fun onBackCompleted() {
            if (isClosing) return
            turn.turnBack()
            // The next one is the sheet's, even before the next composition.
            isBackEnabled = false
            start(toSecond = false)
        }

        override fun onBackCancelled() {
            if (move.isFollowing) start(toSecond = true)
        }
    }

    /** What the second content does once its sheet was closed by a swipe or a tap outside, or turned back. */
    var onDismissRequest: () -> Unit = {}
        internal set
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberTurningSheet(turn: SheetTurn): TurningSheet {
    val first = rememberModalBottomSheetState()
    // It has no half-open stop, and starts out open, where the first was.
    val second = rememberBottomSheetState(SheetValue.Expanded, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val sheet = remember(turn, first, second) { TurningSheet(turn, first, second) }
    LaunchedEffect(sheet, sheet.move) { sheet.play() }
    return sheet
}

/** For the sheet itself, to know where it is. */
@OptIn(ExperimentalMaterial3Api::class)
fun Modifier.turning(sheet: TurningSheet): Modifier {
    val state = sheet.state
    return layout { measurable, constraints ->
        val content = measurable.measure(constraints)
        sheet.height = content.height
        sheet.laidOut = state
        layout(content.width, content.height) { content.place(0, 0) }
    }
}

/** The sheet that what's composed here turns up in, as its second content. */
private val LocalTurningSheet = staticCompositionLocalOf<TurningSheet?> { null }

/** The state for an [AppBottomSheet] that opens in full. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberFullSheetState(): SheetState = LocalTurningSheet.current?.second ?: rememberModalBottomSheetState(skipPartiallyExpanded = true)

/**
 * Whether the sheet is turning from this one back into the one before, if there is one. What stands
 * in a window of its own, such as the handles of a selection, doesn't fade out with the sheet.
 * Call it where the sheet's state is made. A cancelled gesture makes it false again.
 */
@Composable
fun isSheetTurningBack(): Boolean = LocalTurningSheet.current?.isTurningBack ?: false

/** Puts [content] in the sheet that's turning into it, or returns false if there's none. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun inTurningSheet(onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit): Boolean {
    val sheet = LocalTurningSheet.current ?: return false
    SideEffect { sheet.onDismissRequest = onDismissRequest }
    CompositionLocalProvider(LocalTurningSheet provides null) {
        // As Material's modal sheet has it: above the keyboard too.
        Column(Modifier.fillMaxWidth().windowInsetsPadding(BottomSheetDefaults.standardWindowInsets), content = content)
    }
    return true
}

/**
 * What's in the [sheet]: [first], or what it has turned into.
 *
 * One turns into the other, and back, as the sheet's progress goes from 0 to 1. The sheet starts as
 * tall as what showed of it, so its edge doesn't jump, and goes to the height the other needs, while
 * one fades out and the other in. Both are laid out only once for that. What's prepared for it is
 * laid out too, but neither shows nor can be reached, and the same goes for the first once it has
 * faded out, so that it comes back as it was.
 *
 * A back gesture moves the turn back along with the finger, and the back button plays it.
 */
@Composable
fun TurningContent(sheet: TurningSheet, onDismiss: () -> Unit, first: @Composable () -> Unit) {
    val turn = sheet.turn
    val isTurned = turn.isTurned
    val isSecond = sheet.isSecond
    val owner = checkNotNull(LocalNavigationEventDispatcherOwner.current) { "No back dispatcher" }
    // Added after the sheet's own, and before any in the second content, so that it comes between them.
    DisposableEffect(owner, sheet) {
        owner.navigationEventDispatcher.addHandler(sheet.back)
        onDispose { sheet.back.remove() }
    }
    SideEffect { sheet.back.isBackEnabled = isTurned }
    Layout(
        contents = listOf(
            { Box(if (isTurned) Modifier.clearAndSetSemantics {} else Modifier) { first() } },
            {
                turn.next?.let { next ->
                    val title = stringResource(next.title)
                    key(next) {
                        // It ends what it was doing. As it's no longer the next one, that doesn't close the sheet.
                        DisposableEffect(Unit) { onDispose { if (turn.next !== next) sheet.onDismissRequest() } }
                        Box(if (isTurned) Modifier.semantics { paneTitle = title } else Modifier.clearAndSetSemantics {}) {
                            CompositionLocalProvider(LocalTurningSheet provides sheet) {
                                next.content { if (turn.next === next) onDismiss() }
                            }
                        }
                    }
                }
            },
        ),
        Modifier.onPlaced { sheet.handleHeight = it.positionInParent().y.roundToInt() },
    ) { (firsts, seconds), constraints ->
        val loose = constraints.copy(minHeight = 0)
        val one = firsts.first().measure(loose)
        val other = seconds.firstOrNull()?.measure(loose)
        sheet.firstHeight = one.height
        val height = if (isSecond) sheet.turnHeight(other?.height ?: 0) else one.height
        sheet.contentHeight = height
        layout(constraints.maxWidth, height) {
            // The one that comes is on top, where touches go.
            if (sheet.showsFirst) one.placeWithLayer(0, 0, zIndex = if (isTurned) 0f else 1f) { alpha = sheet.firstAlpha }
            if (isSecond) other?.placeWithLayer(0, 0) { alpha = sheet.secondAlpha }
        }
    }
}
