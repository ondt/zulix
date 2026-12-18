package dev.ondt.zulix.core.model

import dev.ondt.zulix.core.content.MessageContent
import java.time.Instant

object MessageFlag {
    const val READ = "read"
    const val STARRED = "starred"
    val MENTIONS = setOf("mentioned", "stream_wildcard_mentioned", "topic_wildcard_mentioned", "wildcard_mentioned")
}

data class Message(
    val id: Long,
    val conversation: Conversation,
    val senderId: Int,
    val senderName: String,
    val senderAvatarUrl: String?,
    val html: String,
    val content: MessageContent,
    val sentAt: Instant,
    val flags: Set<String>,
    val isMeMessage: Boolean,
    val isEdited: Boolean,
    /** In the order people reacted. */
    val reactions: List<Reaction> = emptyList(),
) {
    val isRead get() = MessageFlag.READ in flags
    val isStarred get() = MessageFlag.STARRED in flags
    val isMentioned get() = flags.any { it in MessageFlag.MENTIONS }
    val reactionGroups get() = reactions.groupBy({ it.emoji }, { it.userId }).map { ReactionGroup(it.key, it.value) }
}

data class User(
    val id: Int,
    val name: String,
    val avatarUrl: String?,
    val isBot: Boolean,
    val isActive: Boolean = true,
    /** As the server shows it to you, which may be a made-up address. */
    val email: String = "",
)

data class Channel(
    val id: Int,
    val name: String,
    val description: String,
    val color: String,
    val isPrivate: Boolean,
    val isWebPublic: Boolean,
    val isMuted: Boolean,
    val isPinned: Boolean,
    val isArchived: Boolean,
    val isRecentlyActive: Boolean,
    val folderId: Int?,
)

data class ChannelFolder(val id: Int, val name: String, val order: Int, val isArchived: Boolean)

enum class TopicVisibility(val apiValue: Int) {
    INHERIT(0), MUTED(1), UNMUTED(2), FOLLOWED(3);

    companion object {
        fun of(apiValue: Int) = entries.find { it.apiValue == apiValue } ?: INHERIT
    }
}

/** The subset of account settings this app honors. */
data class UserSettings(
    val colorScheme: ColorScheme = ColorScheme.AUTOMATIC,
    val use24HourTime: Boolean? = null,
    val homeView: String = "inbox",
    val demoteInactiveChannels: Int = 1,
    val showChannelFolders: Boolean = true,
    /** Names instead of a count next to a reaction, while there are only a few. */
    val showReactionNames: Boolean = true,
    /** Whether others can see when you're active. Off is what the web app calls invisible mode. */
    val isPresenceShared: Boolean = true,
    /**
     * The web app's "Send mobile notifications even if I'm online". While off, the server
     * holds back pushes from you for a few minutes after the app last said you were active.
     */
    val pushesWhileOnline: Boolean = true,
    /** The key of the [Emojiset] you draw standard emoji with. */
    val emojiset: String = Emojiset.GOOGLE,
    /** The sets this server offers, in the order its web app lists them. */
    val emojisetChoices: List<Emojiset> = emptyList(),
)

enum class ColorScheme(val apiValue: Int) { AUTOMATIC(1), DARK(2), LIGHT(3) }

/**
 * Whether a message counts as read once it has been on screen, which the web app calls
 * "Automatically mark messages as read". Zulix keeps its own choice on the phone, for each
 * account, and leaves the account's web_mark_read_on_scroll_policy alone. Marking read on
 * purpose, like "Mark all messages as read", works whatever this is.
 */
enum class MarkReadOnScroll {
    /** In every feed, mixed ones too. */
    ALWAYS,

    /** Only in a conversation view: one topic, or one direct message conversation (group ones too). */
    CONVERSATIONS_ONLY,

    NEVER;

    /** Whether messages seen in a feed of [narrow] become read. */
    fun marksSeen(narrow: Narrow): Boolean = when (this) {
        ALWAYS -> true
        CONVERSATIONS_ONLY -> narrow.isConversation
        NEVER -> false
    }

    companion object {
        val DEFAULT = CONVERSATIONS_ONLY
    }
}
