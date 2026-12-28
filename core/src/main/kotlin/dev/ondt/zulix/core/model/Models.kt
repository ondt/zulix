package dev.ondt.zulix.core.model

import dev.ondt.zulix.core.content.LinkedText
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.widget.Submessage
import dev.ondt.zulix.core.widget.Widgets
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant

object MessageFlag {
    const val READ = "read"
    const val STARRED = "starred"
    const val HAS_ALERT_WORD = "has_alert_word"

    /** You weren't subscribed to its channel when it was sent. */
    const val HISTORICAL = "historical"

    /** Shown as a one-line bar, by your choice. */
    const val COLLAPSED = "collapsed"

    /** Its link previews are hidden, by your choice. */
    const val HIDE_LINK_PREVIEWS = "hide_link_previews"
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
    /** What makes it a poll or a to-do list, see [Widgets]. Most messages have none. */
    val submessages: List<Submessage> = emptyList(),
    /** It was moved to another topic or channel. Resolving its topic doesn't count. */
    val isMoved: Boolean = false,
    /** What the server made links of in its topic's name. Only filled in for the newest message of a topic in the lists. */
    val topicLinks: List<LinkedText> = emptyList(),
    /** How often its content was edited since it was loaded, for a feed to show that it changes. */
    val timesEdited: Int = 0,
) {
    val isRead get() = MessageFlag.READ in flags
    val isStarred get() = MessageFlag.STARRED in flags
    val isCollapsed get() = MessageFlag.COLLAPSED in flags
    val hidesLinkPreviews get() = MessageFlag.HIDE_LINK_PREVIEWS in flags
    val isHistorical get() = MessageFlag.HISTORICAL in flags
    val isMentioned get() = flags.any { it in MessageFlag.MENTIONS }

    /** One per emoji, in the web app's order, see [reactionGroups]. */
    val reactionGroups get() = reactions.reactionGroups()

    /** Its content was edited, or it's a poll whose question or options changed, which the web app marks the same way. */
    val showsEdited get() = isEdited || Widgets.isPollEdited(submessages)
}

@Serializable
data class User(
    val id: Int,
    val name: String,
    val avatarUrl: String?,
    val isBot: Boolean,
    val isActive: Boolean = true,
    /** As the server shows it to you, which may be a made-up address. */
    val email: String = "",
    /** The server's role: 600 for a guest, and the lower, the more they may do. */
    val role: Int = ROLE_MEMBER,
    /** Whose bot it is. Null for people, and for bots without an owner. */
    val botOwnerId: Int? = null,
    /** Null for people. */
    val botType: BotType? = null,
    /** The real address. Null if this person doesn't let you see it. */
    val deliveryEmail: String? = null,
    /** Such as "Europe/Berlin". Empty if the server doesn't know it. */
    val timeZone: String = "",
    /** In seconds. */
    val joinedAt: Long? = null,
    /** A bot of the server itself, such as Notification Bot. */
    val isSystemBot: Boolean = false,
    /** Imported from another chat, and never logged in here. */
    val isImportedStub: Boolean = false,
    /** Not only deactivated: nothing of the account is left but its messages. */
    val isDeleted: Boolean = false,
    /** What they filled in, by the ID of the [ProfileField]. */
    val profile: Map<Int, ProfileValue> = emptyMap(),
) {
    val isGuest get() = role == ROLE_GUEST

    /** A moderator, or an administrator or owner, who may do all a moderator may. */
    val isModerator get() = role <= ROLE_MODERATOR

    /** An administrator or owner. */
    val isAdministrator get() = role <= ROLE_ADMINISTRATOR

    /**
     * A stand-in the server sends for someone you can't see, as a guest who may only see some
     * people (zerver/lib/users.py get_data_for_inaccessible_user): the web app shows what the
     * message says for them.
     */
    val isInaccessible get() = name == UNKNOWN && email.startsWith("user$id@")

    companion object {
        private const val UNKNOWN = "Unknown user"

        /** The same stand-in for someone you can't see any more. The address is made up. */
        fun inaccessible(id: Int) = User(id, UNKNOWN, avatarUrl = null, isBot = false, email = "user$id@unknown.invalid")

        const val ROLE_OWNER = 100
        const val ROLE_ADMINISTRATOR = 200
        const val ROLE_MODERATOR = 300
        const val ROLE_MEMBER = 400
        const val ROLE_GUEST = 600
    }
}

@Serializable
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
    /**
     * Whether subscribers can read messages sent before they joined. When false (a private
     * channel with protected history), you can only ever read what you received.
     */
    val historyPublicToSubscribers: Boolean = true,
    val topicsPolicy: TopicsPolicy = TopicsPolicy.INHERIT,
    val rules: ChannelRules = ChannelRules(),
    /** [description] as HTML, as in messages. Null if the server didn't send it. */
    val renderedDescription: String? = null,
    /** Null for a channel that nobody is known to have made. */
    val creatorId: Int? = null,
    /** In seconds since 1970. */
    val createdAt: Long? = null,
    /** Kept in step with events, so it may be slightly off, as in the web app. */
    val subscriberCount: Int? = null,
    /** How many messages it gets in a week on average, as of register. Null for a new channel. */
    val weeklyTraffic: Int? = null,
    /** What's set for this channel alone, unlike for the others. */
    val notifications: Map<ChannelNotification, Boolean> = emptyMap(),
    /** Subscribed to since the last full download, so it doesn't count as inactive, as in the web app until it's reloaded. */
    val isNewlySubscribed: Boolean = false,
) {
    /** Whether the channel has no topics, only the general chat. The organization's own policy is never that. */
    val isGeneralChatOnly get() = topicsPolicy == TopicsPolicy.ONLY_EMPTY

    /** Without it, the channel is inactive (stream_list_sort.ts has_recent_activity). */
    val hasRecentActivity get() = isRecentlyActive || isNewlySubscribed
}

