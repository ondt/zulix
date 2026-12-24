package dev.ondt.zulix.ui.compose

import android.content.res.Resources
import android.text.format.Formatter
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.compose.Writing
import dev.ondt.zulix.data.AttachedFile
import dev.ondt.zulix.data.FileSource
import dev.ondt.zulix.data.UploadProblem
import dev.ondt.zulix.data.UploadState
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.SmallSpinner
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.currentMinute
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.pillFieldColor
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.home.loadingSemantics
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

    /** Text too long to paste without asking, and its [html]. */
    class HugePaste(val pasted: String, val html: String?) : BoxNotice
}

/** What [message]'s files and pasted text ask for. [limit] is in MiB. */
@Composable
internal fun BoxNotices(
    message: MessageText,
    limit: Int,
    onAdd: (FileSource) -> Unit,
    onRetry: (List<AttachedFile>) -> Unit,
    onPaste: (BoxNotice.HugePaste) -> Unit,
) {
    val failed = message.shownFiles.filter { (character, file) -> file.state is UploadState.Failed && character !in message.hiddenFailures }
    if (failed.isNotEmpty()) {
        FailedFiles(failed.map { it.second }, limit, onRetry) { message.hiddenFailures = message.hiddenFailures + failed.map { it.first } }
    }
    val close = { message.notice = null }
    val file = stringResource(R.string.paste_file_name)
    when (val notice = message.notice) {
        // The box for new messages shows the last one.
        null, is BoxNotice.Unscheduled -> Unit

        BoxNotice.Uploading -> if (message.shownFiles.any { it.second.isUnderWay }) {
            NoticeCard(R.drawable.ic_symbol_attach_file, AnnotatedString(stringResource(R.string.files_uploading)), close)
        }

        is BoxNotice.Problem -> NoticeCard(R.drawable.ic_symbol_error, AnnotatedString(stringResource(notice.text)), close, isError = true)

        is BoxNotice.TooBig -> TooBigFiles(notice.files, limit, close)

        is BoxNotice.LongPaste -> NoticeCard(
            R.drawable.ic_symbol_description,
            AnnotatedString(stringResource(R.string.paste_long)),
            close,
            actions = listOf(
                stringResource(R.string.paste_convert) to {
                    message.field.write(notice.before)
                    close()
                    onAdd(FileSource.Text(file, notice.pasted))
                },
            ),
        )

        is BoxNotice.HugePaste -> NoticeCard(
            R.drawable.ic_symbol_description,
            AnnotatedString(pluralStringResource(R.plurals.paste_huge, notice.pasted.length, notice.pasted.length)),
            close,
            actions = listOf(
                stringResource(R.string.paste_as_file) to {
                    close()
                    onAdd(FileSource.Text(file, notice.pasted))
                },
                stringResource(R.string.paste_as_text) to {
                    close()
                    onPaste(notice)
                },
            ),
        )
    }
}

@Composable
private fun NoticeCard(
    @DrawableRes icon: Int,
    text: AnnotatedString,
    onClose: () -> Unit,
    isError: Boolean = false,
    isBusy: Boolean = false,
    actions: List<Pair<String, () -> Unit>> = emptyList(),
) {
    val colors = MaterialTheme.colorScheme
    val content = if (isError) colors.onErrorContainer else colors.onSurface
    Column(
        Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp).fillMaxWidth()
            // As the pill of the text under it.
            .clip(RoundedCornerShape(28.dp)).background(if (isError) colors.errorContainer else pillFieldColor(isActive = true)),
    ) {
        Row(Modifier.padding(start = 20.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            AppIcon(icon, tint = if (isError) content else colors.primary)
            Text(
                text,
                Modifier.weight(1f).padding(start = 16.dp, top = 8.dp, bottom = 8.dp).semantics {
                    liveRegion = if (isError) LiveRegionMode.Assertive else LiveRegionMode.Polite
                },
                color = content,
                style = MaterialTheme.typography.bodyMedium,
            )
            AppIconButton(R.drawable.ic_symbol_close, stringResource(R.string.close), onClose, tint = content)
        }
        if (actions.isNotEmpty()) {
            Row(Modifier.align(Alignment.End).padding(end = 12.dp, bottom = 4.dp)) {
                if (isBusy) SmallSpinner(Modifier.loadingSemantics().padding(12.dp))
                for ((label, onClick) in actions) {
                    TextAction(label, onClick, enabled = !isBusy, color = if (isError) content else colors.primary)
                }
            }
        }
    }
}

/** Offers to schedule the text for [at] again, or for another time if that's over (compose_banner.ts unscheduled_message). */
@Composable
internal fun UnscheduledNotice(at: Instant, isBusy: Boolean, onClose: () -> Unit, onSchedule: (Instant?) -> Unit) {
    val again = at.takeIf { it > currentMinute() }
    val label = if (again == null) {
        stringResource(R.string.tool_schedule)
    } else {
        val time = LocalResources.current.scheduledTime(again, LocalContentEnvironment.current.use24HourTime, inSentence = true)
        stringResource(R.string.schedule_for, time)
    }
    NoticeCard(
        R.drawable.ic_symbol_calendar_month,
        AnnotatedString(stringResource(R.string.schedule_over)),
        onClose,
        isBusy = isBusy,
        actions = listOf(label to { onSchedule(again) }),
    )
}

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
private fun FailedFiles(files: List<AttachedFile>, limit: Int, onRetry: (List<AttachedFile>) -> Unit, onClose: () -> Unit) {
    val problems = files.map { it to (it.state as UploadState.Failed).problem }
    val (first, problem) = problems.first()
    val reason = reasonFor(problem, limit)
    val name = first.label
    val text = if (files.size == 1) {
        named(stringResource(R.string.file_not_uploaded, name, reason), name)
    } else {
        AnnotatedString(pluralStringResource(R.plurals.files_not_uploaded, files.size, files.size, reason))
    }
    val again = problems.filter { it.second is UploadProblem.Request }.map { it.first }
    val retry = if (again.isEmpty()) emptyList() else listOf(stringResource(R.string.retry) to { onRetry(again) })
    NoticeCard(R.drawable.ic_symbol_error, text, onClose, isError = true, actions = retry)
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
private fun TooBigFiles(files: List<Pair<String, Long?>>, limit: Int, onClose: () -> Unit) {
    val (name, size) = files.first()
    val text = if (files.size == 1) {
        val said = size?.let { stringResource(R.string.file_too_big, name, sizeText(it), limit) }
        named(said ?: stringResource(R.string.file_too_big_unknown, name, limit), name)
    } else {
        AnnotatedString(pluralStringResource(R.plurals.files_too_big, files.size, files.size, limit))
    }
    NoticeCard(R.drawable.ic_symbol_error, text, onClose, isError = true)
}

@Composable
private fun sizeText(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

/** [text] with [name] in it in bold. */
private fun named(text: String, name: String): AnnotatedString {
    val start = text.indexOf(name)
    if (start < 0) return AnnotatedString(text)
    return AnnotatedString(text, listOf(AnnotatedString.Range(SpanStyle(fontWeight = FontWeight.Medium), start, start + name.length)))
}

/** Says that files left [text], and for a while offers to put them back. Then their uploads are over. */
internal suspend fun SnackbarHostState.offerBack(text: MessageText, removed: RemovedFiles, resources: Resources): Unit = coroutineScope {
    val files = removed.files.values
    val turn = text.turn
    var isBack = false
    try {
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
