package dev.ondt.zulix.core.api

import dev.ondt.zulix.core.content.CodePlayground
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.ChannelFolder
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.CustomEmoji
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Reaction
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.model.UserStatus
import dev.ondt.zulix.core.widget.Submessage
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant

@Serializable
data class ServerSettings(
    @SerialName("zulip_version") val zulipVersion: String,
    @SerialName("zulip_feature_level") val featureLevel: Int = 0,
    @SerialName("realm_url") val realmUrl: String,
    @SerialName("realm_name") val realmName: String = "",
    @SerialName("realm_icon") val realmIcon: String? = null,
    @SerialName("email_auth_enabled") val emailAuthEnabled: Boolean = false,
    @SerialName("require_email_format_usernames") val requireEmailFormatUsernames: Boolean = true,
    @SerialName("external_authentication_methods") val externalMethods: List<ExternalAuthMethod> = emptyList(),
)

@Serializable
data class ExternalAuthMethod(
    val name: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("display_icon") val displayIcon: String? = null,
    @SerialName("login_url") val loginUrl: String,
)

@Serializable
data class FetchApiKeyResult(@SerialName("api_key") val apiKey: String, val email: String, @SerialName("user_id") val userId: Int)

@Serializable
data class OwnUser(
    @SerialName("user_id") val userId: Int,
    val email: String,
    /** The real address. [email] can be a made-up one when addresses are hidden. */
    @SerialName("delivery_email") val deliveryEmail: String? = null,
)

@Serializable
data class InitialSnapshot(
    @SerialName("queue_id") val queueId: String,
    @SerialName("last_event_id") val lastEventId: Long,
    /** How long the server keeps the queue while nobody asks for its events. Since feature level 481. */
    @SerialName("idle_queue_timeout_secs") val idleQueueTimeoutSeconds: Int? = null,
    @SerialName("zulip_feature_level") val featureLevel: Int = 0,
    @SerialName("event_queue_longpoll_timeout_seconds") val longPollTimeoutSeconds: Int = 90,
    @SerialName("user_id") val userId: Int,
    @SerialName("realm_icon_url") val realmIconUrl: String? = null,
    @SerialName("realm_empty_topic_display_name") val emptyTopicName: String = "general chat",
    @SerialName("realm_mandatory_topics") val mandatoryTopics: Boolean = false,
    /** How tall previews are, in percent of the web app's 10em. Since feature level 469. */
    @SerialName("realm_media_preview_size") val mediaPreviewSize: Int = 100,
    @SerialName("max_message_length") val maxMessageLength: Int = 10_000,
    @SerialName("max_topic_length") val maxTopicLength: Int = 60,
    @SerialName("realm_users") val users: List<ApiUser> = emptyList(),
    @SerialName("realm_non_active_users") val nonActiveUsers: List<ApiUser> = emptyList(),
    @SerialName("cross_realm_bots") val crossRealmBots: List<ApiUser> = emptyList(),
    /** By user ID, as a string: only users who set a status, or turned presence off. */
    @SerialName("user_status") val userStatus: Map<String, ApiUserStatus> = emptyMap(),
    val subscriptions: List<ApiSubscription> = emptyList(),
    /** Channels you left, and those you can see but never joined: only their names and kinds matter here. */
    val unsubscribed: List<ApiSubscription> = emptyList(),
    @SerialName("never_subscribed") val neverSubscribed: List<ApiSubscription> = emptyList(),
    @SerialName("channel_folders") val channelFolders: List<ApiChannelFolder> = emptyList(),
    /** Deactivated ones too, as Zulix asks for them. */
    @SerialName("realm_user_groups") val userGroups: List<ApiUserGroup> = emptyList(),
    @SerialName("user_topics") val userTopics: List<ApiUserTopic> = emptyList(),
    @SerialName("muted_users") val mutedUsers: List<ApiMutedUser> = emptyList(),
    @SerialName("unread_msgs") val unread: ApiUnread = ApiUnread(),
    @SerialName("recent_private_conversations") val recentDirect: List<ApiRecentDirect> = emptyList(),
    /** Every message you starred, however old. */
    @SerialName("starred_messages") val starredMessages: List<Long> = emptyList(),
    @SerialName("user_settings") val userSettings: JsonObject = JsonObject(emptyMap()),
    @SerialName("realm_emoji") val customEmoji: Map<String, ApiCustomEmoji> = emptyMap(),
    /** Where to get the names of all standard emoji. */
    @SerialName("server_emoji_data_url") val emojiDataUrl: String = "",
    @SerialName("realm_presence_disabled") val isPresenceOff: Boolean = false,
    @SerialName("server_presence_ping_interval_seconds") val presenceIntervalSeconds: Int = 60,
    @SerialName("server_presence_offline_threshold_seconds") val presenceOfflineAfterSeconds: Int = 200,
    /** Whether names of guests get "(guest)" after them. The server's default is on. */
    @SerialName("realm_enable_guest_user_indicator") val guestIndicator: Boolean = true,
    /** Your alert words, as you wrote them. */
    @SerialName("alert_words") val alertWords: List<String> = emptyList(),
    /** The organization's code playgrounds. */
    @SerialName("realm_playgrounds") val playgrounds: List<ApiRealmPlayground> = emptyList(),
)

