package dev.ondt.zulix.ui.compose

import android.content.res.Resources
import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.compose.Writing
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.data.AttachedFile
import dev.ondt.zulix.data.FileSource
import dev.ondt.zulix.data.UploadProblem
import dev.ondt.zulix.data.UploadState
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.currentMinute
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.pillFieldColor
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Instant

/** What a message box has to say, above it. */
sealed interface BoxNotice {
    /** Send was pressed before every file was there. */
    data object Uploading : BoxNotice

    class Problem(@param:StringRes val text: Int) : BoxNotice

    /** Names and sizes, if those are known. They aren't in the text any more. */
    data class TooBig(val files: List<Pair<String, Long?>>) : BoxNotice

    /** Long text that was pasted, and can become a file: the text [before] it, and [after]. */
    class LongPaste(val pasted: String, val before: Writing, val after: String) : BoxNotice

    /** The text was scheduled for [at], and isn't any more. */
    data class Unscheduled(val at: Instant) : BoxNotice

    /** Someone moved the topic the text is for to [to]. */
    data class Moved(val to: Conversation.Topic) : BoxNotice

    /** The message just sent went to [topic], whose answers you won't hear of. */
    data class SentToMuted(val topic: Conversation.Topic) : BoxNotice

    /** The text was just put in the box, but an edit is in its place until that's over. */
    data object BehindEdit : BoxNotice

    /** Text too long to paste without asking, and its [html]. */
    class HugePaste(val pasted: String, val html: String?) : BoxNotice
}

/** What [message]'s files and pasted text ask for. [limit] is in MiB, and [purpose] is what the box's button does. */
@Composable
internal fun boxNotices(
    message: MessageText,
    limit: Int,
    purpose: Purpose,
    onAdd: (FileSource) -> Unit,
    onRetry: (List<AttachedFile>) -> Unit,
    onPaste: (BoxNotice.HugePaste) -> Unit,
): List<Notice> {
    val notices = ArrayList<Notice>(0)
    val failed = message.shownFiles.filter { (character, file) -> file.state is UploadState.Failed && character !in message.hiddenFailures }
    if (failed.isNotEmpty()) {
        notices += failedFiles(failed.map { it.second }, limit, onRetry) {
            message.hiddenFailures = message.hiddenFailures + failed.map { it.first }
        }
    }
    val close = { message.notice = null }
    val file = stringResource(R.string.paste_file_name)
    when (val notice = message.notice) {
        // The box for new messages shows the others, and the one of the edit the last.
        null, is BoxNotice.Unscheduled, is BoxNotice.Moved, is BoxNotice.SentToMuted, BoxNotice.BehindEdit -> Unit

        BoxNotice.Uploading -> if (message.shownFiles.any { it.second.isUnderWay }) {
            notices += Notice(
                notice,
                Notice.Kind.NEWS,
                R.drawable.ic_symbol_attach_file,
                AnnotatedString(stringResource(if (purpose == Purpose.SAVE) R.string.files_uploading_save else R.string.files_uploading)),
                onClose = close,
            )
        }

        is BoxNotice.Problem ->
            notices += Notice(
                notice,
                Notice.Kind.ERROR,
                R.drawable.ic_symbol_error,
                AnnotatedString(stringResource(notice.text)),
                onClose = close,
            )

        is BoxNotice.TooBig -> notices += tooBigFiles(notice, limit, close)

        is BoxNotice.LongPaste -> {
            val convert = stringResource(R.string.paste_convert) to {
                message.field.write(notice.before)
                close()
                onAdd(FileSource.Text(file, notice.pasted))
            }
            notices += Notice(
                notice,
                Notice.Kind.NEWS,
                R.drawable.ic_symbol_description,
                AnnotatedString(stringResource(R.string.paste_long)),
                listOf(convert),
                onClose = close,
            )
        }

        is BoxNotice.HugePaste -> {
            val asFile = stringResource(R.string.paste_as_file) to {
                close()
                onAdd(FileSource.Text(file, notice.pasted))
            }
            val asText = stringResource(R.string.paste_as_text) to {
                close()
                onPaste(notice)
            }
            notices += Notice(
                notice,
                Notice.Kind.NEWS,
                R.drawable.ic_symbol_description,
                AnnotatedString(pluralStringResource(R.plurals.paste_huge, notice.pasted.length, notice.pasted.length)),
                listOf(asFile, asText),
                onClose = close,
            )
        }
    }
    return notices
}

/** Offers to schedule the text for [at] again, or for another time if that's over (compose_banner.ts unscheduled_message). */
@Composable
internal fun unscheduledNotice(at: Instant, isBusy: Boolean, onClose: () -> Unit, onSchedule: (Instant?) -> Unit): Notice {
    val again = at.takeIf { it > currentMinute() }
    val label = if (again == null) {
        stringResource(R.string.tool_schedule)
    } else {
        scheduleForLabel(again)
    }
    return Notice(
        "unscheduled",
        Notice.Kind.NEWS,
        R.drawable.ic_symbol_calendar_month,
        AnnotatedString(stringResource(R.string.schedule_over)),
        listOf(label to { onSchedule(again) }),
        isBusy,
        onClose,
    )
}

