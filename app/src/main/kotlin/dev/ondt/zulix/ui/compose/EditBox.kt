package dev.ondt.zulix.ui.compose

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.compose.mentionOfEveryone
import dev.ondt.zulix.core.compose.mentionsTopic
import dev.ondt.zulix.core.session.MessageEdit
import dev.ondt.zulix.core.session.MessageEdits
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.LocalPlace
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.SmallSpinner
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.isAtRest
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Instant
import kotlin.time.Duration

/**
 * The message box while it edits a message you sent, in place of the one for new messages: the
 * web app's message_edit_form.hbs, laid out for a phone.
 */
@Composable
internal fun EditBox(
    edit: MessageEdit,
    /** What you typed. Until the message's Markdown is here, it's empty and can't be changed. */
    text: MessageText,
    realm: RealmState,
    title: @Composable () -> Unit,
    parts: MessageBoxParts,
    drafts: Int,
    /** About what isn't the edit itself. */
    notices: List<Notice>,
    onOpen: (BoxPage) -> Unit,
    /** Whether you just chose to edit it, once: then the keyboard opens. Coming back to an open edit leaves it closed. */
    takeFocus: () -> Boolean,
    onSave: (String) -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
) {
    val timeLeft = timeLeft(edit, realm.messageRules.editLimit)
    val isLoaded = edit.source != null
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val window = LocalWindowInfo.current
    val place = LocalPlace.current
    LaunchedEffect(edit.id, edit.turn, isLoaded) {
        place?.untilShown()
        if (!isLoaded || !takeFocus()) return@LaunchedEffect
        // The message's menu is a window of its own, and has the keyboard until it has closed.
        snapshotFlow { window.isWindowFocused }.first { it }
        focus.requestFocus()
        keyboard?.show()
    }
    val saving = stringResource(R.string.edit_saving)
    // Another edit has another undo history, scroll position and cursor.
    key(edit.id, isLoaded) {
        val to = edit.message.conversation
        val written = text.markdown
        // Those it notified already don't count again (message_edit.ts save_message_row_edit).
        val isNew = remember(edit.source) { mentionOfEveryone(edit.source.orEmpty()) == null }
        val isTopicNew = remember(edit.source) { !mentionsTopic(edit.source.orEmpty()) }
        val obstacle = realm.obstacle(to, written, isKnownEmpty = false).takeIf { isNew && it == Obstacle.MAY_NOT_MENTION_EVERYONE }
        val isSendable = isLoaded && !edit.isSaving && !edit.isDeleted && timeLeft != Duration.ZERO

        var asksToCancel by rememberSaveable { mutableStateOf(false) }

        fun isChanged() = edit.source?.let { !MessageEdits.isSame(text.markdown, it) } == true

        /** From now on the text stays as it's saved, so nothing that changes it stays open or on its way. */
        fun save() {
            parts.state.collapse()
            text.dropCall()
            onSave(text.markdown)
        }
        MessageBoxOrPreview(
            text,
            MessageBoxUse(
                label = stringResource(R.string.edit_message_field),
                // Saving nothing makes the server write "(deleted)", as in the web app.
                placeholder = AnnotatedString(
                    when {
                        isLoaded -> stringResource(R.string.edit_empty_hint)
                        edit.error == null -> stringResource(R.string.edit_loading)
                        else -> ""
                    },
                ),
                title = title,
                isReadyTo = { purpose ->
                    val question = realm.everyoneQuestion(to, text.markdown, parts.checks, purpose)
                        ?.takeIf { if (it.question == Question.MENTION_TOPIC) isTopicNew else isNew }
                    when {
                        obstacle != null -> text.closed -= obstacle
                        question != null -> text.question = question
                        else -> return@MessageBoxUse true
                    }
                    false
                },
                onSend = ::save,
                waitsFor = obstacle?.let { stringResource(it.text) },
                isSendable = isSendable,
                drafts = drafts,
                isReadOnly = !edit.isWritable,
                sendIcon = {
                    if (edit.isSaving) {
                        SmallSpinner(Modifier.semantics { contentDescription = saving }, MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        AppIcon(R.drawable.ic_symbol_check, contentDescription = stringResource(R.string.save))
                    }
                },
                onPreview = { parts.state.preview = parts.preview(text.previewed) },
                onOpen = onOpen,
                onStartNew = null,
            ),
            parts,
            realm,
            to,
            focus,
            header = { EditBanner(edit, timeLeft, text, { if (isChanged()) asksToCancel = true else onCancel() }, onRetry) },
            notices = notices + checkNotices(text, to, realm, parts.checks, obstacle),
        )
        EveryoneDialog(text) {
            // It may have been changed since the question came.
            if (isSendable && realm.isComplete(text)) save()
        }
        if (asksToCancel) {
            QuestionDialog(
                Question.CANCEL_EDIT,
                stringResource(R.string.edit_cancel_title),
                stringResource(R.string.discard),
                onConfirm = {
                    asksToCancel = false
                    onCancel()
                },
                onDismiss = { asksToCancel = false },
                isDestructive = true,
            )
        }
    }
}

@Composable
private fun EditBanner(edit: MessageEdit, timeLeft: Duration?, text: MessageText, onCancel: () -> Unit, onRetry: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(start = 28.dp, end = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val small = MaterialTheme.typography.bodySmall
    AppIcon(R.drawable.ic_symbol_edit_square, size = 20.dp, tint = MaterialTheme.colorScheme.primary)
    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
        Text(
            stringResource(R.string.edit_banner),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.labelLarge,
        )
        val error = edit.error
        val problem = when {
            edit.isDeleted -> stringResource(R.string.edit_deleted)

            error == null -> null

            edit.source == null -> errorMessage(error)

            (error as? ZulipException)?.code == ZulipException.EXPECTATION_MISMATCH -> stringResource(
                R.string.edit_failed,
                stringResource(R.string.edit_elsewhere),
            )

            else -> stringResource(R.string.edit_failed, errorMessage(error))
        }
        if (problem != null) {
            Text(problem, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.colorScheme.error, style = small)
        }
        if (timeLeft == Duration.ZERO) {
            Text(
                stringResource(R.string.edit_time_up),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                MaterialTheme.colorScheme.error,
                style = small,
            )
        } else if (timeLeft != null && !edit.isDeleted) {
            Text(timerText(timeLeft), color = MaterialTheme.colorScheme.onSurfaceVariant, style = small)
        }
    }
    if (timeLeft == Duration.ZERO && edit.source != null) {
        val clipboard = LocalClipboard.current
        val scope = rememberCoroutineScope()
        // Without the files that didn't get to the server.
        TextAction(
            stringResource(R.string.action_copy),
            { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, text.copied(text.field.text)))) } },
        )
    }
    if (edit.source == null && edit.error != null) TextAction(stringResource(R.string.retry), onRetry)
    // As in the web app, not while saving.
    AppIconButton(R.drawable.ic_symbol_close, stringResource(R.string.edit_cancel), onCancel, enabled = !edit.isSaving)
}

/** What's left of the time to edit, second by second, or null without a limit. */
@Composable
private fun timeLeft(edit: MessageEdit, limit: Duration?): Duration? {
    fun now() = edit.timeLeft(limit, Instant.now())
    return key(edit.id, edit.source == null, limit) {
        val isAtRest = isAtRest()
        val left by produceState(now(), isAtRest) {
            while (!isAtRest) {
                val left = now()
                value = left
                if (left == null || left == Duration.ZERO) break
                // Until just after the next full second, so that none is skipped.
                delay(left.inWholeMilliseconds % 1000 + 1)
            }
        }
        left
    }
}

/** As the web app's timer_text (message_edit.ts): minutes, then seconds in steps of 5, and each of the last ten. */
@Composable
private fun timerText(left: Duration): String {
    // Rounded up, so that it's never 0 before the time is up.
    val seconds = (left.inWholeMilliseconds + 999) / 1000
    return when {
        seconds >= 60 -> stringResource(R.string.edit_minutes_left, seconds / 60)
        seconds >= 10 -> stringResource(R.string.edit_seconds_left, seconds - seconds % 5)
        else -> stringResource(R.string.edit_seconds_left, seconds)
    }
}
