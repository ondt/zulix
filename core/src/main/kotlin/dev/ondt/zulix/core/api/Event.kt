package dev.ondt.zulix.core.api

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** A change pushed by the server. See https://zulip.com/api/get-events. */
sealed interface Event {
    @Serializable
    data class NewMessage(
        val message: ApiMessage,
        val flags: List<String> = emptyList(),
        @SerialName("local_message_id") val localId: String? = null,
    ) : Event

    @Serializable
    data class UpdateMessage(
        @SerialName("message_id") val messageId: Long,
        @SerialName("message_ids") val messageIds: List<Long> = emptyList(),
        val flags: List<String> = emptyList(),
        @SerialName("rendering_only") val renderingOnly: Boolean = false,
        @SerialName("rendered_content") val renderedContent: String? = null,
        @SerialName("is_me_message") val isMeMessage: Boolean? = null,
        @SerialName("edit_timestamp") val editTimestamp: Long? = null,
        @SerialName("stream_id") val channelId: Int? = null,
        @SerialName("new_stream_id") val newChannelId: Int? = null,
        @SerialName("orig_subject") val origTopic: String? = null,
        @SerialName("subject") val newTopic: String? = null,
        /** The new topic's links, when it moved messages to another topic. */
        @SerialName("topic_links") val topicLinks: JsonArray? = null,
        /** For a move: change_one, change_later, or change_all for the whole topic. */
        @SerialName("propagate_mode") val propagateMode: String? = null,
        /** Who changed it. Null for what the server did itself. */
        @SerialName("user_id") val userId: Int? = null,
    ) : Event

    @Serializable
    data class UpdateFlags(
        val op: String,
        val flag: String,
        val messages: List<Long>,
        val all: Boolean = false,
        @SerialName("message_details") val details: Map<Long, MessageDetail> = emptyMap(),
    ) : Event

    /** Where a message that just became unread lives, since we may never have fetched it. */
    @Serializable
    data class MessageDetail(
        val type: String,
        val mentioned: Boolean = false,
        @SerialName("user_ids") val userIds: List<Int> = emptyList(),
        @SerialName("stream_id") val channelId: Int? = null,
        val topic: String = "",
    )

    @Serializable
    data class DeleteMessages(
        @SerialName("message_ids") val messageIds: List<Long> = emptyList(),
        @SerialName("message_id") val messageId: Long? = null,
    ) : Event

    @Serializable
    data class Reaction(
        val op: String,
        @SerialName("message_id") val messageId: Long,
        @SerialName("emoji_name") val name: String,
        @SerialName("emoji_code") val code: String,
        @SerialName("reaction_type") val type: String,
        @SerialName("user_id") val userId: Int,
    ) : Event

    /**
     * Someone came online, or changed whether they share their presence. Servers send it at once, but only
     * in smaller organizations (100 people by default). The newer format of the client capability
     * "simplified_presence_events" leaves out [serverTimestamp], which tells an event that comes late
     * from a new one.
     */
    @Serializable
    data class PresenceChanged(
        @SerialName("user_id") val userId: Int,
        @SerialName("server_timestamp") val serverTimestamp: Double,
        val presence: Map<String, ApiPresence.Latest> = emptyMap(),
    ) : Event {
        val latest get() = presence.values.maxByOrNull { it.timestamp }
    }

    /** Always the whole list. */
    @Serializable
    data class CustomEmojiChanged(@SerialName("realm_emoji") val emoji: Map<String, ApiCustomEmoji>) : Event

    @Serializable
    data class UserTopic(
        @SerialName("stream_id") val channelId: Int,
        @SerialName("topic_name") val topic: String,
        @SerialName("visibility_policy") val visibilityPolicy: Int,
    ) : Event

    @Serializable
    data class SubscriptionsAdded(val subscriptions: List<ApiSubscription>) : Event

    @Serializable
    data class SubscriptionsRemoved(val subscriptions: List<Id>) : Event {
        @Serializable
        data class Id(@SerialName("stream_id") val id: Int)
    }

    /** A personal channel setting (color, mute, pin) or a property of the channel itself. */
    @Serializable
    data class ChannelChanged(
        @SerialName("stream_id") val channelId: Int,
        val property: String,
        val value: JsonElement = JsonNull,
        /** Whether subscribers can now read what was sent before they joined. Only comes with "invite_only". */
        @SerialName("history_public_to_subscribers") val historyPublicToSubscribers: Boolean? = null,
        /** Only comes with "invite_only". */
        @SerialName("is_web_public") val isWebPublic: Boolean? = null,
        /** Only comes with "description". */
        @SerialName("rendered_description") val renderedDescription: String? = null,
    ) : Event