/** "Schedule for tomorrow, 09:00". */
@Composable
internal fun scheduleForLabel(at: Instant): String = stringResource(
    R.string.schedule_for,
    LocalResources.current.scheduledTime(at, LocalContentEnvironment.current.use24HourTime, inSentence = true),
)

/** How many messages wait to be sent to this conversation (scheduled_messages_feed_ui.ts). */
@Composable
internal fun ScheduledHere(count: Int, onView: () -> Unit) = Row(
    Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp).fillMaxWidth()
        // As the pill of the text under it.
        .clip(RoundedCornerShape(28.dp)).background(pillFieldColor(isActive = false)).padding(start = 20.dp, end = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    AppIcon(R.drawable.ic_symbol_calendar_month, tint = MaterialTheme.colorScheme.primary)
    Text(
        pluralStringResource(R.plurals.scheduled_count, count, count),
        Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodyMedium,
    )
    TextAction(stringResource(R.string.scheduled_view), onView)
}

/** The files that aren't on the server because something went wrong, in one notice. */
@Composable
private fun failedFiles(files: List<AttachedFile>, limit: Int, onRetry: (List<AttachedFile>) -> Unit, onClose: () -> Unit): Notice {
    val problems = files.map { it to (it.state as UploadState.Failed).problem }
    val (first, problem) = problems.first()
    val reason = reasonFor(problem, limit)
    val name = first.label
    val text = if (files.size == 1) {
        stringResource(R.string.file_not_uploaded, name, reason).withBold(name)
    } else {
        AnnotatedString(pluralStringResource(R.plurals.files_not_uploaded, files.size, files.size, reason))
    }
    val again = problems.filter { it.second is UploadProblem.Request }.map { it.first }
    val retry = if (again.isEmpty()) emptyList() else listOf(stringResource(R.string.retry) to { onRetry(again) })
    return Notice("failed files", Notice.Kind.ERROR, R.drawable.ic_symbol_error, text, retry, onClose = onClose)
}

/** Why a file wasn't uploaded. [limit] is in MiB. */
@Composable
private fun reasonFor(problem: UploadProblem, limit: Int): String = when (problem) {
    UploadProblem.Unreadable -> stringResource(R.string.file_unreadable)

    UploadProblem.PhoneFull -> stringResource(R.string.file_phone_full)

    is UploadProblem.TooBig -> problem.size?.let { stringResource(R.string.file_too_big_reason, sizeText(it), limit) }
        ?: stringResource(R.string.file_limit, limit)

    is UploadProblem.Request ->
        if (problem.error is ZulipException) errorMessage(problem.error) else stringResource(R.string.file_no_connection)
}

@Composable
private fun tooBigFiles(notice: BoxNotice.TooBig, limit: Int, onClose: () -> Unit): Notice {
    val files = notice.files
    val (name, size) = files.first()
    val text = if (files.size == 1) {
        val said = size?.let { stringResource(R.string.file_too_big, name, sizeText(it), limit) }
        (said ?: stringResource(R.string.file_too_big_unknown, name, limit)).withBold(name)
    } else {
        AnnotatedString(pluralStringResource(R.plurals.files_too_big, files.size, files.size, limit))
    }
    return Notice("too big", Notice.Kind.ERROR, R.drawable.ic_symbol_error, text, onClose = onClose)
}

@Composable
private fun sizeText(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

/**
 * Files left [text], so their uploads are over. A photo that was taken for it would be lost, so for a while this offers to
 * put it back, with what left together with it.
 */
internal suspend fun SnackbarHostState.offerBack(text: MessageText, removed: RemovedFiles, resources: Resources): Unit = coroutineScope {
    val files = removed.files.values
    val turn = text.turn
    var isBack = false
    try {
        if (files.none { it.isPhoto }) {
            // A photo that goes right after them comes back without them.
            if (text.removed === removed) text.removed = null
            return@coroutineScope
        }
        currentSnackbarData?.dismiss()
        // It's too late once the message is sent, and not needed once undoing in the text brought them back.
        val isOver = launch {
            snapshotFlow { text.turn != turn || text.shownFiles.any { it.second in files } }.first { it }
            currentSnackbarData?.dismiss()
        }
        val result = showSnackbar(
            files.singleOrNull()?.let { resources.getString(R.string.file_removed, it.label) }
                ?: resources.getQuantityString(R.plurals.files_removed, files.size, files.size),
            actionLabel = resources.getString(R.string.undo),
            duration = SnackbarDuration.Long,
        )
        isOver.cancel()
        isBack = result == SnackbarResult.ActionPerformed
        if (isBack) text.restore(removed)
    } finally {
        // Undoing brought some back already, or the next offer has them, too.
        val kept = text.shownFiles.map { it.second } + text.removed?.takeIf { it !== removed }?.files?.values.orEmpty()
        if (!isBack) for (file in files) if (file !in kept) text.uploads.forget(file)
    }
}
