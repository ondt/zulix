package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.IsKind
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.Search
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.model.TopicVisibility

/** What of everything unread is marked as read at once, as the web app offers it (mark_all_as_read.hbs). */
enum class UnreadPart(vararg terms: SearchTerm) {
    ALL,

    /** Topics that are muted, by themselves or by their channel. */
    MUTED(SearchTerm.Is(IsKind.MUTED)),

    /** Every topic you don't follow, muted or not, but no direct messages. */
    NOT_FOLLOWED(SearchTerm.Is(IsKind.FOLLOWED, isNegated = true), SearchTerm.Is(IsKind.DM, isNegated = true)),
    ;

    /** What the server is asked to mark. */
    internal val narrow = Narrow.Search(Search(listOf(SearchTerm.Is(IsKind.UNREAD)) + terms))
}

/** The unread messages that are known, of [part]. */
fun RealmState.unreadIn(part: UnreadPart): Set<Long> = when (part) {
    UnreadPart.ALL -> unreads.ids
    else -> unreads.byConversation.entries.filter { isIn(part, it.key) }.flatMapTo(HashSet()) { it.value }
}

/** Whether anything of [part] may be unread, as far as that's known. */
fun RealmState.mayHaveUnread(part: UnreadPart): Boolean = oldUnreadsMissing || unreads.byConversation.keys.any { isIn(part, it) }

private fun RealmState.isIn(part: UnreadPart, conversation: Conversation) = when (part) {
    UnreadPart.ALL -> true
    UnreadPart.MUTED -> conversation is Conversation.Topic && isMuted(conversation)
    UnreadPart.NOT_FOLLOWED -> conversation is Conversation.Topic && visibility(conversation) != TopicVisibility.FOLLOWED
}
