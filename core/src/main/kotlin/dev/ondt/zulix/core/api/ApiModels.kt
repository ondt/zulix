package dev.ondt.zulix.core.api

import dev.ondt.zulix.core.content.CodePlayground
import dev.ondt.zulix.core.content.Linkifier
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.model.AccountRules
import dev.ondt.zulix.core.model.BotRules
import dev.ondt.zulix.core.model.BotType
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.ChannelFolder
import dev.ondt.zulix.core.model.ChannelNotification
import dev.ondt.zulix.core.model.ChannelRules
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.CustomEmoji
import dev.ondt.zulix.core.model.EditHistoryVisibility
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.GifProvider
import dev.ondt.zulix.core.model.GifSettings
import dev.ondt.zulix.core.model.GroupRules
import dev.ondt.zulix.core.model.GroupSetting
import dev.ondt.zulix.core.model.GroupsRules
import dev.ondt.zulix.core.model.Invitation
import dev.ondt.zulix.core.model.InviteRules
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.MessageRules
import dev.ondt.zulix.core.model.NewChannelRules
import dev.ondt.zulix.core.model.ProfileValue
import dev.ondt.zulix.core.model.Reaction
import dev.ondt.zulix.core.model.Reminder
import dev.ondt.zulix.core.model.ReportType
import dev.ondt.zulix.core.model.ScheduledMessage
import dev.ondt.zulix.core.model.Snippet
import dev.ondt.zulix.core.model.TopicsPolicy
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.model.UserStatus
import dev.ondt.zulix.core.model.profileField
import dev.ondt.zulix.core.widget.Submessage
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import kotlin.time.Duration.Companion.seconds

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
    @SerialName("zulip_version") val version: String = "",
    /** The release that a changed version was made from, or the same as [version]. */
    @SerialName("zulip_merge_base") val mergeBase: String = "",
    /** Whether the server is so old that people are to be told, which depends on their role too. */
    @SerialName("server_needs_upgrade") val needsUpgrade: Boolean = false,
    @SerialName("event_queue_longpoll_timeout_seconds") val longPollTimeoutSeconds: Int = 90,
    @SerialName("user_id") val userId: Int,
    @SerialName("realm_icon_url") val realmIconUrl: String? = null,
    @SerialName("realm_name") val realmName: String = "",
    @SerialName("realm_empty_topic_display_name") val emptyTopicName: String = "general chat",
    @SerialName("realm_mandatory_topics") val mandatoryTopics: Boolean = false,
    /** How tall previews are, in percent of the web app's 10em. Since feature level 469. */
    @SerialName("realm_media_preview_size") val mediaPreviewSize: Int = 100,
    @SerialName("max_message_length") val maxMessageLength: Int = 10_000,
    @SerialName("max_topic_length") val maxTopicLength: Int = 60,
    /** How big an uploaded file can be, in MiB. With 0 nothing can be uploaded. */
    @SerialName("max_file_upload_size_mib") val maxUploadSize: Int = 25,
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
    @SerialName("server_typing_started_wait_period_milliseconds") val typingRepeatMilliseconds: Long = 30_000,
    @SerialName("server_typing_stopped_wait_period_milliseconds") val typingStopMilliseconds: Long = 12_000,
    @SerialName("server_typing_started_expiry_period_milliseconds") val typingExpiryMilliseconds: Long = 45_000,
    /** Whether names of guests get "(guest)" after them. The server's default is on. */
    @SerialName("realm_enable_guest_user_indicator") val guestIndicator: Boolean = true,
    /** Your alert words, as you wrote them. */
    @SerialName("alert_words") val alertWords: List<String> = emptyList(),
    /** Words too common for the server to search for. */
    @SerialName("stop_words") val stopWords: List<String> = emptyList(),
    /** The organization's code playgrounds. */
    @SerialName("realm_playgrounds") val playgrounds: List<ApiRealmPlayground> = emptyList(),
    /** What the organization makes links of, such as "#123". */
    @SerialName("realm_linkifiers") val linkifiers: List<ApiLinkifier> = emptyList(),
    /** Whether to say so when a direct message goes to a guest. */
    @SerialName("realm_enable_guest_user_dm_warning") val guestWarning: Boolean = true,
    /** The explanations you haven't seen yet, in any Zulip app. */
    @SerialName("onboarding_steps") val onboardingSteps: List<ApiOnboardingStep> = emptyList(),
    /** What a code block without a language is in. Null and empty are none. */
    @SerialName("realm_default_code_block_language") val defaultCodeLanguage: String? = null,
    /** Your reminders that weren't sent yet. */
    val reminders: List<ApiReminder> = emptyList(),
    /** Your messages for later. */
    @SerialName("scheduled_messages") val scheduledMessages: List<ApiScheduledMessage> = emptyList(),
    /** Text you saved to write again. */
    @SerialName("saved_snippets") val snippets: List<ApiSnippet> = emptyList(),
    /** What people can say about themselves, in the organization's order. */
    @SerialName("custom_profile_fields") val profileFields: List<ApiProfileField> = emptyList(),
    @SerialName("realm_default_external_accounts") val externalAccounts: Map<String, ApiExternalAccount> = emptyMap(),
    @SerialName("realm_allow_message_editing") val allowEditing: Boolean = false,
    // Null is no limit.
    @SerialName("realm_message_content_edit_limit_seconds") val editLimitSeconds: Int? = null,
    @SerialName("realm_message_content_delete_limit_seconds") val deleteLimitSeconds: Int? = null,
    @SerialName("realm_move_messages_within_stream_limit_seconds") val moveWithinChannelLimitSeconds: Int? = null,
    @SerialName("realm_move_messages_between_streams_limit_seconds") val moveBetweenChannelsLimitSeconds: Int? = null,
    // Each is a group's ID, or the people and groups picked: see [GroupSetting].
    @SerialName("realm_can_delete_own_message_group") val canDeleteOwn: JsonElement? = null,
    @SerialName("realm_can_delete_any_message_group") val canDeleteAny: JsonElement? = null,
    @SerialName("realm_can_move_messages_between_topics_group") val canMoveBetweenTopics: JsonElement? = null,
    @SerialName("realm_can_move_messages_between_channels_group") val canMoveBetweenChannels: JsonElement? = null,
    @SerialName("realm_can_add_subscribers_group") val canAddSubscribers: JsonElement? = null,
    @SerialName("realm_can_manage_all_groups") val canManageAllGroups: JsonElement? = null,
    @SerialName("realm_can_mention_many_users_group") val canMentionMany: JsonElement? = null,
    @SerialName("realm_can_resolve_topics_group") val canResolveTopics: JsonElement? = null,
    @SerialName("server_can_summarize_topics") val summarizes: Boolean = false,
    @SerialName("realm_direct_message_permission_group") val directMessagePermission: JsonElement? = null,
    @SerialName("realm_direct_message_initiator_group") val directMessageInitiators: JsonElement? = null,
    @SerialName("realm_message_edit_history_visibility_policy") val editHistory: String = "none",
    @SerialName("realm_enable_read_receipts") val hasReadReceipts: Boolean = false,
    @SerialName("realm_moderation_request_channel_id") val moderationRequestChannelId: Int = MessageRules.NO_CHANNEL,
    @SerialName("realm_topics_policy") val topicsPolicy: String = "allow_empty_topic",
    /** The numbers are the web app's too: see [GifSettings]. Off, for a server that doesn't say. */
    @SerialName("realm_gif_rating_policy") val gifPolicy: Int = 0,
    @SerialName("tenor_api_key") val tenorKey: String = "",
    @SerialName("klipy_api_key") val klipyKey: String = "",
    @SerialName("giphy_api_key") val giphyKey: String = "",
    @SerialName("realm_video_chat_provider") val callProvider: Int = 0,
    @SerialName("realm_jitsi_server_url") val jitsiUrl: String? = null,
    @SerialName("server_jitsi_server_url") val serverJitsiUrl: String? = null,
    @SerialName("has_zoom_token") val hasZoom: Boolean = false,
    @SerialName("has_webex_token") val hasWebex: Boolean = false,
    @SerialName("has_google_meet_token") val hasGoogleMeet: Boolean = false,
    @SerialName("server_google_meet_app_internal") val isGoogleMeetInternal: Boolean = false,
    @SerialName("server_report_message_types") val reportTypes: List<ApiReportType> = emptyList(),
    @SerialName("max_reminder_note_length") val maxReminderNoteLength: Int = 0,
    @SerialName("avatar_source") val avatarSource: String = "",
    @SerialName("realm_name_changes_disabled") val realmFixesNames: Boolean = false,
    @SerialName("server_name_changes_disabled") val serverFixesNames: Boolean = false,
    @SerialName("realm_avatar_changes_disabled") val realmFixesAvatars: Boolean = false,
    @SerialName("server_avatar_changes_disabled") val serverFixesAvatars: Boolean = false,
    @SerialName("realm_email_changes_disabled") val fixesEmails: Boolean = false,
    @SerialName("realm_password_auth_enabled") val hasPasswords: Boolean = false,
    @SerialName("password_min_length") val minPasswordLength: Int = 0,
    @SerialName("password_max_length") val maxPasswordLength: Int = Int.MAX_VALUE,
    @SerialName("password_min_guesses") val minPasswordGuesses: Long = 0,
    @SerialName("max_avatar_file_size_mib") val maxAvatarSize: Int = 5,
    @SerialName("realm_push_notifications_enabled") val hasPushes: Boolean = true,
    @SerialName("realm_digest_emails_enabled") val hasDigests: Boolean = false,
    @SerialName("realm_message_content_allowed_in_email_notifications") val allowsEmailContent: Boolean = true,
    @SerialName("realm_upload_quota_mib") val uploadQuota: Int? = null,
    @SerialName("realm_owner_full_content_access") val canOwnersReadAll: Boolean = false,
    @SerialName("realm_can_create_bots_group") val canCreateBots: JsonElement? = null,
    @SerialName("realm_can_create_write_only_bots_group") val canCreateIncomingBots: JsonElement? = null,
    @SerialName("realm_bot_domain") val botDomain: String = "",
    /** What the server knows of each of your phones for its pushes, by ID. Null if it's too old to say. */
    val devices: Map<Int, PushDeviceStatus>? = null,
    @SerialName("realm_can_create_public_channel_group") val canCreatePublicChannels: JsonElement? = null,
    @SerialName("realm_can_create_private_channel_group") val canCreatePrivateChannels: JsonElement? = null,
    @SerialName("realm_can_create_web_public_channel_group") val canCreateWebPublicChannels: JsonElement? = null,
    @SerialName("server_web_public_streams_enabled") val hasWebPublicChannels: Boolean = false,
    @SerialName("realm_enable_spectator_access") val allowsSpectators: Boolean = false,
    @SerialName("realm_can_set_topics_policy_group") val canSetTopicsPolicy: JsonElement? = null,
    @SerialName("realm_can_set_delete_message_policy_group") val canSetDeletePolicy: JsonElement? = null,
    @SerialName("realm_new_stream_announcements_stream_id") val announcementsChannelId: Int = -1,
    @SerialName("realm_signup_announcements_stream_id") val signupsChannelId: Int = -1,
    @SerialName("realm_zulip_update_announcements_stream_id") val updatesChannelId: Int = -1,
    @SerialName("max_bulk_subscription_messages") val maxBulkSubscriptionMessages: Int = Int.MAX_VALUE,
    @SerialName("realm_waiting_period_threshold") val waitingPeriod: Int = 0,
    @SerialName("max_stream_name_length") val maxChannelNameLength: Int = 60,
    @SerialName("max_stream_description_length") val maxChannelDescriptionLength: Int = 1024,
    @SerialName("realm_can_invite_users_group") val canInviteByEmail: JsonElement? = null,
    @SerialName("realm_create_multiuse_invite_group") val canCreateInviteLinks: JsonElement? = null,
    /** Empty for guests. */
    @SerialName("realm_default_streams") val defaultChannelIds: Set<Int> = emptySet(),
    @SerialName("realm_welcome_message_custom_text") val welcomeMessage: String = "",
    @SerialName("realm_can_access_all_users_group") val canSeeEveryone: JsonElement? = null,
    @SerialName("realm_can_create_groups") val canCreateGroups: JsonElement? = null,
    @SerialName("zulip_plan_is_not_limited") val isPlanUnlimited: Boolean = true,
    @SerialName("realm_can_manage_billing_group") val canManageBilling: JsonElement? = null,
    @SerialName("realm_can_summarize_topics_group") val canSummarizeTopics: JsonElement? = null,
    @SerialName("realm_can_add_custom_emoji_group") val canAddEmoji: JsonElement? = null,
) {
    fun groupsRules() = GroupsRules(
        GroupSetting.of(canCreateGroups),
        isPlanUnlimited,
        GroupSetting.of(canManageBilling),
        GroupSetting.of(canSummarizeTopics),
        GroupSetting.of(canAddEmoji),
    )

    fun inviteRules() = InviteRules(
        GroupSetting.of(canInviteByEmail),
        GroupSetting.of(canCreateInviteLinks),
        defaultChannelIds,
        welcomeMessage,
        GroupSetting.of(canSeeEveryone),
    )

    fun newChannelRules() = NewChannelRules(
        GroupSetting.of(canCreatePublicChannels),
        GroupSetting.of(canCreatePrivateChannels),
        GroupSetting.of(canCreateWebPublicChannels),
        hasWebPublicChannels,
        allowsSpectators,
        GroupSetting.of(canSetTopicsPolicy),
        GroupSetting.of(canSetDeletePolicy),
        announcementsChannelId.takeIf { it > 0 },
        signupsChannelId.takeIf { it > 0 },
        updatesChannelId.takeIf { it > 0 },
        hasWaitingPeriod = waitingPeriod > 0,
        maxChannelNameLength,
        maxChannelDescriptionLength,
        maxBulkSubscriptionMessages,
    )

    fun botRules() = BotRules(GroupSetting.of(canCreateBots), GroupSetting.of(canCreateIncomingBots), botDomain)

    fun accountRules() = AccountRules(
        realmFixesNames = realmFixesNames,
        serverFixesNames = serverFixesNames,
        realmFixesAvatars = realmFixesAvatars,
        serverFixesAvatars = serverFixesAvatars,
        areEmailsFixed = fixesEmails,
        hasPasswords = hasPasswords,
        minPasswordLength = minPasswordLength,
        maxPasswordLength = maxPasswordLength,
        minPasswordGuesses = minPasswordGuesses,
        maxAvatarSize = maxAvatarSize,
        hasPushes = hasPushes,
        hasDigests = hasDigests,
        allowsEmailContent = allowsEmailContent,
        uploadQuota = uploadQuota,
        canOwnersReadAll = canOwnersReadAll,
    )

    fun gifSettings() = GifSettings(
        mapOf(GifProvider.TENOR to tenorKey, GifProvider.KLIPY to klipyKey, GifProvider.GIPHY to giphyKey).filterValues { it.isNotEmpty() },
        gifPolicy,
    )

    fun messageRules() = MessageRules(
        allowEditing = allowEditing,
        editLimit = editLimitSeconds?.seconds,
        deleteLimit = deleteLimitSeconds?.seconds,
        moveWithinChannelLimit = moveWithinChannelLimitSeconds?.seconds,
        moveBetweenChannelsLimit = moveBetweenChannelsLimitSeconds?.seconds,
        canDeleteOwn = GroupSetting.of(canDeleteOwn),
        canDeleteAny = GroupSetting.of(canDeleteAny),
        canMoveBetweenTopics = GroupSetting.of(canMoveBetweenTopics),
        canMoveBetweenChannels = GroupSetting.of(canMoveBetweenChannels),
        canAddSubscribers = GroupSetting.of(canAddSubscribers),
        canManageAllGroups = GroupSetting.of(canManageAllGroups),
        canMentionMany = GroupSetting.of(canMentionMany),
        canSummarize = if (summarizes) GroupSetting.of(canSummarizeTopics) else null,
        canResolveTopics = GroupSetting.of(canResolveTopics),
        directMessagePermission = directMessagePermission?.let(GroupSetting::of),
        directMessageInitiators = directMessageInitiators?.let(GroupSetting::of),
        editHistory = EditHistoryVisibility.of(editHistory) ?: EditHistoryVisibility.NONE,
        hasReadReceipts = hasReadReceipts,
        moderationRequestChannelId = moderationRequestChannelId,
        topicsPolicy = TopicsPolicy.of(topicsPolicy) ?: TopicsPolicy.ALLOW_EMPTY,
        reportTypes = reportTypes.map { ReportType(it.key, it.name) },
        maxReminderNoteLength = maxReminderNoteLength,
    )
}