    /** Others were subscribed ([isAdded]) to channels or unsubscribed from them. */
    @Serializable
    data class SubscribersChanged(
        val op: String,
        @SerialName("stream_ids") val channelIds: List<Int>,
        @SerialName("user_ids") val userIds: List<Int>,
    ) : Event {
        val isAdded get() = op == "peer_add"
    }

    /** Channels that you can now see, whether or not you're subscribed. */
    @Serializable
    data class ChannelsCreated(val streams: List<ApiSubscription> = emptyList()) : Event

    @Serializable
    data class ChannelsDeleted(@SerialName("stream_ids") val channelIds: List<Int> = emptyList()) : Event

    @Serializable
    data class ChannelFolderAdded(@SerialName("channel_folder") val folder: ApiChannelFolder) : Event

    @Serializable
    data class ChannelFolderUpdated(@SerialName("channel_folder_id") val id: Int, val data: JsonObject) : Event

    @Serializable
    data class ChannelFoldersReordered(val order: List<Int>) : Event

    @Serializable
    data class UserAdded(val person: ApiUser) : Event

    /** Someone a guest shares no channel with any more, and may not see. The account itself is still there. */
    @Serializable
    data class UserHidden(val person: Person) : Event {
        @Serializable
        data class Person(@SerialName("user_id") val id: Int, @SerialName("full_name") val name: String)
    }

    @Serializable
    data class UserUpdated(val person: Person) : Event {
        @Serializable
        data class Person(
            @SerialName("user_id") val id: Int,
            @SerialName("full_name") val fullName: String? = null,
            @SerialName("avatar_url") val avatarUrl: String? = null,
            @SerialName("avatar_source") val avatarSource: String? = null,
            @SerialName("is_active") val isActive: Boolean? = null,
            @SerialName("new_email") val newEmail: String? = null,
            val role: Int? = null,
            @SerialName("bot_owner_id") val botOwnerId: Int? = null,
            @SerialName("delivery_email") val deliveryEmail: String? = null,
            @SerialName("timezone") val timeZone: String? = null,
            @SerialName("custom_profile_field") val profileChange: ProfileChange? = null,
            /** You may no longer see their address: null where it's just not what changed. */
            @Transient val hidesDeliveryEmail: Boolean = false,
        )

        /** Without a [value] it was cleared. */
        @Serializable
        data class ProfileChange(val id: Int, val value: String? = null, @SerialName("rendered_value") val renderedValue: String? = null)
    }

    /** What people can say about themselves changed: always the whole list. */
    @Serializable
    data class ProfileFields(val fields: List<ApiProfileField> = emptyList()) : Event

    @Serializable
    data class UserGroupAdded(val group: ApiUserGroup) : Event

    /** Only the fields that changed; anything but its members and subgroups. */
    @Serializable
    data class UserGroupUpdated(@SerialName("group_id") val groupId: Int, val data: JsonObject) : Event

    /** People joined ([isAdded]) or left the group directly. */
    @Serializable
    data class UserGroupMembers(val op: String, @SerialName("group_id") val groupId: Int, @SerialName("user_ids") val userIds: List<Int>) :
        Event {
        val isAdded get() = op == "add_members"
    }

    /** Groups became ([isAdded]) or stopped being direct subgroups of the group. */
    @Serializable
    data class UserGroupSubgroups(
        val op: String,
        @SerialName("group_id") val groupId: Int,
        @SerialName("direct_subgroup_ids") val subgroupIds: List<Int>,
    ) : Event {
        val isAdded get() = op == "add_subgroups"
    }

    /**
     * Sent instead of an update when a group is deactivated, but only to clients that don't
     * handle deactivated groups. Zulix does, so it only comes from an older server.
     */
    @Serializable
    data class UserGroupRemoved(@SerialName("group_id") val groupId: Int) : Event

    @Serializable
    data class UserSettingUpdated(val property: String, val value: JsonElement = JsonNull) : Event

    /** Always the whole list. */
    @Serializable
    data class AlertWords(@SerialName("alert_words") val words: List<String> = emptyList()) : Event

    /** A file you uploaded was added, went into or out of a message, or was deleted. */
    @Serializable
    data object UploadsChanged : Event

    /** An invitation you may see was made, used or revoked. */
    @Serializable
    data object InvitationsChanged : Event

    /** The channels new people are subscribed to: always the whole list. */
    @Serializable
    data class DefaultChannels(@SerialName("default_streams") val channelIds: Set<Int> = emptySet()) : Event

    /** The organization's code playgrounds changed: always the whole list. */
    @Serializable
    data class RealmPlaygrounds(@SerialName("realm_playgrounds") val playgrounds: List<ApiRealmPlayground> = emptyList()) : Event

    /** An explanation was read somewhere: always the whole list of those that weren't. */
    @Serializable
    data class OnboardingSteps(@SerialName("onboarding_steps") val steps: List<ApiOnboardingStep> = emptyList()) : Event

