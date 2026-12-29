package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.ApiMutedUser
import dev.ondt.zulix.core.api.ApiUserTopic
import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.api.InitialSnapshot
import dev.ondt.zulix.core.api.PushDeviceStatus
import dev.ondt.zulix.core.content.CodePlayground
import dev.ondt.zulix.core.content.Linkifier
import dev.ondt.zulix.core.model.AccountRules
import dev.ondt.zulix.core.model.AccountSettings
import dev.ondt.zulix.core.model.BotRules
import dev.ondt.zulix.core.model.CallProvider
import dev.ondt.zulix.core.model.CallSettings
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.ChannelFolder
import dev.ondt.zulix.core.model.ChannelNotification
import dev.ondt.zulix.core.model.ColorScheme
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.CustomEmoji
import dev.ondt.zulix.core.model.EditHistoryVisibility
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Emojiset
import dev.ondt.zulix.core.model.GifSettings
import dev.ondt.zulix.core.model.GroupRules
import dev.ondt.zulix.core.model.GroupSetting
import dev.ondt.zulix.core.model.GroupsRules
import dev.ondt.zulix.core.model.InviteRules
import dev.ondt.zulix.core.model.MarkReadOnScroll
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.MessageFlag
import dev.ondt.zulix.core.model.MessageRules
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.NewChannelRules
import dev.ondt.zulix.core.model.ProfileField
import dev.ondt.zulix.core.model.ProfileValue
import dev.ondt.zulix.core.model.RESOLVED_TOPIC_PREFIX
import dev.ondt.zulix.core.model.Reminder
import dev.ondt.zulix.core.model.ScheduledMessage
import dev.ondt.zulix.core.model.Snippet
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.TopicsPolicy
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.model.UserSettings
import dev.ondt.zulix.core.model.UserStatus
import dev.ondt.zulix.core.model.groupIdsOf
import dev.ondt.zulix.core.model.unresolved
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.PersistentSet
import kotlinx.collections.immutable.persistentHashMapOf
import kotlinx.collections.immutable.persistentHashSetOf
import kotlinx.collections.immutable.toPersistentHashMap
import kotlinx.collections.immutable.toPersistentHashSet
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * What runs on the server, as of register. A changed version was made from the release [forkedFrom]. The server itself says
 * whether it [needsUpgrade].
 */
@Serializable
data class ServerVersion(val name: String = "", val forkedFrom: String? = null, val needsUpgrade: Boolean = false) {
    companion object {
        fun of(name: String, mergeBase: String, needsUpgrade: Boolean = false) =
            ServerVersion(name, mergeBase.takeIf { it != name && it.isNotEmpty() }, needsUpgrade)
    }
}

/**
 * Everything the server told us about the account except message history.
 * Immutable: [reduce] applies a server event and returns the next state.
 *
 * It's saved on the phone for the next start: a new field goes into [SavedRealm] too, unless it's
 * worked out from the others.
 */