@Serializable
class SendMessageResult(
    val id: Long,
    /** What the topic is set to now, if your settings follow or unmute those you write in: see [dev.ondt.zulix.core.model.TopicVisibility]. */
    @SerialName("automatic_new_visibility_policy") val newVisibility: Int? = null,
)

@Serializable
data class ApiOnboardingStep(val name: String)

@Serializable
data class ApiReportType(val key: String, val name: String)

@Serializable
data class ApiReminder(
    @SerialName("reminder_id") val id: Int,
    @SerialName("reminder_target_message_id") val messageId: Long,
    @SerialName("scheduled_delivery_timestamp") val timestamp: Long,
    val content: String = "",
    @SerialName("rendered_content") val renderedContent: String = "",
    val failed: Boolean = false,
) {
    fun toReminder() = Reminder(id, messageId, Instant.ofEpochSecond(timestamp), content, renderedContent, failed)
}

@Serializable
data class ApiScheduledMessage(
    @SerialName("scheduled_message_id") val id: Int,
    val type: String,
    /** The channel's ID, or a list of people's. */
    val to: JsonElement,
    val topic: String = "",
    val content: String,
    @SerialName("rendered_content") val renderedContent: String = "",
    @SerialName("scheduled_delivery_timestamp") val timestamp: Long,
    val failed: Boolean = false,
) {
    fun toScheduledMessage(selfUserId: Int): ScheduledMessage {
        val conversation = when (to) {
            is JsonArray -> Conversation.Direct.of(to.map { it.jsonPrimitive.int }, selfUserId)
            else -> Conversation.Topic(to.jsonPrimitive.int, topic)
        }
        return ScheduledMessage(id, conversation, content, renderedContent, Instant.ofEpochSecond(timestamp), failed)
    }
}

