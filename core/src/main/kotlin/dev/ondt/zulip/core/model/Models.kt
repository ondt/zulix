package dev.ondt.zulip.core.model

import dev.ondt.zulip.core.content.MessageContent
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
) {
    val isRead get() = MessageFlag.READ in flags
    val isStarred get() = MessageFlag.STARRED in flags
    val isMentioned get() = flags.any { it in MessageFlag.MENTIONS }
}

data class User(
    val id: Int,
    val name: String,
    val avatarUrl: String?,
    val isBot: Boolean,
    val isActive: Boolean = true,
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
    val markReadOnScroll: MarkReadOnScroll = MarkReadOnScroll.ALWAYS,
    val demoteInactiveChannels: Int = 1,
    val showChannelFolders: Boolean = true,
)

enum class ColorScheme(val apiValue: Int) { AUTOMATIC(1), DARK(2), LIGHT(3) }

enum class MarkReadOnScroll(val apiValue: Int) { ALWAYS(1), CONVERSATIONS_ONLY(2), NEVER(3) }