@Serializable
data class ChannelFolder(
    val id: Int,
    val name: String,
    val order: Int,
    val isArchived: Boolean,
    val description: String = "",
    /** The [description] as HTML. */
    val renderedDescription: String = "",
)

enum class TopicVisibility(val apiValue: Int) {
    INHERIT(0),
    MUTED(1),
    UNMUTED(2),
    FOLLOWED(3),
    ;

    companion object {
        fun of(apiValue: Int) = entries.find { it.apiValue == apiValue } ?: INHERIT
    }
}

/** The subset of account settings this app honors. */
@Serializable
data class UserSettings(
    val colorScheme: ColorScheme = ColorScheme.AUTOMATIC,
    val use24HourTime: Boolean? = null,
    val homeView: String = "inbox",
    /**
     * The account's web_mark_read_on_scroll_policy, for "Same as desktop". Never
     * [MarkReadOnScroll.SAME_AS_DESKTOP]. Zulix only reads it.
     */
    val desktopMarkReadOnScroll: MarkReadOnScroll = MarkReadOnScroll.ofDesktop(null),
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
    /** "always", "on_hover" or "never": when moving images in messages move (web_animate_image_previews). */
    val animateImagePreviews: String = "on_hover",
    /** Whether a message sent from elsewhere opens its conversation (web_navigate_to_sent_message). */
    val goesToSentMessage: Boolean = true,
    /** Whether others see that you're typing a direct message (send_private_typing_notifications). */
    val sendsTypingInDirect: Boolean = true,
    /** Whether others see that you're typing a message to a channel (send_stream_typing_notifications). */
    val sendsTypingInChannels: Boolean = true,
    /** The language the account has Zulip in, such as "en" or "pt-br". */
    val language: String = "en",
    /** What the server has for each of the [AccountSettings] it knows. */
    val values: Map<String, JsonPrimitive> = emptyMap(),
) {
    /** Null if the server has no such setting. */
    operator fun <T : Any> get(setting: AccountSetting<T>): T? = values[setting.name]?.let(setting.read)
}

enum class ColorScheme(val apiValue: Int) { AUTOMATIC(1), DARK(2), LIGHT(3) }

/**
 * Whether a message counts as read once it has been on screen, which the web app calls
 * "Automatically mark messages as read". Zulix keeps its own choice on the phone, for each
 * account, and never changes the account's web_mark_read_on_scroll_policy: [SAME_AS_DESKTOP]
 * only reads it. Marking read on purpose, like "Mark all messages as read", works whatever this is.
 */
enum class MarkReadOnScroll {
    /** In every feed, mixed ones too. */
    ALWAYS,

    /** Only in a conversation view: one topic, or one direct message conversation (group ones too). */
    CONVERSATIONS_ONLY,

    NEVER,

    /**
     * Whatever the account's web_mark_read_on_scroll_policy says, which the web app and the
     * desktop app follow. It changes as soon as the account's setting does.
     */
    SAME_AS_DESKTOP,
    ;

    /**
     * Whether messages seen in a feed of [narrow] become read. [desktop] is the account's own
     * setting, from [UserSettings.desktopMarkReadOnScroll], and only matters for [SAME_AS_DESKTOP].
     */
    fun marksSeen(narrow: Narrow, desktop: MarkReadOnScroll): Boolean = when (this) {
        ALWAYS -> narrow !is Narrow.Search || narrow.search.marksRead
        CONVERSATIONS_ONLY -> narrow.isConversation
        NEVER -> false
        SAME_AS_DESKTOP -> desktop.marksSeen(narrow, desktop = ALWAYS)
    }

    /** How the choice is kept on the phone. Never rename these: 0.12.0 kept the first three. */
    val stored: String get() = name

    companion object {
        val DEFAULT = CONVERSATIONS_ONLY

        /** A choice kept by [stored], or null for nothing kept or something this version doesn't know. */
        fun fromStored(saved: String?): MarkReadOnScroll? = entries.find { it.name == saved }

        /**
         * The account's web_mark_read_on_scroll_policy: 1 Always, 2 Only in conversation views,
         * 3 Never. Never [SAME_AS_DESKTOP]. A value this version doesn't know, or none at all,
         * counts as Always, the server's default, as an older client would also see it.
         */
        fun ofDesktop(apiValue: Int?): MarkReadOnScroll = when (apiValue) {
            2 -> CONVERSATIONS_ONLY
            3 -> NEVER
            else -> ALWAYS
        }
    }
}
