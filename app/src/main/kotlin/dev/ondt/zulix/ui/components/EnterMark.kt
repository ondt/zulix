package dev.ondt.zulix.ui.components

import android.os.SystemClock
import androidx.annotation.DrawableRes
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.LocalBuiltInParts
import dev.ondt.zulix.ui.rememberSlices
import dev.ondt.zulix.ui.slicedToRows

/**
 * Which of the rows that a field finds Enter takes: the one at [start], usually the first, as that's the best one, until
 * the arrow keys of a real keyboard move it. What's typed next finds other rows, which have a mark of their own.
 */
@Stable
class EnterMark(start: Int = 0) {
    /** [NONE] while Enter takes none. */
    var index by mutableIntStateOf(start)
        private set

    /** Not where it was at first any more. */
    internal var hasMoved = false
        private set

    private fun moveTo(index: Int) {
        this.index = index
        hasMoved = true
    }

    /**
     * Whether [event] was for one of the [count] rows. Enter and Tab take the marked one with [onPick], which returns whether
     * there was one. Together with Shift and the like, Enter keeps what it does otherwise. Rows that go up from
     * the field are [isAboveField].
     */
    fun takeKey(event: KeyEvent, count: Int, isAboveField: Boolean = false, onPick: () -> Boolean): Boolean {
        if (count == 0 || event.type != KeyEventType.KeyDown) return false
        if (event.isShiftPressed || event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) return false
        // Held, it has picked one already.
        fun pick() = event.nativeKeyEvent.repeatCount > 0 || onPick()
        when (event.key) {
            Key.Enter, Key.NumPadEnter -> return index != NONE && pick()

            Key.Tab -> {
                if (index == NONE) index = 0
                return pick()
            }

            if (isAboveField) Key.DirectionUp else Key.DirectionDown -> moveTo((index + 1) % count)

            if (isAboveField) Key.DirectionDown else Key.DirectionUp -> {
                if (index == NONE) return false
                moveTo((index + count - 1) % count)
            }

            else -> return false
        }
        return true
    }

    private var pickedAt = 0L

    /** Whether an Enter now is for the row that it has just taken: a second one, while a sheet closes. */
    internal fun isTaken(): Boolean {
        val now = SystemClock.uptimeMillis()
        return (now < pickedAt + ENTER_PAUSE).also { if (!it) pickedAt = now }
    }

    companion object {
        const val NONE = -1
    }
}

/** Whether it's Enter alone, pressed and not held. */
internal val KeyEvent.isPlainEnter: Boolean
    get() = (key == Key.Enter || key == Key.NumPadEnter) && type == KeyEventType.KeyDown && nativeKeyEvent.repeatCount == 0 &&
        !isShiftPressed && !isCtrlPressed && !isAltPressed && !isMetaPressed

/** In milliseconds. */
internal const val ENTER_PAUSE = 500L

/** The mark for what [typed] finds. With nothing typed there are only the rows that are always there, and none has it. */
@Composable
fun rememberEnterMark(typed: String): EnterMark = remember(typed) { EnterMark(if (typed.isBlank()) EnterMark.NONE else 0) }

/**
 * A [FilterField] for picking one of the rows it leaves: Enter takes the marked one among [found]. With none it closes
 * the keyboard.
 */
@Composable
fun <T> PickField(
    state: TextFieldState,
    hint: String,
    found: List<T>,
    mark: EnterMark,
    onPick: (T) -> Unit,
    modifier: Modifier = Modifier,
    keyboardOptions: KeyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
    @DrawableRes icon: Int = R.drawable.ic_symbol_filter_alt,
    inputTransformation: InputTransformation? = null,
) = FilterField(
    state,
    hint,
    modifier.takesEnter(found, mark, onPick),
    keyboardOptions,
    onKeyboardAction = { closeKeyboard -> if (!mark.pickFrom(found, onPick)) closeKeyboard() },
    icon,
    inputTransformation,
)

/** Gives [onPick] the marked one of what a field [found]. Returns whether there is one. */
fun <T> EnterMark.pickFrom(found: List<T>, onPick: (T) -> Unit): Boolean {
    val marked = found.getOrNull(index) ?: return false
    if (!isTaken()) onPick(marked)
    return true
}

