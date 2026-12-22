package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.model.Reminder
import dev.ondt.zulix.ui.ContainerTransform
import dev.ondt.zulix.ui.LocalContainerTransform
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.content.ContentEnvironment
import dev.ondt.zulix.ui.content.InterelementSpace
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.MessageContentView
import dev.ondt.zulix.ui.home.loadingSemantics
import dev.ondt.zulix.ui.theme.ZulixTheme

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
            val text = stringResource(R.string.reminder_mark, word, fullDateTime(reminder.at))
            Text(
                remember(text, word, link) {
                    buildAnnotatedString {
                        append(text)
                        val start = text.indexOf(word)
                        addStyle(SpanStyle(link), start, start + word.length)
                    }
                },
                Modifier.combinedClickable(
                    interactionSource = null,
                    indication = null,
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.reminder_open),
                    onLongClick = onLongPress,
                    onClick = { onOpen(reminder) },
                ),
                color = ZulixTheme.colors.textMuted,
                fontStyle = FontStyle.Italic,
            )
        }
    }

private val SidePadding = 20.dp

/**
 * One reminder as the web app's list of them shows it (reminder_list.hbs): its time, what
 * Notification Bot will send, and deleting it. It closes when the reminder is gone, whether you
 * deleted it, here or elsewhere, or it was sent.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReminderSheet(reminder: Reminder, request: DialogRequest, viewModel: FeedViewModel, onDismiss: () -> Unit) {
    fun close() {
        request.close()
        onDismiss()
    }

    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val realm = state?.realm
    val latest = realm?.reminders?.get(reminder.id)
    val isGone = realm != null && latest == null
    LaunchedEffect(isGone, request.isDone) {
        if (isGone || request.isDone) {
            sheet.hide()
            close()
        }
    }
    val shown = latest ?: reminder
    AppBottomSheet(::close, sheet) {
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = SidePadding).padding(bottom = 12.dp).semantics(mergeDescendants = true) {
                heading()
            },
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                stringResource(R.string.reminder_from),
                Modifier.padding(end = 12.dp),
                color = ZulixTheme.colors.textStrong,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(fullDateTime(shown.at), color = ZulixTheme.colors.textMuted, style = MaterialTheme.typography.bodySmall)
        }
        HorizontalDivider(color = ZulixTheme.colors.divider)
        // The button keeps its place below a long message, which scrolls.
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).fillMaxWidth()
                .padding(horizontal = SidePadding, vertical = 12.dp),
            Arrangement.spacedBy(12.dp),
        ) {
            if (shown.hasFailed) Text(stringResource(R.string.reminder_failed), color = ZulixTheme.colors.error)
            CompositionLocalProvider(
                LocalTextStyle provides MaterialTheme.typography.bodyLarge.copy(color = ZulixTheme.colors.text),
                LocalContentEnvironment provides closingFirst(LocalContentEnvironment.current, ::close),
                // The pictures' places belong to the row in the feed, for the image viewer.
                LocalContainerTransform provides remember { ContainerTransform() },
            ) {
                MessageContentView(remember(shown.html) { parseMessageContent(shown.html) })
            }
        }
        HorizontalDivider(color = ZulixTheme.colors.divider)
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            request.error?.let {
                Text(
                    errorMessage(it),
                    Modifier.padding(horizontal = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    color = ZulixTheme.colors.error,
                )
            }
            TextButton(
                { request.start { viewModel.deleteReminder(shown) } },
                enabled = !request.isRunning && !request.isDone,
                colors = ButtonDefaults.textButtonColors(contentColor = ZulixTheme.colors.error),
            ) {
                if (request.isRunning) {
                    CircularProgressIndicator(Modifier.size(20.dp).loadingSemantics(), ZulixTheme.colors.error, strokeWidth = 2.dp)
                } else {
                    Text(stringResource(R.string.reminder_delete))
                }
            }
        }
    }
}

/** What opens another screen closes the sheet, so it isn't there again when you come back. */
private fun closingFirst(environment: ContentEnvironment, close: () -> Unit) = environment.copy(
    onOpenLink = {
        close()
        environment.onOpenLink(it)
    },
    onOpenImage = {
        close()
        environment.onOpenImage(it)
    },
    onOpenVideo = { url, isFile ->
        close()
        environment.onOpenVideo(url, isFile)
    },
    onPlayVideo = {
        close()
        environment.onPlayVideo(it)
    },
)
