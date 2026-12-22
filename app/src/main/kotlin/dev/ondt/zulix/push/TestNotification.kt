package dev.ondt.zulix.push

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.data.SessionManager
import javax.inject.Inject

/**
 * Shows a message's notification as its push would, from what's stored, through the same code.
 * Nothing goes to the server: no push registration, and nothing is marked read unless you tap
 * that action. In the message menu once it's turned on in Settings, under Debug.
 */
class TestNotification @Inject constructor(private val sessions: SessionManager, private val notifications: MessageNotifications) {
    suspend fun show(message: Message) {
        val (account, session) = sessions.requireLogin()
        val topic = message.conversation as? Conversation.Topic
        val payload = PushPayload(
            type = "message",
            realmUrl = account.realmUrl,
            userId = account.userId,
            messageId = message.id,
            time = message.sentAt.epochSecond,
            content = pushContent(message.content.plainText),
            senderId = message.senderId,
            senderName = message.senderName,
            senderAvatarUrl = message.senderAvatarUrl,
            channelId = topic?.channelId,
            channelName = topic?.let { session.state.value?.channels?.get(it.channelId)?.name },
            topic = topic?.topic,
            recipientUserIds = (message.conversation as? Conversation.Direct)
                ?.let { (it.otherUserIds + account.userId).sorted() }
                .orEmpty(),
        )
        notifications.show(payload) { NotificationReason.of(payload, message.flags) }
    }

    /** As the server cuts it: 200 characters, then an ellipsis. */
    private fun pushContent(text: String) = if (text.length <= 200) text else text.take(200) + "…"
}
