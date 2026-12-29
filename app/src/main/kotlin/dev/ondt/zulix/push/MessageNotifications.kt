package dev.ondt.zulix.push

import android.Manifest
import android.annotation.SuppressLint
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
import android.net.Uri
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
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.BubbleActivity
import dev.ondt.zulix.R
import dev.ondt.zulix.ZulixActivity
import dev.ondt.zulix.core.api.DEFAULT_CHANNEL_COLOR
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
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.AvatarStore
import dev.ondt.zulix.data.ChoiceStores
import dev.ondt.zulix.data.debug.NetworkSimulation
import dev.ondt.zulix.ui.components.channelSymbol
import dev.ondt.zulix.ui.content.systemGroupNames
import dev.ondt.zulix.ui.theme.DarkColors
import dev.ondt.zulix.ui.theme.LightColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import androidx.compose.ui.graphics.Color as ComposeColor

/**
 * Why Zulip notified you, which picks the Android channel, so Android's settings set the sound
 * and importance of each. In order of importance.
 *
 * Android never lets an app change the sound or vibration of a channel it has made, even one deleted and made
 * again, so a change of either takes new ids. Those without the 2 didn't vibrate.
 */
enum class NotificationReason(val channelId: String) {
    DIRECT_MESSAGE("direct_messages_2"),

    /** You, or a group you're in. */
    MENTION("mentions_2"),

    /** @all, @everyone, @channel or @topic. */
    WILDCARD_MENTION("wildcard_mentions_2"),

    /** A followed topic, or a channel you get notifications for. The push can't tell which. */
    CHANNEL("channels_2"),
    ;