data class RealmState(
    val selfUserId: Int,
    val realmIconUrl: String?,
    val featureLevel: Int,
    val emptyTopicName: String,
    val mandatoryTopics: Boolean,
    val maxMessageLength: Int,
    val maxTopicLength: Int,
    val users: PersistentMap<Int, User>,
    /** Channels you're subscribed to. */
    val channels: PersistentMap<Int, Channel>,
    val folders: PersistentMap<Int, ChannelFolder>,
    val topicVisibility: PersistentMap<Conversation.Topic, TopicVisibility>,
    val mutedUserIds: Set<Int>,
    val unreads: Unreads,
    /**
     * Whether the server listed only the newest 50000 unread messages, so [unreads] lacks older
     * ones. Stays as register said: only a new register can tell that it's over.
     */
    val oldUnreadsMissing: Boolean = false,
    /** Every message you starred, from register and kept current by events. */
    val starred: PersistentSet<Long> = persistentHashSetOf(),
    /** Direct message conversations with the ID of their newest message. */
    val recentDirect: PersistentMap<Conversation.Direct, Long>,
    val settings: UserSettings,
    /** By ID, removed ones included, because old messages still use them. */
    val customEmoji: Map<String, CustomEmoji>,
    val emojiDataUrl: String,
    /** Your organization can turn presence off for everyone. */
    val isPresenceOff: Boolean,
    val presenceInterval: Duration,
    val presenceOfflineAfter: Duration,
    /** Every user group, deactivated ones too, by ID. Change it only through [withUserGroups]. */
    val userGroups: PersistentMap<Int, UserGroup> = persistentHashMapOf(),
    /**
     * The groups you're in, directly or through their subgroups, as the web app counts them
     * ([dev.ondt.zulix.core.model.isUserInGroup]). Kept in step with [userGroups].
     */
    val selfGroupIds: Set<Int> = emptySet(),
    /** The organization's media_preview_size, in percent; as of register. */
    val mediaPreviewSize: Int = 100,
    /**
     * Channels you can see but aren't subscribed to, by ID. Only for showing them by their
     * current name and kind, as links to channels in messages do; [channels] is what you're in.
     */
    val otherChannels: PersistentMap<Int, Channel> = persistentHashMapOf(),
    /** Whether guests' names get "(guest)" after them (realm_enable_guest_user_indicator). */
    val guestIndicator: Boolean = true,
    /** Your alert words, longest first, as the web app keeps them (alert_words.ts set_words). */
    val alertWords: List<String> = emptyList(),
    /** The status of each user who set one, as the server keeps them: none is empty. */
    val userStatus: PersistentMap<Int, UserStatus> = persistentHashMapOf(),
    /** The organization's code playgrounds, in the server's order. */
    val codePlaygrounds: List<CodePlayground> = emptyList(),
    /** What the organization lets people do to messages: see MessagePermissions.kt. */
    val messageRules: MessageRules = MessageRules(),
    /** Your reminders that weren't sent yet, by ID. */
    val reminders: PersistentMap<Int, Reminder> = persistentHashMapOf(),
    /** Your messages for later, by ID. */
    val scheduledMessages: PersistentMap<Int, ScheduledMessage> = persistentHashMapOf(),
    /** Text you saved to write again, by ID. */
    val snippets: PersistentMap<Int, Snippet> = persistentHashMapOf(),
    /** What people can say about themselves, in the organization's order. */
    val profileFields: List<ProfileField> = emptyList(),
    /** The addresses of the kinds of accounts [profileFields] can ask for; as of register, by the server's name for them. */
    val accountUrls: Map<String, String> = emptyMap(),
    /** Words too common for the server to search for; as of register. */
    val stopWords: Set<String> = emptySet(),
    /** What a code block is in that doesn't say so. Empty for none. */
    val defaultCodeLanguage: String = "",
    /** How big an uploaded file can be, in MiB. With 0 nothing can be uploaded. */
    val maxUploadSize: Int = 25,
    /** What the organization makes links of in messages. */
    val linkifiers: List<Linkifier> = emptyList(),
    /** Whether to say so when a direct message goes to a guest. */
    val guestWarning: Boolean = true,
    /** The explanations you haven't seen yet in any Zulip app, by the server's names for them. */
    val onboardingSteps: Set<String> = emptySet(),
    val gifs: GifSettings = GifSettings(),
    val calls: CallSettings = CallSettings(),
    /** What the organization is called. */
    val realmName: String = "",
    /** As of register. */
    val typingTimes: TypingTimes = TypingTimes(),
    /** What you may do with your own account. */
    val accountRules: AccountRules = AccountRules(),
    /** When you muted each of [mutedUserIds], in seconds. One muted here has no time until the server tells it. */
    val mutedAt: Map<Int, Long> = emptyMap(),
    val botRules: BotRules = BotRules(),
    val newChannelRules: NewChannelRules = NewChannelRules(),
    val inviteRules: InviteRules = InviteRules(),
    val groupsRules: GroupsRules = GroupsRules(),
    /** Where your picture is from: "U" for one of your own, "G" for Gravatar, and others the server makes up. */
    val avatarSource: String = "",
    val server: ServerVersion = ServerVersion(),
    /**
     * What the server knows of each of your phones for its pushes, by ID. Null until this run's first answer, as it only counts
     * while it's current.
     */
    val devices: Map<Int, PushDeviceStatus>? = null,
) {
    /** The reminders you have for a message, the next one first. */
    fun remindersFor(messageId: Long): List<Reminder> = reminders.values.filter { it.messageId == messageId }.sortedBy { it.at }

    /** Your messages for later in [conversation], or in all of them, the next one first. */
    fun scheduledIn(conversation: Conversation? = null): List<ScheduledMessage> = scheduledMessages.values
        .filter { conversation == null || it.conversation == conversation }.sortedWith(compareBy({ it.at }, { it.id }))

    /** The emoji the web app shows after someone's name. */
    fun statusEmoji(userId: Int): Emoji? = userStatus[userId]?.emoji

    fun statusText(userId: Int): String = userStatus[userId]?.text.orEmpty()

    /** A channel you can see, subscribed or not. */
    fun channel(id: Int): Channel? = channels[id] ?: otherChannels[id]

    fun withUserGroups(groups: PersistentMap<Int, UserGroup>): RealmState =
        if (groups === userGroups) this else copy(userGroups = groups, selfGroupIds = groupIdsOf(groups, selfUserId))

    fun visibility(topic: Conversation.Topic) = topicVisibility[topic] ?: TopicVisibility.INHERIT

    /**
     * What the icon behind the [topic]'s name tells, wherever it's shown: whether you follow, unmuted or muted it, or null for
     * no icon. [withChannel]: it's muted also when only its channel is, and otherwise only its own setting counts, as in the web
     * app. Like there, archived channels and those you aren't in have no icons.
     */
    fun shownVisibility(topic: Conversation.Topic, withChannel: Boolean): TopicVisibility? {
        val channel = channels[topic.channelId]?.takeIf { !it.isArchived } ?: return null
        val own = visibility(topic)
        return if (own == TopicVisibility.INHERIT) channel.shownVisibility.takeIf { withChannel } else own
    }

    /** Same rule as the web app: a topic's own setting wins over its channel's. */
    fun isMuted(conversation: Conversation): Boolean = when (conversation) {
        is Conversation.Topic -> when (visibility(conversation)) {
            TopicVisibility.MUTED -> true
            TopicVisibility.UNMUTED, TopicVisibility.FOLLOWED -> false
            TopicVisibility.INHERIT -> channels[conversation.channelId]?.isMuted ?: true
        }

        is Conversation.Direct ->
            conversation.otherUserIds.isNotEmpty() && conversation.otherUserIds.all { it in mutedUserIds }
    }

    /** Whether a live message should appear in a feed. */
    fun shows(message: Message, narrow: Narrow): Boolean = narrow.contains(message) &&
        !leavesOut(message.conversation, narrow, message.isMentioned) &&
        (narrow != Narrow.Reactions || message.senderId == selfUserId) && (narrow !is Narrow.Search || mayFind(message, narrow.search))

    /**
     * Whether a feed leaves [conversation] out because you muted it: the combined feed any. A channel's feed, your messages with
     * reactions and what one person sent leave out topics that are muted themselves, and not only with their channel, except for
     * messages that mention you, for which [isMentioned] is true (filter.ts excludes_muted_topics, message_list_data.ts
     * messages_filtered_for_topic_mutes). Feeds of several conversations leave out those with nobody but people you muted
     * (filter.ts excludes_muted_users), but not what one person sent. Starred messages all stay. What a search leaves
     * out depends on more of the message, see [mayFind].
     */
    fun leavesOut(conversation: Conversation, narrow: Narrow, isMentioned: Boolean = false): Boolean = when (narrow) {
        Narrow.CombinedFeed -> isMuted(conversation)
        Narrow.Mentions, Narrow.AllDirect -> conversation is Conversation.Direct && isMuted(conversation)
        Narrow.Reactions -> if (conversation is Conversation.Topic) isMutedItself(conversation) && !isMentioned else isMuted(conversation)
        is Narrow.InChannel, is Narrow.SentBy -> conversation is Conversation.Topic && isMutedItself(conversation) && !isMentioned
        else -> false
    }

    private fun isMutedItself(topic: Conversation.Topic) = visibility(topic) == TopicVisibility.MUTED

    /** Whether [other] mutes the same as this, so that [leavesOut] is the same too. */
    internal fun mutesAs(other: RealmState) =
        topicVisibility === other.topicVisibility && mutedUserIds === other.mutedUserIds && channels === other.channels

    /** Whether a feed shows whatever is written to [conversation]. False where that depends on more than the conversation. */
    fun showsAllOf(conversation: Conversation, narrow: Narrow): Boolean = !leavesOut(conversation, narrow) && when (narrow) {
        is Narrow.InConversation -> narrow.conversation == conversation
        is Narrow.InChannel -> (conversation as? Conversation.Topic)?.channelId == narrow.channelId
        Narrow.CombinedFeed -> true
        Narrow.AllDirect -> conversation is Conversation.Direct
        else -> false
    }

    /** Whether a channel's feed shows what mentions you in [conversation], also where [showsAllOf] is false. */
    fun showsMentionsOf(conversation: Conversation, narrow: Narrow): Boolean =
        narrow is Narrow.InChannel && (conversation as? Conversation.Topic)?.channelId == narrow.channelId

    /** Whether [leavesOut] may be true for any conversation. */
    fun leavesAnyOut(narrow: Narrow): Boolean = when (narrow) {
        Narrow.CombinedFeed -> true
        Narrow.Mentions, Narrow.AllDirect -> mutedUserIds.isNotEmpty()
        Narrow.Reactions -> mutedUserIds.isNotEmpty() || TopicVisibility.MUTED in topicVisibility.values
        is Narrow.SentBy -> TopicVisibility.MUTED in topicVisibility.values
        is Narrow.InChannel -> topicVisibility.any { (topic, own) -> own == TopicVisibility.MUTED && topic.channelId == narrow.channelId }
        else -> false
    }

    /**
     * The oldest unread message that the feed of a channel shows, or null if there's none among those known
     * ([oldUnreadsMissing]).
     */
    fun firstUnreadIn(narrow: Narrow.InChannel): Long? = unreads.byConversation.asSequence()
        .filter { (conversation, _) -> (conversation as? Conversation.Topic)?.channelId == narrow.channelId }
        .flatMap { (conversation, ids) -> ids.asSequence().filter { !leavesOut(conversation, narrow, it in unreads.mentions) } }
        .minOrNull()

    /** Your set of emoji pictures, or the first the server offers if it no longer has yours. */
    val emojiset: Emojiset
        get() = emojisets.find { it.key == settings.emojiset } ?: Emojiset(settings.emojiset, settings.emojiset)

    /** The sets you can choose from. Every server since 2017 lists them; this is only in case one doesn't. */
    val emojisets: List<Emojiset>
        get() = settings.emojisetChoices.ifEmpty {
            listOf(Emojiset(Emojiset.GOOGLE, "Google"), Emojiset("twitter", "Twitter"), Emojiset(Emojiset.TEXT, "Plain text"))
        }

    /** With the "text" set, messages and reactions show emoji as :name:, as the web app does. */
    val showsEmojiAsText: Boolean get() = settings.emojiset == Emojiset.TEXT

    /**
     * The pictures to try for an emoji, best first, relative to the server; see [Emojiset.imageUrls].
     * If every picture fails, draw a standard emoji with the phone's font.
     */
    fun emojiUrls(emoji: Emoji): List<String> = when (emoji.type) {
        Emoji.CUSTOM -> listOfNotNull(customEmoji[emoji.code]?.url)
        Emoji.EXTRA -> listOf("/static/generated/emoji/images/emoji/unicode/${emoji.code}.png")
        Emoji.UNICODE -> Emojiset.imageUrls(settings.emojiset, emoji.code)
        else -> emptyList()
    }

    fun topicName(topic: String) = topic.ifEmpty { emptyTopicName }

    fun userName(id: Int) = users[id]?.name ?: "Unknown user"

    /** [message] with its sender's name and picture as they are now, not as they were when it was saved. */
    fun withSender(message: Message): Message {
        val sender = users[message.senderId] ?: return message
        val avatarUrl = sender.avatarUrl ?: message.senderAvatarUrl
        if (sender.name == message.senderName && avatarUrl == message.senderAvatarUrl) return message
        return message.copy(senderName = sender.name, senderAvatarUrl = avatarUrl)
    }

    fun directName(conversation: Conversation.Direct): String = if (conversation.otherUserIds.isEmpty()) {
        userName(selfUserId)
    } else {
        listNames(sortNames(conversation.otherUserIds.map(::userName)))
    }

    companion object {
        /** The order the people of a direct conversation are named in, in lists of conversations. */
        fun sortNames(names: List<String>): List<String> = names.sortedWith(String.CASE_INSENSITIVE_ORDER)

        fun listNames(names: List<String>): String = names.joinToString(", ")

        fun from(snapshot: InitialSnapshot): RealmState = with(snapshot) {
            val accountUrls = externalAccounts.mapValues { it.value.urlPattern }
            val allUsers = crossRealmBots.map { it.toUser() } +
                nonActiveUsers.map { it.toUser(isActive = false) } + users.map { it.toUser() }
            RealmState(
                selfUserId = userId,
                realmIconUrl = realmIconUrl,
                realmName = realmName,
                featureLevel = featureLevel,
                server = ServerVersion.of(version, mergeBase, needsUpgrade),
                emptyTopicName = emptyTopicName,
                mandatoryTopics = mandatoryTopics,
                maxMessageLength = maxMessageLength,
                maxTopicLength = maxTopicLength,
                users = allUsers.associateBy { it.id }.toPersistentHashMap(),
                channels = subscriptions.map { it.toChannel() }.associateBy { it.id }.toPersistentHashMap(),
                folders = channelFolders.map { it.toFolder() }.associateBy { it.id }.toPersistentHashMap(),
                topicVisibility = userTopics.associate { it.toEntry() }.toPersistentHashMap(),
                mutedUserIds = mutedUsers.mapTo(HashSet()) { it.id },
                unreads = Unreads.from(unread, userId),
                oldUnreadsMissing = unread.oldUnreadsMissing,
                starred = starredMessages.toPersistentHashSet(),
                recentDirect = recentDirect
                    .associate { Conversation.Direct.of(it.userIds, userId) to it.maxMessageId }
                    .toPersistentHashMap(),
                settings = userSettings.entries.fold(UserSettings()) { settings, (name, value) ->
                    settings.with(name, value)
                },
                customEmoji = customEmoji.mapValues { it.value.toCustomEmoji() },
                emojiDataUrl = emojiDataUrl,
                isPresenceOff = isPresenceOff,
                presenceInterval = presenceIntervalSeconds.seconds,
                presenceOfflineAfter = presenceOfflineAfterSeconds.seconds,
                mediaPreviewSize = mediaPreviewSize,
                otherChannels = (unsubscribed + neverSubscribed).map { it.toChannel().copy(isMuted = false) }.associateBy { it.id }
                    .toPersistentHashMap(),
                guestIndicator = guestIndicator,
                alertWords = sortedAlertWords(alertWords),
                userStatus = userStatus.entries
                    .mapNotNull { (id, status) -> id.toIntOrNull()?.let { it to status.toUserStatus() } }
                    .filterNot { it.second.isEmpty }.toMap().toPersistentHashMap(),
                codePlaygrounds = playgrounds.map { it.toCodePlayground() },
                messageRules = messageRules(),
                reminders = reminders.map { it.toReminder() }.associateBy { it.id }.toPersistentHashMap(),
                scheduledMessages = scheduledMessages.map { it.toScheduledMessage(userId) }.associateBy { it.id }.toPersistentHashMap(),
                snippets = snippets.associate { it.id to it.toSnippet() }.toPersistentHashMap(),
                profileFields = profileFields.map { it.toProfileField(accountUrls) },
                accountUrls = accountUrls,
                stopWords = stopWords.toSet(),
                defaultCodeLanguage = defaultCodeLanguage.orEmpty(),
                maxUploadSize = maxUploadSize,
                linkifiers = linkifiers.map { it.toLinkifier() },
                guestWarning = guestWarning,
                onboardingSteps = onboardingSteps.mapTo(LinkedHashSet()) { it.name },
                gifs = gifSettings(),
                calls = CallSettings(
                    callProvider,
                    jitsiUrl,
                    serverJitsiUrl,
                    setOfNotNull(
                        CallProvider.ZOOM.takeIf { hasZoom },
                        CallProvider.WEBEX.takeIf { hasWebex },
                        CallProvider.GOOGLE_MEET.takeIf { hasGoogleMeet },
                    ),
                    isGoogleMeetInternal,
                ),
                typingTimes = TypingTimes(
                    typingRepeatMilliseconds.milliseconds,
                    typingStopMilliseconds.milliseconds,
                    typingExpiryMilliseconds.milliseconds,
                ),
                accountRules = accountRules(),
                mutedAt = mutedUsers.times(),
                botRules = botRules(),
                newChannelRules = newChannelRules(),
                inviteRules = inviteRules(),
                groupsRules = groupsRules(),
                avatarSource = avatarSource,
                devices = devices,
            ).withUserGroups(userGroups.map { it.toUserGroup() }.associateBy { it.id }.toPersistentHashMap())
        }
    }
}