    /** Your account at a provider of calls was connected or disconnected. The [type] says which, such as "has_zoom_token". */
    @Serializable
    data class CallAccountChanged(val type: String, @SerialName("value") val isConnected: Boolean) : Event

    /** The organization's linkifiers changed: always the whole list. */
    @Serializable
    data class RealmLinkifiers(@SerialName("realm_linkifiers") val linkifiers: List<ApiLinkifier> = emptyList()) : Event

    /**
     * An organization setting changed: one [property] with its [value] ("update"), or several
     * at once in [data] ("update_dict").
     */
    @Serializable
    data class RealmUpdated(val property: String = "", val value: JsonElement = JsonNull, val data: JsonObject = JsonObject(emptyMap())) :
        Event

    @Serializable
    data class MutedUsers(@SerialName("muted_users") val users: List<ApiMutedUser>) : Event

    /** You muted or unmuted one person here. The server doesn't send this: it sends everyone you muted, as [MutedUsers]. */
    data class UserMuted(val userId: Int, val isMuted: Boolean) : Event

    @Serializable
    data class Typing(
        val op: String,
        @SerialName("message_type") val messageType: String,
        val sender: Person,
        val recipients: List<Person> = emptyList(),
        @SerialName("stream_id") val channelId: Int? = null,
        val topic: String = "",
    ) : Event {
        @Serializable
        data class Person(@SerialName("user_id") val id: Int)
    }

    /** Someone started or stopped typing an edit of a message. Since feature level 351. */
    @Serializable
    data class TypingInEdit(val op: String, @SerialName("sender_id") val senderId: Int, @SerialName("message_id") val messageId: Long) :
        Event

    /** A vote, a new option, a task checked and so on, on a poll or to-do list: see [dev.ondt.zulix.core.widget.Widgets]. */
    @Serializable
    data class Submessage(
        @SerialName("message_id") val messageId: Long,
        @SerialName("submessage_id") val submessageId: Long,
        @SerialName("sender_id") val senderId: Int,
        @SerialName("msg_type") val msgType: String,
        val content: String,
    ) : Event {
        val submessage get() = dev.ondt.zulix.core.widget.Submessage(submessageId, senderId, msgType, content)
    }

    /** A user changed their status: only what changed is there (see [dev.ondt.zulix.core.model.UserStatus.with]). */
    @Serializable
    data class UserStatus(
        @SerialName("user_id") val userId: Int,
        val away: Boolean? = null,
        @SerialName("status_text") val statusText: String? = null,
        @SerialName("emoji_name") val emojiName: String? = null,
        @SerialName("emoji_code") val emojiCode: String? = null,
        @SerialName("reaction_type") val reactionType: String? = null,
    ) : Event

    @Serializable
    data class RemindersAdded(val reminders: List<ApiReminder> = emptyList()) : Event

    /** A reminder was deleted, or sent. */
    @Serializable
    data class ReminderRemoved(@SerialName("reminder_id") val id: Int) : Event

    @Serializable
    data class ScheduledMessagesAdded(@SerialName("scheduled_messages") val messages: List<ApiScheduledMessage> = emptyList()) : Event

    @Serializable
    data class ScheduledMessageUpdated(@SerialName("scheduled_message") val message: ApiScheduledMessage) : Event

    /** A scheduled message was deleted, or sent. */
    @Serializable
    data class ScheduledMessageRemoved(@SerialName("scheduled_message_id") val id: Int) : Event

    /** Of a new snippet, or one that changed. */
    @Serializable
    data class SnippetSaved(@SerialName("saved_snippet") val snippet: ApiSnippet) : Event

    @Serializable
    data class SnippetRemoved(@SerialName("saved_snippet_id") val id: Int) : Event

    /** One of your phones asked for an ID, which it needs for pushes. */
    @Serializable
    data class DeviceAdded(@SerialName("device_id") val id: Int) : Event

    @Serializable
    data class DeviceRemoved(@SerialName("device_id") val id: Int) : Event

    /** The server's record of one of your phones changed: only what changed is in [changes], see [PushDeviceStatus.with]. */
    @Serializable
    data class DeviceUpdated(@SerialName("device_id") val id: Int, @Transient val changes: JsonObject = JsonObject(emptyMap())) : Event

    /** The server was started again, maybe as another version. It doesn't say what it was before. */
    @Serializable
    data class Restarted(
        @SerialName("zulip_feature_level") val featureLevel: Int,
        @SerialName("zulip_version") val version: String = "",
        @SerialName("zulip_merge_base") val mergeBase: String = "",
    ) : Event

    /** Anything this version doesn't handle, including heartbeats. */
    data class Ignored(val type: String, val error: IllegalArgumentException? = null) : Event

