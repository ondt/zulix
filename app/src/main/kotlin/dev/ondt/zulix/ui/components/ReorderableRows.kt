package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.theme.ZulixTheme
import sh.calvin.reorderable.ReorderableColumn
import androidx.compose.ui.semantics.onClick as onClickAction

/**
 * Rows of a [Group] to reorder and remove. Drag a handle, or tap it for the same moves in a menu. A
 * screen reader has them as actions of the row too.
 */
@Composable
fun <T> ReorderableRows(
    rows: List<T>,
    onChange: (List<T>) -> Unit,
    name: @Composable (T) -> String,
    lead: @Composable (T) -> Unit,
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
                AppIconButton(
                    R.drawable.ic_symbol_do_not_disturb_on,
                    stringResource(R.string.remove_tab, title),
                    { onChange(rows - row) },
                    enabled = canBeEmpty || rows.size > 1,
                    tint = ZulixTheme.colors.textMuted,
                    iconSize = 24.dp,
                )
                Box {
                    var isOpen by remember { mutableStateOf(false) }
                    AppIconButton(
                        R.drawable.ic_symbol_drag_indicator,
                        stringResource(R.string.move_action, title),
                        { isOpen = true },
                        Modifier.draggableHandle(),
                        enabled = rows.size > 1,
                        tint = ZulixTheme.colors.textMuted,
                        iconSize = 24.dp,
                    )
                    DropdownMenu(
                        isOpen,
                        { isOpen = false },
                        shape = MaterialTheme.shapes.large,
                        containerColor = ZulixTheme.colors.sheetButton, // the other menus' color is a row's own
                    ) {
                        for (move in moves) {
                            DropdownMenuItem(
                                { Text(move.label) },
                                {
                                    isOpen = false
                                    onChange(rows.moved(index, move.to))
                                },
                                leadingIcon = { AppIcon(move.icon, size = 24.dp) },
                                enabled = move.isPossible,
                            )
                        }
                    }
                }
            },
        )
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
    tint = ZulixTheme.colors.textMuted,
    iconSize = 24.dp,
)