private fun ApiUserTopic.toEntry() = Conversation.Topic(channelId, topic) to TopicVisibility.of(visibilityPolicy)

fun RealmState.reduce(event: Event): RealmState = when (event) {
    is Event.NewMessage -> {
        val message = event.message.toMessage(selfUserId, event.flags)
        val conversation = message.conversation
        copy(
            unreads = if (message.isRead) {
                unreads
            } else {
                unreads.add(listOf(message.id), conversation, isUnreadMention(event.flags, conversation))
            },
            recentDirect = if (conversation is Conversation.Direct) {
                recentDirect.put(conversation, message.id)
            } else {
                recentDirect
            },
        )
    }

    is Event.UpdateMessage -> if (event.leaves(channels.keys)) {
        copy(unreads = unreads.remove(event.messageIds), starred = starred.removeAll(event.messageIds))
    } else {
        copy(unreads = reduceUnreads(event))
    }

    is Event.UpdateFlags -> when {
        event.flag == MessageFlag.STARRED ->
            copy(starred = if (event.op == "add") starred.addAll(event.messages) else starred.removeAll(event.messages))

        event.flag != MessageFlag.READ -> this

        event.op == "add" -> copy(unreads = if (event.all) Unreads() else unreads.remove(event.messages))

        else -> copy(
            unreads = event.details.entries.fold(unreads) { unreads, (id, detail) ->
                val conversation = if (detail.type == "stream" || detail.type == "channel") {
                    Conversation.Topic(detail.channelId ?: return@fold unreads, detail.topic)
                } else {
                    Conversation.Direct.of(detail.userIds, selfUserId)
                }
                // One that was thought to be elsewhere moves.
                val before = unreads.conversationOf(id)
                (if (before == null || before == conversation) unreads else unreads.remove(listOf(id)))
                    .add(listOf(id), conversation, detail.mentioned)
            },
        )
    }

    is Event.DeleteMessages -> (event.messageIds + listOfNotNull(event.messageId)).let { ids ->
        copy(unreads = unreads.remove(ids), starred = if (ids.any { it in starred }) starred.removeAll(ids) else starred)
    }

    is Event.UserTopic -> {
        val topic = Conversation.Topic(event.channelId, event.topic)
        val visibility = TopicVisibility.of(event.visibilityPolicy)
        copy(
            topicVisibility = if (visibility == TopicVisibility.INHERIT) {
                topicVisibility.remove(topic)
            } else {
                topicVisibility.put(topic, visibility)
            },
        )
    }

    is Event.SubscriptionsAdded -> event.subscriptions.map {
        it.toChannel().copy(isNewlySubscribed = channels[it.id]?.isNewlySubscribed ?: true)
    }.let { added ->
        copy(
            channels = channels.putAll(added.associateBy { it.id }),
            otherChannels = added.fold(otherChannels) { others, it -> others.remove(it.id) },
        )
    }

    // You can still see a channel you left.
    is Event.SubscriptionsRemoved -> copy(
        channels = event.subscriptions.fold(channels) { channels, it -> channels.remove(it.id) },
        otherChannels = event.subscriptions.fold(otherChannels) { others, it ->
            channels[it.id]?.let { left -> others.put(left.id, left.withSubscribers(-1).copy(isMuted = false, isNewlySubscribed = false)) }
                ?: others
        },
    )

    is Event.ChannelsCreated -> copy(
        otherChannels = event.streams.fold(otherChannels) { others, it ->
            if (it.id in channels) others else others.put(it.id, it.toChannel())
        },
    )

    is Event.ChannelsDeleted -> copy(
        channels = event.channelIds.fold(channels) { channels, id -> channels.remove(id) },
        otherChannels = event.channelIds.fold(otherChannels) { others, id -> others.remove(id) },
        // Nothing in them can be read any more.
        unreads = event.channelIds.fold(unreads) { unreads, id -> unreads.withoutChannel(id) },
    )

    is Event.ChannelChanged -> (
        channels[event.channelId]?.let {
            copy(channels = channels.put(it.id, it.with(event)))
        } ?: otherChannels[event.channelId]?.let {
            copy(otherChannels = otherChannels.put(it.id, it.with(event)))
        } ?: this
        ).let { state ->
        // The server keeps what you chose for the topics of an archived channel to itself.
        if (event.property == "is_archived" && event.value.boolean == true) state.withoutVisibilityIn(event.channelId) else state
    }

    is Event.SubscribersChanged -> {
        val change = if (event.isAdded) event.userIds.size else -event.userIds.size
        fun PersistentMap<Int, Channel>.changed() = event.channelIds.fold(this) { all, id ->
            all[id]?.let { all.put(id, it.withSubscribers(change)) } ?: all
        }
        copy(channels = channels.changed(), otherChannels = otherChannels.changed())
    }

    is Event.ChannelFolderAdded -> copy(folders = folders.put(event.folder.id, event.folder.toFolder()))

    is Event.ChannelFolderUpdated -> folders[event.id]?.let {
        copy(
            folders = folders.put(
                it.id,
                it.copy(
                    name = event.data["name"].string ?: it.name,
                    isArchived = event.data["is_archived"].boolean ?: it.isArchived,
                    description = event.data["description"].string ?: it.description,
                    renderedDescription = event.data["rendered_description"].string ?: it.renderedDescription,
                ),
            ),
        )
    } ?: this

    is Event.ChannelFoldersReordered -> copy(
        folders = event.order.foldIndexed(folders) { index, folders, id ->
            folders[id]?.let { folders.put(id, it.copy(order = index)) } ?: folders
        },
    )

    is Event.UserAdded -> copy(users = users.put(event.person.id, event.person.toUser()))

    is Event.UserHidden -> copy(
        users = users.put(event.person.id, User.inaccessible(event.person.id)),
        userStatus = userStatus.remove(event.person.id),
    )

    is Event.UserUpdated -> (
        users[event.person.id]?.let {
            copy(
                users = users.put(
                    it.id,
                    it.copy(
                        name = event.person.fullName ?: it.name,
                        avatarUrl = event.person.avatarUrl ?: it.avatarUrl,
                        isActive = event.person.isActive ?: it.isActive,
                        email = event.person.newEmail ?: it.email,
                        role = event.person.role ?: it.role,
                        botOwnerId = event.person.botOwnerId ?: it.botOwnerId,
                        deliveryEmail = if (event.person.hidesDeliveryEmail) null else event.person.deliveryEmail ?: it.deliveryEmail,
                        timeZone = event.person.timeZone ?: it.timeZone,
                        profile = it.profile.with(event.person.profileChange),
                    ),
                ),
                avatarSource = event.person.avatarSource?.takeIf { _ -> it.id == selfUserId } ?: avatarSource,
            )
        } ?: this
        ).let { state ->
        if (event.person.isActive != false) {
            state
        } else {
            state.without(event.person.id)
        }
    }

    is Event.ProfileFields -> {
        val ids = event.fields.mapTo(HashSet()) { it.id }
        copy(
            profileFields = event.fields.map { it.toProfileField(accountUrls) },
            // What people said in a field goes with it.
            users = users.values.fold(users) { users, user ->
                if (ids.containsAll(user.profile.keys)) {
                    users
                } else {
                    users.put(
                        user.id,
                        user.copy(profile = user.profile.filterKeys { it in ids }),
                    )
                }
            },
        )
    }

    is Event.UserStatus -> {
        val status = (userStatus[event.userId] ?: UserStatus())
            .with(event.away, event.statusText, event.emojiName, event.emojiCode, event.reactionType)
        copy(userStatus = if (status.isEmpty) userStatus.remove(event.userId) else userStatus.put(event.userId, status))
    }

    is Event.MutedUsers -> copy(mutedUserIds = event.users.mapTo(HashSet()) { it.id }, mutedAt = event.users.times())

    is Event.UserMuted -> copy(
        mutedUserIds = if (event.isMuted) mutedUserIds + event.userId else mutedUserIds - event.userId,
        mutedAt = mutedAt - event.userId,
    )

    is Event.UserSettingUpdated -> copy(settings = settings.with(event.property, event.value))

    is Event.UserGroupAdded -> withUserGroups(userGroups.put(event.group.id, event.group.toUserGroup()))

    is Event.UserGroupUpdated -> userGroups[event.groupId]?.let {
        withUserGroups(
            userGroups.put(
                it.id,
                it.copy(
                    name = event.data["name"].string ?: it.name,
                    description = event.data["description"].string ?: it.description,
                    isDeactivated = event.data["deactivated"].boolean ?: it.isDeactivated,
                    canMention = event.data["can_mention_group"]?.let(GroupSetting::of) ?: it.canMention,
                    rules = it.rules.with(event.data),
                ),
            ),
        )
    } ?: this

    is Event.UserGroupMembers -> userGroups[event.groupId]?.let {
        withUserGroups(
            userGroups.put(
                it.id,
                it.withMembers(
                    if (event.isAdded) {
                        // A deactivated user's role can change too, but register lists only active ones.
                        it.members + event.userIds.filter { id -> users[id]?.isActive != false }
                    } else {
                        it.members - event.userIds.toSet()
                    },
                ),
            ),
        )
    } ?: this

    is Event.UserGroupSubgroups -> userGroups[event.groupId]?.let {
        withUserGroups(
            userGroups.put(
                it.id,
                it.copy(
                    directSubgroupIds =
                    if (event.isAdded) it.directSubgroupIds + event.subgroupIds else it.directSubgroupIds - event.subgroupIds.toSet(),
                ),
            ),
        )
    } ?: this

    is Event.UserGroupRemoved -> withUserGroups(userGroups.remove(event.groupId))

    is Event.CustomEmojiChanged -> copy(customEmoji = event.emoji.mapValues { it.value.toCustomEmoji() })

    is Event.AlertWords -> copy(alertWords = sortedAlertWords(event.words))

    is Event.RealmPlaygrounds -> copy(codePlaygrounds = event.playgrounds.map { it.toCodePlayground() })

    is Event.OnboardingSteps -> copy(onboardingSteps = event.steps.mapTo(LinkedHashSet()) { it.name })

    is Event.CallAccountChanged -> CallProvider.ofEvent(event.type)?.let { copy(calls = calls.withAccount(it, event.isConnected)) } ?: this

    is Event.RealmLinkifiers -> copy(linkifiers = event.linkifiers.map { it.toLinkifier() })

    is Event.RemindersAdded -> copy(reminders = reminders.putAll(event.reminders.map { it.toReminder() }.associateBy { it.id }))

    is Event.ScheduledMessagesAdded ->
        copy(
            scheduledMessages = scheduledMessages.putAll(
                event.messages.map { it.toScheduledMessage(selfUserId) }.associateBy { it.id },
            ),
        )

    is Event.ScheduledMessageUpdated ->
        copy(scheduledMessages = scheduledMessages.put(event.message.id, event.message.toScheduledMessage(selfUserId)))

    is Event.ScheduledMessageRemoved -> copy(scheduledMessages = scheduledMessages.remove(event.id))

    is Event.SnippetSaved -> copy(snippets = snippets.put(event.snippet.id, event.snippet.toSnippet()))

    is Event.SnippetRemoved -> copy(snippets = snippets.remove(event.id))

    is Event.DeviceAdded -> copy(devices = devices?.plus(event.id to PushDeviceStatus()))

    is Event.DeviceRemoved -> copy(devices = devices?.minus(event.id))

    is Event.DeviceUpdated -> copy(
        devices = devices?.mapValues { (id, status) -> if (id == event.id) status.with(event.changes) else status },
    )

    is Event.ReminderRemoved -> copy(reminders = reminders.remove(event.id))

    is Event.RealmUpdated -> {
        val changes = if (event.property.isNotEmpty() && event.property != "default") {
            mapOf(event.property to event.value)
        } else {
            event.data
        }
        changes.entries.fold(this) { state, (name, value) -> state.withRealmSetting(name, value) }
    }

    is Event.DefaultChannels -> copy(inviteRules = inviteRules.copy(defaultChannelIds = event.channelIds))

    is Event.Reaction, is Event.Submessage, is Event.Typing, is Event.TypingInEdit, is Event.PresenceChanged, Event.UploadsChanged,
    Event.InvitationsChanged,
    is Event.Ignored,
    -> this

    // Whether that one is too old comes only with the next register.
    is Event.Restarted -> if (event.version.isEmpty() || event.version == server.name) {
        this
    } else {
        copy(server = ServerVersion.of(event.version, event.mergeBase))
    }
}