    companion object {
        fun id(json: JsonObject): Long = json.getValue("id").jsonPrimitive.long

        fun parse(json: Json, event: JsonObject): Event {
            fun field(name: String) = (event[name] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
            val type = field("type").orEmpty()
            val serializer: DeserializationStrategy<Event> = when (type to field("op")) {
                "message" to null -> NewMessage.serializer()
                "update_message" to null -> UpdateMessage.serializer()
                "update_message_flags" to "add", "update_message_flags" to "remove" -> UpdateFlags.serializer()
                "delete_message" to null -> DeleteMessages.serializer()
                "reaction" to "add", "reaction" to "remove" -> Reaction.serializer()
                "realm_emoji" to "update" -> CustomEmojiChanged.serializer()
                "user_topic" to null -> UserTopic.serializer()
                "subscription" to "add" -> SubscriptionsAdded.serializer()
                "subscription" to "remove" -> SubscriptionsRemoved.serializer()
                "subscription" to "update", "stream" to "update" -> ChannelChanged.serializer()
                "subscription" to "peer_add", "subscription" to "peer_remove" -> SubscribersChanged.serializer()
                "stream" to "create" -> ChannelsCreated.serializer()
                "stream" to "delete" -> ChannelsDeleted.serializer()
                "channel_folder" to "add" -> ChannelFolderAdded.serializer()
                "channel_folder" to "update" -> ChannelFolderUpdated.serializer()
                "channel_folder" to "reorder" -> ChannelFoldersReordered.serializer()
                "realm_user" to "add" -> UserAdded.serializer()
                "realm_user" to "remove" -> UserHidden.serializer()
                "realm_user" to "update" -> UserUpdated.serializer()
                "user_group" to "add" -> UserGroupAdded.serializer()
                "user_group" to "update" -> UserGroupUpdated.serializer()
                "user_group" to "add_members", "user_group" to "remove_members" -> UserGroupMembers.serializer()
                "user_group" to "add_subgroups", "user_group" to "remove_subgroups" -> UserGroupSubgroups.serializer()
                "user_group" to "remove" -> UserGroupRemoved.serializer()
                "user_settings" to "update" -> UserSettingUpdated.serializer()
                "muted_users" to null -> MutedUsers.serializer()
                "custom_profile_fields" to null -> ProfileFields.serializer()
                "user_status" to null -> UserStatus.serializer()
                "alert_words" to null -> AlertWords.serializer()
                "attachment" to "add", "attachment" to "update", "attachment" to "remove" -> UploadsChanged.serializer()
                "invites_changed" to null -> InvitationsChanged.serializer()
                "default_streams" to null -> DefaultChannels.serializer()
                "realm_playgrounds" to null -> RealmPlaygrounds.serializer()
                "onboarding_steps" to null -> OnboardingSteps.serializer()
                "realm_linkifiers" to null -> RealmLinkifiers.serializer()
                "has_zoom_token" to null, "has_webex_token" to null, "has_google_meet_token" to null -> CallAccountChanged.serializer()
                "realm" to "update", "realm" to "update_dict" -> RealmUpdated.serializer()
                "reminders" to "add" -> RemindersAdded.serializer()
                "reminders" to "remove" -> ReminderRemoved.serializer()
                "scheduled_messages" to "add" -> ScheduledMessagesAdded.serializer()
                "scheduled_messages" to "update" -> ScheduledMessageUpdated.serializer()
                "scheduled_messages" to "remove" -> ScheduledMessageRemoved.serializer()
                "saved_snippets" to "add", "saved_snippets" to "update" -> SnippetSaved.serializer()
                "saved_snippets" to "remove" -> SnippetRemoved.serializer()
                "typing" to "start", "typing" to "stop" -> Typing.serializer()
                "typing_edit_message" to "start", "typing_edit_message" to "stop" -> TypingInEdit.serializer()
                "presence" to null -> PresenceChanged.serializer()
                "submessage" to null -> Submessage.serializer()
                "restart" to null -> Restarted.serializer()
                "device" to "add" -> DeviceAdded.serializer()
                "device" to "remove" -> DeviceRemoved.serializer()
                "device" to "update" -> DeviceUpdated.serializer()
                else -> return Ignored(type)
            }
            return try {
                val parsed = json.decodeFromJsonElement(serializer, event)
                // Decoding doesn't tell null from a missing field.
                if (parsed is UserUpdated && (event["person"] as? JsonObject)?.get("delivery_email") is JsonNull) {
                    parsed.copy(person = parsed.person.copy(hidesDeliveryEmail = true))
                } else if (parsed is DeviceUpdated) {
                    parsed.copy(changes = event)
                } else {
                    parsed
                }
            } catch (e: IllegalArgumentException) { // a SerializationException is one too
                Ignored(type, e) // one odd event must not stop the rest
            }
        }
    }
}
