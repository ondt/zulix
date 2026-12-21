package dev.ondt.zulix.push

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.ui.feed.ExtraMessageAction
import javax.inject.Inject

/**
 * Shows a message's notification as its push would, from what's stored, through the same code.
 * Nothing goes to the server: no push registration, and nothing is marked read unless you tap
 * that action. Debug builds only.
 */
class TestNotificationAction @Inject constructor(private val sessions: SessionManager, private val notifications: MessageNotifications) :
    ExtraMessageAction {
    override val label = R.string.debug_test_notification
    override val icon = R.drawable.ic_bug_report

    override suspend fun run(message: Message) {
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

@Module
@InstallIn(SingletonComponent::class)
interface TestNotificationModule {
    @Binds @IntoSet
    fun testNotification(action: TestNotificationAction): ExtraMessageAction
}
