package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.TopicVisibility

/**
 * The Inbox's filter menu, as the web app has it (views_util.ts FILTERS and
 * filters_dropdown_options), in its order. [key] is the web app's name for each, which it keeps
 * in the browser's local storage under "inbox-filters" (inbox_ui.ts), not on the server.
 */
enum class InboxFilter(val key: String) {
    /** "Followed topics": only topics you follow. */
    FOLLOWED("followed_topics"),

    /** "Standard view": all unmuted topics. The default. */
    STANDARD("unmuted_topics"),

    /** "All topics": includes muted channels and topics. */
    ALL("all_topics"),
    ;

    companion object {
        val DEFAULT = STANDARD

        /** Anything unknown or missing is the default, as the web app resets an invalid saved choice. */
        fun of(key: String?): InboxFilter = entries.find { it.key == key } ?: DEFAULT
    }
}

/**
 * Whether the Inbox lists [topic] under [filter]: the web app's filter_should_hide_stream_row
 * (inbox_ui.ts), without its search. A channel you aren't subscribed to never shows, nor does
 * an archived one, which the web app leaves out of its unread counts. Direct conversations
 * show under every filter, as in the web app.
 */
fun RealmState.inboxShows(topic: Conversation.Topic, filter: InboxFilter): Boolean {
    val channel = channels[topic.channelId] ?: return false
    if (channel.isArchived) return false
    return when (filter) {
        InboxFilter.FOLLOWED -> visibility(topic) == TopicVisibility.FOLLOWED

        // Hidden when the topic is muted, or its channel is and the topic isn't unmuted or
        // followed: exactly when isMuted says so.
        InboxFilter.STANDARD -> !isMuted(topic)

        InboxFilter.ALL -> true
    }
}

/**
 * The unread conversations the Inbox lists under [filter], newest first. A conversation with
 * only muted people is left out under every filter: the server marks their messages as read.
 */
fun RealmState.inboxConversations(filter: InboxFilter): List<Conversation> =
    // Each conversation's newest unread is worked out once, not at every comparison of the sort.
    unreads.byConversation.entries.map { it.key to it.value.max() }.sortedByDescending { it.second }.map { it.first }.filter {
        when (it) {
            is Conversation.Topic -> inboxShows(it, filter)
            is Conversation.Direct -> !isMuted(it)
        }
    }
