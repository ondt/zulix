package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.ondt.zulix.ui.components.KeepStepCount
import dev.ondt.zulix.ui.components.NoteKeyboard
import dev.ondt.zulix.ui.components.RowPlaces
import dev.ondt.zulix.ui.components.SheetSteps
import dev.ondt.zulix.ui.components.rememberHalfSheetState
import dev.ondt.zulix.ui.components.rememberStepCount
import kotlinx.coroutines.CoroutineScope
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The steps of a sheet that opens half way, such as a message's menu, and where it is, for the message above that.
 *
 * Its other steps open in full, so they have a state of their own. The menu's keeps its place meanwhile, half open or in full.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Stable
internal class MenuSteps(
    scope: CoroutineScope,
    val menuState: SheetState,
    stepState: SheetState,
    restored: Int,
    /** It has no stop half way: its first content is as tall as a step. */
    private val opensInFull: Boolean,
) : SheetSteps(scope, menuState, stepState, restored) {
    /** The state the sheet was last laid out with. The one it goes over to has no place, or an old one, before that. */
    private var laidOut by mutableStateOf(state)

    /** Of the window the sheet is in, and of the sheet, with what's below the window, in pixels. */
    var windowHeight by mutableIntStateOf(0)
    var height by mutableIntStateOf(0)
        private set

    override var messageRoom = 0
    override var leastMessageRoom = 0

    /** Of the buttons of 3-button navigation, which cover the end of the window. */
    var buttonsHeight = 0

    /** Of what the sheet has above its content. */
    var handleHeight by mutableIntStateOf(0)
        private set
    private var content: LayoutCoordinates? = null

    /**
     * How much higher than halfway it opens, in pixels, so that it ends within a row. If it ended between two, it would look as if
     * that were all of it.
     */
    var raise by mutableIntStateOf(0)
        private set

    private var isRaiseSettled = false

    /** Where the sheet may end, from the top of its content, by row. */
    private val cuts = mutableMapOf<Any, Int>()

    fun onContentPlaced(content: LayoutCoordinates) {
        this.content = content
        handleHeight = content.positionInParent().y.roundToInt()
    }

    override val rowPlaces = RowPlaces { key, row ->
        val content = content?.takeIf { it.isAttached && !isRaiseSettled } ?: return@RowPlaces
        cuts[key] = (content.localPositionOf(row).y + row.size.height * CUT).roundToInt()
    }

    /** For just before the sheet comes, a frame after its rows have their places. From then on, a row that moves or a new one doesn't move it. */
    fun settleRaise() {
        if (isRaiseSettled) return
        isRaiseSettled = true
        val room = windowHeight / 2 - buttonsHeight - handleHeight
        raise = (cuts.values.filter { it >= room }.minOrNull() ?: room).minus(room).coerceAtMost(windowHeight / 4)
    }

    fun onLaidOut(height: Int, state: SheetState) {
        this.height = height
        laidOut = state
    }

    /** How much shows of the message above the sheet. It stays there on the way between two contents that both have it. */
    val messageAlpha: Float
        get() {
            val coming = if (move.to.showsMessage) alpha(move.to) else 0f
            val going = if (move.from !== move.to && move.from.showsMessage) alpha(move.from) else 0f
            return (coming + going).coerceAtMost(1f)
        }

    /** Whether the message goes along with the sheet's edge, as it does with the first content's. */
    private val carriesMessage get() = move.from.showsMessage && move.to.showsMessage

    /** The sheet's top edge. Its state has none before the first layout. */
    override val edge: Float get() = if (height == 0) windowHeight.toFloat() else laidOut.requireOffset() - raise * 2

    /** Where the edge is once the sheet has opened: halfway and [raise], or lower for a shorter sheet, as Material places it. */
    private val opened: Float
        get() {
            val full = (windowHeight - height).toFloat()
            return if (if (isStepped) carriesMessage else opensInFull) full else max(windowHeight / 2f - raise, full)
        }

    /** The edge that the message stands on. As the sheet goes to a step without it, it stays where the menu has it. */
    val messageEdge: Float
        get() = when {
            !isStepped -> min(edge, opened)
            carriesMessage -> min(edge, opened) + startAhead * (1f - done)
            else -> menuEdge.toFloat()
        }

    /** How far the message was ahead of a sheet that was still opening as it went to a step. */
    private var startAhead = 0f

    /** 0 while the sheet is out of sight, 1 once it's open or higher. */
    val lift: Float
        get() {
            val travel = windowHeight - opened
            val lift = if (height == 0 || travel <= 0f) 0f else ((windowHeight - edge) / travel).coerceIn(0f, 1f)
            return if (isStepped) lift * stepLift else lift
        }

    /** A sheet that was still opening gets the rest of the way as it goes to the first step. */
    private val stepLift get() = lerp(startLift, 1f, done)
    private var startLift = 1f

    /** How much of the sheet is below the window. */
    private val hidden get() = (edge + height - windowHeight).roundToInt().coerceAtLeast(0)

    /** How much shows of the menu's sheet where it stands or comes back to. */
    private val menuShows: Int
        get() {
            val full = first.height.coerceAtLeast(0) + handleHeight
            val isHalfOpen = menuState.targetValue == SheetValue.PartiallyExpanded
            return if (isHalfOpen) min(full, windowHeight - (windowHeight / 2f).roundToInt() + raise) else full
        }

    /** The menu's top edge there. */
    private val menuEdge: Int get() = windowHeight - menuShows

    override val firstShown: Int get() = (contentHeight - hidden).coerceAtLeast(0)
    override val firstGoal: Int get() = menuShows - handleHeight
    override val isBackInPlace: Boolean
        get() = !isClosing && !stepState.isAnimationRunning && !menuState.isAnimationRunning && hidden == 0

    override fun onStart() {
        startAhead = messageEdge - edge
        startLift = if (isStepped) stepLift else lift
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun rememberMenuSteps(
    first: SheetState = rememberHalfSheetState(),
    opensInFull: Boolean = false,
    /** What they have from the start. */
    setUp: MenuSteps.() -> Unit = {},
): MenuSteps {
    // It has no half-open stop, and starts out open, where the first was.
    val step = rememberBottomSheetState(SheetValue.Expanded, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val scope = rememberCoroutineScope()
    val count = rememberStepCount()
    val steps = remember(first, step) { MenuSteps(scope, first, step, count.intValue, opensInFull).apply(setUp) }
    KeepStepCount(steps, count)
    NoteKeyboard(steps)
    return steps
}

/**
 * For the sheet itself, to know where it is. Material opens it at half of the height it's given and has no parameter for more, so
 * to stand higher by [MenuSteps.raise], it gets twice that more height, all of it above the window.
 */
@OptIn(ExperimentalMaterial3Api::class)
internal fun Modifier.placing(steps: MenuSteps): Modifier {
    val state = steps.state
    return layout { measurable, constraints ->
        val above = steps.raise * 2
        val content = measurable.measure(constraints.copy(maxHeight = constraints.maxHeight + above))
        steps.onLaidOut(content.height, state)
        layout(content.width, content.height) { content.place(0, -above) }
    }
}

/**
 * What's under the buttons of 3-button navigation, over a sheet that's half open and so goes on below them: its rows fade out
 * above the buttons, which need a plain ground.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NavigationButtonsGround(steps: MenuSteps, modifier: Modifier) {
    val buttons = WindowInsets.tappableElement
    if (buttons.getBottom(LocalDensity.current) == 0) return
    val color = BottomSheetDefaults.ContainerColor
    Column(modifier.widthIn(max = BottomSheetDefaults.SheetMaxWidth).fillMaxWidth().graphicsLayer { alpha = steps.lift }) {
        Box(Modifier.fillMaxWidth().height(FadeHeight).background(Brush.verticalGradient(listOf(color.copy(alpha = 0f), color))))
        Box(Modifier.fillMaxWidth().windowInsetsBottomHeight(buttons).background(color))
    }
}

/** Takes care of [MenuSteps.raise]. */
@Composable
internal fun RaiseSheet(steps: MenuSteps) {
    val height = WindowInsets.tappableElement.getBottom(LocalDensity.current)
    SideEffect { steps.buttonsHeight = height }
    LaunchedEffect(steps) {
        steps.first.built.awaitShown()
        withFrameNanos {}
        steps.settleRaise()
    }
}

/** So much of a row shows its icon and text, but not their end, as it fades out there. */
private const val CUT = 0.7f

/** Not more than what's below the last row, which is in full view once it's scrolled to. */
private val FadeHeight = 16.dp
