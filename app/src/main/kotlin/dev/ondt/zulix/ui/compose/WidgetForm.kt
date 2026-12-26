package dev.ondt.zulix.ui.compose

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.selectAll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.compose.DEFAULT_LIST_NAME
import dev.ondt.zulix.core.compose.pollMessage
import dev.ondt.zulix.core.compose.todoMessage
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.AppMenu
import dev.ondt.zulix.ui.components.DraggableColumn
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.JoinedFields
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.UnfinishedForms
import dev.ondt.zulix.ui.components.putBack
import dev.ondt.zulix.ui.components.rememberFullSheetState
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** What a [WidgetForm] makes, with the words for it. */
enum class Widget(
    @param:StringRes val title: Int,
    @param:StringRes val label: Int,
    /** In an empty row. */
    @param:StringRes val newRow: Int,
    /** For a screen reader, with a row's number. */
    @param:StringRes val row: Int,
    @param:StringRes val add: Int,
) {
    POLL(
        R.string.form_poll_title,
        R.string.form_poll_question,
        R.string.form_poll_new_option,
        R.string.form_poll_option,
        R.string.form_poll_add,
    ),
    TODO_LIST(
        R.string.form_todo_title,
        R.string.form_todo_name,
        R.string.form_todo_new_task,
        R.string.form_todo_task,
        R.string.form_todo_add,
    ),
}

/** A poll or a to-do list being written. It has one empty row more than what's written (widget_modal.ts). */
@Stable
class WidgetForm(val widget: Widget, forms: UnfinishedForms.OfAccount, to: Conversation?) {
    class Row {
        val name = TextFieldState()

        /** Only a task has one. */
        val description = TextFieldState()

        val lacksName get() = name.text.isBlank() && description.text.isNotBlank()
    }

    val title = TextFieldState(if (widget == Widget.TODO_LIST) DEFAULT_LIST_NAME else "")
    val rows = mutableStateListOf(Row(), Row(), Row())

    private fun written() = listOf(title.text.toString()) +
        rows.filter { it.name.text.isNotEmpty() || it.description.text.isNotEmpty() }.flatMap { listOf(it.name.text, it.description.text) }
            .map { it.toString() }

    private val unfinished = written().let { start -> forms.open("$widget $to") { written().takeIf { it != start } } }

    init {
        unfinished.before?.let { before ->
            title.putBack(before.first())
            rows.clear()
            before.drop(1).chunked(2).mapTo(rows) { (name, description) ->
                Row().apply {
                    this.name.putBack(name)
                    this.description.putBack(description)
                }
            }
            do rows += Row() while (rows.size < 3)
        }
    }

    /** Once it's [isDone], added or cancelled, what's written isn't there the next time. */
    fun close(isDone: Boolean) = if (isDone) unfinished.done() else unfinished.leave()

    /** It has been on the screen, which may be made again, such as when the phone turns. */
    internal var wasShown = false

    val canAdd get() = (widget == Widget.TODO_LIST || title.text.isNotBlank()) && rows.none { it.lacksName }

    val message: String
        get() = when (widget) {
            Widget.POLL -> pollMessage(title.text.toString(), rows.map { it.name.text.toString() })
            Widget.TODO_LIST -> todoMessage(title.text.toString(), rows.map { it.name.text.toString() to it.description.text.toString() })
        }

    fun reorder(order: List<Row>) {
        rows.clear()
        rows += order
    }

    fun remove(row: Row) {
        rows -= row
        if (rows.isEmpty()) rows += Row()
    }

    /** How many rows can change places. The last one stays the last while it's empty, for the next one to write. */
    val movable get() = if (rows.last().name.text.isEmpty()) rows.size - 1 else rows.size
}

/** Asks for a poll or a to-do list, which [onAdd] then gets as the message for it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WidgetFormSheet(form: WidgetForm, onAdd: (String) -> Unit, onDismiss: () -> Unit) {
    val sheet = rememberFullSheetState()
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    fun end(first: () -> Unit = {}) {
        if (sheet.targetValue == SheetValue.Hidden) return
        form.close(isDone = true)
        first()
        scope.launch { sheet.hide() }.invokeOnCompletion { onDismiss() }
    }
    AppBottomSheet(
        {
            form.close(isDone = false)
            onDismiss()
        },
        sheet,
        keepsKeyboard = !form.wasShown,
    ) {
        // In here, because the field exists only once the sheet's own window has its content.
        LaunchedEffect(Unit) {
            if (form.wasShown) return@LaunchedEffect
            form.wasShown = true
            // Its name is there already, to write over.
            if (form.widget == Widget.TODO_LIST && form.title.text.contentEquals(DEFAULT_LIST_NAME)) form.title.edit { selectAll() }
            focus.requestFocus()
        }
        SheetForm(
            stringResource(form.widget.title),
            buttons = { FormButtons(stringResource(form.widget.add), { end { onAdd(form.message) } }, form.canAdd) { end() } },
        ) {
            FormField(
                form.title,
                stringResource(form.widget.label),
                Modifier.fillMaxWidth().padding(horizontal = SheetMargin).focusRequester(focus),
                keyboardOptions = NextField,
            )
            Spacer(Modifier.height(RowGap))
            Rows(form)
            if (form.widget == Widget.POLL) {
                Text(
                    stringResource(R.string.form_poll_note),
                    Modifier.padding(horizontal = SheetMargin).padding(top = 12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/**
 * Fields on a sheet, which scroll between its title and its [buttons]. Where the keyboard leaves too little room for that,
 * as in landscape, all of it scrolls.
 */
