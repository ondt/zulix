package dev.ondt.zulix.ui.widget

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.widget.Poll
import dev.ondt.zulix.core.widget.PollOption
import dev.ondt.zulix.ui.theme.ZulixTheme

/**
 * A poll as the web app draws it (poll_widget.ts, widgets/poll_widget.hbs): the question, with a
 * pencil for its author; then each option with its vote count in a box, which is filled in where
 * you voted, and who voted for it; then a field to add an option. Tapping an option votes for it,
 * or takes your vote back. Without [send], it only shows.
 */
@Composable
internal fun PollView(poll: Poll, names: (List<Int>) -> String, send: SendWidgetEvent?) {
    val draft = rememberWidgetDraft()
    // Until you start or stop editing, the web app opens the field for an author whose poll has no question.
    val isEditing = send != null && poll.isYours && (draft.isEditing ?: poll.asksForQuestion)
    val focus = rememberEditFocus()

    fun save() {
        val text = draft.heading.text
        draft.stopEditing()
        poll.questionEvent(text)?.let { send?.invoke(it) { draft.giveBackHeading(text) } }
    }

    Column {
        WidgetHeader(
            text = poll.question, canEdit = send != null && poll.isYours, isEditing = isEditing,
            editLabel = stringResource(R.string.poll_edit_question), placeholder = stringResource(R.string.poll_add_question),
            draft = draft.heading, onDraft = { draft.heading = it },
            onEdit = {
                draft.edit(poll.question)
                focus.request()
            },
            onCancel = draft::stopEditing, onSave = ::save, focus = focus.requester,
        )
        if (poll.isWaitingForQuestion) {
            Text(
                stringResource(R.string.poll_please_wait),
                Modifier.padding(vertical = WidgetRowPadding),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (poll.options.isNotEmpty()) {
            Column {
                poll.options.forEach { option -> OptionRow(option, names, send?.let { { it(poll.voteEvent(option.key)) {} } }) }
            }
        }
        if (send != null) NewOption(poll, draft, send)
    }
}

@Composable
private fun OptionRow(option: PollOption, names: (List<Int>) -> String, onVote: (() -> Unit)?) {
    val label = stringResource(if (option.isYourVote) R.string.poll_unvote else R.string.poll_vote)
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onVote == null) Modifier else Modifier.widgetClickable(label, Role.Button, onVote))
            .padding(start = WidgetRowInset, top = WidgetRowPadding, bottom = WidgetRowPadding),
        horizontalArrangement = Arrangement.spacedBy(WidgetGap),
    ) {
        VoteCount(option.voterIds.size, option.isYourVote, Modifier.alignByBaseline())
        // Who voted follows the option and wraps under it, where the web app gives it a column.
        val text = buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = ZulixTheme.colors.textStrong)) { append(option.text) }
            if (option.voterIds.isNotEmpty()) {
                withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) {
                    append("  (${names(option.voterIds)})")
                }
            }
        }
        Text(text, Modifier.weight(1f).alignByBaseline())
    }
}

/**
 * The count, in a box like the web app's vote button: its text semibold and 0.9285 of the message's,
 * and the box 1.7857 times that at least (widgets.css .poll-vote), so 26.5dp.
 */
@Composable
private fun VoteCount(count: Int, isYours: Boolean, modifier: Modifier) {
    val colors = ZulixTheme.colors
    val shape = RoundedCornerShape(4.dp)
    val description = pluralStringResource(R.plurals.poll_votes, count, count)
    Box(
        modifier
            .defaultMinSize(minWidth = 26.5.dp, minHeight = 26.5.dp)
            .background(if (isYours) colors.yourVote else colors.widgetButton, shape)
            .border(2.dp, colors.voteBorder, shape)
            .padding(horizontal = 6.dp)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        val base = LocalTextStyle.current
        Text(
            count.toString(),
            color = colors.vote,
            style = base.copy(fontSize = base.fontSize * 0.9285f, lineHeight = base.lineHeight * 0.9285f, fontWeight = FontWeight.SemiBold),
        )
    }
}

/** The web app's option bar: a field and "Add option", which an option the poll has can't be added with. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun NewOption(poll: Poll, draft: WidgetDraft, send: SendWidgetEvent) {
    val text = draft.entry.text.trim()
    val isPresent = text.isNotEmpty() && poll.hasOption(text)
    fun add() {
        val option = draft.entry.text
        poll.newOptionEvent(option)?.let {
            draft.clearEntry()
            send(it) { draft.giveBackEntry(option) }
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
                stringResource(R.string.poll_new_option),
                Modifier.weight(1f).widthIn(min = 160.dp).fillMaxRowHeight(),
                ImeAction.Done,
                ::add,
            )
            // Everything in a line stretches to the tallest, as the bar's flex items do on the web.
            // Unlike "Add task", the web app leaves this on for an empty field, where it does nothing.
            AddButton(stringResource(R.string.poll_add_option), enabled = !isPresent, ::add, Modifier.fillMaxRowHeight())
        }
        if (isPresent) Hint(stringResource(R.string.poll_option_present))
    }
}
