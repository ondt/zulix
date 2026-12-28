package dev.ondt.zulix.push

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.topicToSend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A decrypted notification. See https://zulip.com/api/mobile-notifications. */
@Serializable
data class PushPayload(
    val type: String,
    @SerialName("realm_url") val realmUrl: String,
    @SerialName("user_id") val userId: Int,
    @SerialName("realm_name") val realmName: String = "",
    @SerialName("message_id") val messageId: Long? = null,
    @SerialName("message_ids") val messageIds: List<Long> = emptyList(),
    val time: Long = 0,
    val content: String = "",
    @SerialName("sender_id") val senderId: Int = 0,
    @SerialName("sender_full_name") val senderName: String = "",
    @SerialName("sender_avatar_url") val senderAvatarUrl: String? = null,
    @SerialName("channel_id") val channelId: Int? = null,
    @SerialName("channel_name") val channelName: String? = null,
    val topic: String? = null,
    /** Set when a mention of one of your groups, not of you, made Zulip notify you. */
    @SerialName("mentioned_user_group_id") val mentionedUserGroupId: Int? = null,
    @SerialName("mentioned_user_group_name") val mentionedUserGroupName: String? = null,
    @SerialName("recipient_user_ids") val recipientUserIds: List<Int> = emptyList(),
) {
    /** The empty topic is spelled out as "general chat" in a push. Here it's empty, as everywhere in the app. */
    val conversation: Conversation
        get() = if (channelId != null) {
            Conversation.Topic(channelId, topicToSend(topic.orEmpty()))
        } else {
            Conversation.Direct.of(recipientUserIds, userId)
        }
}
