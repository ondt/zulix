package dev.ondt.zulip.push

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.transformations
import coil3.toBitmap
import coil3.transform.CircleCropTransformation
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulip.MainActivity
import dev.ondt.zulip.R
import dev.ondt.zulip.core.model.Conversation
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds

/** One notification per conversation, with its recent messages inside. */
@Singleton
class MessageNotifications @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val manager = NotificationManagerCompat.from(context)

    fun createChannel() = manager.createNotificationChannel(
        NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_HIGH)
            .setName(context.getString(R.string.notification_channel_messages))
            .build())

    suspend fun show(payload: PushPayload) {
        val messageId = payload.messageId ?: return
        val conversation = payload.conversation
        val tag = tag(conversation)
        val title = when (conversation) {
            is Conversation.Topic -> "#${payload.channelName ?: "channel"} > ${conversation.topic}"
            // Groups can't list everyone: the push only has the other people's IDs.
            is Conversation.Direct ->
                if (conversation.otherUserIds.size > 1) context.getString(R.string.notification_group_dm) else null
        }
        val style = active(tag)?.let(NotificationCompat.MessagingStyle::extractMessagingStyleFromNotification)
            ?: NotificationCompat.MessagingStyle(Person.Builder().setName(context.getString(R.string.you)).build())
        if (style.messages.any { it.extras.getLong(EXTRA_MESSAGE_ID) == messageId }) return // delivered twice

        val sender = Person.Builder()
            .setName(payload.senderName)
            .setKey(payload.senderId.toString())
            .setIcon(avatar(payload)?.let(IconCompat::createWithBitmap))
            .build()
        style.conversationTitle = title
        style.isGroupConversation = title != null
        style.addMessage(NotificationCompat.MessagingStyle.Message(payload.content, payload.time * 1000, sender)
            .apply { extras.putLong(EXTRA_MESSAGE_ID, messageId) })
        post(tag, build(style, conversation, isSilent = false))
    }

    /** Drops messages read on another device, and whole conversations once nothing is left. */
    fun clear(messageIds: Collection<Long>) {
        val read = messageIds.toSet()
        for (status in context.getSystemService<NotificationManager>()!!.activeNotifications) {
            val notification = status.notification
            val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification) ?: continue
            val conversation = notification.extras.getString(EXTRA_CONVERSATION)?.let(::decodeConversation) ?: continue
            val left = style.messages.filterNot { it.extras.getLong(EXTRA_MESSAGE_ID) in read }
            if (left.size == style.messages.size) continue
            if (left.isEmpty()) {
                manager.cancel(status.tag, ID)
            } else {
                val remaining = NotificationCompat.MessagingStyle(style.user)
                    .setConversationTitle(style.conversationTitle)
                    .setGroupConversation(style.isGroupConversation)
                left.forEach(remaining::addMessage)
                post(status.tag, build(remaining, conversation, isSilent = true))
            }
        }
    }

    fun clear(conversation: Conversation) = manager.cancel(tag(conversation), ID)

    fun clearAll() = manager.cancelAll()

    fun showTest() = post("test", NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(context.getString(R.string.notification_test_title))
        .setContentText(context.getString(R.string.notification_test_text))
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setAutoCancel(true)
        .setContentIntent(openApp(null))
        .build())

    private fun build(style: NotificationCompat.MessagingStyle, conversation: Conversation, isSilent: Boolean) =
        NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setStyle(style)
            .setLargeIcon(style.onlySenderIcon()?.toIcon(context))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setWhen(style.messages.last().timestamp)
            .setAutoCancel(true)
            .setSilent(isSilent)
            .setContentIntent(openApp(conversation))
            .addExtras(android.os.Bundle().apply { putString(EXTRA_CONVERSATION, encodeConversation(conversation)) })
            .build()

    /**
     * The sender's picture while only one person has written. Without it, Android
     * draws two people for a group and makes the second one a blank figure.
     */
    private fun NotificationCompat.MessagingStyle.onlySenderIcon(): IconCompat? {
        val senders = messages.map { it.person }
        return senders.last()?.icon?.takeIf { senders.distinctBy { it?.key }.size == 1 }
    }

    private fun openApp(conversation: Conversation?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (conversation != null) {
            // The data only tells otherwise equal intents apart.
            intent.setData("conversation:${tag(conversation).hashCode()}".toUri())
                .putExtra(EXTRA_CONVERSATION, encodeConversation(conversation))
        }
        return PendingIntent.getActivity(context, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun post(tag: String, notification: Notification) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        manager.notify(tag, ID, notification)
    }

    private fun active(tag: String): Notification? =
        context.getSystemService<NotificationManager>()!!.activeNotifications.find { it.tag == tag }?.notification

    /** Round, as Android would otherwise show it square. A late avatar isn't worth a late notification. */
    private suspend fun avatar(payload: PushPayload): Bitmap? = withTimeoutOrNull(2.seconds) {
        val url = payload.senderAvatarUrl?.let { URI(payload.realmUrl).resolve(it).toString() }
        val request = ImageRequest.Builder(context).data(url).size(AVATAR_PX).allowHardware(false)
            .transformations(CircleCropTransformation()).build()
        (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
    }

    companion object {
        const val CHANNEL_ID = "messages"
        private const val ID = 1
        private const val AVATAR_PX = 192
        private const val EXTRA_MESSAGE_ID = "message_id"
        private const val EXTRA_CONVERSATION = "dev.ondt.zulip.CONVERSATION"

        /** The conversation a tapped notification was for. */
        fun conversation(intent: Intent): Conversation? =
            intent.getStringExtra(EXTRA_CONVERSATION)?.let(::decodeConversation)

        private fun tag(conversation: Conversation) = when (conversation) {
            is Conversation.Topic -> "topic:${conversation.channelId}:${conversation.topic.lowercase()}"
            is Conversation.Direct -> "dm:${conversation.otherUserIds.joinToString(",")}"
        }

        private fun encodeConversation(conversation: Conversation) =
            Json.encodeToString(Conversation.serializer(), conversation)

        private fun decodeConversation(json: String) =
            runCatching { Json.decodeFromString(Conversation.serializer(), json) }.getOrNull()
    }
}
