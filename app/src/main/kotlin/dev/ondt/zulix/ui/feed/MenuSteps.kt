package dev.ondt.zulix.ui.feed

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.util.lerp
import dev.ondt.zulix.ui.components.KeepStepCount
import dev.ondt.zulix.ui.components.NoteKeyboard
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
internal class MenuSteps(scope: CoroutineScope, val menuState: SheetState, stepState: SheetState, restored: Int) :
    SheetSteps(scope, menuState, stepState, restored) {
    /** The state the sheet was last laid out with. The one it goes over to has no place, or an old one, before that. */
    private var laidOut by mutableStateOf(state)

    /** Of the window the sheet is in, and of the sheet, with what's below the window, in pixels. */
    var windowHeight by mutableIntStateOf(0)
    var height by mutableIntStateOf(0)
        private set

    /** Of what the sheet has above its content. */
    var handleHeight by mutableIntStateOf(0)

    fun onLaidOut(height: Int, state: SheetState) {
        this.height = height
        laidOut = state
    }

    /** How much of the menu shows, and of the message above it. */
    val menuAlpha: Float get() = alpha(first)

    /** The sheet's top edge. Its state has none before the first layout. */
    override val edge: Float get() = if (height == 0) windowHeight.toFloat() else laidOut.requireOffset()

    /** Where the edge is once the sheet has opened: halfway, or lower for a shorter sheet, as Material places it. */
    val opened: Float get() = max(windowHeight / 2f, (windowHeight - height).toFloat())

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
            return if (isHalfOpen) min(full, windowHeight - (windowHeight / 2f).roundToInt()) else full
        }

    /** The menu's top edge there. */
    val menuEdge: Int get() = windowHeight - menuShows

    override val firstShown: Int get() = (contentHeight - hidden).coerceAtLeast(0)
    override val firstGoal: Int get() = menuShows - handleHeight
    override val isBackInPlace: Boolean
        get() = !isClosing && !stepState.isAnimationRunning && !menuState.isAnimationRunning && hidden == 0

    override fun onStart() {
        startLift = if (isStepped) stepLift else lift
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun rememberMenuSteps(first: SheetState = rememberHalfSheetState()): MenuSteps {
    // It has no half-open stop, and starts out open, where the first was.
    val step = rememberBottomSheetState(SheetValue.Expanded, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val scope = rememberCoroutineScope()
    val count = rememberStepCount()
    val steps = remember(first, step) { MenuSteps(scope, first, step, count.intValue) }
    KeepStepCount(steps, count)
    NoteKeyboard(steps)
    return steps
}

/** For the sheet itself, to know where it is. */
@OptIn(ExperimentalMaterial3Api::class)
internal fun Modifier.placing(steps: MenuSteps): Modifier {
    val state = steps.state
    return layout { measurable, constraints ->
        val content = measurable.measure(constraints)
        steps.onLaidOut(content.height, state)
        layout(content.width, content.height) { content.place(0, 0) }
    }
}