    companion object {
        /** By the name an account's channel has ([AndroidNames.channel]). */
        fun of(channel: String?) = entries.find { it.channelId == channel?.substringAfter(':') }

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
    private val shortcutNames: ShortcutNames = ShortcutNames(ChoiceStores.get(context)),
) : RepliedTo {
    private val manager = NotificationManagerCompat.from(context)

    /** The accounts that [follow] was last told of, or null before that. */
    private var loggedIn: Set<AccountKey>? = null

    /** A push may be under way while you log out, and must not bring anything of the account back. */
    private fun isLoggedOut(account: AccountKey) = loggedIn?.contains(account) == false

    /**
     * Brings what Android has in line with [accounts], whenever they change: only those logged in have
     * notifications, shortcuts, and what's drawn on both, and each has channels of its own, under a heading
     * that tells them apart where there are several. A login that has ended keeps its channels, with what you set for them.
     *
     * Android lets nobody but you take a shortcut off the home screen. Those stay and say that the account is logged out.
     */
    fun follow(accounts: List<Account>): Unit = synchronized(this) {
        val loggedIn = accounts.filterNot { it.hasEnded }
        val keys = loggedIn.mapTo(HashSet()) { it.key }
        this.loggedIn = keys
        val names = keys.map(::AndroidNames)
        for (status in context.getSystemService<NotificationManager>()!!.activeNotifications) {
            if (names.none { it.isOwn(status.tag) }) manager.cancel(status.tag, status.id)
        }
        val gone = allShortcuts().filter { ShortcutOwner.of(it.intent)?.account !in keys }.map { it.id }
        if (gone.isNotEmpty()) {
            ShortcutManagerCompat.removeLongLivedShortcuts(context, gone)
            ShortcutManagerCompat.removeDynamicShortcuts(context, gone)
        }
        channelLooks.clearAllExcept(keys)
        this.names.clearAllExcept(keys)
        val known = accounts.map { it.key.id }
        for (channel in manager.notificationChannelsCompat) {
            if (channel.id != TEST_CHANNEL_ID && channel.id.substringBefore(':') !in known) manager.deleteNotificationChannel(channel.id)
        }
        for (group in manager.notificationChannelGroupsCompat) if (group.id !in known) manager.deleteNotificationChannelGroup(group.id)
        for (account in loggedIn) createChannels(account.key, heading(account, accounts))
        keys.forEach(::relabel)
    }

    /** What to call the account's organization, as [follow] put it into Android's settings. Null for the only one. */
    private fun heading(account: AccountKey): String? =
        manager.notificationChannelGroupsCompat.takeIf { it.size > 1 }?.find { it.id == account.id }?.name?.toString()

    /** With the organization it's from, for the launcher's menu, where there are several. */
    private fun longName(name: String, heading: String?) =
        if (heading == null) name else context.getString(R.string.shortcut_in_organization, name, heading)

    /**
     * The long name of a shortcut, which launchers have in their menu, and Android as the title of its notification,
     * where it leaves out the subtext. The short one, under an icon on the home screen, never tells the organization.
     * [isNeeded] if it's more than the short one even without that, or there's one already, as Android can change it
     * later, but not take it away.
     */
    private fun longLabel(account: AccountKey, title: Title, isNeeded: Boolean): String? {
        val heading = heading(account)
        return if (heading == null && !isNeeded) null else longName(title.full, heading)
    }

    /** Brings the organization's name in the shortcuts' long names up to date. */
    private fun relabel(account: AccountKey) {
        val heading = heading(account)
        val changed = shortcuts(account).filterNot { it.id.startsWith(GROUP_SHORTCUT) }.mapNotNull {
            // The label may have a name in it that nothing tells any more: one pinned stays as it is while you're logged out.
            val label = longName(it.extras?.getString(EXTRA_NAME) ?: return@mapNotNull null, heading)
            if (label == (it.longLabel ?: it.shortLabel).toString() || (heading == null && it.longLabel == null)) return@mapNotNull null
            ShortcutInfo.Builder(context, it.id).setLongLabel(label).build()
        }
        if (changed.isEmpty()) return
        runCatching { context.getSystemService<ShortcutManager>()!!.updateShortcuts(changed) }
            .onFailure { Log.w("MessageNotifications", "Couldn't relabel the shortcuts: ${it::class.simpleName}") }
    }

    private fun heading(account: Account, all: List<Account>): String = when {
        all.size == 1 -> context.getString(R.string.notification_group_messages)
        all.count { it.realmUrl == account.realmUrl } > 1 -> "${account.organization} (${account.email})"
        else -> account.organization
    }

    /**
     * All sound and vibrate, with Android's own pattern, and direct messages and mentions pop up too. Channels of the
     * account under any other id are from an earlier version, and go.
     */
    private fun createChannels(account: AccountKey, heading: String) {
        val names = AndroidNames(account)
        fun channel(reason: NotificationReason, importance: Int, name: Int, description: Int) =
            NotificationChannelCompat.Builder(names.channel(reason), importance)
                .setGroup(names.account)
                .setName(context.getString(name))
                .setDescription(context.getString(description))
                .setVibrationEnabled(true)
                .build()
        // Under one heading in Android's settings, rather than "Other".
        manager.createNotificationChannelGroup(NotificationChannelGroupCompat.Builder(names.account).setName(heading).build())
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
        val current = NotificationReason.entries.map(names::channel)
        // Android gives a conversation that you set something for a channel of its own, which it keeps when the parent goes.
        manager.notificationChannelsCompat
            .filter { names.isOwn(it.id) && (it.parentChannelId ?: it.id) !in current }
            .forEach { manager.deleteNotificationChannel(it.id) }
    }

    /** A push can come before [follow] has made them. */
    private fun needChannels(account: AccountKey) {
        val names = AndroidNames(account)
        if (NotificationReason.entries.all { manager.getNotificationChannelCompat(names.channel(it)) != null }) return
        // After an update there's a heading, but not the new version's channels.
        val heading = manager.getNotificationChannelGroupCompat(account.id)?.name?.toString()
        createChannels(account, heading ?: context.getString(R.string.notification_group_messages))
    }

    /**
     * Android can't move a notification to another channel, so a more important message
     * (a mention in a topic already notified about) posts it again in the more important
     * channel. A less important one joins it quietly where it is: you were already alerted to
     * that conversation, and haven't looked yet.
     *
     * Returns null if the message is in a notification already, or you logged out meanwhile.
     */
    suspend fun show(
        account: Account,
        payload: PushPayload,
        reason: suspend () -> NotificationReason = { NotificationReason.of(payload) },
    ): Posted? {
        val messageId = payload.messageId ?: return null
        val owner = ShortcutOwner(account)
        val names = AndroidNames(account.key)
        val conversation = payload.conversation
        val tag = names.tag(conversation)
        val (sender, newReason) = coroutineScope {
            val sender = async { sender(account, payload) }
            reason().let { sender.await() to it }
        }
        val areNamesShort = shortcutNames.areShort.first()
        synchronized(this) {
            if (isLoggedOut(account.key)) return null
            needChannels(account.key)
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
            pushShortcut(owner, payload, sender, areNamesShort)
            val isSilent = oldReason != null && newReason > oldReason
            post(owner, tag, conversation, build(owner, style, conversation, names.channel(reason), isSilent))
            return Posted(reason, isSilent)
        }
    }

    /**
     * Shows [payload] as [show] would, but so that it always pops up, however often it's asked for:
     * in [TEST_CHANNEL_ID], and apart from the conversation's real notification, which it leaves
     * as it is.
     */
    suspend fun showAsTest(account: Account, payload: PushPayload) {
        val messageId = payload.messageId ?: return
        val owner = ShortcutOwner(account)
        val conversation = payload.conversation
        val tag = AndroidNames(account.key).testTag(conversation)
        val sender = sender(account, payload)
        val areNamesShort = shortcutNames.areShort.first()
        synchronized(this) {
            manager.createNotificationChannel(
                NotificationChannelCompat.Builder(TEST_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_HIGH)
                    .setName(context.getString(R.string.notification_channel_test))
                    .setDescription(context.getString(R.string.notification_channel_test_description))
                    .setVibrationEnabled(true)
                    .build(),
            )
            val style = activeStyle(tag)?.copy { it.extras.getLong(EXTRA_MESSAGE_ID) != messageId } ?: newStyle()
            style.add(payload, messageId, sender.person)
            pushShortcut(owner, payload, sender, areNamesShort)
            post(owner, tag, conversation, build(owner, style, conversation, TEST_CHANNEL_ID, isSilent = false))
        }
    }

    /** Takes the test ones with it. Android remembers what was set for the channel, should it come back. */
    fun deleteTestChannel() = manager.deleteNotificationChannel(TEST_CHANNEL_ID)

    /** How much Android's settings let test ones stand out. */
    fun testImportance() = manager.getNotificationChannelCompat(TEST_CHANNEL_ID)?.importance ?: NotificationManagerCompat.IMPORTANCE_NONE

    /** The same for real ones for [reason] in [conversation], which can have settings of its own. */
    fun importance(account: AccountKey, reason: NotificationReason, conversation: Conversation): Int {
        val channel = manager.getNotificationChannelCompat(AndroidNames(account).channel(reason), shortcutId(account, conversation))
        val isGroupOff = manager.getNotificationChannelGroupCompat(account.id)?.isBlocked == true
        return channel?.importance?.takeUnless { isGroupOff } ?: NotificationManagerCompat.IMPORTANCE_NONE
    }

    private class Sender(val person: Person, val picture: Picture?)

    private suspend fun sender(account: Account, payload: PushPayload) =
        sender(payload.senderId, payload.senderName, account.realmUrl, payload.senderAvatarUrl)

    private suspend fun sender(userId: Int, name: String, realmUrl: String, avatarUrl: String?): Sender =
        sender(userId, name, avatarUrl?.let { avatar(resolveRealmUrl(realmUrl, it)) })

    private fun sender(userId: Int, name: String, picture: Picture?): Sender {
        val person = Person.Builder()
            .setName(name)
            .setKey(userId.toString())
            .setIcon(picture?.let(::personIcon))
            .build()
        return Sender(person, picture)
    }

    /** Round, as Android would otherwise show it square. */
    private fun personIcon(picture: Picture) = IconCompat.createWithBitmap(round(picture.bitmap))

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
            NotificationCompat.MessagingStyle.Message(textOf(payload), payload.time * 1000, sender)
                .apply { extras.putLong(EXTRA_MESSAGE_ID, messageId) },
        )
    }

    /** What was written, after the group whose mention it notifies you for: the web app names that beside the sender. */
    private fun textOf(payload: PushPayload): CharSequence {
        val group = payload.mentionedUserGroupName ?: return payload.content
        val name = systemGroupNames(context.resources)[group] ?: group
        return SpannableStringBuilder().append(
            context.getString(R.string.notification_group_mention, name),
            StyleSpan(Typeface.ITALIC),
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        ).append(' ').append(payload.content)
    }

    /** What a conversation's shortcut in the launcher is called. [short] is for where [full] doesn't fit, if it can be much longer. */
    private class Title(val full: String, val short: String = full)

    private fun title(account: AccountKey, payload: PushPayload, areNamesShort: Boolean): Title =
        when (val conversation = payload.conversation) {
            is Conversation.Topic -> topicTitle(conversation, payload.channelName)

            is Conversation.Direct -> title(account, conversation, areNamesShort, payload)
                ?: Title(if (conversation.isGroup) context.getString(R.string.notification_group_dm) else payload.senderName)
        }

    private fun title(topic: Conversation.Topic, channelName: String?) = "#${channelName ?: "channel"} > ${shownTopic(topic.topic)}"

    /**
     * Below an icon on the home screen there's only room for the topic's name. Android has the long label everywhere
     * else, as the title of the topic's notification too, except where it doesn't fit in the launcher's menu.
     */
    private fun topicTitle(topic: Conversation.Topic, channelName: String?) = Title(title(topic, channelName), shownTopic(topic.topic))

    private fun title(account: AccountKey, conversation: Conversation, realm: RealmState, areNamesShort: Boolean): Title =
        when (conversation) {
            is Conversation.Topic -> topicTitle(conversation, realm.channel(conversation.channelId)?.name)

            is Conversation.Direct -> if (conversation.otherUserIds.isEmpty()) {
                titleWithYourself(realm.userName(realm.selfUserId))
            } else {
                title(account, conversation, areNamesShort) ?: Title(realm.directName(conversation))
            }
        }

    /** Messages with yourself, which no push is about, are called as in the Direct tab. */
    private fun titleWithYourself(name: String) = Title("$name ${context.getString(R.string.you_marker)}")

    /**
     * The other people's names, in the Direct tab's order, and in a group shortened if [areShort]. Those whose names
     * aren't known, as after the cache was cleared, are counted: "Aaron and 2 others". [payload] has the sender's.
     * Null if no name is known. Messages with yourself have your own.
     */
    private fun title(account: AccountKey, conversation: Conversation.Direct, areShort: Boolean, payload: PushPayload? = null): Title? {
        val others = conversation.otherUserIds
        if (others.isEmpty()) return names.of(account, account.userId)?.let(::titleWithYourself)
        val people = others.mapNotNull { id ->
            val name = payload?.senderName?.takeIf { id == payload.senderId && it.isNotBlank() } ?: names.of(account, id)
            name?.let { Named(it, names.isPerson(account, id)) }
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
    fun isOff(account: AccountKey, reason: NotificationReason) =
        manager.getNotificationChannelCompat(AndroidNames(account).channel(reason))?.importance == NotificationManagerCompat.IMPORTANCE_NONE

    override fun shownMessageIds(account: AccountKey, conversation: Conversation): List<Long> = tags(account, conversation)
        .flatMap { activeStyle(it)?.messages.orEmpty() }
        .filter { it.person != null && !it.extras.getBoolean(EXTRA_READ) }
        .map { it.extras.getLong(EXTRA_MESSAGE_ID) }
        .filter { it != 0L }
        .distinct()

    /** The real one's and the test one's. */
    private fun tags(account: AccountKey, conversation: Conversation) =
        AndroidNames(account).let { listOf(it.tag(conversation), it.testTag(conversation)) }

    override suspend fun showReply(owner: ShortcutOwner, conversation: Conversation, text: String, isSent: Boolean) {
        val you = you(ownPicture(owner.account))
        synchronized(this) {
            val (tag, testTag) = tags(owner.account, conversation)
            val hasTest = active(testTag) != null
            // Either may be the one replied from, and Android shows that one as busy until it's posted again.
            if (hasTest) showReply(owner, testTag, conversation, you, text, isSent)
            if (!hasTest || active(tag) != null) showReply(owner, tag, conversation, you, text, isSent)
        }
    }

    private fun showReply(owner: ShortcutOwner, tag: String, conversation: Conversation, you: Person, text: String, isSent: Boolean) {
        val active = active(tag)
        val old = active?.let(NotificationCompat.MessagingStyle::extractMessagingStyleFromNotification)
        if (old == null && isSent) return
        val reason = if (conversation is Conversation.Direct) NotificationReason.DIRECT_MESSAGE else NotificationReason.CHANNEL
        val style = NotificationCompat.MessagingStyle(you.takeIf { it.icon != null } ?: old?.user ?: you)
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
        // The login may be gone, and its channels with it.
        needChannels(owner.account)
        val channel = active?.channelId ?: AndroidNames(owner.account).channel(reason)
        // A failure alerts, in case the shade was closed before it came.
        post(owner, tag, conversation, build(owner, style, conversation, channel, isSilent = isSent))
    }

    /** Drops messages of [account] read on another device, and whole conversations once nothing is left. Returns how many messages went. */
    fun clear(account: Account, messageIds: Collection<Long>): Int = synchronized(this) {
        val owner = ShortcutOwner(account)
        val names = AndroidNames(account.key)
        val read = messageIds.toSet()
        var count = 0
        for (status in context.getSystemService<NotificationManager>()!!.activeNotifications) {
            // Other organizations' messages have the same numbers.
            if (!names.isOwn(status.tag)) continue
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
                retire(owner, status.tag, notification)
            } else {
                val rebuilt = build(owner, style.copy { it in left }, conversation, notification.channelId, isSilent = true)
                post(owner, status.tag, conversation, rebuilt)
            }
        }
        count
    }

    fun clear(account: Account, conversation: Conversation) = close(ShortcutOwner(account), conversation)

    override fun close(owner: ShortcutOwner, conversation: Conversation): Unit = synchronized(this) {
        for (tag in tags(owner.account, conversation)) active(tag)?.let { retire(owner, tag, it) }
    }

    /**
     * Ends a conversation's notification. Cancelling one shown as a bubble would close the
     * bubble, so that one stays with only its last message, marked read and hidden from the
     * shade, until you close the bubble.
     */
    private fun retire(owner: ShortcutOwner, tag: String, notification: Notification) {
        val isBubble = Build.VERSION.SDK_INT >= 29 && notification.flags and Notification.FLAG_BUBBLE != 0
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        val last = style?.messages?.lastOrNull()
        val conversation = notification.extras.getString(EXTRA_CONVERSATION)?.let(::decodeConversation)
        if (!isBubble || last == null || conversation == null) return cancel(owner.account, tag)
        val isRetired = style.messages.size == 1 && last.extras.getBoolean(EXTRA_READ) &&
            NotificationCompat.getBubbleMetadata(notification)?.isNotificationSuppressed == true
        if (isRetired) return
        last.extras.putBoolean(EXTRA_READ, true)
        val rebuilt = build(owner, style.copy { it === last }, conversation, notification.channelId, isSilent = true, isRead = true)
        post(owner, tag, conversation, rebuilt)
    }

    private fun NotificationCompat.MessagingStyle.copy(keep: (NotificationCompat.MessagingStyle.Message) -> Boolean) =
        NotificationCompat.MessagingStyle(user)
            .setConversationTitle(conversationTitle)
            .setGroupConversation(isGroupConversation)
            .also { copy -> messages.filter(keep).forEach(copy::addMessage) }

    /** The server's test, sent for [account]. */
    fun showTest(account: Account): Unit = synchronized(this) {
        if (isLoggedOut(account.key)) return
        val names = AndroidNames(account.key)
        needChannels(account.key)
        // The channel that pops up, as you're waiting for it.
        val notification = NotificationCompat.Builder(context, names.channel(NotificationReason.DIRECT_MESSAGE))
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.notification_accent))
            .setContentTitle(context.getString(R.string.notification_test_title))
            .setContentText(context.getString(R.string.notification_test_text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(
                open(openIntent().setData(Uri.fromParts("test", names.serverTest, null)).also(ShortcutOwner(account)::putInto)),
            )
            .build()
        post(ShortcutOwner(account), names.serverTest, conversation = null, notification)
    }

    private fun build(
        owner: ShortcutOwner,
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
        val heading = heading(owner.account)
        return NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.notification_accent))
            .setSubText(heading)
            .setGroup(heading?.let { owner.account.id })
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setStyle(style)
            .setLargeIcon(conversationIcon(owner.account, conversation, style))
            .setShortcutId(shortcutId(owner.account, conversation))
            .setLocusId(locusId(owner.account, conversation))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(channelId, unread, time))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setWhen(time)
            // For launchers that show how many there are on the app's icon. Without it, each conversation counts as one.
            .setNumber(unread)
            .setAutoCancel(true)
            .setSilent(isSilent)
            .setOnlyAlertOnce(isRead)
            .setContentIntent(open(openIntent(owner, conversation)))
            // Android doesn't pop up a bubble, and the real one may have the conversation's.
            .setBubbleMetadata(if (isTest) null else bubble(owner, conversation, isRead))
            .addAction(replyAction(owner, conversation))
            // With a reply that couldn't be sent, it would take away what you typed.
            .apply { if (failed == null && !isRead) addAction(markReadAction(owner, conversation)) }
            .apply { if (failed != null) addAction(retryAction(owner, conversation, failed)) }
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
    private fun bubble(owner: ShortcutOwner, conversation: Conversation, isRead: Boolean): NotificationCompat.BubbleMetadata {
        // Mutable, as Android requires of a bubble's intent.
        val intent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, BubbleActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .setData(address(owner.account, conversation))
                .putExtra(EXTRA_CONVERSATION, encodeConversation(conversation))
                .also(owner::putInto),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.BubbleMetadata.Builder(intent, IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setDesiredHeight(BUBBLE_HEIGHT_DP)
            .setSuppressNotification(isRead)
            .build()
    }

    /** Android's inline reply. The receiver sends it without opening the app. */
    private fun replyAction(owner: ShortcutOwner, conversation: Conversation): NotificationCompat.Action {
        val input = RemoteInput.Builder(NotificationReplyReceiver.KEY_TEXT)
            .setLabel(context.getString(R.string.notification_reply))
            .build()
        // Mutable, so Android can add the typed text. Explicit, as Android 14 requires of those.
        val intent = PendingIntent.getBroadcast(
            context,
            0,
            replyIntent(owner, conversation, NotificationReplyReceiver.ACTION_REPLY),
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

    private fun markReadAction(owner: ShortcutOwner, conversation: Conversation): NotificationCompat.Action {
        val intent = PendingIntent.getBroadcast(
            context,
            0,
            replyIntent(owner, conversation, NotificationReplyReceiver.ACTION_MARK_READ),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Action.Builder(
            R.drawable.ic_symbol_mark_chat_read,
            context.getString(R.string.notification_mark_read),
            intent,
        )
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()
    }

    private fun retryAction(owner: ShortcutOwner, conversation: Conversation, text: String): NotificationCompat.Action {
        val intent = PendingIntent.getBroadcast(
            context,
            0,
            replyIntent(owner, conversation, NotificationReplyReceiver.ACTION_RETRY).putExtra(NotificationReplyReceiver.EXTRA_TEXT, text),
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

    private fun replyIntent(owner: ShortcutOwner, conversation: Conversation, action: String) =
        Intent(context, NotificationReplyReceiver::class.java)
            .setAction(action)
            // The data tells accounts and conversations apart, so one's reply can never go to another.
            .setData(address(owner.account, conversation))
            // Sooner, and with the shorter time limit NotificationReplyReceiver keeps within.
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            .putExtra(EXTRA_CONVERSATION, encodeConversation(conversation))
            .also(owner::putInto)

    /** The [picture] is only seen beside your replies, so [showReply] adds it. */
    private fun you(picture: Picture? = null) =
        Person.Builder().setName(context.getString(R.string.you)).setIcon(picture?.let(::personIcon)).build()

    private fun newStyle() = NotificationCompat.MessagingStyle(you())

    /**
     * Says what kind of conversation this is, so a group can't be mistaken for one
     * person. Setting it also keeps Android from drawing its own pair of faces,
     * where a missing second one becomes a blank figure.
     */
    private fun conversationIcon(account: AccountKey, conversation: Conversation, style: NotificationCompat.MessagingStyle): Icon? =
        symbol(account, conversation)?.let { Icon.createWithBitmap(round(it)) }
            ?: style.messages.last().person?.icon?.toIcon(context)

    /**
     * Makes the notification a conversation, which Android 11 and later show with the
     * shortcut's icon and label. The launcher lists the latest in its menu for Zulix too. A group's
     * is only for the launcher, as its notification has one of its own ([withGroupShortcut]).
     */
    private fun pushShortcut(owner: ShortcutOwner, payload: PushPayload, sender: Sender, areNamesShort: Boolean) {
        val shortcut = launcherShortcut(owner, payload.conversation, title(owner.account, payload, areNamesShort), sender).build()
        runCatching { ShortcutManagerCompat.pushDynamicShortcut(context, shortcut) }
            .onFailure { Log.w("MessageNotifications", "Couldn't add a conversation shortcut: ${it::class.simpleName}") }
    }

    /** [person] is who a conversation with one person is with. */
    private fun launcherShortcut(
        owner: ShortcutOwner,
        conversation: Conversation,
        title: Title,
        person: Sender?,
    ): ShortcutInfoCompat.Builder {
        val symbol = symbol(owner.account, conversation)
        val picture = person?.picture.takeIf { symbol == null }
        return ShortcutInfoCompat.Builder(context, launcherId(owner.account, conversation))
            .setShortLabel(title.short.ifBlank { context.getString(R.string.app_name) })
            // Always set for a group or topic.
            .apply { longLabel(owner.account, title, conversation.isGroup || conversation is Conversation.Topic)?.let(::setLongLabel) }
            .setLongLived(true)
            .setCategories(setOf(CONVERSATION_CATEGORY))
            .setLocusId(locusId(owner.account, conversation))
            .setIntent(openIntent(owner, conversation))
            .apply {
                if (symbol == null && person != null) setPerson(person.person)
                setIcon(IconCompat.createWithAdaptiveBitmap(picture?.let { filling(it.bitmap) } ?: filling(symbol ?: noPicture())))
                // Without the picture, [followPeople] tries again.
                val isDrawn = symbol != null || picture != null
                val look = (conversation as? Conversation.Topic)?.let { channelLooks.of(owner.account, it.channelId) }
                setExtras((if (isDrawn) drawnExtras(look, picture = picture) else null).withName(title))
            }
    }

    /** What a shortcut remembers of how its icon was drawn. A topic's or channel's also has the channel's [look], a person's their [picture]. */
    private fun drawnExtras(look: ChannelLooks.Look?, old: PersistableBundle? = null, picture: Picture? = null) =
        // Replaces all of them, and some versions of Android have more in there.
        PersistableBundle(old ?: PersistableBundle()).apply {
            putInt(EXTRA_LOOK, LOOK)
            if (look != null) putString(EXTRA_CHANNEL_LOOK, look.toString())
            if (picture != null) {
                putString(EXTRA_PICTURE, picture.url)
                putBoolean(EXTRA_IS_SHARP, picture.isSharp)
            }
        }

    /** With the name that [relabel] puts the organization behind. */
    private fun PersistableBundle?.withName(title: Title) =
        PersistableBundle(this ?: PersistableBundle()).apply { putString(EXTRA_NAME, title.full) }

    /**
     * The id of [conversation]'s shortcut in the launcher, which can't change. It's its [AndroidNames.tag], unless the topic
     * was moved since ([onTopicMoved]), or another shortcut has that id: one of a topic that moved away from there.
     */
    private fun launcherId(account: AccountKey, conversation: Conversation) =
        launcherId(account, AndroidNames(account).tag(conversation)) { conversation(it) == conversation }

    private fun launcherId(account: AccountKey, tag: String, opensIt: (Intent) -> Boolean): String {
        val all = allShortcuts().filterNot { it.id.startsWith(GROUP_SHORTCUT) }
        val own = all.filter { it.isOf(account) && opensIt(it.intent) }.map { it.id }
        val ids = generateSequence(1) { it + 1 }.map { if (it == 1) tag else "$it:$tag" }
        return ids.first().takeIf { it in own } ?: own.firstOrNull() ?: ids.first { id -> all.none { it.id == id } }
    }

    /**
     * The shortcut a conversation's notification refers to, by which Android also keeps the settings for it:
     * the launcher's, or a group's own ([withGroupShortcut]).
     */
    private fun shortcutId(account: AccountKey, conversation: Conversation) =
        if (conversation.isGroup) GROUP_SHORTCUT + AndroidNames(account).tag(conversation) else launcherId(account, conversation)

    /** Takes the shortcuts of a topic along to its new name or channel, so that they don't open an empty one. */
    fun onTopicMoved(account: Account, move: TopicMove, realm: RealmState?): Unit = synchronized(this) {
        if (!move.isWhole) return
        val owner = ShortcutOwner(account.key, realm?.realmName ?: account.realmName)
        runCatching {
            val title = topicTitle(move.to, realm?.channel(move.to.channelId)?.name)
            val moved = shortcuts(account.key).filter { conversation(it.intent) == move.from }.map {
                ShortcutInfo.Builder(context, it.id)
                    .setShortLabel(title.short)
                    .setLongLabel(longLabel(account.key, title, isNeeded = true)!!)
                    .setIntent(openIntent(owner, move.to))
                    .setIcon(Icon.createWithAdaptiveBitmap(filling(symbol(account.key, move.to)!!)))
                    .setExtras(drawnExtras(channelLooks.of(account.key, move.to.channelId), it.extras).withName(title))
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
    suspend fun requestPin(account: Account, conversation: Conversation, realm: RealmState): Boolean {
        val owner = ShortcutOwner(account.key, realm.realmName)
        val areNamesShort = shortcutNames.areShort.first()
        val user = (conversation as? Conversation.Direct)?.recipientIds(realm.selfUserId)?.singleOrNull()?.let { realm.users[it] }
        val person = user?.let { sender(it.id, it.name, account.realmUrl, it.avatarUrl) }
        val title = title(account.key, conversation, realm, areNamesShort)
        // A picture the shortcut may have already isn't given up for none.
        return askToPin(owner.account, isDrawn = symbol(owner.account, conversation) != null || person?.picture != null) {
            launcherShortcut(owner, conversation, title, person)
        }
    }

    /** The same for a channel, whose shortcut opens its topics. Only the home screen ever has it, as nothing is posted for a channel. */
    fun requestPin(owner: ShortcutOwner, channel: Channel): Boolean = askToPin(owner.account, isDrawn = true) {
        val id = launcherId(owner.account, AndroidNames(owner.account).channelShortcut(channel.id)) { channelId(it) == channel.id }
        ShortcutInfoCompat.Builder(context, id)
            .setShortLabel(channel.name)
            .apply { longLabel(owner.account, Title(channel.name), isNeeded = false)?.let(::setLongLabel) }
            .setIntent(openIntent(owner, channel.id))
            .setIcon(IconCompat.createWithAdaptiveBitmap(filling(symbol(channel.look()))))
            .setExtras(drawnExtras(channel.look()).withName(Title(channel.name)))
    }

    /**
     * Has Android's share sheet offer [conversations] of [account], the first ones first, and none of its others. Those of other
     * organizations come after them, as far as there's room. Pictures that aren't on the phone are left out.
     *
     * A conversation on the home screen has the same shortcut there, so its picture is loaded if need be. Returns false if one was
     * left out because its icon has another picture than [realm]'s, which [followPeople] settles, or one that can't be had now, or
     * not as sharp.
     */
    suspend fun setShareTargets(account: Account, conversations: List<Conversation>, realm: RealmState): Boolean {
        val owner = ShortcutOwner(account.key, realm.realmName)
        val areNamesShort = shortcutNames.areShort.first()
        val drawn = runCatching { picturesOnHomeScreen(account.key) }.getOrDefault(emptyMap())
        val people = conversations.filter { symbol(account.key, it) == null }.associateWith { conversation ->
            val user = realm.users[(conversation as Conversation.Direct).otherUserIds.firstOrNull() ?: realm.selfUserId]
            user?.let {
                val url = it.avatarUrl?.let { url -> resolveRealmUrl(account.realmUrl, url) }
                val picture = url?.let { storedAvatar(url) ?: if (drawn[conversation]?.url == url) avatar(url) else null }
                sender(it.id, it.name, picture)
            }
        }
        var isComplete = true
        synchronized(this) {
            if (isLoggedOut(account.key)) return true
            runCatching {
                val drawnNow = picturesOnHomeScreen(account.key)
                val most = ShortcutManagerCompat.getMaxShortcutCountPerActivity(context)
                val wanted = conversations.take(most).map { launcherId(account.key, it) to it }
                val ids = wanted.map { it.first }
                val old =
                    ShortcutManagerCompat.getDynamicShortcuts(context).filterNot { it.id.startsWith(GROUP_SHORTCUT) }.sortedBy { it.rank }
                val others = old.filter { !it.isOf(account.key) }
                val gone = old.filter { it.isOf(account.key) && it.id !in ids } + others.drop(most - wanted.size)
                if (gone.isNotEmpty()) ShortcutManagerCompat.removeDynamicShortcuts(context, gone.map { it.id })
                val ready = old.filter { CONVERSATION_CATEGORY in it.categories.orEmpty() }.associateBy { it.id }
                val ranked = (ids.filter { it in ready } + others.take(most - wanted.size).map { it.id })
                    .associateWith { id -> ids.indexOf(id).takeIf { it >= 0 } ?: (wanted.size + others.indexOfFirst { it.id == id }) }
                    .filter { (id, rank) -> ready[id]?.rank != rank }
                    .map { (id, rank) -> ShortcutInfo.Builder(context, id).setRank(rank).build() }
                if (ranked.isNotEmpty()) context.getSystemService<ShortcutManager>()!!.updateShortcuts(ranked)
                val new = wanted.withIndex().filter { it.value.first !in ready }.mapNotNull { (rank, target) ->
                    val conversation = target.second
                    if (drawnNow[conversation]?.isKeptBy(people[conversation]?.picture) == false) {
                        isComplete = false
                        return@mapNotNull null
                    }
                    val title = title(account.key, conversation, realm, areNamesShort)
                    launcherShortcut(owner, conversation, title, people[conversation]).setRank(rank).build()
                }
                if (new.isNotEmpty()) ShortcutManagerCompat.addDynamicShortcuts(context, new)
            }.onFailure { Log.w("MessageNotifications", "Couldn't set the share targets: ${it::class.simpleName}") }
        }
        return isComplete
    }

    /** What a person's icon was drawn with, as [drawnExtras] put it down. */
    private class Drawn(val url: String, val isSharp: Boolean) {
        /** Whether [picture] is the same, and no less sharp. */
        fun isKeptBy(picture: Picture?) = picture?.url == url && (picture.isSharp || !isSharp)
    }

    /** Those of the account's shortcuts that are only on the home screen, and not among the dynamic ones yet. */
    private fun picturesOnHomeScreen(account: AccountKey): Map<Conversation, Drawn> = shortcuts(account)
        .filter { it.isPinned && !it.isDynamic }
        .mapNotNull { shortcut ->
            val conversation = conversation(shortcut.intent) ?: return@mapNotNull null
            val url = shortcut.extras?.getString(EXTRA_PICTURE) ?: return@mapNotNull null
            conversation to Drawn(url, shortcut.extras?.getBoolean(EXTRA_IS_SHARP) == true)
        }.toMap()

    /** Tells Android that you wrote in [conversation], by which it orders the share sheet. */
    fun reportUsed(account: AccountKey, conversation: Conversation) {
        runCatching {
            val shortcut = ShortcutManagerCompat.getDynamicShortcuts(context)
                .find { it.isOf(account) && !it.id.startsWith(GROUP_SHORTCUT) && conversation(it.intent) == conversation } ?: return
            ShortcutManagerCompat.reportShortcutUsed(context, shortcut.id)
        }.onFailure { Log.w("MessageNotifications", "Couldn't report a shortcut's use: ${it::class.simpleName}") }
    }

    /** What was chosen in Android's share sheet: the conversation of this app's own shortcut with [id]. */
    fun shareTarget(id: String): Pair<AccountKey, Conversation>? = runCatching {
        val shortcut = allShortcuts().find { it.id == id } ?: return null
        val account = ShortcutOwner.of(shortcut.intent)?.account ?: return null
        conversation(shortcut.intent)?.let { account to it }
    }.getOrNull()

    private fun askToPin(account: AccountKey, isDrawn: Boolean, create: () -> ShortcutInfoCompat.Builder): Boolean = synchronized(this) {
        runCatching {
            val shortcut = create()
            val old = shortcuts(account).find { it.id == shortcut.build().id }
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
    private fun withGroupShortcut(owner: ShortcutOwner, conversation: Conversation, post: () -> Unit) {
        // Before Android 11, notifications don't use their shortcut.
        if (Build.VERSION.SDK_INT < 30) return post()
        val id = shortcutId(owner.account, conversation)
        val shortcut = ShortcutInfoCompat.Builder(context, id)
            .setShortLabel(context.getString(R.string.notification_group_dm))
            .apply {
                val title = Title(context.getString(R.string.notification_group_dm))
                longLabel(owner.account, title, isNeeded = false)?.let(::setLongLabel)
            }
            .setLongLived(true)
            .setLocusId(locusId(owner.account, conversation))
            .setIntent(openIntent(owner, conversation))
            .setIcon(IconCompat.createWithAdaptiveBitmap(filling(symbol(owner.account, conversation)!!)))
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
     * Gives the shortcuts of direct conversations, of [account] or of all, the names people have now, as short as you chose, also those on the home
     * screen, which a new message may never come for.
     *
     * Returns false if Android refused: while the app isn't on screen, it may only do this ten times a day.
     */
    suspend fun renameShortcuts(account: AccountKey? = null): Boolean {
        val areNamesShort = shortcutNames.areShort.first()
        return synchronized(this) { renameShortcuts(if (account == null) allShortcuts() else shortcuts(account), areNamesShort) }
    }

    private fun renameShortcuts(shortcuts: List<ShortcutInfoCompat>, areNamesShort: Boolean): Boolean = runCatching {
        val renamed = shortcuts.mapNotNull { renamed(it, areNamesShort) }
        renamed.isEmpty() || context.getSystemService<ShortcutManager>()!!.updateShortcuts(renamed)
    }.getOrElse {
        Log.w("MessageNotifications", "Couldn't rename the conversations' shortcuts: ${it::class.simpleName}")
        true // trying again wouldn't help
    }

    /** What to change of [shortcut], as Android leaves alone what isn't set. Null if its names are right. */
    private fun renamed(shortcut: ShortcutInfoCompat, areNamesShort: Boolean): ShortcutInfo? {
        val conversation = conversation(shortcut.intent) as? Conversation.Direct ?: return null
        if (shortcut.id.startsWith(GROUP_SHORTCUT)) return null
        val account = ShortcutOwner.of(shortcut.intent)?.account ?: return null
        val title = title(account, conversation, areNamesShort) ?: return null
        val long = longLabel(account, title, conversation.isGroup || shortcut.longLabel != null)
        if (shortcut.shortLabel.toString() == title.short && shortcut.longLabel?.toString() == long) return null
        return ShortcutInfo.Builder(context, shortcut.id)
            .setShortLabel(title.short)
            .apply { if (long != null) setLongLabel(long) }
            .setExtras(shortcut.extras.withName(title))
            .build()
    }

    /** The account's in the launcher's menu and on the home screen, and those Android keeps for notifications and bubbles. */
    private fun shortcuts(account: AccountKey) = allShortcuts().filter { it.isOf(account) }

    private fun ShortcutInfoCompat.isOf(account: AccountKey) = ShortcutOwner.of(intent)?.account == account

    /** Also those on the home screen of accounts that logged out. */
    private fun allShortcuts() = ShortcutManagerCompat.getShortcuts(
        context,
        ShortcutManagerCompat.FLAG_MATCH_DYNAMIC or ShortcutManagerCompat.FLAG_MATCH_PINNED or ShortcutManagerCompat.FLAG_MATCH_CACHED,
    ).distinctBy { it.id }

    /**
     * Draws the symbols of shortcuts again that an earlier version made, and brings the organization's name up to date.
     * Then, for as long as the session runs, it does so with channels' names, colors and kinds. For people there's [followPeople].
     */
    suspend fun refreshShortcuts(session: ZulipSession, account: Account, isVisible: Flow<Boolean>) {
        val realm = session.state.filterNotNull().first()
        val owner = ShortcutOwner(account.key, realm.realmName)
        synchronized(this) {
            runCatching {
                val shortcutManager = context.getSystemService<ShortcutManager>()!!
                val redrawn = shortcuts(account.key).filter { it.extras?.getInt(EXTRA_LOOK) != LOOK }.mapNotNull { shortcut ->
                    val symbol = conversation(shortcut.intent)?.let { symbol(account.key, it) } ?: return@mapNotNull null
                    ShortcutInfo.Builder(context, shortcut.id)
                        .setIcon(Icon.createWithAdaptiveBitmap(filling(symbol)))
                        .setExtras(drawnExtras(look = null, shortcut.extras))
                        .build()
                }
                if (redrawn.isNotEmpty()) shortcutManager.updateShortcuts(redrawn)
                val signed = shortcuts(account.key).filter { ShortcutOwner.of(it.intent) != owner }
                    .map { ShortcutInfo.Builder(context, it.id).setIntent(owner.putInto(Intent(it.intent))).build() }
                if (signed.isNotEmpty()) shortcutManager.updateShortcuts(signed)
                // Left in the launcher if the app ended while posting.
                val left = shortcuts(account.key).filter { it.isDynamic && it.id.startsWith(GROUP_SHORTCUT) }.map { it.id }
                if (left.isNotEmpty()) ShortcutManagerCompat.removeDynamicShortcuts(context, left)
            }.onFailure { Log.w("MessageNotifications", "Couldn't redraw the conversations' shortcuts: ${it::class.simpleName}") }
        }
        session.whenCurrent(isVisible) { old, new -> old.channels === new.channels && old.otherChannels === new.otherChannels }
            .collect { followChannels(account.key, it) }
    }

    /**
     * Keeps the names and pictures on the shortcuts of direct conversations as they are in Zulip, yours included, for as long as
     * the session runs. What couldn't be loaded, or Android refused to change, is tried again when the app comes back on screen.
     */
    suspend fun followPeople(session: ZulipSession, account: Account, isVisible: Flow<Boolean>) =
        session.whenCurrent(isVisible) { old, new -> old.users === new.users }.collectLatest { realm ->
            try {
                renameShortcuts(account.key)
                redrawPeople(account, realm)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("MessageNotifications", "Couldn't update the people's shortcuts: ${e::class.simpleName}")
            }
        }

    /**
     * The state whenever it isn't the [same] any more, and again each time the app comes back on screen, as Android may have refused
     * a change before that. Never one from before the app was closed or disconnected: a push may have brought newer names
     * and pictures since.
     */
    private fun ZulipSession.whenCurrent(isVisible: Flow<Boolean>, same: (RealmState, RealmState) -> Boolean): Flow<RealmState> {
        val returns = isVisible.scan(0) { count, visible -> if (visible) count + 1 else count }.distinctUntilChanged()
        return combine(state.filterNotNull().distinctUntilChanged(same), isCurrent, returns) { _, isCurrent, _ ->
            state.value.takeIf { isCurrent }
        }.filterNotNull()
    }

    private suspend fun redrawPeople(account: Account, realm: RealmState) {
        val pictures = coroutineScope {
            shortcuts(account.key).mapNotNull { shortcut ->
                val conversation = conversation(shortcut.intent) as? Conversation.Direct ?: return@mapNotNull null
                if (conversation.isGroup) return@mapNotNull null
                val person = realm.users[conversation.otherUserIds.firstOrNull() ?: realm.selfUserId]
                val url = person?.avatarUrl?.let { resolveRealmUrl(account.realmUrl, it) } ?: return@mapNotNull null
                async { newPicture(shortcut, url)?.let { shortcut.id to it } }
            }.awaitAll().filterNotNull().toMap()
        }
        if (pictures.isEmpty()) return
        synchronized(this) {
            if (isLoggedOut(account.key)) return
            // Read again, as the names in the extras may have changed while the pictures loaded.
            val redrawn = shortcuts(account.key).mapNotNull { shortcut ->
                val picture = pictures[shortcut.id] ?: return@mapNotNull null
                ShortcutInfo.Builder(context, shortcut.id)
                    .setIcon(Icon.createWithAdaptiveBitmap(filling(picture.bitmap)))
                    .setExtras(drawnExtras(look = null, shortcut.extras, picture))
                    .build()
            }
            if (redrawn.isNotEmpty()) context.getSystemService<ShortcutManager>()!!.updateShortcuts(redrawn)
        }
    }

    /** The picture at [url], if [shortcut] shows another one, or the same less sharp. Null too if it can't be had now. */
    private suspend fun newPicture(shortcut: ShortcutInfoCompat, url: String): Picture? {
        val extras = shortcut.extras
        val isSame = extras?.getInt(EXTRA_LOOK) == LOOK && extras.getString(EXTRA_PICTURE) == url
        if (isSame && extras.getBoolean(EXTRA_IS_SHARP)) return null
        val avatars = AvatarStore.get(context)
        val sharp = avatars.sharp(url, shortcutPixels)
        // Nobody waits for a shortcut's icon, except the other shortcuts.
        val hasSharp = sharp != null && (avatars.isStored(sharp) || withTimeoutOrNull(5.seconds) { avatars.fetchIfFree(sharp) } == true)
        if (isSame && !hasSharp) return null
        return avatar(url, patience = 5.seconds)?.takeIf { !isSame || it.isSharp }
    }

    private fun followChannels(account: AccountKey, realm: RealmState): Unit = synchronized(this) {
        runCatching {
            val changed = shortcuts(account).mapNotNull { followChannel(account, it, realm) }
            if (changed.isNotEmpty()) context.getSystemService<ShortcutManager>()!!.updateShortcuts(changed)
        }.onFailure { Log.w("MessageNotifications", "Couldn't update the channels' shortcuts: ${it::class.simpleName}") }
    }

    /** What to change of a topic's or channel's [shortcut]. Null if it's right, or the channel is gone. */
    private fun followChannel(account: AccountKey, shortcut: ShortcutInfoCompat, realm: RealmState): ShortcutInfo? {
        val topic = conversation(shortcut.intent) as? Conversation.Topic
        val channel = realm.channel(topic?.channelId ?: channelId(shortcut.intent) ?: return null) ?: return null
        val title = if (topic == null) Title(channel.name) else topicTitle(topic, channel.name)
        val long = longLabel(account, title, topic != null || shortcut.longLabel != null)
        val look = channel.look()
        val isNamed = shortcut.shortLabel.toString() == title.short && shortcut.longLabel?.toString() == long
        val isDrawn = shortcut.extras?.getInt(EXTRA_LOOK) == LOOK && shortcut.extras?.getString(EXTRA_CHANNEL_LOOK) == look.toString()
        if (isNamed && isDrawn) return null
        return ShortcutInfo.Builder(context, shortcut.id)
            .setShortLabel(title.short)
            .apply { if (long != null) setLongLabel(long) }
            .setIcon(Icon.createWithAdaptiveBitmap(filling(symbol(look))))
            .setExtras(drawnExtras(look, shortcut.extras).withName(title))
            .build()
    }

    /** A symbol on a tinted background, in the colors of the system's light or dark theme as it is when posted. */
    private class Symbol(@param:DrawableRes val id: Int, val color: ComposeColor, val fill: ComposeColor) {
        /**
         * How much of the icon the drawable takes up. All symbols look equally big, also beside the app's own icon: the hash
         * and the globe, which fill their drawables, take up half. The others are as big as it takes for the area within
         * their outline (the convex hull) to be the same, as it is for the keyline shapes of Material's icons.
         */
        val share = when (id) {
            R.drawable.ic_lock, R.drawable.ic_archive -> 0.55f
            R.drawable.ic_symbol_group -> 0.635f
            R.drawable.ic_symbol_person -> 0.785f
            else -> 0.5f
        }

        /**
         * How far that's moved up, as a part of its own size, to look centered. The middle of the outline's area alone puts
         * a symbol that's narrow on top too high, and equal room above and below puts it too low, so it's halfway.
         */
        val raised = when (id) {
            R.drawable.ic_lock -> 0.03f // the shackle is narrower and lighter than the body
            R.drawable.ic_symbol_group -> 0.019f // the heads are narrower than the shoulders, but there are two
            R.drawable.ic_symbol_person -> 0.029f // the head is half as wide as the shoulders
            else -> 0f // the same on all sides
        }
    }

    /**
     * A channel's symbol in its color, as in the channel list, and a group's two people, as in the
     * Direct tab, in violet. One person has no symbol: their picture says it.
     */
    private fun symbol(account: AccountKey, conversation: Conversation): Symbol? {
        val colors = if (isSystemDark()) DarkColors else LightColors
        return when {
            conversation is Conversation.Topic -> symbol(channelLooks.of(account, conversation.channelId))

            conversation.isGroup ->
                Symbol(R.drawable.ic_symbol_group, colors.dmPartnersIcon, colors.iconShade(colors.dmPartnersIcon))

            else -> null
        }
    }

    /** A channel's. */
    private fun symbol(look: ChannelLooks.Look?): Symbol {
        val colors = if (isSystemDark()) DarkColors else LightColors
        val color = look?.color ?: DEFAULT_CHANNEL_COLOR
        val fill = colors.recipientBar(color)
        return Symbol(
            channelSymbol(look?.isPrivate == true, look?.isWebPublic == true, look?.isArchived == true),
            color = colors.channelIconOn(fill, color), // no name beside it says the same
            fill = fill,
        )
    }

    private fun isSystemDark() =
        Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    /** For someone without a picture, or while it can't be had: the app's gray square, with a person. */
    private fun noPicture(): Symbol {
        val colors = if (isSystemDark()) DarkColors else LightColors
        return Symbol(
            R.drawable.ic_symbol_person,
            colors.noPicture,
            colors.placeholder.compositeOver(colors.messageBackground),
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
        val start = (side * (1 - symbol.share) / 2).roundToInt()
        val size = side - 2 * start // the same whole pixels on both sides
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

    private fun openIntent(owner: ShortcutOwner, conversation: Conversation): Intent = openIntent()
        .setData(address(owner.account, conversation))
        .putExtra(EXTRA_CONVERSATION, encodeConversation(conversation))
        .also(owner::putInto)

    /** Opens [conversation] with what another app shared, which back returns to. */
    fun sharedIntent(owner: ShortcutOwner, conversation: Conversation): Intent =
        openIntent(owner, conversation).putExtra(EXTRA_IS_SHARED, true)

    /** Opens the [link] to somewhere in Zulip that another app shared, which back returns to. */
    fun linkIntent(owner: ShortcutOwner, link: String): Intent =
        openIntent().putExtra(EXTRA_LINK, link).putExtra(EXTRA_IS_SHARED, true).also(owner::putInto)

    private fun openIntent(owner: ShortcutOwner, channelId: Int): Intent = openIntent()
        .setData(Uri.fromParts("channel", AndroidNames(owner.account).channelShortcut(channelId), null))
        .putExtra(EXTRA_CHANNEL, channelId)
        .also(owner::putInto)

    /** Only tells otherwise equal intents apart, as Android ignores what's put into them for that. */
    private fun address(account: AccountKey, conversation: Conversation): Uri =
        Uri.fromParts("conversation", AndroidNames(account).tag(conversation), null)

    private fun open(intent: Intent): PendingIntent =
        PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** [conversation] is what it's about, if anything. */
    private fun post(owner: ShortcutOwner, tag: String, conversation: Conversation?, notification: Notification) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (conversation?.isGroup == true) {
            withGroupShortcut(owner, conversation) { manager.notify(tag, ID, notification) }
        } else {
            manager.notify(tag, ID, notification)
        }
        if (notification.group == owner.account.id) postSummary(owner.account, notification.channelId)
    }

    /**
     * With several organizations, each one's notifications are together in the shade. Android needs one more for that, which
     * shows only what they're folded into, and never alerts.
     */
    @SuppressLint("MissingPermission") // post checked it
    private fun postSummary(account: AccountKey, channelId: String) {
        val tag = AndroidNames(account).summary
        if (active(tag) != null) return
        val summary = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.notification_accent))
            .setSubText(heading(account))
            .setGroup(account.id)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setAutoCancel(true)
            .setContentIntent(open(openIntent().setData(Uri.fromParts("organization", tag, null)).also(ShortcutOwner(account)::putInto)))
            .build()
        manager.notify(tag, ID, summary)
    }

    /** Ends the notification [tag], and with the last of an organization's, the one that holds them together. */
    private fun cancel(account: AccountKey, tag: String) {
        manager.cancel(tag, ID)
        val summary = AndroidNames(account).summary
        val left = context.getSystemService<NotificationManager>()!!.activeNotifications.filter { it.notification.group == account.id }
        // Android may take a moment to end the one above.
        if (left.any { it.tag == summary } && left.none { it.tag != summary && it.tag != tag }) manager.cancel(summary, ID)
    }

    private fun active(tag: String): Notification? =
        context.getSystemService<NotificationManager>()!!.activeNotifications.find { it.tag == tag }?.notification

    private fun activeStyle(tag: String): NotificationCompat.MessagingStyle? =
        active(tag)?.let(NotificationCompat.MessagingStyle::extractMessagingStyleFromNotification)

    /** Someone's profile picture. [isSharp] unless there's a sharper version of it than this. */
    private class Picture(val bitmap: Bitmap, val url: String, val isSharp: Boolean)

    /**
     * The sharp one ([AvatarStore]) of the absolute [url] if it's on the phone, else the usual one, and then the sharp one is
     * fetched for the next notification. A late avatar isn't worth a late notification.
     */
    private suspend fun avatar(url: String, patience: Duration = 2.seconds): Picture? {
        val avatars = AvatarStore.get(context)
        val sharp = avatars.sharp(url, shortcutPixels)
        if (sharp != null) {
            withTimeoutOrNull(500.milliseconds) { if (avatars.isStored(sharp)) picture(sharp, avatars.loader) else null }
                ?.let { return Picture(it, url, isSharp = true) }
            avatars.fetchAhead(sharp)
        }
        return withTimeoutOrNull(patience) { picture(url, SingletonImageLoader.get(context)) }?.let {
            Picture(it, url, isSharp = sharp == null)
        }
    }

    /** The best one that's on the phone. */
    private suspend fun storedAvatar(url: String): Picture? {
        val avatars = AvatarStore.get(context)
        val sharp = avatars.sharp(url, shortcutPixels)
        sharp?.takeIf { avatars.isStored(it) }?.let { picture(it, avatars.loader) }?.let { return Picture(it, url, isSharp = true) }
        return picture(url, SingletonImageLoader.get(context), CachePolicy.DISABLED)?.let { Picture(it, url, isSharp = sharp == null) }
    }

    /** Yours, if it's on the phone. Android shows the notification as busy until the reply is in it, so nothing is loaded for that. */
    private suspend fun ownPicture(account: AccountKey): Picture? = withTimeoutOrNull(500.milliseconds) {
        withContext(Dispatchers.IO) { names.ownPicture(account) }?.let { storedAvatar(resolveRealmUrl(account.realmUrl, it)) }
    }

    private suspend fun picture(data: Any, loader: ImageLoader, network: CachePolicy = CachePolicy.ENABLED): Bitmap? {
        val request = ImageRequest.Builder(context).data(data).size(shortcutPixels).allowHardware(false).networkCachePolicy(network)
            // Not held up by a network the debug page only simulates.
            .httpHeaders(NetworkHeaders.Builder().set(NetworkSimulation.EXEMPT, "1").build())
            .build()
        return (loader.execute(request) as? SuccessResult)?.image?.toBitmap()
    }

    companion object {
        /** For [showAsTest]. Made when it's first needed, and gone once the debug page turns it off. */
        const val TEST_CHANNEL_ID = "test_2"
        private const val ID = 1
        private const val ICON_PX = AvatarStore.NOTIFICATION_PIXELS

        /** The size of an app's icon on most home screens. */
        private const val SHORTCUT_DP = 60

        /** Which way of drawing a shortcut's icon is from, [LOOK] being this version's. */
        private const val EXTRA_LOOK = "look"
        private const val EXTRA_NAME = "name"
        private const val LOOK = 2

        /** The [ChannelLooks.Look] a topic's or channel's icon was drawn with. */
        private const val EXTRA_CHANNEL_LOOK = "channel_look"

        /** The address of the picture that a person's icon was drawn with, which is another one after each change, and [Picture.isSharp]. */
        private const val EXTRA_PICTURE = "picture"
        private const val EXTRA_IS_SHARP = "is_sharp"

        /** The same as in res/xml/shortcuts.xml. */
        private const val CONVERSATION_CATEGORY = "dev.ondt.zulix.category.CONVERSATION"

        private const val GROUP_SHORTCUT = "group:"

        /**
         * How many people a group's short label names at least. Android asks for about 10 characters, which one
         * full name fills already, but it takes two to tell groups with the same first person apart.
         */
        private const val SHORT_NAMES = 2

        /** About what fits in a launcher's menu, in characters. A short label that isn't longer names more people. */
        private const val SHORT_LENGTH = 26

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
        private const val EXTRA_LINK = "dev.ondt.zulix.LINK"
        private const val EXTRA_IS_SHARED = "dev.ondt.zulix.IS_SHARED"

        /** The conversation a tapped notification was for. */
        fun conversation(intent: Intent): Conversation? = intent.getStringExtra(EXTRA_CONVERSATION)?.let(::decodeConversation)

        /** The address in a [linkIntent]. Any app can put one there. */
        fun link(intent: Intent): String? = intent.getStringExtra(EXTRA_LINK)

        /** Whether it's a [sharedIntent] or [linkIntent]. */
        fun isShared(intent: Intent): Boolean = intent.getBooleanExtra(EXTRA_IS_SHARED, false)

        /** The channel a shortcut on the home screen is for. */
        fun channelId(intent: Intent): Int? = intent.getIntExtra(EXTRA_CHANNEL, 0).takeIf { it > 0 }

        /** The conversation's locus: what Android matches a bubble with the screen that shows it by. */
        fun locusId(account: AccountKey, conversation: Conversation) = LocusIdCompat(AndroidNames(account).tag(conversation))

        private fun encodeConversation(conversation: Conversation) = Json.encodeToString(Conversation.serializer(), conversation)

        private fun decodeConversation(json: String) = runCatching { Json.decodeFromString(Conversation.serializer(), json) }.getOrNull()
    }
}