@Serializable
data class ApiRealmPlayground(
    val id: Int,
    val name: String,
    @SerialName("pygments_language") val pygmentsLanguage: String,
    @SerialName("url_template") val urlTemplate: String,
) {
    fun toCodePlayground() = CodePlayground(id, name, pygmentsLanguage, urlTemplate)
}

@Serializable
data class ApiCustomEmoji(
    val id: String,
    val name: String,
    @SerialName("source_url") val sourceUrl: String,
    val deactivated: Boolean = false,
) {
    fun toCustomEmoji() = CustomEmoji(id, name, sourceUrl, !deactivated)
}

@Serializable
data class ApiReaction(
    @SerialName("emoji_name") val name: String,
    @SerialName("emoji_code") val code: String,
    @SerialName("reaction_type") val type: String,
    @SerialName("user_id") val userId: Int,
) {
    fun toReaction() = Reaction(Emoji(type, code, name), userId)
}

@Serializable
data class ApiUser(
    @SerialName("user_id") val id: Int,
    @SerialName("full_name") val fullName: String,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    @SerialName("is_bot") val isBot: Boolean = false,
    @SerialName("is_active") val isActive: Boolean = true,
    val email: String = "",
    val role: Int = User.ROLE_MEMBER,
) {
    fun toUser(isActive: Boolean = this.isActive) = User(id, fullName, avatarUrl, isBot, isActive, email, role)
}

/** A user's status (https://zulip.com/api/get-user-status). Each field is there only when set. */
@Serializable
data class ApiUserStatus(
    val away: Boolean = false,
    @SerialName("status_text") val statusText: String = "",
    @SerialName("emoji_name") val emojiName: String? = null,
    @SerialName("emoji_code") val emojiCode: String? = null,
    @SerialName("reaction_type") val reactionType: String? = null,
) {
    fun toUserStatus() = UserStatus(statusText, UserStatus.of(emojiName, emojiCode, reactionType), away)
}

@Serializable
data class ApiSubscription(
    @SerialName("stream_id") val id: Int,
    val name: String,
    val description: String = "",
    val color: String = "#c2c2c2",
    @SerialName("invite_only") val inviteOnly: Boolean = false,
    @SerialName("is_web_public") val isWebPublic: Boolean = false,
    @SerialName("is_muted") val isMuted: Boolean = false,
    @SerialName("pin_to_top") val pinToTop: Boolean = false,
    @SerialName("is_archived") val isArchived: Boolean = false,
    @SerialName("is_recently_active") val isRecentlyActive: Boolean = true,
    @SerialName("folder_id") val folderId: Int? = null,
    /**
     * Whether subscribers can read what was sent before they joined. Always true for public channels.
     * Missing would be an old server; true is the careful guess, since then history before you
     * joined may exist that you never received.
     */
    @SerialName("history_public_to_subscribers") val historyPublicToSubscribers: Boolean = true,
    /**
     * "inherit", "allow_empty_topic", "disable_empty_topic" or "empty_topic_only". Since feature
     * level 392. The organization's own policy is never "empty_topic_only", so "inherit" never means it.
     */
    @SerialName("topics_policy") val topicsPolicy: String = "inherit",
) {
    fun toChannel() = Channel(
        id, name, description, color, inviteOnly, isWebPublic, isMuted,
        pinToTop, isArchived, isRecentlyActive, folderId, historyPublicToSubscribers,
        isGeneralChatOnly = topicsPolicy == GENERAL_CHAT_ONLY,
    )

    companion object {
        const val GENERAL_CHAT_ONLY = "empty_topic_only"
    }
}

@Serializable
data class ApiChannelFolder(
    val id: Int,
    val name: String,
    val order: Int = 0,
    @SerialName("is_archived") val isArchived: Boolean = false,
) {
    fun toFolder() = ChannelFolder(id, name, order, isArchived)
}

/** A user group (https://zulip.com/api/get-user-groups), with only what Zulix uses. */
@Serializable
data class ApiUserGroup(
    val id: Int,
    val name: String = "",
    val members: List<Int> = emptyList(),
    @SerialName("direct_subgroup_ids") val directSubgroupIds: List<Int> = emptyList(),
    val deactivated: Boolean = false,
    @SerialName("is_system_group") val isSystemGroup: Boolean = false,
) {
    fun toUserGroup() = UserGroup(id, name, members.toSet(), directSubgroupIds.toSet(), deactivated, isSystemGroup)
}