@Composable
internal fun SheetForm(title: String, buttons: @Composable () -> Unit, fields: @Composable ColumnScope.() -> Unit) = BoxWithConstraints {
    val isLow = maxHeight < MIN_FORM_HEIGHT
    // Only the modifiers differ, so that the field in use keeps the keyboard.
    Column(if (isLow) Modifier.verticalScroll(rememberScrollState()) else Modifier) {
        SheetTitle(title)
        Column(if (isLow) Modifier else Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), content = fields)
        buttons()
    }
}

/** The buttons at the end of a sheet with fields, which stay above the keyboard. */
@Composable
internal fun FormButtons(action: String, onAct: () -> Unit, isEnabled: Boolean, isBusy: Boolean = false, onCancel: () -> Unit) = FlowRow(
    Modifier.fillMaxWidth().padding(horizontal = SheetMargin).padding(top = 12.dp, bottom = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
) {
    TextAction(stringResource(R.string.cancel), onCancel)
    MainButton(action, onAct, enabled = isEnabled, isBusy = isBusy)
}

@Composable
private fun Rows(form: WidgetForm) = DraggableColumn(form.rows.toList(), form::reorder, RowGap, form.movable) { index, row ->
    LaunchedEffect(row) {
        snapshotFlow { row.name.text.toString() }.drop(1).collect {
            if (it.isNotEmpty() && row === form.rows.lastOrNull()) form.rows += WidgetForm.Row()
        }
    }
    val name = stringResource(form.widget.row, index + 1)
    val canMove = form.movable > 1 && index < form.movable
    val moves = listOf(
        Triple(stringResource(R.string.move_up), R.drawable.ic_symbol_arrow_upward, index - 1),
        Triple(stringResource(R.string.move_down), R.drawable.ic_symbol_arrow_downward, index + 1),
    )
    val actions = moves.filter { (_, _, to) -> canMove && to in 0..<form.movable }.map { (label, _, to) ->
        CustomAccessibilityAction(label) {
            moveTo(to)
            true
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = SheetMargin - ButtonInset)) {
        Box(Modifier.height(FieldHeight), Alignment.Center) {
            var isOpen by remember { mutableStateOf(false) }
            AppIconButton(
                R.drawable.ic_symbol_drag_indicator,
                stringResource(R.string.move_action, name),
                { isOpen = true },
                Modifier.dragHandle(canMove),
                enabled = canMove,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            AppMenu(
                isOpen,
                { isOpen = false },
                moves.map { (label, icon, to) -> MenuAction(label, icon, to in 0..<form.movable) { moveTo(to) } },
            )
        }
        Column(Modifier.weight(1f)) { RowFields(form, row, name, actions) }
        Box(Modifier.height(FieldHeight), Alignment.Center) {
            AppIconButton(
                R.drawable.ic_symbol_delete,
                stringResource(R.string.remove_tab, name),
                { form.remove(row) },
                enabled = form.rows.size > 1 || row.name.text.isNotEmpty(),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RowFields(form: WidgetForm, row: WidgetForm.Row, name: String, actions: List<CustomAccessibilityAction>) {
    val hasDescription = form.widget == Widget.TODO_LIST && (row.name.text.isNotBlank() || row.lacksName)
    val nameField: @Composable (Shape) -> Unit = { shape ->
        FormField(
            row.name,
            label = null,
            Modifier.fillMaxWidth().semantics {
                contentDescription = name
                customActions = actions
            },
            placeholder = { Text(stringResource(form.widget.newRow)) },
            isError = row.lacksName,
            supportingText = if (row.lacksName) ({ Text(stringResource(R.string.form_todo_needs_name)) }) else null,
            keyboardOptions = NextField,
            shape = shape,
        )
    }
    val description = stringResource(R.string.form_todo_description_of, name)
    val descriptionField: @Composable (Shape) -> Unit = { shape ->
        FormField(
            row.description,
            label = null,
            Modifier.fillMaxWidth().semantics { contentDescription = description },
            placeholder = { Text(stringResource(R.string.form_todo_description)) },
            keyboardOptions = NextField,
            shape = shape,
        )
    }
    // One call for both, so that the name keeps the keyboard as the description comes.
    val fields = if (hasDescription) arrayOf(nameField, descriptionField) else arrayOf(nameField)
    JoinedFields(*fields, isSplitAfter = { it == 0 && row.lacksName })
}

private val NextField = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Next)

private val RowGap = 8.dp

/** The title, the buttons and two fields. */
private val MIN_FORM_HEIGHT = 240.dp

/** A field's own height, for the buttons beside its first line. */
private val FieldHeight = 56.dp

/** How far an icon is from the edge of its button. */
private val ButtonInset = 12.dp
