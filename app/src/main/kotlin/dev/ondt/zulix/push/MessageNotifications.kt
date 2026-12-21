package dev.ondt.zulix.push

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import androidx.annotation.DrawableRes
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationChannelGroupCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.graphics.createBitmap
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
import dev.ondt.zulix.MainActivity
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.resolveRealmUrl
import dev.ondt.zulix.core.model.Conversation
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds

/**
 * Why Zulip notified you, which picks the Android channel, so Android's settings set the sound
 * and importance of each. In order of importance.
 */
enum class NotificationReason(val channelId: String) {
    DIRECT_MESSAGE("direct_messages"),

    /** You, or a group you're in. */
    MENTION("mentions"),

    /** @all, @everyone, @channel or @topic. */
    WILDCARD_MENTION("wildcard_mentions"),

    /** A followed topic, or a channel you get notifications for. The push can't tell which. */
    CHANNEL("channels"),
    ;

    companion object {
        fun of(channelId: String?) = entries.find { it.channelId == channelId }

        /** What the push alone tells. Only the message's flags tell mentions of you apart. */
        fun of(payload: PushPayload) = when {
            payload.channelId == null -> DIRECT_MESSAGE
            payload.mentionedUserGroupId != null -> MENTION
            else -> CHANNEL
        }
    }
}

