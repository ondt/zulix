package dev.ondt.zulix.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import sh.calvin.reorderable.ReorderableColumn
import androidx.compose.ui.semantics.onClick as onClickAction

/**
 * Rows of a [Group] to reorder, and to remove unless [canRemove] is false. Drag a handle, or tap it for the same moves in a menu. A
 * screen reader has them as actions of the row too.
 */
@Composable
fun <T> ReorderableRows(
    rows: List<T>,
    onChange: (List<T>) -> Unit,
    name: @Composable (T) -> String,
    lead: @Composable (T) -> Unit,
    canRemove: Boolean = true,
    /** Whether the last one can be removed too. */
    canBeEmpty: Boolean = true,
    onClickLabel: String? = null,
    onClick: ((T) -> Unit)? = null,
) = ReorderableColumn(
    rows,
    onSettle = { from, to -> onChange(rows.moved(from, to)) },
    verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
) { index, row, isDragging ->
    val title = name(row)
    val up = Move(stringResource(R.string.move_up), R.drawable.ic_symbol_arrow_upward, index - 1, isPossible = index > 0)
    val down = Move(stringResource(R.string.move_down), R.drawable.ic_symbol_arrow_downward, index + 1, index < rows.lastIndex)
    val moves = listOf(up, down)
    ReorderableItem {
        GroupRow(
            title,
            Modifier.semantics {
                if (onClick != null && onClickLabel != null) {
                    onClickAction(onClickLabel) {
                        onClick(row)
                        true
                    }
                }
                customActions = moves.filter { it.isPossible }.map { move ->
                    CustomAccessibilityAction(move.label) {
                        onChange(rows.moved(index, move.to))
                        true
                    }
                }
            },
            onClick = onClick?.let { { it(row) } },
            lead = { lead(row) },
            elevation = if (isDragging) 6.dp else 0.dp,
            buttons = {
                if (canRemove) {
                    AppIconButton(
                        R.drawable.ic_symbol_do_not_disturb_on,
                        stringResource(R.string.remove_tab, title),
                        { onChange(rows - row) },
                        enabled = canBeEmpty || rows.size > 1,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Box {
                    var isOpen by remember { mutableStateOf(false) }
                    AppIconButton(
                        R.drawable.ic_symbol_drag_indicator,
                        stringResource(R.string.move_action, title),
                        { isOpen = true },
                        Modifier.holdScroll(isHandle = true).draggableHandle(),
                        enabled = rows.size > 1,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    AppMenu(
                        isOpen,
                        { isOpen = false },
                        moves.map { move ->
                            MenuAction(move.label, move.icon, move.isPossible) { onChange(rows.moved(index, move.to)) }
                        },
                    )
                }
            },
        )
    }
}

/**
 * Goes before the modifier that makes something draggable inside a list that scrolls, and keeps the list still until the finger
 * is up. Without it the list scrolls at once by all the way the finger has gone: Compose's drag detector doesn't consume events
 * in which the finger rests, and a list takes over a drag whose events nobody consumes.
 *
 * With [isHandle], which is for what's dragged without a long press, the list can't be scrolled from here at all. Rows that change
 * while a finger is on a handle end its drag, or keep it from beginning.
 */
fun Modifier.holdScroll(isHandle: Boolean) = pointerInput(isHandle) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var isHeld = false
        do {
            val changes = awaitPointerEvent().changes
            // The modifier after this one gets each event first. It consumes the one its drag begins with, as soon as the finger
            // has gone far enough, and gives up if anything is consumed before that.
            isHeld = isHeld || changes.any {
                it.isConsumed ||
                    (isHandle && it.id == down.id && (it.position - down.position).getDistance() > viewConfiguration.touchSlop)
            }
            if (isHeld) changes.forEach { it.consume() }
        } while (changes.any { it.pressed })
    }
}

private class Move(val label: String, val icon: Int, val to: Int, val isPossible: Boolean)

private fun <T> List<T>.moved(from: Int, to: Int) = toMutableList().apply { add(to, removeAt(from)) }

/** The button of a row that can be added to the ones above. */
@Composable
fun AddButton(title: String, onAdd: () -> Unit, isEnabled: Boolean) = AppIconButton(
    R.drawable.ic_symbol_add_circle,
    stringResource(R.string.add_tab, title),
    onAdd,
    enabled = isEnabled,
    tint = MaterialTheme.colorScheme.onSurfaceVariant,
)