/** Longest first, as the web app sorts them, so a longer phrase wins over a word inside it. */
private fun sortedAlertWords(words: List<String>) = words.sortedByDescending { it.length }

private fun Map<Int, ProfileValue>.with(change: Event.UserUpdated.ProfileChange?): Map<Int, ProfileValue> = when {
    change == null -> this
    change.value == null -> this - change.id
    else -> this + (change.id to ProfileValue(change.value, change.renderedValue))
}

private fun GroupRules.with(data: JsonObject): GroupRules {
    fun of(name: String, before: GroupSetting) = data[name]?.let(GroupSetting::of) ?: before
    return GroupRules(
        canManage = of("can_manage_group", canManage),
        canAddMembers = of("can_add_members_group", canAddMembers),
        canRemoveMembers = of("can_remove_members_group", canRemoveMembers),
        canJoin = of("can_join_group", canJoin),
        canLeave = of("can_leave_group", canLeave),
    )
}

/**
 * After [userId]'s account was deactivated: it's in no group any more, and in no permission by itself, as the server
 * lists only active people (events.py apply_event).
 */
private fun RealmState.without(userId: Int): RealmState = copy(
    userStatus = userStatus.remove(userId),
    messageRules = messageRules.without(userId),
    botRules = botRules.without(userId),
    newChannelRules = newChannelRules.without(userId),
    inviteRules = inviteRules.without(userId),
    channels = channels.withoutInRules(userId),
    otherChannels = otherChannels.withoutInRules(userId),
).withUserGroups(
    userGroups.mapGroups {
        val group = it.copy(
            members = it.members - userId,
            canMention = it.canMention.without(userId),
            rules = it.rules.without(userId),
        )
        if (group == it) it else group
    },
)

