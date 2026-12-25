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
}

/**
 * What the Inbox is narrowed down to or shows besides the standard view. Each is a switch of its own, so
 * any of them can be on together. [mentions] isn't in the web app: only conversations with an unread mention
 * of you, direct ones too.
 */
data class InboxView(val mentions: Boolean = false, val followed: Boolean = false, val showsMuted: Boolean = false) {
    /** A topic you follow is never muted, so with both on [followed] decides. */
    val filter: InboxFilter
        get() = when {
            followed -> InboxFilter.FOLLOWED
            showsMuted -> InboxFilter.ALL
            else -> InboxFilter.STANDARD
        }

    /** Whether a filter narrows it down. [showsMuted] says what the list is. */
    val isNarrowed get() = mentions || followed

    /** As it's saved: what's on, topics under the web app's names. */
    val key: String
        get() = listOfNotNull(
            MENTIONS.takeIf { mentions },
            InboxFilter.FOLLOWED.key.takeIf { followed },
            InboxFilter.ALL.key.takeIf { showsMuted },
        ).joinToString(",")

    companion object {
        private const val MENTIONS = "mentions"

        /** Anything unknown is ignored, as the web app resets an invalid saved choice. Reads a single [InboxFilter.key] too. */
        fun of(key: String?): InboxView = key.orEmpty().split(",").let {
            InboxView(MENTIONS in it, InboxFilter.FOLLOWED.key in it, InboxFilter.ALL.key in it)
        }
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
    unreads.newest.entries.sortedByDescending { it.value }.map { it.key }.filter {
        when (it) {
            is Conversation.Topic -> inboxShows(it, filter)
            is Conversation.Direct -> !isMuted(it)
        }
    }

/** The same under [view], which may leave only the conversations with a mention of you. */
fun RealmState.inboxConversations(view: InboxView): List<Conversation> =
    inboxConversations(view.filter).let { all -> if (view.mentions) all.filter(unreads::hasMention) else all }

/** Whether muted topics have anything unread that [InboxFilter.STANDARD] leaves out. */
val RealmState.hasMutedUnread: Boolean
    get() = unreads.newest.keys.any { it is Conversation.Topic && inboxShows(it, InboxFilter.ALL) && !inboxShows(it, InboxFilter.STANDARD) }
