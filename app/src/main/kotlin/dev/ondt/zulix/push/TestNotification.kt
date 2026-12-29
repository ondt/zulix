package dev.ondt.zulix.push

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.app.NotificationManagerCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.data.SessionState
import javax.inject.Inject

/** What to know about a test notification: why it may not have popped up, or that a real one wouldn't have. */
enum class TestNotificationNote(@param:StringRes val text: Int, private val settings: String? = null) {
    BLOCKED(R.string.test_notification_blocked, Settings.ACTION_APP_NOTIFICATION_SETTINGS),
    OFF(R.string.test_notification_off, Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS),
    NO_POP_UP(R.string.test_notification_no_pop_up, Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS),
    DO_NOT_DISTURB(R.string.test_notification_do_not_disturb, Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS),
    REAL_DOES_NOT_POP_UP(R.string.test_notification_real_no_pop_up),
    REAL_IS_SILENT(R.string.test_notification_real_silent),
    REAL_IS_OFF(R.string.test_notification_real_off),
    ;

    /** Android's page to change it on, if it kept the test from popping up. */
    fun settings(context: Context): Intent? = settings?.let {
        Intent(it)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, MessageNotifications.TEST_CHANNEL_ID)
    }
}

/**
 * Shows a message's notification as its push would, from what's stored, through the same code,
 * but always popping up.
 * Nothing goes to the server: no push registration, and nothing is marked read unless you tap
 * that action. In the message menu once it's turned on in Settings, under Debug.
 */
class TestNotification @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val notifications: MessageNotifications,
) {
    suspend fun show(login: SessionState.LoggedIn, message: Message): TestNotificationNote? {
        if (!notifications.areAllowed()) return TestNotificationNote.BLOCKED
        val account = login.account
        val session = login.session
        val topic = message.conversation as? Conversation.Topic
        val payload = PushPayload(
            type = "message",
            realmUrl = account.realmUrl,
            userId = account.userId,
            realmName = session.state.value?.realmName.orEmpty(),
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
        notifications.showAsTest(account, payload)
        return note(notifications.importance(account.key, NotificationReason.of(payload, message.flags), message.conversation))
    }

    private fun note(realImportance: Int): TestNotificationNote? {
        val importance = notifications.testImportance()
        val filter = context.getSystemService(NotificationManager::class.java).currentInterruptionFilter
        return when {
            importance == NotificationManagerCompat.IMPORTANCE_NONE -> TestNotificationNote.OFF
            importance < NotificationManagerCompat.IMPORTANCE_HIGH -> TestNotificationNote.NO_POP_UP
            filter > NotificationManager.INTERRUPTION_FILTER_ALL -> TestNotificationNote.DO_NOT_DISTURB
            realImportance == NotificationManagerCompat.IMPORTANCE_NONE -> TestNotificationNote.REAL_IS_OFF
            realImportance < NotificationManagerCompat.IMPORTANCE_DEFAULT -> TestNotificationNote.REAL_IS_SILENT
            realImportance < NotificationManagerCompat.IMPORTANCE_HIGH -> TestNotificationNote.REAL_DOES_NOT_POP_UP
            else -> null
        }
    }

    /** As the server cuts it: 200 characters, then an ellipsis. */
    private fun pushContent(text: String) = if (text.length <= 200) text else text.take(200) + "…"
}