private fun RealmState.withoutVisibilityIn(channelId: Int): RealmState {
    val topics = topicVisibility.keys.filter { it.channelId == channelId }
    return if (topics.isEmpty()) this else copy(topicVisibility = topics.fold(topicVisibility) { all, topic -> all.remove(topic) })
}

private fun PersistentMap<Int, Channel>.withoutInRules(userId: Int) = entries.fold(this) { channels, (id, channel) ->
    val rules = channel.rules.without(userId)
    if (rules == channel.rules) channels else channels.put(id, channel.copy(rules = rules))
}

private fun UserGroup.withMembers(members: Set<Int>) = if (members == this.members) this else copy(members = members)

private inline fun PersistentMap<Int, UserGroup>.mapGroups(change: (UserGroup) -> UserGroup) =
    entries.fold(this) { groups, (id, group) -> change(group).let { if (it === group) groups else groups.put(id, it) } }

/**
 * Whether this moves messages to a channel that isn't among the [channels] you're in. The server then forgets what it had for you
 * about them, which is that they were unread or starred (message_edit.py do_update_message, users_losing_usermessages).
 */
private fun Event.UpdateMessage.leaves(channels: Set<Int>): Boolean = newChannelId != null && newChannelId !in channels

/** The events that would say so, which the server doesn't send. */
internal fun Event.UpdateMessage.flagsLeft(channels: Set<Int>): List<Event.UpdateFlags> {
    if (!leaves(channels)) return emptyList()
    return FLAGS_LEFT_BEHIND.map { flag -> Event.UpdateFlags(if (flag == MessageFlag.READ) "add" else "remove", flag, messageIds) }
}

