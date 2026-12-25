package dev.ondt.zulix.ui.home

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
    /** Whether what's muted is marked too. */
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
    val (muted, others) = realm.unreads.byConversation.entries.partition { realm.isMuted(it.key) }
    val count = (if (withMuted) muted + others else others).sumOf { it.value.size }
    // The server lists only the newest ones if there are very many.
    Text(pluralStringResource(if (realm.oldUnreadsMissing) R.plurals.mark_read_at_least else R.plurals.mark_read_count, count, count))
    if (muted.isNotEmpty()) Text(stringResource(if (withMuted) R.string.mark_read_muted_too else R.string.mark_read_muted_stay))
}
