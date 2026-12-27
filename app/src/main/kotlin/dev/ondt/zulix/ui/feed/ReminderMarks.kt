package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Reminder
import dev.ondt.zulix.ui.ContainerTransform
import dev.ondt.zulix.ui.LocalContainerTransform
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.RequestButton
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.isLastSheetStep
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetCloser
import dev.ondt.zulix.ui.components.tapArea
import dev.ondt.zulix.ui.components.tapRipple
import dev.ondt.zulix.ui.compose.scheduledTime
import dev.ondt.zulix.ui.content.InterelementSpace
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.MessageContentView
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.opensHeld
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.messageTextStyle

/**
 * The reminders you have for a message, a line each under its reactions, as the web app's
 * message_reminders.hbs. There, "Reminder" opens the list of all reminders at this one; here, a
 * tap on the line opens the reminder alone.
 */
@Composable
internal fun ReminderMarks(reminders: List<Reminder>, onOpen: (Reminder) -> Unit, onLongPress: () -> Unit) =
    Column(Modifier.padding(top = InterelementSpace), Arrangement.spacedBy(3.5.dp)) {
        val word = stringResource(R.string.reminder)
        val link = ZulixTheme.colors.link
        reminders.forEach { reminder ->
            val presses = remember { MutableInteractionSource() }
            val text = stringResource(R.string.reminder_mark, word, fullDateTime(reminder.at))
            Text(
                remember(text, word, link) {
                    buildAnnotatedString {
                        append(text)
                        val start = text.indexOf(word)
                        addStyle(SpanStyle(link), start, start + word.length)
                    }
                },
                Modifier.tapArea({ onOpen(reminder) }, presses).combinedClickable(
                    presses,
                    indication = null,
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.reminder_open),
                    onLongClick = onLongPress,
                    onClick = { onOpen(reminder) },
                ).tapRipple(presses),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontStyle = FontStyle.Italic,
            )
        }
    }

/**
 * One reminder with what its card in the list of them has: its time, your note, a quote of the message, and deleting it.
 * [place] is the message's conversation, in a feed of more than one. It closes when the reminder is gone, whether you
 * deleted it, here or elsewhere, or it was sent. With someone's card open after it, that's once you go back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReminderSheet(reminder: Reminder, place: Conversation?, request: ServerRequest, viewModel: FeedViewModel, onDismiss: () -> Unit) {
    fun close() {
        request.close()
        onDismiss()
    }

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val realm = state?.realm
    val latest = realm?.reminders?.get(reminder.id)
    val isGone = realm != null && latest == null
    // It stays as it was while the sheet closes.
    var last by remember { mutableStateOf(reminder) }
    if (latest != null) last = latest
    val shown = remember(last, realm == null) { viewModel.shown(last) }
    AppBottomSheet(::close, rememberFullSheetState()) {
        val closeSheet = rememberSheetCloser()
        val isOver = (isGone || request.isDone) && isLastSheetStep()
        LaunchedEffect(isOver) { if (isOver) closeSheet {} }
        SheetTitle(
            AnnotatedString(LocalResources.current.scheduledTime(last.at, LocalContentEnvironment.current.use24HourTime)),
            below = realm?.let { place?.let { { ConversationLine(place, realm, Modifier.opensHeld(HasSheet.Talk(place))) } } },
        )
        // The button keeps its place below a long message, which scrolls.
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).fillMaxWidth()
                .padding(horizontal = SheetMargin).padding(bottom = 12.dp),
            Arrangement.spacedBy(12.dp),
        ) {
            if (last.hasFailed) Text(stringResource(R.string.reminder_failed), color = MaterialTheme.colorScheme.error)
            CompositionLocalProvider(
                LocalTextStyle provides messageTextStyle.copy(color = MaterialTheme.colorScheme.onSurface),
                // The pictures' places belong to the row in the feed, for the media viewer.
                LocalContainerTransform provides remember { ContainerTransform() },
            ) {
                shown.note?.let { MessageContentView(it) }
                MessageContentView(shown.content)
            }
        }
        HorizontalDivider()
        // The button's text begins where the rest does.
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp)) {
            request.error?.let {
                RequestError(errorMessage(it), Modifier.padding(horizontal = 12.dp))
            }
            RequestButton(
                stringResource(R.string.reminder_delete),
                request.isRunning,
                { if (!isGone) request.start { viewModel.deleteReminder(last) } },
                enabled = !request.isDone,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
