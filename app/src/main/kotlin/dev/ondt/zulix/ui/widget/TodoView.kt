package dev.ondt.zulix.ui.widget

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.widget.Task
import dev.ondt.zulix.core.widget.TodoList
import dev.ondt.zulix.ui.theme.ZulixTheme

/**
 * A to-do list as the web app draws it (todo_widget.ts, widgets/todo_widget.hbs): the title,
 * with a pencil for its author; each task with a checkbox, its name in bold and its description
 * after a colon, struck through once done; then fields to add a task. Anyone may check a task
 * or add one. Without [send], it only shows.
 */
@Composable
internal fun TodoView(list: TodoList, send: SendWidgetEvent?) {
    val draft = rememberWidgetDraft()
    val focus = rememberEditFocus()
    val title = list.title ?: stringResource(R.string.todo_task_list)

    Column {
        WidgetHeader(
            text = title, canEdit = send != null && list.isYours, isEditing = send != null && list.isYours && draft.isEditing == true,
            editLabel = stringResource(R.string.todo_edit_title), placeholder = stringResource(R.string.todo_add_title),
            draft = draft.heading, onDraft = { draft.heading = it },
            onEdit = {
                draft.edit(title)
                focus.request()
            },
            onCancel = draft::stopEditing,
            onSave = {
                val text = draft.heading.text
                draft.stopEditing()
                list.titleEvent(text)?.let { send?.invoke(it) { draft.giveBackHeading(text) } }
            },
            focus = focus.requester,
        )
        if (list.tasks.isNotEmpty()) {
            Column {
                list.tasks.forEach { task -> TaskRow(task, send?.let { { it(list.strikeEvent(task.key)) {} } }) }
            }
        }
        if (send != null) NewTask(list, draft, send)
    }
}

@Composable
private fun TaskRow(task: Task, onToggle: (() -> Unit)?) {
    val colors = widgetColors
    val style = LocalTextStyle.current
    val line = with(LocalDensity.current) { style.lineHeight.toDp() }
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
            .padding(start = WidgetRowInset, top = WidgetRowPadding, bottom = WidgetRowPadding),
        horizontalArrangement = Arrangement.spacedBy(WidgetGap),
        verticalAlignment = Alignment.Top,
    ) {
        // The whole row is the target, as the web app's label is, so the box itself can be small.
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
            Checkbox(
                task.isDone,
                onCheckedChange = null,
                // In the middle of the first line, as the web app's lines up with its baseline, without making it taller.
                Modifier.size(CheckboxWidth, line).wrapContentSize(unbounded = true),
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
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = ZulixTheme.colors.textStrong)) { append(task.name) }
            if (task.description.isNotEmpty()) append(": ${task.description}")
        }
        Text(text, Modifier.weight(1f), style = style.copy(textDecoration = if (task.isDone) TextDecoration.LineThrough else null))
    }
}

/** Material's 18dp box with 1dp at the sides, whatever room Material leaves around it. */
private val CheckboxWidth = 20.dp

/** The web app's add-task bar: a task, its description, and "Add task", which a task the list has can't be added with. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun NewTask(list: TodoList, draft: WidgetDraft, send: SendWidgetEvent) {
    val nameFocus = remember { FocusRequester() }
    val descriptionFocus = remember { FocusRequester() }
    val task = draft.entry.text.trim()
    val isDuplicate = task.isNotEmpty() && list.hasTask(task)
    fun add() {
        val name = draft.entry.text
        val description = draft.description.text
        list.newTaskEvent(name, description)?.let {
            draft.clearEntry()
            send(it) { draft.giveBackEntry(name, description) }
            nameFocus.requestFocus()
        }
    }
    Column(Modifier.padding(top = WidgetRowPadding), Arrangement.spacedBy(4.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(WidgetGap),
            verticalArrangement = Arrangement.spacedBy(WidgetGap),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            WidgetField(
                draft.entry,
                { draft.entry = it },
                stringResource(R.string.todo_new_task),
                Modifier.weight(1f).widthIn(min = 130.dp).fillMaxRowHeight().focusRequester(nameFocus),
                ImeAction.Next,
            ) { descriptionFocus.requestFocus() }
            WidgetField(
                draft.description,
                { draft.description = it },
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