@Serializable
data class ApiUserTopic(
    @SerialName("stream_id") val channelId: Int,
    @SerialName("topic_name") val topic: String,
    @SerialName("visibility_policy") val visibilityPolicy: Int,
)

@Serializable
data class ApiMutedUser(val id: Int)

@Serializable
data class ApiRecentDirect(@SerialName("user_ids") val userIds: List<Int>, @SerialName("max_message_id") val maxMessageId: Long)

@Serializable
data class ApiUnread(
    val pms: List<Dm> = emptyList(),
    val streams: List<Topic> = emptyList(),
    val huddles: List<GroupDm> = emptyList(),
    val mentions: List<Long> = emptyList(),
    /**
     * Whether the server left out older unread messages because there are more than it lists
     * (50000). Then only messages at or above the lowest listed ID are known to be read or not.
     */
    @SerialName("old_unreads_missing") val oldUnreadsMissing: Boolean = false,
) {
    @Serializable
    data class Dm(@SerialName("other_user_id") val otherUserId: Int, @SerialName("unread_message_ids") val ids: List<Long>)

    @Serializable
    data class Topic(@SerialName("stream_id") val channelId: Int, val topic: String, @SerialName("unread_message_ids") val ids: List<Long>)

    @Serializable
    data class GroupDm(@SerialName("user_ids_string") val userIds: String, @SerialName("unread_message_ids") val ids: List<Long>)
}

@Serializable
data class ApiMessage(
    val id: Long,
    val type: String,
    @SerialName("stream_id") val channelId: Int? = null,
    val subject: String = "",
    @SerialName("display_recipient") val displayRecipient: JsonElement,
    @SerialName("sender_id") val senderId: Int,
    @SerialName("sender_full_name") val senderFullName: String,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val content: String,
    val timestamp: Long,
    val flags: List<String> = emptyList(),
    @SerialName("is_me_message") val isMeMessage: Boolean = false,
    @SerialName("last_edit_timestamp") val lastEditTimestamp: Long? = null,
    /** When it was last moved to another topic or channel, resolving aside. Since feature level 365. */
    @SerialName("last_moved_timestamp") val lastMovedTimestamp: Long? = null,
    val reactions: List<ApiReaction> = emptyList(),
    /** Polls and to-do lists, as the server sends them. */
    val submessages: JsonArray = JsonArray(emptyList()),
    /** Links the organization's linkifiers found in the topic. */
    @SerialName("topic_links") val topicLinks: JsonArray = JsonArray(emptyList()),
) {
    fun conversation(selfUserId: Int): Conversation = if (type == "stream") {
        Conversation.Topic(requireNotNull(channelId), subject)
    } else {
        val ids = (displayRecipient as JsonArray).map { it.jsonObject.getValue("id").jsonPrimitive.int }
        Conversation.Direct.of(ids, selfUserId)
    }

    fun toMessage(selfUserId: Int, flags: Collection<String> = this.flags) = Message(
        id = id,
        conversation = conversation(selfUserId),
        senderId = senderId,
        senderName = senderFullName,
        senderAvatarUrl = avatarUrl,
        html = content,
        content = parseMessageContent(content),
        sentAt = Instant.ofEpochSecond(timestamp),
        flags = flags.toSet(),
        isMeMessage = isMeMessage,
        isEdited = lastEditTimestamp != null,
        reactions = reactions.map { it.toReaction() },
        submessages = Submessage.listOf(submessages),
    )
}

@Serializable
data class MessagesResult(
    val messages: List<ApiMessage>,
    val anchor: Long? = null,
    @SerialName("found_oldest") val foundOldest: Boolean = false,
    @SerialName("found_newest") val foundNewest: Boolean = false,
)

@Serializable
data class ApiTopic(val name: String, @SerialName("max_id") val maxId: Long)

@Serializable
data class PresenceResult(
    /** By [ApiUser.email]. */
    val presences: Map<String, ApiPresence> = emptyMap(),
    @SerialName("server_timestamp") val serverTimestamp: Double,
)

@Serializable
data class ApiPresence(@SerialName("aggregated") val latest: Latest) {
    /** When the person was last active, or last connected if they're idle. */
    @Serializable
    data class Latest(val status: String, val timestamp: Long)

    companion object {
        const val ACTIVE = "active"
    }
}

/** The server's view of this device's push registration. */
@Serializable
data class PushDeviceStatus(
    @SerialName("push_token_id") val tokenId: String? = null,
    @SerialName("pending_push_token_id") val pendingTokenId: String? = null,
    @SerialName("push_registration_error_code") val errorCode: String? = null,
    @SerialName("push_token_last_updated_timestamp") val lastUpdated: Long? = null,
)