@Serializable
data class ApiSnippet(val id: Int, val title: String, val content: String) {
    fun toSnippet() = Snippet(id, title, content)
}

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
data class ApiLinkifier(
    val pattern: String,
    @SerialName("url_template") val urlTemplate: String,
    @SerialName("reverse_template") val reverseTemplate: String? = null,
    @SerialName("alternative_url_templates") val alternativeUrlTemplates: List<String> = emptyList(),
) {
    fun toLinkifier() = Linkifier(pattern, listOf(urlTemplate) + alternativeUrlTemplates, reverseTemplate)
}

@Serializable
data class ApiCustomEmoji(
    val id: String,
    val name: String,
    @SerialName("source_url") val sourceUrl: String,
    val deactivated: Boolean = false,
    @SerialName("author_id") val authorId: Int? = null,
) {
    fun toCustomEmoji() = CustomEmoji(id, name, sourceUrl, !deactivated, authorId)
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
    @SerialName("bot_owner_id") val botOwnerId: Int? = null,
    @SerialName("bot_type") val botType: Int? = null,
    /** Null if you may not see it. */
    @SerialName("delivery_email") val deliveryEmail: String? = null,
    @SerialName("timezone") val timeZone: String = "",
    @SerialName("date_joined") val dateJoined: String? = null,
    @SerialName("is_system_bot") val isSystemBot: Boolean = false,
    @SerialName("is_imported_stub") val isImportedStub: Boolean = false,
    /** Since feature level 490, and only sent when true. */
    @SerialName("is_deleted") val isDeleted: Boolean = false,
    /** By the field's ID. Bots have none. */
    @SerialName("profile_data") val profile: Map<String, ApiProfileValue> = emptyMap(),
) {
    fun toUser(isActive: Boolean = this.isActive) = User(
        id, fullName, avatarUrl, isBot, isActive, email, role, botOwnerId,
        botType = BotType.of(botType),
        deliveryEmail = deliveryEmail,
        timeZone = timeZone,
        joinedAt = dateJoined?.let(::seconds),
        isSystemBot = isSystemBot,
        isImportedStub = isImportedStub,
        isDeleted = isDeleted,
        profile = profile.entries.mapNotNull { (id, value) -> value.toProfileValue()?.let { id.toInt() to it } }.toMap(),
    )

    private fun seconds(date: String): Long? = try {
        OffsetDateTime.parse(date).toEpochSecond()
    } catch (_: DateTimeParseException) {
        null
    }
}