/** What the server has of messages only for those they reached. */
private val FLAGS_LEFT_BEHIND = listOf(MessageFlag.READ, MessageFlag.STARRED, MessageFlag.COLLAPSED) + MessageFlag.MENTIONS

private fun RealmState.reduceUnreads(event: Event.UpdateMessage): Unreads {
    val moved = event.movedTo()?.let { unreads.move(event.messageIds, it) } ?: unreads
    if (event.messageId !in moved || event.renderingOnly || event.renderedContent == null) return moved
    // An edit can add or remove a mention of you.
    val conversation = moved.conversationOf(event.messageId) ?: return moved
    val mentioned = isUnreadMention(event.flags, conversation)
    return moved.copy(
        mentions = if (mentioned) {
            moved.mentions.add(event.messageId)
        } else {
            moved.mentions.remove(event.messageId)
        },
    )
}

/**
 * Whether an unread message with these flags counts among your unread mentions, as in the web
 * app (unread.ts) and register's list: a mention of you by name always; one of everyone in a
 * channel or topic only where it isn't muted, which a channel you aren't in isn't by itself.
 */
internal fun RealmState.isUnreadMention(flags: Collection<String>, conversation: Conversation): Boolean = when {
    "mentioned" in flags -> true

    flags.none { it in MessageFlag.MENTIONS } -> false

    conversation is Conversation.Topic && visibility(conversation) == TopicVisibility.INHERIT ->
        channels[conversation.channelId]?.isMuted != true

    else -> conversation is Conversation.Direct || !isMuted(conversation)
}

/**
 * With the unread mentions as [flags], the names of some messages' flags by ID, and what's muted now say. The others stay, and so
 * do those in archived channels, where register doesn't tell which topics you muted.
 */
internal fun RealmState.withMentions(flags: Map<Long, Collection<String>>): RealmState {
    val (mentions, others) = flags.keys
        .filter { id -> unreads.conversationOf(id)?.let { it !is Conversation.Topic || channel(it.channelId)?.isArchived != true } == true }
        .partition { isUnreadMention(flags.getValue(it), unreads.conversationOf(it)!!) }
    val changed = unreads.mentions.addAll(mentions).removeAll(others)
    return if (changed == unreads.mentions) this else copy(unreads = unreads.copy(mentions = changed))
}

/** The messages' new home, or null if this edit didn't move anything. */
internal fun Event.UpdateMessage.movedTo(): Conversation.Topic? {
    val from = channelId ?: return null
    if (newTopic == null && newChannelId == null) return null
    return Conversation.Topic(newChannelId ?: from, newTopic ?: origTopic ?: return null)
}

/**
 * From where to where the topic itself went, or null if at most single messages moved: the web
 * app's going_forward_change (message_events.ts), which takes drafts along.
 */
internal fun Event.UpdateMessage.topicMove(selfUserId: Int): TopicMove? {
    if (propagateMode != "change_later" && propagateMode != "change_all") return null
    val from = Conversation.Topic(channelId ?: return null, origTopic ?: return null)
    return movedTo()?.let { TopicMove(from, it, isYours = userId == selfUserId, isWhole = propagateMode == "change_all") }
}

/** A topic that went to another name or channel. If not [isWhole], its messages before some point may have stayed. */
data class TopicMove(val from: Conversation.Topic, val to: Conversation.Topic, val isYours: Boolean, val isWhole: Boolean) {
    /** Whether it was only marked as resolved, or that was taken back. */
    val isResolving get() = from.unresolved() == to.unresolved()
}

