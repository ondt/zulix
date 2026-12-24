package dev.ondt.zulix.push

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Build
import android.os.PersistableBundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.util.Log
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationChannelGroupCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.core.content.LocusIdCompat
import androidx.core.content.getSystemService
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.applyCanvas
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.BubbleActivity
import dev.ondt.zulix.R
import dev.ondt.zulix.ZulixActivity
import dev.ondt.zulix.core.content.resolveRealmUrl
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.RESOLVED_TOPIC_PREFIX
import dev.ondt.zulix.core.session.GENERAL_CHAT
import dev.ondt.zulix.core.session.Named
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.TopicMove
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.session.shortNames
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AvatarStore
import dev.ondt.zulix.data.debug.NetworkSimulation
import dev.ondt.zulix.ui.components.channelSymbol
import dev.ondt.zulix.ui.theme.DarkColors
import dev.ondt.zulix.ui.theme.LightColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import androidx.compose.ui.graphics.Color as ComposeColor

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

        /** What the push and the message's flags tell together. */
        fun of(payload: PushPayload, flags: Collection<String>) = when {
            payload.channelId == null -> DIRECT_MESSAGE
            "mentioned" in flags || payload.mentionedUserGroupId != null -> MENTION
            flags.any { it in WILDCARD_FLAGS } -> WILDCARD_MENTION
            else -> CHANNEL
        }

        private val WILDCARD_FLAGS = setOf("stream_wildcard_mentioned", "topic_wildcard_mentioned", "wildcard_mentioned")
    }
}

/** A notification that was shown, for [reason], as far as Android's settings let it. */
class Posted(val reason: NotificationReason, val isSilent: Boolean = false)