@Serializable
data class ApiProfileValue(val value: String? = null, @SerialName("rendered_value") val renderedValue: String? = null) {
    /** Null if it was cleared. */
    fun toProfileValue(): ProfileValue? = value?.let { ProfileValue(it, renderedValue) }
}

@Serializable
data class ApiProfileField(
    val id: Int,
    val name: String,
    val type: Int,
    /** JSON, or empty. */
    @SerialName("field_data") val data: String = "",
    /** Only sent when true. */
    @SerialName("display_in_profile_summary") val isOnCard: Boolean = false,
    @SerialName("use_for_user_matching") val findsPeople: Boolean = false,
    val required: Boolean = false,
    @SerialName("editable_by_user") val isEditable: Boolean = true,
    val hint: String = "",
) {
    fun toProfileField(accountUrls: Map<String, String>) = profileField(id, name, type, isOnCard, data, accountUrls)
        .copy(findsPeople = findsPeople, isRequired = required, isEditable = isEditable, hint = hint)
}

/** A kind of account the server knows, such as GitHub. */
@Serializable
data class ApiExternalAccount(@SerialName("url_pattern") val urlPattern: String = "")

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

/** The web app's color for a channel it knows nothing about. */
const val DEFAULT_CHANNEL_COLOR = "#c2c2c2"