/** The keys of a real keyboard, for a field that picks one of the rows it has [found]. */
fun <T> Modifier.takesEnter(found: List<T>, mark: EnterMark, onPick: (T) -> Unit) = onPreviewKeyEvent { event ->
    val isHeldEnter = (event.key == Key.Enter || event.key == Key.NumPadEnter) && event.nativeKeyEvent.repeatCount > 0
    // It has picked one already, which may have emptied the field.
    isHeldEnter ||
        (mark.index != EnterMark.NONE && mark.takeKey(event, found.size) { mark.pickFrom(found, onPick) })
}

/**
 * The state of a list that's at its top again whenever something else is [typed] to filter it. By itself it would stay at
 * the row that was the first.
 */
@Composable
fun rememberFilteredListState(typed: String): LazyListState {
    val state = rememberLazyListState()
    val last = remember { arrayOf(typed) }
    SideEffect {
        if (last[0] != typed) {
            last[0] = typed
            state.requestScrollToItem(0)
        }
    }
    return state
}

/** Scrolls a [list] to the row that the arrow keys marked, with [before] items above all of them. */
@Composable
fun ShowMarked(mark: EnterMark, list: LazyListState, before: Int = 0) = LaunchedEffect(mark, mark.index) {
    if (!mark.hasMoved) return@LaunchedEffect
    val index = mark.index + before
    val layout = list.layoutInfo
    val rows = layout.visibleItemsInfo
    val row = rows.find { it.index == index }
    val last = rows.lastOrNull()
    when {
        row != null && row.offset < layout.viewportStartOffset -> list.scrollToItem(index)

        row != null -> list.scrollBy((row.offset + row.size - layout.viewportEndOffset).coerceAtLeast(0).toFloat())

        // About as high as that one, it's then the last one too.
        last != null && index > last.index -> list.scrollToItem(index, last.size - layout.viewportEndOffset)

        else -> list.scrollToItem(index)
    }
}

/**
 * What was [found] for what's [typed], in one group of rows with the best one right at the field: at the bottom if the
 * list [isAboveField], and otherwise at the top. TalkBack reads that one first, after [said].
 */
@Composable
internal fun <T> FoundList(
    found: List<T>,
    typed: String,
    mark: EnterMark,
    said: String,
    isAboveField: Boolean,
    modifier: Modifier = Modifier,
    key: ((T) -> Any)? = null,
    /** Lets a finger that scrolls the list close the keyboard. */
    ending: TypingEnd? = null,
    row: @Composable (T, takesEnter: Boolean) -> Unit,
) {
    // A new one starts at the best result. The old one would stay with the row that was there.
    val list = remember(typed) { LazyListState() }
    ShowMarked(mark, list)
    if (ending != null) EndsTyping(ending, list)
    val corners = MaterialTheme.shapes.large
    LazyColumn(
        modifier.slicedToRows(rememberSlices(Unit, LocalBuiltInParts.current)).fillMaxWidth().clip(corners).semantics {
            liveRegion = LiveRegionMode.Polite
            contentDescription = said
            isTraversalGroup = true
        },
        list,
        PaddingValues(bottom = ending?.room ?: 0.dp),
        reverseLayout = isAboveField,
        verticalArrangement = Arrangement.spacedBy(
            ListItemDefaults.SegmentedGap,
            if (isAboveField) Alignment.Bottom else Alignment.Top,
        ),
    ) {
        itemsIndexed(found, key?.let { { _, item -> it(item) } }) { index, item ->
            // Above room, the list's own corners aren't at its last row.
            val isAboveRoom = index == found.lastIndex && ending?.hasRoom == true
            Box(
                Modifier.clip(if (isAboveRoom) corners.copy(topStart = CornerSize(0.dp), topEnd = CornerSize(0.dp)) else RectangleShape)
                    .semantics {
                        isTraversalGroup = true
                        traversalIndex = index.toFloat()
                    },
            ) { row(item, index == mark.index) }
        }
    }
}

/** At the end of the row that Enter takes. */
@Composable
internal fun EnterIcon() = AppIcon(R.drawable.ic_symbol_keyboard_return, tint = MaterialTheme.colorScheme.onPrimaryContainer)

/** The same after what the row has at its [end] anyway. */
internal fun endWithEnter(end: (@Composable () -> Unit)?): @Composable () -> Unit = {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        end?.invoke()
        EnterIcon()
    }
}
