package dev.ondt.zulix.ui.home

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.UnreadPart
import dev.ondt.zulix.core.session.mayHaveUnread
import dev.ondt.zulix.core.session.unreadIn
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog

/** Whether [narrow], the combined feed or that of all direct messages, has anything unread, as far as that's known. */
internal fun RealmState.mayHaveUnread(narrow: Narrow) = oldUnreadsMissing ||
    unreads.byConversation.keys.any { !isMuted(it) && (narrow == Narrow.CombinedFeed || it is Conversation.Direct) }

/** What asks before [this] is marked read. */
internal val UnreadPart.question get() = when (this) {
    UnreadPart.ALL -> Question.MARK_ALL_READ
    UnreadPart.MUTED -> Question.MARK_MUTED_READ
    UnreadPart.NOT_FOLLOWED -> Question.MARK_NOT_FOLLOWED_READ
}

/** In menus that mark everything read, for less than that, as the web app's choices. They stay without anything to mark, disabled. */
@Composable
internal fun partsToRead(realm: RealmState?, onAsk: (UnreadPart) -> Unit): List<MenuAction> =
    listOf(UnreadPart.MUTED to R.string.mark_muted_read, UnreadPart.NOT_FOLLOWED to R.string.mark_not_followed_read).map { (part, label) ->
        val hasUnread = remember(realm?.unreads, realm?.topicVisibility, realm?.channels) {
            realm?.mayHaveUnread(part) == true
        }
        MenuAction(stringResource(label), R.drawable.ic_symbol_mark_chat_read, hasUnread) { onAsk(part) }
    }

/** Asks before many conversations are marked read at once, with how much that is, as in the web app. */
@Composable
internal fun MarkAllReadDialog(
    realm: RealmState,
    /**
     * [Question.MARK_ALL_READ] for everything, also what the Inbox doesn't show, such as muted topics, or that of an
     * [UnreadPart]. Otherwise the one of the feed that is marked.
     */
    question: Question,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) = QuestionDialog(
    question,
    stringResource(
        when (question) {
            Question.MARK_DIRECT_MESSAGES_READ -> R.string.mark_read_title_direct
            Question.MARK_MUTED_READ -> R.string.mark_read_title_muted
            Question.MARK_NOT_FOLLOWED_READ -> R.string.mark_read_title_not_followed
            else -> R.string.mark_read_title
        },
    ),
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
        when (question) {
            Question.MARK_ALL_READ -> all to all - realm.inbox().unread
            Question.MARK_MUTED_READ -> realm.unreadIn(UnreadPart.MUTED).size to 0
            Question.MARK_NOT_FOLLOWED_READ -> realm.unreadIn(UnreadPart.NOT_FOLLOWED).size.let { it to all - it }
            Question.MARK_DIRECT_MESSAGES_READ -> others.filter { it.key is Conversation.Direct }.sumOf { it.value.size } to 0
            else -> shown to all - shown
        }
    }
    // The server lists only the newest ones if there are very many.
    Text(pluralStringResource(if (realm.oldUnreadsMissing) R.plurals.mark_read_at_least else R.plurals.mark_read_count, count, count))
    if (left > 0) {
        Text(
            when (question) {
                Question.MARK_ALL_READ -> pluralStringResource(R.plurals.mark_read_hidden, left, left)
                Question.MARK_NOT_FOLLOWED_READ -> stringResource(R.string.mark_read_followed_stay)
                else -> stringResource(R.string.mark_read_muted_stay)
            },
        )
    }
}