@Serializable
data class ApiSubscription(
    @SerialName("stream_id") val id: Int,
    val name: String,
    val description: String = "",
    val color: String = DEFAULT_CHANNEL_COLOR,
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
    // Each is a group's ID, or the people and groups picked: see [GroupSetting].
    @SerialName("can_administer_channel_group") val canAdminister: JsonElement? = null,
    @SerialName("can_move_messages_within_channel_group") val canMoveWithin: JsonElement? = null,
    @SerialName("can_move_messages_out_of_channel_group") val canMoveOut: JsonElement? = null,
    @SerialName("can_delete_own_message_group") val canDeleteOwn: JsonElement? = null,
    @SerialName("can_delete_any_message_group") val canDeleteAny: JsonElement? = null,
    @SerialName("can_create_topic_group") val canCreateTopic: JsonElement? = null,
    @SerialName("can_send_message_group") val canSend: JsonElement? = null,
    @SerialName("can_subscribe_group") val canSubscribe: JsonElement? = null,
    @SerialName("can_add_subscribers_group") val canAddSubscribers: JsonElement? = null,
    @SerialName("can_resolve_topics_group") val canResolveTopics: JsonElement? = null,
    @SerialName("can_remove_subscribers_group") val canRemoveSubscribers: JsonElement? = null,
    @SerialName("rendered_description") val renderedDescription: String? = null,
    @SerialName("creator_id") val creatorId: Int? = null,
    @SerialName("date_created") val createdAt: Long? = null,
    /** Since feature level 394. */
    @SerialName("subscriber_count") val subscriberCount: Int? = null,
    /** Only comes when you're subscribed while connected. Then the count is the one from before, without you. */
    val subscribers: List<Int>? = null,
    @SerialName("stream_weekly_traffic") val weeklyTraffic: Int? = null,
    // Null is as for all channels.
    @SerialName("push_notifications") val pushNotifications: Boolean? = null,
    @SerialName("email_notifications") val emailNotifications: Boolean? = null,
    @SerialName("desktop_notifications") val desktopNotifications: Boolean? = null,
    @SerialName("audible_notifications") val audibleNotifications: Boolean? = null,
    @SerialName("wildcard_mentions_notify") val wildcardMentionsNotify: Boolean? = null,
) {
    fun toChannel() = Channel(
        id, name, description, color, inviteOnly, isWebPublic, isMuted,
        pinToTop, isArchived, isRecentlyActive, folderId, historyPublicToSubscribers,
        topicsPolicy = TopicsPolicy.of(topicsPolicy) ?: TopicsPolicy.INHERIT,
        rules = ChannelRules(
            canAdminister = GroupSetting.of(canAdminister),
            canMoveWithin = GroupSetting.of(canMoveWithin),
            canMoveOut = GroupSetting.of(canMoveOut),
            canDeleteOwn = GroupSetting.of(canDeleteOwn),
            canDeleteAny = GroupSetting.of(canDeleteAny),
            canCreateTopic = GroupSetting.of(canCreateTopic),
            canSend = GroupSetting.of(canSend),
            canSubscribe = GroupSetting.of(canSubscribe),
            canAddSubscribers = GroupSetting.of(canAddSubscribers),
            canResolveTopics = GroupSetting.of(canResolveTopics),
            canRemoveSubscribers = GroupSetting.of(canRemoveSubscribers),
        ),
        renderedDescription = renderedDescription,
        creatorId = creatorId,
        createdAt = createdAt,
        subscriberCount = subscribers?.size ?: subscriberCount,
        weeklyTraffic = weeklyTraffic,
        notifications = buildMap {
            pushNotifications?.let { put(ChannelNotification.PUSH, it) }
            emailNotifications?.let { put(ChannelNotification.EMAIL, it) }
            desktopNotifications?.let { put(ChannelNotification.DESKTOP, it) }
            audibleNotifications?.let { put(ChannelNotification.SOUND, it) }
            wildcardMentionsNotify?.let { put(ChannelNotification.WILDCARDS, it) }
        },
    )
}

