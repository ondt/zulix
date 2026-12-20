package dev.ondt.zulix.ui.widget

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.widget.Task
import dev.ondt.zulix.core.widget.TodoList
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.serialization.json.JsonObject

/**
 * A to-do list as the web app draws it (todo_widget.ts, widgets/todo_widget.hbs): the title,
 * with a pencil for its author; each task with a checkbox, its name in bold and its description
 * after a colon, struck through once done; then fields to add a task. Anyone may check a task
 * or add one. Without [send], it only shows.
 */
@Composable
internal fun TodoView(list: TodoList, send: ((JsonObject) -> Unit)?) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(editing) { if (editing) focus.requestFocus() }
    val title = list.title ?: stringResource(R.string.todo_task_list)

    Column(verticalArrangement = Arrangement.spacedBy(WidgetGap)) {
        WidgetHeader(
            text = title, canEdit = send != null && list.isYours, isEditing = send != null && list.isYours && editing,
            editLabel = stringResource(R.string.todo_edit_title), placeholder = stringResource(R.string.todo_add_title),
            draft = draft, onDraft = { draft = it },
            onEdit = {
                draft = TextFieldValue(title, TextRange(title.length))
                editing = true
            },
            onCancel = { editing = false },
            onSave = {
                list.titleEvent(draft.text)?.let { send?.invoke(it) }
                editing = false
            },
            focus = focus,
        )
        if (list.tasks.isNotEmpty()) {
            Column {
                list.tasks.forEach { task -> TaskRow(task, send?.let { { it(list.strikeEvent(task.key)) } }) }
            }
        }
        if (send != null) NewTask(list, send)
    }
}

@Composable
private fun TaskRow(task: Task, onToggle: (() -> Unit)?) {
    val colors = widgetColors
    val style = LocalTextStyle.current
    // The box sits in the middle of the first line, as the web app's lines up with its baseline.
    val boxTop = with(LocalDensity.current) { ((style.lineHeight.toDp() - CheckboxSize) / 2).coerceAtLeast(0.dp) }
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (onToggle == null) {
                    Modifier
                } else {
                    Modifier
                        .widgetClickable(null, Role.Checkbox, onToggle)
                        .semantics { toggleableState = ToggleableState(task.isDone) }
                },
            )
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(WidgetGap),
        verticalAlignment = Alignment.Top,
    ) {
        // The whole row is the target, as the web app's label is, so the box itself can be small.
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
            Checkbox(
                task.isDone,
                onCheckedChange = null,
                Modifier.padding(top = boxTop),
                enabled = onToggle != null,
                colors = CheckboxDefaults.colors(
                    checkedColor = colors.checkboxChecked,
                    uncheckedColor = colors.checkboxBorder,
                    checkmarkColor = Color.White,
                    disabledCheckedColor = colors.checkboxChecked,
                    disabledUncheckedColor = colors.checkboxBorder,
                ),
            )
        }
        val text = buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = ZulixTheme.colors.textStrong)) { append(task.name) }
            if (task.description.isNotEmpty()) append(": ${task.description}")
        }
        Text(text, Modifier.weight(1f), style = style.copy(textDecoration = if (task.isDone) TextDecoration.LineThrough else null))
    }
}

/** Material's checkbox without its touch padding: an 18dp box in 2dp. */
private val CheckboxSize = 20.dp

/** The web app's add-task bar: a task, its description, and "Add task", which a task the list has can't be added with. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun NewTask(list: TodoList, send: (JsonObject) -> Unit) {
    var name by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    var description by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    val nameFocus = remember { FocusRequester() }
    val descriptionFocus = remember { FocusRequester() }
    val task = name.text.trim()
    val isDuplicate = task.isNotEmpty() && list.hasTask(task)
    fun add() {
        list.newTaskEvent(name.text, description.text)?.let {
            send(it)
            name = TextFieldValue()
            description = TextFieldValue()
            nameFocus.requestFocus()
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(WidgetGap),
            verticalArrangement = Arrangement.spacedBy(WidgetGap),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            WidgetField(
                name,
                { name = it },
                stringResource(R.string.todo_new_task),
                Modifier.weight(1f).widthIn(min = 130.dp).fillMaxRowHeight().focusRequester(nameFocus),
                ImeAction.Next,
            ) { descriptionFocus.requestFocus() }
            WidgetField(
                description,
                { description = it },
                stringResource(R.string.todo_description),
                Modifier.weight(1f).widthIn(min = 130.dp).fillMaxRowHeight().focusRequester(descriptionFocus),
                ImeAction.Done,
                ::add,
            )
            AddButton(
                stringResource(R.string.todo_add_task),
                enabled = task.isNotEmpty() && !isDuplicate,
                ::add,
                Modifier.fillMaxRowHeight(),
            )
        }
        if (isDuplicate) Hint(stringResource(R.string.todo_duplicate_task))
    }
}