/** Whether a topic was only resolved or unresolved, which doesn't count as moving its messages. */
internal fun Event.UpdateMessage.isResolvingOnly(to: Conversation.Topic): Boolean {
    if (newChannelId != null && newChannelId != channelId) return false
    val from = origTopic ?: return false
    return from.removePrefix(RESOLVED_TOPIC_PREFIX) == to.topic.removePrefix(RESOLVED_TOPIC_PREFIX)
}

private fun Channel.with(event: Event.ChannelChanged): Channel = with(event.property, event.value)
    .let {
        it.copy(
            historyPublicToSubscribers = event.historyPublicToSubscribers ?: it.historyPublicToSubscribers,
            isWebPublic = event.isWebPublic ?: it.isWebPublic,
            // Never the old one beside a new description.
            renderedDescription = if (event.property == "description") event.renderedDescription else it.renderedDescription,
        )
    }

/** What the icon behind a channel's own name tells, where no topic follows: that you muted it, or null for no icon. */
val Channel.shownVisibility: TopicVisibility? get() = TopicVisibility.MUTED.takeIf { isMuted && !isArchived }

private fun Channel.withSubscribers(change: Int): Channel = copy(subscriberCount = subscriberCount?.let { (it + change).coerceAtLeast(0) })

private fun Channel.with(property: String, value: JsonElement): Channel = when (property) {
    "name" -> copy(name = value.string ?: name)

    "description" -> copy(description = value.string ?: description)

    "color" -> copy(color = value.string ?: color)

    "is_muted" -> copy(isMuted = value.boolean ?: isMuted)

    "pin_to_top" -> copy(isPinned = value.boolean ?: isPinned)

    "invite_only" -> copy(isPrivate = value.boolean ?: isPrivate)

    "is_archived" -> copy(isArchived = value.boolean ?: isArchived)

    "is_recently_active" -> copy(isRecentlyActive = value.boolean ?: isRecentlyActive)

    "folder_id" -> copy(folderId = (value as? JsonPrimitive)?.intOrNull)

    "topics_policy" -> copy(topicsPolicy = TopicsPolicy.of(value.string) ?: topicsPolicy)

    "can_administer_channel_group" -> copy(rules = rules.copy(canAdminister = GroupSetting.of(value)))

    "can_move_messages_within_channel_group" -> copy(rules = rules.copy(canMoveWithin = GroupSetting.of(value)))

    "can_move_messages_out_of_channel_group" -> copy(rules = rules.copy(canMoveOut = GroupSetting.of(value)))

    "can_delete_own_message_group" -> copy(rules = rules.copy(canDeleteOwn = GroupSetting.of(value)))

    "can_delete_any_message_group" -> copy(rules = rules.copy(canDeleteAny = GroupSetting.of(value)))

    "can_create_topic_group" -> copy(rules = rules.copy(canCreateTopic = GroupSetting.of(value)))

    "can_send_message_group" -> copy(rules = rules.copy(canSend = GroupSetting.of(value)))

    "can_subscribe_group" -> copy(rules = rules.copy(canSubscribe = GroupSetting.of(value)))

    "can_add_subscribers_group" -> copy(rules = rules.copy(canAddSubscribers = GroupSetting.of(value)))

    "can_remove_subscribers_group" -> copy(rules = rules.copy(canRemoveSubscribers = GroupSetting.of(value)))

    "can_resolve_topics_group" -> copy(rules = rules.copy(canResolveTopics = GroupSetting.of(value)))

    else -> ChannelNotification.of(property)?.let { kind ->
        copy(notifications = value.boolean?.let { notifications + (kind to it) } ?: (notifications - kind))
    } ?: this
}

/** Organization settings Zulix keeps, by their names in register (without "realm_") and in events. */
private fun RealmState.withRealmSetting(name: String, value: JsonElement): RealmState = when (name) {
    "name" -> copy(realmName = value.string.orEmpty())

    "icon_url" -> copy(realmIconUrl = value.string)

    // Register says it as a setting of its own, which has no event.
    "topics_policy" -> copy(
        mandatoryTopics = value.string == TopicsPolicy.DISABLE_EMPTY.apiValue,
        messageRules = messageRules.with(name, value),
    )

    "presence_disabled" -> copy(isPresenceOff = value.boolean ?: isPresenceOff)

    "authentication_methods" -> copy(
        accountRules = accountRules.copy(
            hasPasswords = listOf("Email", "LDAP").any { ((value as? JsonObject)?.get(it) as? JsonObject)?.get("enabled").boolean == true },
        ),
    )

    "upload_quota_mib" -> copy(accountRules = accountRules.copy(uploadQuota = value.int))

    "enable_guest_user_indicator" -> value.boolean?.let { copy(guestIndicator = it) } ?: this

    "enable_guest_user_dm_warning" -> value.boolean?.let { copy(guestWarning = it) } ?: this

    "default_code_block_language" -> copy(defaultCodeLanguage = value.string.orEmpty())

    "max_file_upload_size_mib" -> copy(maxUploadSize = value.int ?: maxUploadSize)

    "media_preview_size" -> copy(mediaPreviewSize = value.int ?: mediaPreviewSize)

    "gif_rating_policy" -> copy(gifs = gifs.copy(policy = value.int ?: gifs.policy))

    "video_chat_provider" -> copy(calls = calls.copy(providerId = value.int ?: calls.providerId))

    "jitsi_server_url" -> copy(calls = calls.copy(jitsiUrl = value.string))

    "can_create_bots_group" -> copy(botRules = botRules.copy(canCreate = GroupSetting.of(value)))

    "can_create_public_channel_group" -> copy(newChannelRules = newChannelRules.copy(canCreatePublic = GroupSetting.of(value)))

    "can_create_private_channel_group" -> copy(newChannelRules = newChannelRules.copy(canCreatePrivate = GroupSetting.of(value)))

    "can_create_web_public_channel_group" -> copy(newChannelRules = newChannelRules.copy(canCreateWebPublic = GroupSetting.of(value)))

    "enable_spectator_access" -> copy(
        newChannelRules = newChannelRules.copy(allowsSpectators = value.boolean ?: newChannelRules.allowsSpectators),
    )

    "can_set_topics_policy_group" -> copy(newChannelRules = newChannelRules.copy(canSetTopicsPolicy = GroupSetting.of(value)))

    "can_set_delete_message_policy_group" -> copy(newChannelRules = newChannelRules.copy(canSetDeletePolicy = GroupSetting.of(value)))

    "new_stream_announcements_stream_id" ->
        copy(newChannelRules = newChannelRules.copy(announcementsChannelId = value.int?.takeIf { it > 0 }))

    "signup_announcements_stream_id" -> copy(newChannelRules = newChannelRules.copy(signupsChannelId = value.int?.takeIf { it > 0 }))

    "zulip_update_announcements_stream_id" -> copy(newChannelRules = newChannelRules.copy(updatesChannelId = value.int?.takeIf { it > 0 }))

    "waiting_period_threshold" -> copy(newChannelRules = newChannelRules.copy(hasWaitingPeriod = (value.int ?: 0) > 0))

    "can_invite_users_group" -> copy(inviteRules = inviteRules.copy(canInviteByEmail = GroupSetting.of(value)))

    "create_multiuse_invite_group" -> copy(inviteRules = inviteRules.copy(canCreateLinks = GroupSetting.of(value)))

    "welcome_message_custom_text" -> copy(inviteRules = inviteRules.copy(welcomeMessage = value.string.orEmpty()))

    "can_access_all_users_group" -> copy(inviteRules = inviteRules.copy(canSeeEveryone = GroupSetting.of(value)))

    "can_create_groups" -> copy(groupsRules = groupsRules.copy(canCreate = GroupSetting.of(value)))

    // 2 is the limited one.
    "plan_type" -> copy(groupsRules = groupsRules.copy(isInPlan = value.int != 2))

    "can_manage_billing_group" -> copy(groupsRules = groupsRules.copy(canManageBilling = GroupSetting.of(value)))

    "can_summarize_topics_group" -> copy(groupsRules = groupsRules.copy(canSummarizeTopics = GroupSetting.of(value)))

    "can_add_custom_emoji_group" -> copy(groupsRules = groupsRules.copy(canAddEmoji = GroupSetting.of(value)))

    "can_create_write_only_bots_group" -> copy(botRules = botRules.copy(canCreateIncoming = GroupSetting.of(value)))

    else -> copy(
        messageRules = messageRules.with(name, value),
        accountRules = value.boolean?.let { accountRules.with(name, it) } ?: accountRules,
    )
}