@Serializable
data class ApiChannelFolder(
    val id: Int,
    val name: String,
    val order: Int = 0,
    @SerialName("is_archived") val isArchived: Boolean = false,
    val description: String = "",
    @SerialName("rendered_description") val renderedDescription: String = "",
) {
    fun toFolder() = ChannelFolder(id, name, order, isArchived, description, renderedDescription)
}

/** A user group (https://zulip.com/api/get-user-groups), with only what Zulix uses. */
@Serializable
data class ApiUserGroup(
    val id: Int,
    val name: String = "",
    val description: String = "",
    val members: List<Int> = emptyList(),
    @SerialName("direct_subgroup_ids") val directSubgroupIds: List<Int> = emptyList(),
    val deactivated: Boolean = false,
    @SerialName("is_system_group") val isSystemGroup: Boolean = false,
    @SerialName("can_mention_group") val canMention: JsonElement? = null,
    @SerialName("can_manage_group") val canManage: JsonElement? = null,
    @SerialName("can_add_members_group") val canAddMembers: JsonElement? = null,
    @SerialName("can_remove_members_group") val canRemoveMembers: JsonElement? = null,
    @SerialName("can_join_group") val canJoin: JsonElement? = null,
    @SerialName("can_leave_group") val canLeave: JsonElement? = null,
    @SerialName("creator_id") val creatorId: Int? = null,
    @SerialName("date_created") val createdAt: Long? = null,
) {
    fun toUserGroup() = UserGroup(
        id,
        name,
        members.toSet(),
        directSubgroupIds.toSet(),
        deactivated,
        isSystemGroup,
        GroupSetting.of(canMention),
        description,
        GroupRules(
            canManage = GroupSetting.of(canManage),
            canAddMembers = GroupSetting.of(canAddMembers),
            canRemoveMembers = GroupSetting.of(canRemoveMembers),
            canJoin = GroupSetting.of(canJoin),
            canLeave = GroupSetting.of(canLeave),
        ),
        creatorId,
        createdAt,
    )
}