/** One notification per conversation, with its recent messages inside. */
@Singleton
class MessageNotifications @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val manager = NotificationManagerCompat.from(context)

    /**
     * Direct messages and mentions pop up with a sound, the rest only sound. The single
     * channel of earlier versions goes, with whatever was set for it.
     */
    fun createChannels() {
        fun channel(reason: NotificationReason, importance: Int, name: Int, description: Int) =
            NotificationChannelCompat.Builder(reason.channelId, importance)
                .setGroup(GROUP_ID)
                .setName(context.getString(name))
                .setDescription(context.getString(description))
                .build()
        // Under one heading in Android's settings, rather than "Other".
        manager.createNotificationChannelGroup(
            NotificationChannelGroupCompat.Builder(GROUP_ID).setName(context.getString(R.string.notification_group_messages)).build(),
        )
        manager.createNotificationChannelsCompat(
            listOf(
                channel(
                    NotificationReason.DIRECT_MESSAGE,
                    NotificationManagerCompat.IMPORTANCE_HIGH,
                    R.string.notification_channel_direct,
                    R.string.notification_channel_direct_description,
                ),
                channel(
                    NotificationReason.MENTION,
                    NotificationManagerCompat.IMPORTANCE_HIGH,
                    R.string.notification_channel_mentions,
                    R.string.notification_channel_mentions_description,
                ),
                channel(
                    NotificationReason.WILDCARD_MENTION,
                    NotificationManagerCompat.IMPORTANCE_DEFAULT,
                    R.string.notification_channel_wildcard,
                    R.string.notification_channel_wildcard_description,
                ),
                channel(
                    NotificationReason.CHANNEL,
                    NotificationManagerCompat.IMPORTANCE_DEFAULT,
                    R.string.notification_channel_channels,
                    R.string.notification_channel_channels_description,
                ),
            ),
        )
        manager.deleteNotificationChannel(OLD_CHANNEL_ID)
    }

    /**
     * Android can't move a notification to another channel, so a more important message
     * (a mention in a topic already notified about) posts it again in the more important
     * channel. A less important one joins it quietly where it is: you were already alerted to
     * that conversation, and haven't looked yet.
     */
    suspend fun show(payload: PushPayload, reason: suspend () -> NotificationReason = { NotificationReason.of(payload) }) {
        val messageId = payload.messageId ?: return
        val conversation = payload.conversation
        val tag = tag(conversation)
        val title = when (conversation) {
            is Conversation.Topic -> "#${payload.channelName ?: "channel"} > ${conversation.topic}"

            // Groups can't list everyone: the push only has the other people's IDs.
            is Conversation.Direct ->
                if (conversation.otherUserIds.size > 1) context.getString(R.string.notification_group_dm) else null
        }
        val (avatar, newReason) = coroutineScope {
            val avatar = async { avatar(payload) }
            reason().let { avatar.await() to it }
        }
        val sender = Person.Builder()
            .setName(payload.senderName)
            .setKey(payload.senderId.toString())
            .setIcon(avatar?.let(IconCompat::createWithBitmap))
            .build()
        synchronized(this) {
            val active = active(tag)
            val style = active?.let(NotificationCompat.MessagingStyle::extractMessagingStyleFromNotification) ?: newStyle()
            if (style.messages.any { it.extras.getLong(EXTRA_MESSAGE_ID) == messageId }) return // delivered twice
            val oldReason = active?.let { NotificationReason.of(it.channelId) }
            val reason = listOfNotNull(oldReason, newReason).min()
            style.conversationTitle = title
            style.isGroupConversation = title != null
            style.addMessage(
                NotificationCompat.MessagingStyle.Message(payload.content, payload.time * 1000, sender)
                    .apply { extras.putLong(EXTRA_MESSAGE_ID, messageId) },
            )
            if (oldReason != null && reason != oldReason) manager.cancel(tag, ID)
            post(tag, build(style, conversation, reason, isSilent = oldReason != null && newReason > oldReason))
        }
    }

    /** The messages from others that [conversation]'s notification shows. */
    fun shownMessageIds(conversation: Conversation): List<Long> = activeStyle(tag(conversation))?.messages.orEmpty()
        .filter { it.person != null }
        .map { it.extras.getLong(EXTRA_MESSAGE_ID) }
        .filter { it != 0L }

    /**
     * Adds a reply sent from the notification as yours, as Android asks of messaging apps, so
     * you can reply again. One that failed stays in it with its text and a Try again button.
     * A reply that went through doesn't bring back a notification closed meanwhile.
     */
    fun showReply(conversation: Conversation, text: String, isSent: Boolean): Unit = synchronized(this) {
        val tag = tag(conversation)
        val active = active(tag)
        val old = active?.let(NotificationCompat.MessagingStyle::extractMessagingStyleFromNotification)
        if (old == null && isSent) return
        val reason = NotificationReason.of(active?.channelId)
            ?: if (conversation is Conversation.Direct) NotificationReason.DIRECT_MESSAGE else NotificationReason.CHANNEL
        val style = NotificationCompat.MessagingStyle(old?.user ?: you())
            .setConversationTitle(old?.conversationTitle)
            .setGroupConversation(old?.isGroupConversation ?: false)
        // A retried reply replaces its failed copy.
        old?.messages?.filterNot { it.extras.getString(EXTRA_FAILED_TEXT) == text }?.forEach(style::addMessage)
        val shown: CharSequence = if (isSent) {
            text
        } else {
            SpannableStringBuilder(text).append('\n').append(
                context.getString(R.string.notification_reply_failed),
                StyleSpan(Typeface.ITALIC),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        style.addMessage(
            NotificationCompat.MessagingStyle.Message(shown, System.currentTimeMillis(), null as Person?)
                .apply { if (!isSent) extras.putString(EXTRA_FAILED_TEXT, text) },
        )
        // A failure alerts, in case the shade was closed before it came.
        post(tag, build(style, conversation, reason, isSilent = isSent))
    }

    /** Drops messages read on another device, and whole conversations once nothing is left. */
    fun clear(messageIds: Collection<Long>) = synchronized(this) {
        val read = messageIds.toSet()
        for (status in context.getSystemService<NotificationManager>()!!.activeNotifications) {
            val notification = status.notification
            val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification) ?: continue
            val conversation = notification.extras.getString(EXTRA_CONVERSATION)?.let(::decodeConversation) ?: continue
            val left = style.messages.filterNot { it.extras.getLong(EXTRA_MESSAGE_ID) in read }
            if (left.size == style.messages.size) continue
            // A reply that couldn't be sent keeps it as it is, with what it answered.
            if (left.any { it.extras.containsKey(EXTRA_FAILED_TEXT) }) continue
            // Your own replies alone are nothing to be told about.
            if (left.none { it.person != null }) {
                manager.cancel(status.tag, ID)
            } else {
                val remaining = NotificationCompat.MessagingStyle(style.user)
                    .setConversationTitle(style.conversationTitle)
                    .setGroupConversation(style.isGroupConversation)
                left.forEach(remaining::addMessage)
                val reason = NotificationReason.of(notification.channelId) ?: NotificationReason.CHANNEL
                post(status.tag, build(remaining, conversation, reason, isSilent = true))
            }
        }
    }

    fun clear(conversation: Conversation) = manager.cancel(tag(conversation), ID)

    fun clearAll() = manager.cancelAll()

    fun showTest() = post(
        "test",
        // The channel that pops up, as you're waiting for it.
        NotificationCompat.Builder(context, NotificationReason.DIRECT_MESSAGE.channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.notification_accent))
            .setContentTitle(context.getString(R.string.notification_test_title))
            .setContentText(context.getString(R.string.notification_test_text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openApp(null))
            .build(),
    )

    private fun build(
        style: NotificationCompat.MessagingStyle,
        conversation: Conversation,
        reason: NotificationReason,
        isSilent: Boolean,
    ): Notification {
        val failed = style.messages.lastOrNull { it.person == null }?.extras?.getString(EXTRA_FAILED_TEXT)
        return NotificationCompat.Builder(context, reason.channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.notification_accent))
            .setStyle(style)
            .setLargeIcon(conversationIcon(conversation, style))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setWhen(style.messages.last().timestamp)
            .setAutoCancel(true)
            .setSilent(isSilent)
            .setContentIntent(openApp(conversation))
            .addAction(replyAction(conversation))
            .apply { if (failed != null) addAction(retryAction(conversation, failed)) }
            .addExtras(android.os.Bundle().apply { putString(EXTRA_CONVERSATION, encodeConversation(conversation)) })
            .build()
    }

    /** Android's inline reply. The receiver sends it without opening the app. */
    private fun replyAction(conversation: Conversation): NotificationCompat.Action {
        val input = RemoteInput.Builder(NotificationReplyReceiver.KEY_TEXT)
            .setLabel(context.getString(R.string.notification_reply))
            .build()
        // Mutable, so Android can add the typed text. Explicit, as Android 14 requires of those.
        val intent = PendingIntent.getBroadcast(
            context,
            0,
            replyIntent(conversation, NotificationReplyReceiver.ACTION_REPLY),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Action.Builder(R.drawable.ic_reply, context.getString(R.string.notification_reply), intent)
            .addRemoteInput(input)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            // Smart replies come from the watch itself or Android, never from a server.
            .setAllowGeneratedReplies(true)
            .extend(NotificationCompat.Action.WearableExtender().setHintDisplayActionInline(true))
            .build()
    }

    private fun retryAction(conversation: Conversation, text: String): NotificationCompat.Action {
        val intent = PendingIntent.getBroadcast(
            context,
            0,
            replyIntent(conversation, NotificationReplyReceiver.ACTION_RETRY).putExtra(NotificationReplyReceiver.EXTRA_TEXT, text),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Action.Builder(R.drawable.ic_send, context.getString(R.string.notification_reply_retry), intent)
            .setShowsUserInterface(false)
            .build()
    }

    private fun replyIntent(conversation: Conversation, action: String) = Intent(context, NotificationReplyReceiver::class.java)
        .setAction(action)
        // The data tells conversations apart, so one's reply can never go to another.
        .setData("conversation:${tag(conversation).hashCode()}".toUri())
        // Sooner, and with the shorter time limit NotificationReplyReceiver keeps within.
        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        .putExtra(EXTRA_CONVERSATION, encodeConversation(conversation))

    private fun you() = Person.Builder().setName(context.getString(R.string.you)).build()

    private fun newStyle() = NotificationCompat.MessagingStyle(you())

    /**
     * Says what kind of conversation this is, so a group can't be mistaken for one
     * person. Setting it also keeps Android from drawing its own pair of faces,
     * where a missing second one becomes a blank figure.
     */
    private fun conversationIcon(conversation: Conversation, style: NotificationCompat.MessagingStyle): Icon? = when {
        conversation is Conversation.Topic -> Icon.createWithBitmap(roundIcon(R.drawable.ic_hashtag, sizePx = 104))

        conversation is Conversation.Direct && conversation.otherUserIds.size > 1 ->
            Icon.createWithBitmap(roundIcon(R.drawable.ic_triple_users, sizePx = 128))

        else -> style.messages.last().person?.icon?.toIcon(context)
    }

    private fun roundIcon(@DrawableRes id: Int, sizePx: Int): Bitmap {
        val bitmap = createBitmap(ICON_PX, ICON_PX)
        val canvas = Canvas(bitmap)
        val half = ICON_PX / 2f
        canvas.drawCircle(
            half,
            half,
            half,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.notification_conversation) },
        )
        // Up and to the left a little, because Android puts the app's badge on the bottom right.
        val start = (ICON_PX - sizePx) / 2 - SYMBOL_SHIFT_PX
        context.getDrawable(id)!!.mutate().apply {
            setTint(Color.WHITE)
            setBounds(start, start, start + sizePx, start + sizePx)
        }.draw(canvas)
        return bitmap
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
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun post(tag: String, notification: Notification) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        manager.notify(tag, ID, notification)
    }

    private fun active(tag: String): Notification? =
        context.getSystemService<NotificationManager>()!!.activeNotifications.find { it.tag == tag }?.notification

    private fun activeStyle(tag: String): NotificationCompat.MessagingStyle? =
        active(tag)?.let(NotificationCompat.MessagingStyle::extractMessagingStyleFromNotification)

    /** Round, as Android would otherwise show it square. A late avatar isn't worth a late notification. */
    private suspend fun avatar(payload: PushPayload): Bitmap? = withTimeoutOrNull(2.seconds) {
        val url = payload.senderAvatarUrl?.let { resolveRealmUrl(payload.realmUrl, it) }
        val request = ImageRequest.Builder(context).data(url).size(ICON_PX).allowHardware(false)
            .transformations(CircleCropTransformation()).build()
        (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
    }

    companion object {
        private const val GROUP_ID = "messages"

        /** The one channel of earlier versions. */
        private const val OLD_CHANNEL_ID = "messages"
        private const val ID = 1
        private const val ICON_PX = 192
        private const val SYMBOL_SHIFT_PX = 7
        private const val EXTRA_MESSAGE_ID = "message_id"

        /** On a reply that couldn't be sent: what you typed. */
        private const val EXTRA_FAILED_TEXT = "failed_text"
        private const val EXTRA_CONVERSATION = "dev.ondt.zulix.CONVERSATION"

        /** The conversation a tapped notification was for. */
        fun conversation(intent: Intent): Conversation? = intent.getStringExtra(EXTRA_CONVERSATION)?.let(::decodeConversation)

        private fun tag(conversation: Conversation) = when (conversation) {
            is Conversation.Topic -> "topic:${conversation.channelId}:${conversation.topic.lowercase()}"
            is Conversation.Direct -> "dm:${conversation.otherUserIds.joinToString(",")}"
        }

        private fun encodeConversation(conversation: Conversation) = Json.encodeToString(Conversation.serializer(), conversation)

        private fun decodeConversation(json: String) = runCatching { Json.decodeFromString(Conversation.serializer(), json) }.getOrNull()
    }
}
