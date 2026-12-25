package dev.ondt.zulix.ui.home

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog

/** Asks before everything is marked read, with how much that is, as in the web app. */
@Composable
internal fun MarkAllReadDialog(
    realm: RealmState,
    /** Marks everything, also what the Inbox doesn't show, such as muted topics. Otherwise what the Combined feed has. */
    withMuted: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) = QuestionDialog(
    if (withMuted) Question.MARK_ALL_READ else Question.MARK_COMBINED_FEED_READ,
    stringResource(R.string.mark_read_title),
    stringResource(R.string.mark_read_confirm),
    onConfirm,
    onDismiss,
) {
    // As it was on opening, as what's read elsewhere meanwhile would change the text while it's read.
    val (count, left) = remember {
        val (muted, others) = realm.unreads.byConversation.entries.partition { realm.isMuted(it.key) }
        val shown = others.sumOf { it.value.size }
        val all = shown + muted.sumOf { it.value.size }
        // Archived channels and ones you left aren't in the Inbox either.
        if (withMuted) all to all - realm.inbox().unread else shown to all - shown
    }
    // The server lists only the newest ones if there are very many.
    Text(pluralStringResource(if (realm.oldUnreadsMissing) R.plurals.mark_read_at_least else R.plurals.mark_read_count, count, count))
    if (left > 0) {
        Text(if (withMuted) pluralStringResource(R.plurals.mark_read_hidden, left, left) else stringResource(R.string.mark_read_muted_stay))
    }
}