@Serializable
data class ApiUserTopic(
    @SerialName("stream_id") val channelId: Int,
    @SerialName("topic_name") val topic: String,
    @SerialName("visibility_policy") val visibilityPolicy: Int,
)

@Serializable
data class ApiMutedUser(
    val id: Int,
    /** When you muted them, in seconds. 0 if it isn't known yet. */
    val timestamp: Long = 0,
)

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
    /** [content] with the words found marked, when a search looked for words. */
    @SerialName("match_content") val matchContent: String? = null,
    /** The topic as HTML, marked the same way. */
    @SerialName("match_subject") val matchTopic: String? = null,
) {
    // Checked while the answer or event is read, where a message without one is handled.
    init {
        require(if (type == "stream") channelId != null else recipientIds() != null) { "A message without its conversation" }
    }

    /** Everyone in a direct conversation, or null if that can't be read. */
    private fun recipientIds(): List<Int>? = (displayRecipient as? JsonArray)?.map {
        ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.intOrNull ?: return null
    }

    fun conversation(selfUserId: Int): Conversation = if (type == "stream") {
        Conversation.Topic(requireNotNull(channelId), subject)
    } else {
        Conversation.Direct.of(requireNotNull(recipientIds()), selfUserId)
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
        isMoved = lastMovedTimestamp != null,
    )
}

@Serializable
data class MessagesResult(
    val messages: List<ApiMessage>,
    val anchor: Long? = null,
    @SerialName("found_oldest") val foundOldest: Boolean = false,
    @SerialName("found_newest") val foundNewest: Boolean = false,
    /** Whether there are older ones that the organization's plan doesn't show. Only with [foundOldest]. */
    @SerialName("history_limited") val historyLimited: Boolean = false,
)

