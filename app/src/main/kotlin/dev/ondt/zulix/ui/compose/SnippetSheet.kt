package dev.ondt.zulix.ui.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.compose.characterCount
import dev.ondt.zulix.core.model.Snippet
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.JoinedFields
import dev.ondt.zulix.ui.components.PickField
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.ShowMarked
import dev.ondt.zulix.ui.components.UnfinishedForms
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.putBack
import dev.ondt.zulix.ui.components.rememberEnterMark
import dev.ondt.zulix.ui.components.rememberFilteredListState
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.newconversation.matching
import kotlinx.coroutines.launch

/** The sheet with your snippets, and what's open in it. */
@Stable
class SnippetPicker {
    val filter = TextFieldState()

    /** One being written, the step after the list. */
    var form by mutableStateOf<SnippetForm?>(null)
    internal var deleted by mutableStateOf<Deletion?>(null)

    internal class Deletion(val snippet: Snippet, val request: ServerRequest)
}

/** A new snippet with [content], or [old] being changed. What was written before and left is still there. */
@Stable
class SnippetForm(val request: ServerRequest, val old: Snippet?, content: String, forms: UnfinishedForms.OfAccount) {
    val title = TextFieldState(old?.title.orEmpty())
    val content = TextFieldState(content)

    private fun written() = listOf(title.text.toString(), this.content.text.toString())
    private val unfinished = written().let { start -> forms.open("snippet ${old?.id}", start) { written().takeIf { it != start } } }

    init {
        unfinished.before?.let { (title, content) ->
            this.title.putBack(title)
            this.content.putBack(content)
        }
    }

    val writtenTitle get() = title.text.trim().toString()
    val writtenContent get() = this.content.text.trim().toString()

    val isChanged get() = old == null || writtenTitle != old.title || writtenContent != old.content

    /** Once it's [isDone], saved or cancelled, what's written isn't there the next time. */
    fun close(isDone: Boolean) {
        request.close()
        if (isDone) unfinished.done() else unfinished.leave()
    }
}