private fun MessageRules.with(name: String, value: JsonElement): MessageRules = when (name) {
    "allow_message_editing" -> copy(allowEditing = value.boolean ?: allowEditing)

    // A limit of null is no limit.
    "message_content_edit_limit_seconds" -> copy(editLimit = value.int?.seconds)

    "message_content_delete_limit_seconds" -> copy(deleteLimit = value.int?.seconds)

    "move_messages_within_stream_limit_seconds" -> copy(moveWithinChannelLimit = value.int?.seconds)

    "move_messages_between_streams_limit_seconds" -> copy(moveBetweenChannelsLimit = value.int?.seconds)

    "can_delete_own_message_group" -> copy(canDeleteOwn = GroupSetting.of(value))

    "can_delete_any_message_group" -> copy(canDeleteAny = GroupSetting.of(value))

    "can_move_messages_between_topics_group" -> copy(canMoveBetweenTopics = GroupSetting.of(value))

    "can_move_messages_between_channels_group" -> copy(canMoveBetweenChannels = GroupSetting.of(value))

    "can_add_subscribers_group" -> copy(canAddSubscribers = GroupSetting.of(value))

    "can_manage_all_groups" -> copy(canManageAllGroups = GroupSetting.of(value))

    "can_mention_many_users_group" -> copy(canMentionMany = GroupSetting.of(value))

    "can_summarize_topics_group" -> copy(canSummarize = canSummarize?.let { GroupSetting.of(value) })

    "can_resolve_topics_group" -> copy(canResolveTopics = GroupSetting.of(value))

    "direct_message_permission_group" -> copy(directMessagePermission = GroupSetting.of(value))

    "direct_message_initiator_group" -> copy(directMessageInitiators = GroupSetting.of(value))

    "message_edit_history_visibility_policy" -> copy(editHistory = EditHistoryVisibility.of(value.string) ?: editHistory)

    "enable_read_receipts" -> copy(hasReadReceipts = value.boolean ?: hasReadReceipts)

    "moderation_request_channel_id" -> copy(moderationRequestChannelId = value.int ?: moderationRequestChannelId)

    "topics_policy" -> copy(topicsPolicy = TopicsPolicy.of(value.string) ?: topicsPolicy)

    else -> this
}

private fun UserSettings.with(name: String, value: JsonElement): UserSettings = if (value is JsonPrimitive &&
    name in AccountSettings.names
) {
    withKnown(name, value).copy(values = values + (name to value))
} else {
    withKnown(name, value)
}

private fun UserSettings.withKnown(name: String, value: JsonElement): UserSettings = when (name) {
    "color_scheme" -> copy(colorScheme = ColorScheme.entries.find { it.apiValue == value.int } ?: colorScheme)

    "twenty_four_hour_time" -> copy(use24HourTime = value.boolean)

    "web_home_view" -> copy(homeView = value.string ?: homeView)

    "web_mark_read_on_scroll_policy" -> copy(desktopMarkReadOnScroll = MarkReadOnScroll.ofDesktop(value.int))

    "demote_inactive_streams" -> copy(demoteInactiveChannels = value.int ?: demoteInactiveChannels)

    "presence_enabled" -> copy(isPresenceShared = value.boolean ?: isPresenceShared)

    "enable_online_push_notifications" -> copy(pushesWhileOnline = value.boolean ?: pushesWhileOnline)

    "display_emoji_reaction_users" -> copy(showReactionNames = value.boolean ?: showReactionNames)

    "web_left_sidebar_show_channel_folders" -> copy(showChannelFolders = value.boolean ?: showChannelFolders)

    "emojiset" -> copy(emojiset = value.string ?: emojiset)

    "web_animate_image_previews" -> copy(animateImagePreviews = value.string ?: animateImagePreviews)

    "web_navigate_to_sent_message" -> copy(goesToSentMessage = value.boolean ?: goesToSentMessage)

    "send_private_typing_notifications" -> copy(sendsTypingInDirect = value.boolean ?: sendsTypingInDirect)

    "send_stream_typing_notifications" -> copy(sendsTypingInChannels = value.boolean ?: sendsTypingInChannels)

    "default_language" -> copy(language = value.string ?: language)

    "emojiset_choices" -> copy(
        emojisetChoices = (value as? JsonArray)?.mapNotNull { choice ->
            val fields = choice as? JsonObject ?: return@mapNotNull null
            Emojiset(fields["key"].string ?: return@mapNotNull null, fields["text"].string ?: return@mapNotNull null)
        } ?: emojisetChoices,
    )

    else -> this
}

private val JsonElement?.string get() = (this as? JsonPrimitive)?.contentOrNull
private val JsonElement?.boolean get() = (this as? JsonPrimitive)?.booleanOrNull
private val JsonElement?.int get() = (this as? JsonPrimitive)?.intOrNull

/** When each of them was muted, where that's known. */
private fun List<ApiMutedUser>.times(): Map<Int, Long> = filter { it.timestamp > 0 }.associate { it.id to it.timestamp }