/** One version of a message, the oldest being how it was sent (https://zulip.com/api/get-message-history). */
@Serializable
data class ApiMessageVersion(
    /** The topic after this change, empty for general chat and for direct messages. */
    val topic: String = "",
    /** Only when this change moved it to another topic. */
    @SerialName("prev_topic") val previousTopic: String? = null,
    /** Only when this change moved it to another channel, like [previousChannelId]. */
    @SerialName("stream") val channelId: Int? = null,
    @SerialName("prev_stream") val previousChannelId: Int? = null,
    /** The Markdown after this change. Missing where the organization shows only moves. */
    val content: String? = null,
    @SerialName("rendered_content") val renderedContent: String? = null,
    /** Only when this change edited the text, like the two below. */
    @SerialName("prev_content") val previousContent: String? = null,
    @SerialName("prev_rendered_content") val previousRenderedContent: String? = null,
    /** HTML with what was added in span.highlight_text_inserted and what was removed in span.highlight_text_deleted. */
    @SerialName("content_html_diff") val contentDiff: String? = null,
    /** Who made the change, null for some from before 2017. */
    @SerialName("user_id") val userId: Int? = null,
    val timestamp: Long,
)

/** A file you uploaded. Its URL is /user_uploads/ and then [path]. */
@Serializable
data class ApiAttachment(
    val id: Int,
    val name: String,
    @SerialName("path_id") val path: String,
    /** In bytes. */
    val size: Long = 0,
    @SerialName("create_time") val createdAt: Long = 0,
    @SerialName("message_ids") val messageIds: List<Long> = emptyList(),
)

@Serializable
data class ApiAttachments(
    val attachments: List<ApiAttachment>,
    /** How much all files of the organization take, in bytes. */
    @SerialName("upload_space_used") val spaceUsed: Long = 0,
)

/** An invitation that's still open: to one [email] address, or with a [link] for anyone. */
@Serializable
data class ApiInvitation(
    val id: Int,
    @SerialName("invited_by_user_id") val invitedBy: Int,
    val invited: Long,
    @SerialName("expiry_date") val expiresAt: Long? = null,
    @SerialName("invited_as") val role: Int,
    val email: String? = null,
    @SerialName("link_url") val link: String? = null,
) {
    fun toInvitation() =
        Invitation(id, email, link, role, invitedBy, Instant.ofEpochSecond(invited), expiresAt?.let(Instant::ofEpochSecond))
}

@Serializable
data class ApiTopic(val name: String, @SerialName("max_id") val maxId: Long)

@Serializable
data class PresenceResult(
    /** By [ApiUser.email]. */
    val presences: Map<String, ApiPresence> = emptyMap(),
    @SerialName("server_timestamp") val serverTimestamp: Double,
)

/** What changed about when people were last around. */
@Serializable
data class PresenceUpdate(
    /** By user ID. */
    val presences: Map<Int, Times>,
    @SerialName("server_timestamp") val serverTimestamp: Double,
    /** To ask with the next time. */
    @SerialName("presence_last_update_id") val lastUpdateId: Long,
) {
    @Serializable
    data class Times(@SerialName("active_timestamp") val activeAt: Long, @SerialName("idle_timestamp") val connectedAt: Long)
}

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
) {
    /** Whether the server has no token to send to, and none on its way. */
    val isEmpty get() = tokenId == null && pendingTokenId == null && errorCode == null

    /** Whether the server sends to the token with this ID, or is about to. */
    fun has(token: String) = errorCode == null && (pendingTokenId ?: tokenId) == token

    /** What a "device" event changes: only what it names, also to null. */
    fun with(changes: JsonObject): PushDeviceStatus {
        fun text(name: String, before: String?) = if (name in changes) changes[name]?.jsonPrimitive?.contentOrNull else before
        return PushDeviceStatus(
            tokenId = text("push_token_id", tokenId),
            pendingTokenId = text("pending_push_token_id", pendingTokenId),
            errorCode = text("push_registration_error_code", errorCode),
            lastUpdated = text("push_token_last_updated_timestamp", lastUpdated?.toString())?.toLongOrNull(),
        )
    }
}

/** When one person was last around. */
@Serializable
data class LastSeenResult(val presence: LastSeen) {
    @Serializable
    data class LastSeen(
        @SerialName("active_timestamp") val activeAt: Long? = null,
        /** The nearest an older server has to it. */
        @SerialName("aggregated") val latest: ApiPresence.Latest? = null,
    )
}

/** Where an outgoing webhook's messages go. The [token] tells the receiver who they're from, so it's as secret as an API key. */
@Serializable
class ApiWebhook(@SerialName("base_url") val url: String = "", @SerialName("interface") val format: Int = 1, val token: String? = null)