/** One notification per conversation, with its recent messages inside. */
@Singleton
class MessageNotifications @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val channelLooks: ChannelLooks = ChannelLooks(context),
    private val names: PeopleNames = PeopleNames(context),
    private val shortcutNames: ShortcutNames = ShortcutNames(context),
) {
    private val manager = NotificationManagerCompat.from(context)

    /** The account logged in. Null until that's known, as when Android starts the app only for a notification's button. */
    @Volatile var owner: ShortcutOwner? = null

    private fun PushPayload.owner() = ShortcutOwner(realmUrl, userId, realmName)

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
     *
     * Returns null if the message is in a notification already.
     */
    suspend fun show(payload: PushPayload, reason: suspend () -> NotificationReason = { NotificationReason.of(payload) }): Posted? {
        val messageId = payload.messageId ?: return null
        owner = payload.owner()
        val conversation = payload.conversation
        val tag = tag(conversation)
        val (sender, newReason) = coroutineScope {
            val sender = async { sender(payload) }
            reason().let { sender.await() to it }
        }
        val areNamesShort = shortcutNames.areShort.first()
        synchronized(this) {
            val active = active(tag)
            val activeStyle = active?.let(NotificationCompat.MessagingStyle::extractMessagingStyleFromNotification)
            if (activeStyle?.messages.orEmpty().any { it.extras.getLong(EXTRA_MESSAGE_ID) == messageId }) return null // delivered twice
            // What a bubble kept after it was read isn't news.
            val style = activeStyle?.copy { !it.extras.getBoolean(EXTRA_READ) } ?: newStyle()
            val activeReason = active?.let { NotificationReason.of(it.channelId) }
            val oldReason = activeReason?.takeIf { style.messages.isNotEmpty() }
            val reason = listOfNotNull(oldReason, newReason).min()
            style.add(payload, messageId, sender.person)
            if (activeReason != null && reason != activeReason) manager.cancel(tag, ID)
            pushShortcut(payload, sender, areNamesShort)
            val isSilent = oldReason != null && newReason > oldReason
            post(tag, conversation, build(style, conversation, reason.channelId, isSilent))
            return Posted(reason, isSilent)
        }
    }

    /**
     * Shows [payload] as [show] would, but so that it always pops up, however often it's asked for:
     * in [TEST_CHANNEL_ID], and apart from the conversation's real notification, which it leaves
     * as it is.
     */
    suspend fun showAsTest(payload: PushPayload) {
        val messageId = payload.messageId ?: return
        owner = payload.owner()
        val conversation = payload.conversation
        val tag = testTag(conversation)
        val sender = sender(payload)
        val areNamesShort = shortcutNames.areShort.first()
        synchronized(this) {
            manager.createNotificationChannel(
                NotificationChannelCompat.Builder(TEST_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_HIGH)
                    .setName(context.getString(R.string.notification_channel_test))
                    .setDescription(context.getString(R.string.notification_channel_test_description))
                    .build(),
            )
            val style = activeStyle(tag)?.copy { it.extras.getLong(EXTRA_MESSAGE_ID) != messageId } ?: newStyle()
            style.add(payload, messageId, sender.person)
            pushShortcut(payload, sender, areNamesShort)
            post(tag, conversation, build(style, conversation, TEST_CHANNEL_ID, isSilent = false))
        }
    }

    /** Takes the test ones with it. Android remembers what was set for the channel, should it come back. */
    fun deleteTestChannel() = manager.deleteNotificationChannel(TEST_CHANNEL_ID)

    /** How much Android's settings let test ones stand out. */
    fun testImportance() = manager.getNotificationChannelCompat(TEST_CHANNEL_ID)?.importance ?: NotificationManagerCompat.IMPORTANCE_NONE

    /** The same for real ones for [reason] in [conversation], which can have settings of its own. */
    fun importance(reason: NotificationReason, conversation: Conversation): Int {
        val channel = manager.getNotificationChannelCompat(reason.channelId, shortcutId(conversation))
        val isGroupOff = manager.getNotificationChannelGroupCompat(GROUP_ID)?.isBlocked == true
        return channel?.importance?.takeUnless { isGroupOff } ?: NotificationManagerCompat.IMPORTANCE_NONE
    }

    private class Sender(val person: Person, val picture: Bitmap?)

    private suspend fun sender(payload: PushPayload) =
        sender(payload.senderId, payload.senderName, payload.realmUrl, payload.senderAvatarUrl)

    private suspend fun sender(userId: Int, name: String, realmUrl: String, avatarUrl: String?): Sender {
        val picture = avatar(realmUrl, avatarUrl)
        val person = Person.Builder()
            .setName(name)
            .setKey(userId.toString())
            // Round, as Android would otherwise show it square.
            .setIcon(picture?.let { IconCompat.createWithBitmap(round(it)) })
            .build()
        return Sender(person, picture)
    }

    private fun NotificationCompat.MessagingStyle.add(payload: PushPayload, messageId: Long, sender: Person) {
        val conversation = payload.conversation
        isGroupConversation = conversation is Conversation.Topic || conversation.isGroup
        // With one person, Android shows the sender's name.
        conversationTitle = when {
            conversation.isGroup -> context.getString(R.string.notification_group_dm)
            conversation is Conversation.Topic -> title(conversation, payload.channelName)
            else -> null
        }
        addMessage(
            NotificationCompat.MessagingStyle.Message(payload.content, payload.time * 1000, sender)
                .apply { extras.putLong(EXTRA_MESSAGE_ID, messageId) },
        )
    }

    /** What a conversation's shortcut in the launcher is called. [short] is for where [full] doesn't fit, if it can be much longer. */
    private class Title(val full: String, val short: String = full)

    private fun title(payload: PushPayload, areNamesShort: Boolean): Title = when (val conversation = payload.conversation) {
        is Conversation.Topic -> topicTitle(conversation, payload.channelName)

        is Conversation.Direct -> title(conversation, areNamesShort, payload)
            ?: Title(if (conversation.isGroup) context.getString(R.string.notification_group_dm) else payload.senderName)
    }

    private fun title(topic: Conversation.Topic, channelName: String?) = "#${channelName ?: "channel"} > ${shownTopic(topic.topic)}"

    /**
     * Below an icon on the home screen there's only room for the topic's name. Android has the long label everywhere
     * else, as the title of the topic's notification too, except where it doesn't fit in the launcher's menu.
     */
    private fun topicTitle(topic: Conversation.Topic, channelName: String?) = Title(title(topic, channelName), shownTopic(topic.topic))

    /** Messages with yourself, which no push is about, are called as in the Direct tab. */
    private fun titleWithYourself(name: String) = Title("$name ${context.getString(R.string.you_marker)}")

    /**
     * The other people's names, in the Direct tab's order, and in a group shortened if [areShort]. Those whose names
     * aren't known, as after the cache was cleared, are counted: "Aaron and 2 others". [payload] has the sender's.
     * Null if no name is known.
     */
    private fun title(conversation: Conversation.Direct, areShort: Boolean, payload: PushPayload? = null): Title? {
        val others = conversation.otherUserIds
        val people = others.mapNotNull { id ->
            val name = payload?.senderName?.takeIf { id == payload.senderId && it.isNotBlank() } ?: names.of(id)
            name?.let { Named(it, names.isPerson(id)) }
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        if (people.isEmpty()) return null
        val known = if (areShort && conversation.isGroup) shortNames(people) else people.map { it.name }
        val list = RealmState.listNames(known)
        if (others.size == 1) return Title(list)
        val unknown = others.size - known.size
        val full = if (unknown == 0) {
            list
        } else {
            context.resources.getQuantityString(R.plurals.notification_group_others, unknown, list, unknown)
        }
        fun short(count: Int): String {
            val first = RealmState.listNames(known.take(count))
            val rest = others.size - count
            return if (rest == 0) first else context.getString(R.string.notification_group_short, first, rest)
        }
        // As many as fit, for groups with the same first people.
        val counts = known.size downTo minOf(SHORT_NAMES, known.size)
        return Title(full, short(counts.find { short(it).length <= SHORT_LENGTH } ?: counts.last))
    }

    private val Conversation.isGroup get() = this is Conversation.Direct && otherUserIds.size > 1

    /** Android draws notifications, with its own fonts only. Its lighter check is the closest to Zulip's icon. */
    private fun shownTopic(topic: String) =
        if (topic.startsWith(RESOLVED_TOPIC_PREFIX)) "✓ ${topic.removePrefix(RESOLVED_TOPIC_PREFIX)}" else topic.ifEmpty { GENERAL_CHAT }

    /** Whether Android lets the app show notifications at all. */
    fun areAllowed() = manager.areNotificationsEnabled()

    /** Whether those for [reason] are turned off in Android's settings. */
    fun isOff(reason: NotificationReason) =
        manager.getNotificationChannelCompat(reason.channelId)?.importance == NotificationManagerCompat.IMPORTANCE_NONE

    /** The messages from others that [conversation]'s notification shows, and a test one. */
    fun shownMessageIds(conversation: Conversation): List<Long> = listOf(tag(conversation), testTag(conversation))
        .flatMap { activeStyle(it)?.messages.orEmpty() }
        .filter { it.person != null && !it.extras.getBoolean(EXTRA_READ) }
        .map { it.extras.getLong(EXTRA_MESSAGE_ID) }
        .filter { it != 0L }
        .distinct()

    /**
     * Adds a reply sent from the notification as yours, as Android asks of messaging apps, so
     * you can reply again. One that failed stays in it with its text and a Try again button.
     * A reply that went through doesn't bring back a notification closed meanwhile.
     */
    fun showReply(conversation: Conversation, text: String, isSent: Boolean): Unit = synchronized(this) {
        val hasTest = active(testTag(conversation)) != null
        // Either may be the one replied from, and Android shows that one as busy until it's posted again.
        if (hasTest) showReply(testTag(conversation), conversation, text, isSent)
        if (!hasTest || active(tag(conversation)) != null) showReply(tag(conversation), conversation, text, isSent)
    }

    private fun showReply(tag: String, conversation: Conversation, text: String, isSent: Boolean) {
        val active = active(tag)
        val old = active?.let(NotificationCompat.MessagingStyle::extractMessagingStyleFromNotification)
        if (old == null && isSent) return
        val reason = if (conversation is Conversation.Direct) NotificationReason.DIRECT_MESSAGE else NotificationReason.CHANNEL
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
        post(tag, conversation, build(style, conversation, active?.channelId ?: reason.channelId, isSilent = isSent))
    }

    /** Drops messages read on another device, and whole conversations once nothing is left. Returns how many messages went. */
    fun clear(messageIds: Collection<Long>): Int = synchronized(this) {
        val read = messageIds.toSet()
        var count = 0
        for (status in context.getSystemService<NotificationManager>()!!.activeNotifications) {
            val notification = status.notification
            val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification) ?: continue
            val conversation = notification.extras.getString(EXTRA_CONVERSATION)?.let(::decodeConversation) ?: continue
            val left = style.messages.filterNot { it.extras.getLong(EXTRA_MESSAGE_ID) in read }
            if (left.size == style.messages.size) continue
            // A reply that couldn't be sent keeps it as it is, with what it answered.
            if (left.any { it.extras.containsKey(EXTRA_FAILED_TEXT) }) continue
            count += style.messages.size - left.size
            // Your own replies alone are nothing to be told about.
            if (left.none { it.person != null && !it.extras.getBoolean(EXTRA_READ) }) {
                retire(status.tag, notification)
            } else {
                val rebuilt = build(style.copy { it in left }, conversation, notification.channelId, isSilent = true)
                post(status.tag, conversation, rebuilt)
            }
        }
        count
    }

    fun clear(conversation: Conversation) = synchronized(this) {
        for (tag in listOf(tag(conversation), testTag(conversation))) active(tag)?.let { retire(tag, it) }
    }

    /**
     * Ends a conversation's notification. Cancelling one shown as a bubble would close the
     * bubble, so that one stays with only its last message, marked read and hidden from the
     * shade, until you close the bubble.
     */
    private fun retire(tag: String, notification: Notification) {
        val isBubble = Build.VERSION.SDK_INT >= 29 && notification.flags and Notification.FLAG_BUBBLE != 0
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        val last = style?.messages?.lastOrNull()
        val conversation = notification.extras.getString(EXTRA_CONVERSATION)?.let(::decodeConversation)
        if (!isBubble || last == null || conversation == null) return manager.cancel(tag, ID)
        val isRetired = style.messages.size == 1 && last.extras.getBoolean(EXTRA_READ) &&
            NotificationCompat.getBubbleMetadata(notification)?.isNotificationSuppressed == true
        if (isRetired) return
        last.extras.putBoolean(EXTRA_READ, true)
        val rebuilt = build(style.copy { it === last }, conversation, notification.channelId, isSilent = true, isRead = true)
        post(tag, conversation, rebuilt)
    }

    private fun NotificationCompat.MessagingStyle.copy(keep: (NotificationCompat.MessagingStyle.Message) -> Boolean) =
        NotificationCompat.MessagingStyle(user)
            .setConversationTitle(conversationTitle)
            .setGroupConversation(isGroupConversation)
            .also { copy -> messages.filter(keep).forEach(copy::addMessage) }

    fun showTest() = post(
        "test",
        conversation = null,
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
        channelId: String,
        isSilent: Boolean,
        /** Kept only for its bubble: hidden from the shade. */
        isRead: Boolean = false,
    ): Notification {
        val failed = style.messages.lastOrNull { it.person == null }?.extras?.getString(EXTRA_FAILED_TEXT)
        val unread = style.messages.count { it.person != null && !it.extras.getBoolean(EXTRA_READ) }
        val isTest = channelId == TEST_CHANNEL_ID
        // Android doesn't pop up what's over a day old. A real one comes when its message is new.
        val time = if (isTest) System.currentTimeMillis() else style.messages.last().timestamp
        return NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.notification_accent))
            .setStyle(style)
            .setLargeIcon(conversationIcon(conversation, style))
            .setShortcutId(shortcutId(conversation))
            .setLocusId(locusId(conversation))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(channelId, unread, time))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setWhen(time)
            .setAutoCancel(true)
            .setSilent(isSilent)
            .setOnlyAlertOnce(isRead)
            .setContentIntent(openApp(conversation))
            // Android doesn't pop up a bubble, and the real one may have the conversation's.
            .setBubbleMetadata(if (isTest) null else bubble(conversation, isRead))
            .addAction(replyAction(conversation))
            .apply { if (failed != null) addAction(retryAction(conversation, failed)) }
            .addExtras(android.os.Bundle().apply { putString(EXTRA_CONVERSATION, encodeConversation(conversation)) })
            .build()
            .let { if (Build.VERSION.SDK_INT >= 31) it.withSuppressableBubble() else it }
    }

    /**
     * Lets Android hide the bubble while the app shows its conversation (ZulixActivity sets the
     * notification's locus on itself then), and bring it back once it doesn't. NotificationCompat
     * can't ask for that, so the platform's builder adds it to the finished notification.
     */
    @RequiresApi(31)
    private fun Notification.withSuppressableBubble(): Notification {
        val bubble = bubbleMetadata ?: return this
        val intent = bubble.intent ?: return this
        val icon = bubble.icon ?: return this
        val suppressable = Notification.BubbleMetadata.Builder(intent, icon)
            .setDesiredHeight(bubble.desiredHeight)
            .setSuppressNotification(bubble.isNotificationSuppressed)
            .setSuppressableBubble(true)
            .build()
        return Notification.Builder.recoverBuilder(context, this).setBubbleMetadata(suppressable).build()
    }

    /**
     * What a locked screen shows when it hides sensitive content: only how many messages came.
     * Channel, topic and people's names stay hidden too, as they often tell what it's about.
     */
    private fun publicVersion(channelId: String, unread: Int, time: Long): Notification {
        val count = unread.coerceAtLeast(1)
        return NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.notification_accent))
            .setContentTitle(context.resources.getQuantityString(R.plurals.notification_public_messages, count, count))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setWhen(time)
            .build()
    }

    /**
     * Lets Android show the conversation as a bubble, where you allow it. Expanding one is left
     * to you, and Android hides the notification from the shade itself while it's expanded.
     * Android shows the shortcut's picture on it; the icon here is only required.
     */
    private fun bubble(conversation: Conversation, isRead: Boolean): NotificationCompat.BubbleMetadata {
        // Mutable, as Android requires of a bubble's intent.
        val intent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, BubbleActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .setData("conversation:${tag(conversation).hashCode()}".toUri())
                .putExtra(EXTRA_CONVERSATION, encodeConversation(conversation)),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.BubbleMetadata.Builder(intent, IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setDesiredHeight(BUBBLE_HEIGHT_DP)
            .setSuppressNotification(isRead)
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
        return NotificationCompat.Action.Builder(R.drawable.ic_symbol_reply, context.getString(R.string.notification_reply), intent)
            .addRemoteInput(input)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            // No suggested replies from Android or a watch: they rarely fit a Zulip conversation.
            .setAllowGeneratedReplies(false)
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
        return NotificationCompat.Action.Builder(
            R.drawable.ic_symbol_send_filled,
            context.getString(R.string.notification_reply_retry),
            intent,
        )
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
    private fun conversationIcon(conversation: Conversation, style: NotificationCompat.MessagingStyle): Icon? =
        symbol(conversation)?.let { Icon.createWithBitmap(round(it)) }
            ?: style.messages.last().person?.icon?.toIcon(context)

    /**
     * Makes the notification a conversation, which Android 11 and later show with the
     * shortcut's icon and label. The launcher lists the latest in its menu for Zulix too. A group's
     * is only for the launcher, as its notification has one of its own ([withGroupShortcut]).
     */
    private fun pushShortcut(payload: PushPayload, sender: Sender, areNamesShort: Boolean) {
        val shortcut = launcherShortcut(payload.conversation, title(payload, areNamesShort), sender).build()
        runCatching { ShortcutManagerCompat.pushDynamicShortcut(context, shortcut) }
            .onFailure { Log.w("MessageNotifications", "Couldn't add a conversation shortcut: ${it::class.simpleName}") }
    }

    /** [person] is who a conversation with one person is with. */
    private fun launcherShortcut(conversation: Conversation, title: Title, person: Sender?): ShortcutInfoCompat.Builder {
        val symbol = symbol(conversation)
        val picture = person?.picture.takeIf { symbol == null }
        return ShortcutInfoCompat.Builder(context, launcherId(conversation))
            .setShortLabel(title.short.ifBlank { context.getString(R.string.app_name) })
            // Launchers show it where it fits, and the short one elsewhere. Always set for a group or topic, as
            // Android can change it later, but not take it away.
            .apply { if (conversation.isGroup || conversation is Conversation.Topic) setLongLabel(title.full) }
            .setLongLived(true)
            .setLocusId(locusId(conversation))
            .setIntent(openIntent(conversation))
            .apply {
                if (symbol == null && person != null) setPerson(person.person)
                setIcon(IconCompat.createWithAdaptiveBitmap(picture?.let(::filling) ?: filling(symbol ?: noPicture())))
                // Without the picture, the next start of the app tries again.
                if (symbol != null || picture != null) {
                    setExtras(drawnExtras((conversation as? Conversation.Topic)?.let { channelLooks.of(it.channelId) }))
                }
            }
    }

    /** What a shortcut remembers of how its icon was drawn. A topic's or channel's also has the channel's [look]. */
    private fun drawnExtras(look: ChannelLooks.Look?, old: PersistableBundle? = null) =
        // Replaces all of them, and some versions of Android have more in there.
        PersistableBundle(old ?: PersistableBundle()).apply {
            putInt(EXTRA_LOOK, LOOK)
            if (look != null) putString(EXTRA_CHANNEL_LOOK, look.toString())
        }

    /**
     * The id of [conversation]'s shortcut in the launcher, which can't change. It's the [tag], unless the topic was
     * moved since ([onTopicMoved]), or another shortcut has that id: one of a topic that moved away from there, or one
     * on the home screen from another account, where the same numbers mean other people.
     */
    private fun launcherId(conversation: Conversation) = launcherId(tag(conversation)) { conversation(it) == conversation }

    private fun launcherId(tag: String, opensIt: (Intent) -> Boolean): String {
        val all = allShortcuts().filterNot { it.id.startsWith(GROUP_SHORTCUT) }
        val own = all.filter { it.isOwn() && opensIt(it.intent) }.map { it.id }
        val ids = generateSequence(1) { it + 1 }.map { if (it == 1) tag else "$it:$tag" }
        return ids.first().takeIf { it in own } ?: own.firstOrNull() ?: ids.first { id -> all.none { it.id == id } }
    }

    /**
     * The shortcut a conversation's notification refers to, by which Android also keeps the settings for it:
     * the launcher's, or a group's own ([withGroupShortcut]).
     */
    private fun shortcutId(conversation: Conversation) =
        if (conversation.isGroup) GROUP_SHORTCUT + tag(conversation) else launcherId(conversation)

    /** Takes the shortcuts of a topic along to its new name or channel, so that they don't open an empty one. */
    fun onTopicMoved(move: TopicMove, realm: RealmState?): Unit = synchronized(this) {
        if (!move.isWhole) return
        runCatching {
            val title = topicTitle(move.to, realm?.channel(move.to.channelId)?.name)
            val moved = shortcuts().filter { conversation(it.intent) == move.from }.map {
                ShortcutInfo.Builder(context, it.id)
                    .setShortLabel(title.short)
                    .setLongLabel(title.full)
                    .setIntent(openIntent(move.to))
                    .setIcon(Icon.createWithAdaptiveBitmap(filling(symbol(move.to)!!)))
                    .build()
            }
            if (moved.isNotEmpty()) context.getSystemService<ShortcutManager>()!!.updateShortcuts(moved)
        }.onFailure { Log.w("MessageNotifications", "Couldn't move a topic's shortcuts: ${it::class.simpleName}") }
    }

    /** Whether the launcher lets apps ask to put something on the home screen. */
    fun canPin(): Boolean = ShortcutManagerCompat.isRequestPinShortcutSupported(context)

    /**
     * Has Android ask you to put [conversation] on the home screen: the shortcut its notifications have in the launcher,
     * or else a new one, which Android then keeps out of the launcher's menu. One that's there already can be
     * put there once more. Waits a moment for the person's picture. Returns false if the launcher can't be asked.
     */
    suspend fun requestPin(conversation: Conversation, realm: RealmState, realmUrl: String): Boolean {
        val areNamesShort = shortcutNames.areShort.first()
        val user = (conversation as? Conversation.Direct)?.recipientIds(realm.selfUserId)?.singleOrNull()?.let { realm.users[it] }
        val person = user?.let { sender(it.id, it.name, realmUrl, it.avatarUrl) }
        val title = when (conversation) {
            is Conversation.Topic -> topicTitle(conversation, realm.channel(conversation.channelId)?.name)

            is Conversation.Direct -> if (conversation.otherUserIds.isEmpty()) {
                titleWithYourself(realm.userName(realm.selfUserId))
            } else {
                title(conversation, areNamesShort) ?: Title(realm.directName(conversation))
            }
        }
        // A picture the shortcut may have already isn't given up for none.
        return askToPin(isDrawn = symbol(conversation) != null || person?.picture != null) { launcherShortcut(conversation, title, person) }
    }

    /** The same for a channel, whose shortcut opens its topics. Only the home screen ever has it, as nothing is posted for a channel. */
    fun requestPin(channel: Channel): Boolean = askToPin(isDrawn = true) {
        ShortcutInfoCompat.Builder(context, launcherId("channel:${channel.id}") { channelId(it) == channel.id })
            .setShortLabel(channel.name)
            .setIntent(openIntent(channel.id))
            .setIcon(IconCompat.createWithAdaptiveBitmap(filling(symbol(channel.look()))))
            .setExtras(drawnExtras(channel.look()))
    }

    private fun askToPin(isDrawn: Boolean, create: () -> ShortcutInfoCompat.Builder): Boolean = synchronized(this) {
        runCatching {
            val shortcut = create()
            val old = shortcuts().find { it.id == shortcut.build().id }
            if (old != null) {
                shortcut.setRank(old.rank)
                // Android asks with the old one as it is.
                if (isDrawn) ShortcutManagerCompat.updateShortcuts(context, listOf(shortcut.build()))
            }
            // Android would tell of one that's there already before you answer.
            val callback = if (old?.isPinned == true) null else PinnedReceiver.pendingIntent(context).intentSender
            ShortcutManagerCompat.requestPinShortcut(context, shortcut.build(), callback)
        }.getOrElse {
            Log.w("MessageNotifications", "Couldn't ask for a shortcut on the home screen: ${it::class.simpleName}")
            false
        }
    }

    /**
     * Runs [post], which posts a group's notification, with the shortcut it refers to there. Android puts the
     * label of a notification's shortcut in place of the title, so one shortcut can't say "Group DM" there and the
     * people's names in the launcher. Android has no working way to hide a shortcut from the launcher only
     * (setExcludedFromSurfaces keeps it from existing), but it keeps a long-lived one for as long as a notification,
     * bubble or setting needs it, and NotificationManagerService does that before notify() returns, so that apps
     * can take the shortcut out of the launcher right after posting.
     */
    private fun withGroupShortcut(conversation: Conversation, post: () -> Unit) {
        // Before Android 11, notifications don't use their shortcut.
        if (Build.VERSION.SDK_INT < 30) return post()
        val id = shortcutId(conversation)
        val shortcut = ShortcutInfoCompat.Builder(context, id)
            .setShortLabel(context.getString(R.string.notification_group_dm))
            .setLongLived(true)
            .setLocusId(locusId(conversation))
            .setIntent(openIntent(conversation))
            .setIcon(IconCompat.createWithAdaptiveBitmap(filling(symbol(conversation)!!)))
            .setExtras(PersistableBundle().apply { putInt(EXTRA_LOOK, LOOK) })
            .build()
        runCatching { ShortcutManagerCompat.pushDynamicShortcut(context, shortcut) }
            .onFailure { Log.w("MessageNotifications", "Couldn't add a group's shortcut: ${it::class.simpleName}") }
        try {
            post()
        } finally {
            runCatching { ShortcutManagerCompat.removeDynamicShortcuts(context, listOf(id)) }
        }
    }

    /**
     * Gives the shortcuts of direct conversations the names people have now, as short as you chose, also those on the home
     * screen, which a new message may never come for.
     *
     * Returns false if Android refused: while the app isn't on screen, it may only do this ten times a day.
     */
    suspend fun renameShortcuts(): Boolean {
        val areNamesShort = shortcutNames.areShort.first()
        return synchronized(this) { renameShortcuts(areNamesShort) }
    }

    private fun renameShortcuts(areNamesShort: Boolean): Boolean = runCatching {
        val renamed = shortcuts().mapNotNull { renamed(it, areNamesShort) }
        renamed.isEmpty() || context.getSystemService<ShortcutManager>()!!.updateShortcuts(renamed)
    }.getOrElse {
        Log.w("MessageNotifications", "Couldn't rename the conversations' shortcuts: ${it::class.simpleName}")
        true // trying again wouldn't help
    }

    /** What to change of [shortcut], as Android leaves alone what isn't set. Null if its names are right. */
    private fun renamed(shortcut: ShortcutInfoCompat, areNamesShort: Boolean): ShortcutInfo? {
        val conversation = conversation(shortcut.intent) as? Conversation.Direct ?: return null
        if (shortcut.id.startsWith(GROUP_SHORTCUT)) return null
        val title = title(conversation, areNamesShort) ?: return null
        val long = title.full.takeIf { conversation.isGroup }
        if (shortcut.shortLabel.toString() == title.short && shortcut.longLabel?.toString() == long) return null
        return ShortcutInfo.Builder(context, shortcut.id)
            .setShortLabel(title.short)
            .apply { if (long != null) setLongLabel(long) }
            .build()
    }

    /** This account's in the launcher's menu and on the home screen, and those Android keeps for notifications and bubbles. */
    private fun shortcuts() = allShortcuts().filter { it.isOwn() }

    /** Those an earlier version made don't say whose they are, until [refreshShortcuts] sees to that. */
    private fun ShortcutInfoCompat.isOwn(): Boolean {
        val account = owner ?: return true
        return ShortcutOwner.of(intent)?.isSameAccount(account) != false
    }

    /** Also those on the home screen of accounts that logged out. */
    private fun allShortcuts() = ShortcutManagerCompat.getShortcuts(
        context,
        ShortcutManagerCompat.FLAG_MATCH_DYNAMIC or ShortcutManagerCompat.FLAG_MATCH_PINNED or ShortcutManagerCompat.FLAG_MATCH_CACHED,
    ).distinctBy { it.id }

    /**
     * Draws the icons of shortcuts again that an earlier version made, or that had to do without the person's
     * picture. Those whose picture can't be had now, or that Android refuses to change, wait for the next start.
     * Also brings your name and the organization's up to date, and then, for as long as the session runs, channels'
     * names, colors and kinds. For other people's names there's [renameShortcuts].
     */
    suspend fun refreshShortcuts(session: ZulipSession, account: Account) {
        val realmUrl = account.realmUrl
        val realm = session.state.filterNotNull().first()
        val owner = ShortcutOwner(account, realm.realmName)
        this.owner = owner
        try {
            val redrawn = shortcuts().filter { it.extras?.getInt(EXTRA_LOOK) != LOOK }.mapNotNull { shortcut ->
                val conversation = conversation(shortcut.intent) ?: return@mapNotNull null
                val symbol = symbol(conversation)
                val icon = if (symbol != null) {
                    filling(symbol)
                } else {
                    val person = realm.users[(conversation as Conversation.Direct).otherUserIds.firstOrNull() ?: realm.selfUserId]
                    awaitSharpAvatar(realmUrl, person?.avatarUrl)
                    avatar(realmUrl, person?.avatarUrl)?.let(::filling) ?: return@mapNotNull null
                }
                ShortcutInfo.Builder(context, shortcut.id)
                    .setIcon(Icon.createWithAdaptiveBitmap(icon))
                    .setExtras(drawnExtras(look = null, shortcut.extras))
                    .build()
            }
            synchronized(this) {
                val shortcutManager = context.getSystemService<ShortcutManager>()!!
                if (redrawn.isNotEmpty()) shortcutManager.updateShortcuts(redrawn)
                val yourself = titleWithYourself(realm.userName(realm.selfUserId)).short
                val relabeled = shortcuts()
                    .filter { (conversation(it.intent) as? Conversation.Direct)?.otherUserIds?.isEmpty() == true }
                    .filter { it.shortLabel.toString() != yourself }
                    .map { ShortcutInfo.Builder(context, it.id).setShortLabel(yourself).build() }
                if (relabeled.isNotEmpty()) shortcutManager.updateShortcuts(relabeled)
                val signed = shortcuts().filter { ShortcutOwner.of(it.intent) != owner }
                    .map { ShortcutInfo.Builder(context, it.id).setIntent(owner.putInto(Intent(it.intent))).build() }
                if (signed.isNotEmpty()) shortcutManager.updateShortcuts(signed)
                // Left in the launcher if the app ended while posting.
                val left = shortcuts().filter { it.isDynamic && it.id.startsWith(GROUP_SHORTCUT) }.map { it.id }
                if (left.isNotEmpty()) ShortcutManagerCompat.removeDynamicShortcuts(context, left)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("MessageNotifications", "Couldn't redraw the conversations' shortcuts: ${e::class.simpleName}")
        }
        session.state.filterNotNull()
            .distinctUntilChanged { old, new -> old.channels === new.channels && old.otherChannels === new.otherChannels }
            .collect(::followChannels)
    }

    private fun followChannels(realm: RealmState): Unit = synchronized(this) {
        runCatching {
            val changed = shortcuts().mapNotNull { followChannel(it, realm) }
            if (changed.isNotEmpty()) context.getSystemService<ShortcutManager>()!!.updateShortcuts(changed)
        }.onFailure { Log.w("MessageNotifications", "Couldn't update the channels' shortcuts: ${it::class.simpleName}") }
    }

    /** What to change of a topic's or channel's [shortcut]. Null if it's right, or the channel is gone. */
    private fun followChannel(shortcut: ShortcutInfoCompat, realm: RealmState): ShortcutInfo? {
        val topic = conversation(shortcut.intent) as? Conversation.Topic
        val channel = realm.channel(topic?.channelId ?: channelId(shortcut.intent) ?: return null) ?: return null
        val title = if (topic == null) Title(channel.name) else topicTitle(topic, channel.name)
        val long = title.full.takeIf { topic != null }
        val look = channel.look()
        val isNamed = shortcut.shortLabel.toString() == title.short && shortcut.longLabel?.toString() == long
        if (isNamed && shortcut.extras?.getString(EXTRA_CHANNEL_LOOK) == look.toString()) return null
        return ShortcutInfo.Builder(context, shortcut.id)
            .setShortLabel(title.short)
            .apply { if (long != null) setLongLabel(long) }
            .setIcon(Icon.createWithAdaptiveBitmap(filling(symbol(look))))
            .setExtras(drawnExtras(look, shortcut.extras))
            .build()
    }

    fun clearAll() = manager.cancelAll()

    /**
     * After logging out: no notification, channel look or name of the account stays, and no shortcut, except that
     * Android lets nobody but you take one off the home screen. Those say that the account is logged out ([ShortcutOwner]).
     */
    fun forgetAccount() {
        owner = null
        manager.cancelAll()
        val shortcuts = allShortcuts()
        if (shortcuts.isNotEmpty()) ShortcutManagerCompat.removeLongLivedShortcuts(context, shortcuts.map { it.id })
        ShortcutManagerCompat.removeAllDynamicShortcuts(context)
        channelLooks.clear()
        names.clear()
    }

    /**
     * A symbol on a tinted background, in the colors of the system's light or dark theme as it is when posted.
     * It takes up [share] of the circle, and [raised], a part of its own size, moves it up from the middle, for
     * one that's heavier at the bottom.
     */
    private class Symbol(
        @param:DrawableRes val id: Int,
        val color: ComposeColor,
        val fill: ComposeColor,
        val share: Float = 0.6f,
        val raised: Float = 0f,
    )

    /**
     * A channel's symbol in its color, as in the channel list, and a group's two people, as in the
     * Direct tab, in violet. One person has no symbol: their picture says it.
     */
    private fun symbol(conversation: Conversation): Symbol? {
        val colors = if (isSystemDark()) DarkColors else LightColors
        return when {
            conversation is Conversation.Topic -> symbol(channelLooks.of(conversation.channelId))

            // The people's shoulders are wide and their heads narrow, which puts the
            // middle of what's drawn about 4.5% of its size below the middle of the picture.
            conversation.isGroup ->
                Symbol(
                    R.drawable.ic_symbol_group,
                    colors.dmPartnersIcon,
                    colors.iconShade(colors.dmPartnersIcon),
                    raised = 0.045f,
                )

            else -> null
        }
    }

    /** A channel's. */
    private fun symbol(look: ChannelLooks.Look?): Symbol {
        val colors = if (isSystemDark()) DarkColors else LightColors
        val color = look?.color ?: DEFAULT_CHANNEL_COLOR
        return Symbol(
            channelSymbol(isPrivate = look?.isPrivate == true, isWebPublic = look?.isWebPublic == true),
            color = colors.channelIcon(color),
            fill = colors.recipientBar(color),
        )
    }

    private fun isSystemDark() =
        Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    /** For someone without a picture, or while it can't be had: the app's gray square, with a person. */
    private fun noPicture(): Symbol {
        val colors = if (isSystemDark()) DarkColors else LightColors
        return Symbol(
            R.drawable.ic_symbol_person,
            colors.textStrong.copy(alpha = 0.5f),
            colors.code.compositeOver(colors.messageBackground),
        )
    }

    /** A circle of [ICON_PX] with clear corners, for a notification's large icon. */
    private fun round(symbol: Symbol): Bitmap = createBitmap(ICON_PX, ICON_PX).applyCanvas {
        val half = ICON_PX / 2f
        drawCircle(half, half, half, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = symbol.fill.toArgb() })
        draw(symbol, ICON_PX)
    }

    private fun round(picture: Bitmap): Bitmap = createBitmap(ICON_PX, ICON_PX).applyCanvas {
        val half = ICON_PX / 2f
        drawCircle(half, half, half, picturePaint(picture, ICON_PX))
    }

    /** For an adaptive icon, which fills the shape that the launcher, or Android in a notification, cuts out of it. */
    private fun filling(symbol: Symbol): Bitmap = adaptive { side ->
        drawColor(symbol.fill.toArgb())
        draw(symbol, side)
    }

    /** The whole picture is within the part that's shown. Its edges go on outside, where only an animation gets to. */
    private fun filling(picture: Bitmap): Bitmap = adaptive { side ->
        drawColor((if (isSystemDark()) DarkColors else LightColors).messageBackground.toArgb()) // some pictures are partly clear
        drawPaint(picturePaint(picture, side))
    }

    /** [draw] gets the size of the part that's shown, the middle 72 of an adaptive icon's 108 dp, and draws from its corner. */
    private fun adaptive(draw: Canvas.(side: Int) -> Unit): Bitmap {
        val side = shortcutPixels
        val margin = side / 4
        return createBitmap(side + 2 * margin, side + 2 * margin).applyCanvas {
            translate(margin.toFloat(), margin.toFloat())
            draw(side)
        }
    }

    private fun Canvas.draw(symbol: Symbol, side: Int) {
        val size = (side * symbol.share).roundToInt()
        val start = (side - size) / 2
        val top = start - (size * symbol.raised).roundToInt()
        context.getDrawable(symbol.id)!!.mutate().apply {
            setTint(symbol.color.toArgb())
            setBounds(start, top, start + size, top + size)
        }.draw(this)
    }

    /** Fills a square of [side] with the middle of [picture], and everything around it with the color at its edge. */
    private fun picturePaint(picture: Bitmap, side: Int) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        val scale = side.toFloat() / minOf(picture.width, picture.height)
        shader = BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(
                Matrix().apply {
                    setScale(scale, scale)
                    postTranslate((side - picture.width * scale) / 2, (side - picture.height * scale) / 2)
                },
            )
        }
    }

    /** As sharp as launchers draw icons. */
    private val shortcutPixels get() = maxOf(ICON_PX, (SHORTCUT_DP * context.resources.displayMetrics.density).roundToInt())

    private fun openIntent() = Intent(context, ZulixActivity::class.java)
        .setAction(Intent.ACTION_VIEW)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    private fun openIntent(conversation: Conversation): Intent = openIntent()
        // The data only tells otherwise equal intents apart.
        .setData("conversation:${tag(conversation).hashCode()}".toUri())
        .putExtra(EXTRA_CONVERSATION, encodeConversation(conversation))
        .also { owner?.putInto(it) }

    private fun openIntent(channelId: Int): Intent = openIntent()
        .setData("channel:$channelId".toUri())
        .putExtra(EXTRA_CHANNEL, channelId)
        .also { owner?.putInto(it) }

    private fun openApp(conversation: Conversation?): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        conversation?.let(::openIntent) ?: openIntent(),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** [conversation] is what it's about, if anything. */
    private fun post(tag: String, conversation: Conversation?, notification: Notification) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (conversation?.isGroup == true) {
            withGroupShortcut(conversation) { manager.notify(tag, ID, notification) }
        } else {
            manager.notify(tag, ID, notification)
        }
    }

    private fun active(tag: String): Notification? =
        context.getSystemService<NotificationManager>()!!.activeNotifications.find { it.tag == tag }?.notification

    private fun activeStyle(tag: String): NotificationCompat.MessagingStyle? =
        active(tag)?.let(NotificationCompat.MessagingStyle::extractMessagingStyleFromNotification)

    /**
     * The sharp one ([AvatarStore]) if it's on the phone, else the usual one, and then the sharp one is
     * fetched for the next notification. A late avatar isn't worth a late notification.
     */
    private suspend fun avatar(realmUrl: String, avatarUrl: String?): Bitmap? {
        val url = avatarUrl?.let { resolveRealmUrl(realmUrl, it) } ?: return null
        val avatars = AvatarStore.get(context)
        val sharp = avatars.sharp(url, shortcutPixels)
        if (sharp != null) {
            withTimeoutOrNull(500.milliseconds) { if (avatars.isStored(sharp)) picture(sharp, avatars.loader) else null }?.let { return it }
            avatars.fetchAhead(sharp)
        }
        return withTimeoutOrNull(2.seconds) { picture(url, SingletonImageLoader.get(context)) }
    }

    /** Gives the sharp one time to be fetched, where data is free. Nobody waits for a shortcut's icon to be redrawn. */
    private suspend fun awaitSharpAvatar(realmUrl: String, avatarUrl: String?) {
        val avatars = AvatarStore.get(context)
        val sharp = avatars.sharp(avatarUrl?.let { resolveRealmUrl(realmUrl, it) }, shortcutPixels) ?: return
        withTimeoutOrNull(10.seconds) {
            avatars.isUnmetered.first { it }
            avatars.fetch(sharp)
        }
    }

    private suspend fun picture(data: Any, loader: ImageLoader): Bitmap? {
        val request = ImageRequest.Builder(context).data(data).size(shortcutPixels).allowHardware(false)
            // Not held up by a network the debug page only simulates.
            .httpHeaders(NetworkHeaders.Builder().set(NetworkSimulation.EXEMPT, "1").build())
            .build()
        return (loader.execute(request) as? SuccessResult)?.image?.toBitmap()
    }

    companion object {
        private const val GROUP_ID = "messages"

        /** The one channel of earlier versions. */
        private const val OLD_CHANNEL_ID = "messages"

        /** For [showAsTest]. Made when it's first needed, and gone once the debug page turns it off. */
        const val TEST_CHANNEL_ID = "test"
        private const val ID = 1
        private const val ICON_PX = AvatarStore.NOTIFICATION_PIXELS

        /** The size of an app's icon on most home screens. */
        private const val SHORTCUT_DP = 60

        /** Which way of drawing a shortcut's icon is from, [LOOK] being this version's. */
        private const val EXTRA_LOOK = "look"
        private const val LOOK = 1

        /** The [ChannelLooks.Look] a topic's or channel's icon was drawn with. */
        private const val EXTRA_CHANNEL_LOOK = "channel_look"

        private const val GROUP_SHORTCUT = "group:"

        /**
         * How many people a group's short label names at least. Android asks for about 10 characters, which one
         * full name fills already, but it takes two to tell groups with the same first person apart.
         */
        private const val SHORT_NAMES = 2

        /** About what fits in a launcher's menu, in characters. A short label that isn't longer names more people. */
        private const val SHORT_LENGTH = 26

        /** The web app's color for a channel it knows nothing about. */
        private const val DEFAULT_CHANNEL_COLOR = "#c2c2c2"
        private const val EXTRA_MESSAGE_ID = "message_id"

        /** On the one message a bubble's notification keeps once everything in it was read. */
        private const val EXTRA_READ = "read"

        /**
         * More than any screen, so Android expands the bubble as tall as it allows: a desired
         * height above its maximum means the maximum (BubblePositioner.getExpandedViewHeight).
         */
        private const val BUBBLE_HEIGHT_DP = 10_000

        /** On a reply that couldn't be sent: what you typed. */
        private const val EXTRA_FAILED_TEXT = "failed_text"
        private const val EXTRA_CONVERSATION = "dev.ondt.zulix.CONVERSATION"
        private const val EXTRA_CHANNEL = "dev.ondt.zulix.CHANNEL"

        /** The conversation a tapped notification was for. */
        fun conversation(intent: Intent): Conversation? = intent.getStringExtra(EXTRA_CONVERSATION)?.let(::decodeConversation)

        /** The channel a shortcut on the home screen is for. */
        fun channelId(intent: Intent): Int? = intent.getIntExtra(EXTRA_CHANNEL, 0).takeIf { it > 0 }

        private fun tag(conversation: Conversation) = when (conversation) {
            is Conversation.Topic -> "topic:${conversation.channelId}:${conversation.topic.lowercase()}"
            is Conversation.Direct -> "dm:${conversation.otherUserIds.joinToString(",")}"
        }

        private fun testTag(conversation: Conversation) = "test:${tag(conversation)}"

        /** The conversation's locus: what Android matches a bubble with the screen that shows it by. */
        fun locusId(conversation: Conversation) = LocusIdCompat(tag(conversation))

        private fun encodeConversation(conversation: Conversation) = Json.encodeToString(Conversation.serializer(), conversation)

        private fun decodeConversation(json: String) = runCatching { Json.decodeFromString(Conversation.serializer(), json) }.getOrNull()
    }
}