/** Your snippets, as in the web app's menu for them (saved_snippets_ui.ts): [onPick] gets the text of one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SnippetSheet(
    picker: SnippetPicker,
    realm: RealmState,
    parts: MessageBoxParts,
    /** What's in the message box, for a new snippet. */
    written: () -> String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberFullSheetState()
    val scope = rememberCoroutineScope()
    fun close() {
        picker.deleted?.request?.close()
        onDismiss()
    }
    AppBottomSheet(::close, sheet) {
        SnippetList(
            picker,
            realm.snippets.values,
            onPick = { snippet ->
                if (sheet.targetValue != SheetValue.Hidden) {
                    // First, so that the keyboard comes back as the sheet goes.
                    onPick(snippet.content)
                    scope.launch { sheet.hide() }.invokeOnCompletion { close() }
                }
            },
            onEdit = { picker.form = SnippetForm(parts.newRequest(R.string.unseen_snippet), it, it.content, parts.forms) },
            onDelete = { picker.deleted = SnippetPicker.Deletion(it, parts.newRequest(R.string.unseen_delete_snippet)) },
            onNew = { picker.form = SnippetForm(parts.newRequest(R.string.unseen_snippet), null, written(), parts.forms) },
            hasText = written().isNotBlank(),
        )
        picker.form?.let { form -> SnippetFormStep(form, picker, realm.maxMessageLength, parts.api) }
    }
    picker.deleted?.let { (snippet, request) ->
        val leave = {
            request.close()
            picker.deleted = null
        }
        LaunchedEffect(request.isDone) { if (request.isDone) leave() }
        QuestionDialog(
            Question.DELETE_SNIPPET,
            stringResource(R.string.snippet_delete_title),
            stringResource(R.string.delete),
            { request.start { parts.api.deleteSnippet(snippet.id) } },
            leave,
            isDestructive = true,
            isBusy = request.isRunning,
            hasFailed = request.error != null,
        ) {
            Text(stringResource(R.string.snippet_delete_text, snippet.title))
            request.error?.let { RequestError(errorMessage(it)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SnippetFormStep(form: SnippetForm, picker: SnippetPicker, maxLength: Int, api: ZulipApi) {
    fun leave(isDone: Boolean) {
        form.close(isDone)
        picker.form = null
    }
    LaunchedEffect(form.request.isDone) {
        if (form.request.isDone) {
            // So that it's in the list.
            if (form.old == null) picker.filter.clearText()
            leave(isDone = true)
        }
    }
    val title = stringResource(if (form.old == null) R.string.snippet_new_title else R.string.snippet_edit_title)
    AppBottomSheet({ leave(isDone = false) }, rememberFullSheetState(), title) {
        SnippetFields(form, title, maxLength, onCancel = { leave(isDone = true) }) {
            val (title, content) = form.writtenTitle to form.writtenContent
            form.request.start {
                if (form.old == null) api.createSnippet(title, content) else api.editSnippet(form.old.id, title, content)
                form.close(isDone = true)
            }
        }
    }
}

private operator fun SnippetPicker.Deletion.component1() = snippet
private operator fun SnippetPicker.Deletion.component2() = request

@Composable
private fun SnippetList(
    picker: SnippetPicker,
    snippets: Collection<Snippet>,
    onPick: (Snippet) -> Unit,
    onEdit: (Snippet) -> Unit,
    onDelete: (Snippet) -> Unit,
    onNew: () -> Unit,
    hasText: Boolean,
) = Column {
    SheetTitle(stringResource(R.string.snippets_title))
    val filter = picker.filter.text.trim().toString()
    val shown = remember(snippets, filter) {
        val words = filterWords(filter)
        snippets.sortedBy { it.title.lowercase() }.map { Choice(it, it.title.folded()) }.matching(words).map { it.value }
    }
    val mark = rememberEnterMark(filter)
    val list = rememberFilteredListState(filter)
    ShowMarked(mark, list)
    if (snippets.isNotEmpty()) {
        PickField(
            picker.filter,
            stringResource(R.string.snippets_filter),
            shown,
            mark,
            onPick,
            Modifier.padding(horizontal = GroupMargin).padding(bottom = GroupMargin),
        )
        if (shown.isEmpty()) GroupNote(stringResource(R.string.snippets_none_found))
    } else {
        GroupNote(stringResource(R.string.snippets_empty))
    }
    LazyColumn(Modifier.weight(1f, fill = false), list) {
        groupItems(shown, key = { it.id }, modifier = { animatedRow() }) { snippet, shapes ->
            GroupRow(
                onClick = { onPick(snippet) },
                onClickLabel = stringResource(R.string.snippet_insert),
                shapes = shapes,
                takesEnter = snippet === shown.getOrNull(mark.index),
                below = { Text(snippet.content.replace('\n', ' '), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                buttons = {
                    AppIconButton(
                        R.drawable.ic_symbol_edit,
                        stringResource(R.string.snippet_edit_named, snippet.title),
                        { onEdit(snippet) },
                    )
                    AppIconButton(
                        R.drawable.ic_symbol_delete,
                        stringResource(R.string.snippet_delete_named, snippet.title),
                        { onDelete(snippet) },
                    )
                },
            ) { Text(snippet.title, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
    Group {
        val primary = MaterialTheme.colorScheme.primary
        GroupRow(
            onClick = onNew,
            color = primary,
            lead = { AppIcon(R.drawable.ic_symbol_add, tint = primary) },
            below = if (hasText) ({ Text(stringResource(R.string.snippet_new_hint)) }) else null,
        ) { Text(stringResource(R.string.snippet_new)) }
    }
}

@Composable
private fun SnippetFields(form: SnippetForm, heading: String, maxLength: Int, onCancel: () -> Unit, onSave: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(form) { focus.requestFocus() }
    val request = form.request
    val titleTooLong = form.writtenTitle.characterCount() - Snippet.MAX_TITLE_LENGTH
    val contentTooLong = form.writtenContent.characterCount() - maxLength
    val isWritten = form.writtenTitle.isNotEmpty() && form.writtenContent.isNotEmpty()
    SheetForm(
        heading,
        buttons = {
            FormButtons(
                stringResource(R.string.save),
                onSave,
                isEnabled = isWritten && titleTooLong <= 0 && contentTooLong <= 0 && form.isChanged,
                isBusy = request.isRunning,
                onCancel,
            )
        },
    ) {
        JoinedFields(
            { shape ->
                FormField(
                    form.title,
                    stringResource(R.string.snippet_name),
                    Modifier.fillMaxWidth().focusRequester(focus),
                    readOnly = request.isRunning,
                    isError = titleTooLong > 0,
                    supportingText = tooLong(titleTooLong),
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                    shape = shape,
                )
            },
            { shape ->
                FormField(
                    form.content,
                    stringResource(R.string.snippet_content),
                    Modifier.fillMaxWidth(),
                    readOnly = request.isRunning,
                    isError = contentTooLong > 0,
                    supportingText = tooLong(contentTooLong),
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
                    lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 8),
                    shape = shape,
                )
            },
            modifier = Modifier.padding(horizontal = SheetMargin),
            isSplitAfter = { it == 0 && titleTooLong > 0 },
        )
        request.error?.let { RequestError(errorMessage(it), Modifier.padding(horizontal = SheetMargin).padding(top = 8.dp)) }
    }
}

private fun tooLong(by: Int): (@Composable () -> Unit)? =
    if (by > 0) ({ Text(pluralStringResource(R.plurals.message_too_long, by, by)) }) else null
