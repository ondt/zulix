package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.content.hasLinkPreview
import dev.ondt.zulix.core.model.AccountSettings
import dev.ondt.zulix.core.model.BotType
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.ChannelKind
import dev.ondt.zulix.core.model.ChannelPermission
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.EditHistoryVisibility
import dev.ondt.zulix.core.model.GroupSetting
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.MessageFlag
import dev.ondt.zulix.core.model.MessageRules
import dev.ondt.zulix.core.model.TopicsPolicy
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.model.accessKind
import dev.ondt.zulix.core.model.isUserInGroup
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.toKotlinDuration
import java.time.Duration as JavaDuration

/*
 * What you may do to a message, by the web app's rules at 13.5. The server has the last word:
 * these only decide what to offer.
 *
 * Several permissions end some time after the message was sent, so those functions take the time,
 * as [now]. With a [grace], a permission lasts that much longer. The web app gives 5 seconds
 * when it opens the edit or move form, for a button that was on screen for a while, and the
 * server allows 20.
 *
 * Nothing may be changed in a channel this account doesn't know. The server doesn't list
 * archived channels to Zulix, so an archived one is such a channel too.
 */

/** Whether you may change the text (message_edit.ts is_content_editable). If not, offer its source instead. */
fun RealmState.canEditContent(message: Message, now: Instant, grace: Duration = Duration.ZERO): Boolean =
    mayEditContent(message) && timeLeft(message.sentAt, messageRules.editLimit, now) + grace > Duration.ZERO

/** How long you may still change the text, infinite without a limit, or zero if you may not. */
fun RealmState.remainingContentEditTime(message: Message, now: Instant): Duration =
    if (mayEditContent(message)) timeLeft(message.sentAt, messageRules.editLimit, now).coerceAtLeast(Duration.ZERO) else Duration.ZERO

private fun RealmState.mayEditContent(message: Message): Boolean =
    messageRules.allowEditing && message.senderId == selfUserId && message.submessages.isEmpty() && isInOpenConversation(message)

/** Whether you may move the message to another topic of its channel (message_edit.ts is_topic_editable). */
fun RealmState.canEditTopic(message: Message, now: Instant, grace: Duration = Duration.ZERO): Boolean =
    mayEditTopic(message) && moveTimeLeft(message.sentAt, messageRules.moveWithinChannelLimit, now) + grace > Duration.ZERO

/** Whether you may move the message to another channel (message_edit.ts is_stream_editable). */
fun RealmState.canEditChannel(message: Message, now: Instant, grace: Duration = Duration.ZERO): Boolean =
    mayEditChannel(message) && moveTimeLeft(message.sentAt, messageRules.moveBetweenChannelsLimit, now) + grace > Duration.ZERO

/** Whether to offer moving the message at all (message_edit.ts can_move_message). */
fun RealmState.canMove(message: Message, now: Instant): Boolean = canEditTopic(message, now) || canEditChannel(message, now)

/**
 * How long [canMove] stays true, infinite without a limit, or zero if it's false. The web app's
 * remaining_message_move_time counts only the limit for topics, even for a message that may
 * just go to another channel and for moderators, who have no limit.
 */
fun RealmState.remainingMoveTime(message: Message, now: Instant): Duration = maxOf(
    if (mayEditTopic(message)) moveTimeLeft(message.sentAt, messageRules.moveWithinChannelLimit, now) else Duration.ZERO,
    if (mayEditChannel(message)) moveTimeLeft(message.sentAt, messageRules.moveBetweenChannelsLimit, now) else Duration.ZERO,
    Duration.ZERO,
)

private fun RealmState.mayEditTopic(message: Message): Boolean =
    channelOf(message)?.let { !it.isGeneralChatOnly && canMoveWithin(it) } == true

private fun RealmState.mayEditChannel(message: Message): Boolean = channelOf(message)?.let(::canMoveOutOf) == true

/** Moderators and administrators have no time limit. */
internal fun RealmState.moveTimeLeft(sentAt: Instant, limit: Duration?, now: Instant): Duration =
    if (users[selfUserId]?.isModerator == true) Duration.INFINITE else timeLeft(sentAt, limit, now)

/**
 * Whether you may move messages between the topics of [channel], apart from the time limit
 * (stream_data.ts user_can_move_messages_within_channel).
 */
fun RealmState.canMoveWithin(channel: Channel): Boolean = !channel.isArchived &&
    (
        allows(channel.rules.canAdminister, guests = false) ||
            allows(messageRules.canMoveBetweenTopics) ||
            allows(channel.rules.canMoveWithin)
        )

/**
 * Whether you may move messages from [channel] to another one, apart from the time limit
 * (stream_data.ts user_can_move_messages_out_of_channel).
 */
fun RealmState.canMoveOutOf(channel: Channel): Boolean = !channel.isArchived &&
    (
        allows(channel.rules.canAdminister, guests = false) ||
            allows(messageRules.canMoveBetweenChannels, guests = false) ||
            allows(channel.rules.canMoveOut)
        )

/** Whether you may start a topic in [channel] (stream_data.ts can_create_new_topics_in_stream). */
fun RealmState.canCreateTopics(channel: Channel): Boolean = !channel.isArchived && allows(channel.rules.canCreateTopic)

/** Whether you may mark topics in [channel] as resolved, and take that back (stream_data.ts can_resolve_topics). */
fun RealmState.canResolveTopics(channel: Channel): Boolean =
    !channel.isArchived && (allows(messageRules.canResolveTopics) || allows(channel.rules.canResolveTopics))

/**
 * Whether messages in [channel] may go to its general chat (stream_data.ts can_use_empty_topic).
 * [hasGeneralChat] says whether it has any messages yet: if not, it counts as a new topic.
 */
fun RealmState.canUseGeneralChat(channel: Channel, hasGeneralChat: Boolean): Boolean {
    val policy = channel.topicsPolicy.takeUnless { it == TopicsPolicy.INHERIT } ?: messageRules.topicsPolicy
    return policy != TopicsPolicy.DISABLE_EMPTY && (hasGeneralChat || canCreateTopics(channel))
}

/** Why a message can't go to a topic of that name. */
enum class TopicProblem {
    /** It needs a name. */
    REQUIRED,

    /** There's none like it, and you may not start one. */
    MAY_NOT_START,
}

/**
 * What's wrong with writing to [topic] in [channel], or null if nothing is (compose_validate.ts
 * validate_stream_message). [topics] are the ones it has, all of them if [isComplete]: until then, the server decides.
 */
fun RealmState.topicProblem(channel: Channel, topic: String, topics: Collection<String>, isComplete: Boolean): TopicProblem? {
    val policy = channel.topicsPolicy.takeUnless { it == TopicsPolicy.INHERIT } ?: messageRules.topicsPolicy
    return when {
        topic.isEmpty() && policy == TopicsPolicy.DISABLE_EMPTY -> TopicProblem.REQUIRED
        !isComplete || canCreateTopics(channel) || topics.any { it.equals(topic, ignoreCase = true) } -> null
        topic.isEmpty() -> TopicProblem.REQUIRED
        else -> TopicProblem.MAY_NOT_START
    }
}

/** Whether you may post in [channel] (stream_data.ts can_post_messages_in_stream). */
fun RealmState.canPostIn(channel: Channel): Boolean = when {
    channel.isArchived -> false

    // The setting is new in Zulip 10.0.
    featureLevel >= 333 && !allows(channel.rules.canSend) -> false

    channel.isWebPublic || channel.id in channels -> true

    users[selfUserId]?.isGuest == true -> false

    !channel.isPrivate -> true

    // Where history is protected, you couldn't see what you sent.
    else -> channel.historyPublicToSubscribers && canJoinPrivate(channel)
}

/**
 * Whether you may write in [conversation], as far as its channel's settings say (compose_closed_ui.ts
 * should_disable_compose_reply_button_for_stream), or [directProblem]. A channel that isn't known is one you lost
 * access to.
 */
fun RealmState.canWriteIn(conversation: Conversation, isKnownEmpty: Boolean = false): Boolean = when (conversation) {
    is Conversation.Topic -> channel(conversation.channelId)?.let(::canPostIn) == true
    is Conversation.Direct -> directProblem(conversation, isKnownEmpty) == null
}

/** Why you can't write a direct message. */
enum class DirectProblem {
    /** Nobody may, in this organization. */
    DISABLED,

    /** It takes someone in the conversation who may, and nobody in it does. */
    NOBODY_MAY,

    /** You may only answer. */
    MAY_NOT_START,
    TO_DELETED,
    TO_DEACTIVATED,
}

/**
 * What keeps you from writing in [conversation], or null if nothing does (compose_validate.ts
 * validate_private_message). With [isKnownEmpty], it surely has no messages, so you'd be starting it: without,
 * it may have some the phone doesn't know of, and the server decides.
 */
fun RealmState.directProblem(conversation: Conversation.Direct, isKnownEmpty: Boolean): DirectProblem? {
    val people = conversation.otherUserIds.filter { users[it]?.isBot != true }
    val permission = messageRules.directMessagePermission
    val initiators = messageRules.directMessageInitiators
    val others = conversation.otherUserIds.mapNotNull(users::get)
    return when {
        permission != null && people.isNotEmpty() && !allows(permission) && people.none { includes(permission, it) } ->
            if (users.keys.none { includes(permission, it) }) DirectProblem.DISABLED else DirectProblem.NOBODY_MAY

        initiators != null && people.isNotEmpty() && isKnownEmpty && conversation !in recentDirect && !allows(initiators) ->
            DirectProblem.MAY_NOT_START

        others.any { it.isDeleted } -> DirectProblem.TO_DELETED

        others.any { !it.isActive } -> DirectProblem.TO_DEACTIVATED

        else -> null
    }
}

/**
 * Whom you can write to together with those [picked], or null for everyone: where the organization restricts direct messages, only
 * with somebody it allows them to (message_util.ts make_check_message_permission_for_dm_candidate).
 */
fun RealmState.directCandidates(picked: Collection<Int>): ((userId: Int) -> Boolean)? {
    val permission = messageRules.directMessagePermission ?: return null
    val people = picked.filter { it != selfUserId && users[it]?.isBot != true }
    if (allows(permission) || people.any { includes(permission, it) }) return null
    return { id -> (people.isEmpty() && (id == selfUserId || users[id]?.isBot == true)) || includes(permission, id) }
}

/** Whether you may read [channel], subscribed or not (stream_data.ts has_content_access). */
fun RealmState.canRead(channel: Channel): Boolean = channel.isWebPublic || channel.id in channels ||
    (users[selfUserId]?.isGuest != true && (!channel.isPrivate || canJoinPrivate(channel)))

/** Whether its settings let you into a private channel you aren't in (stream_data.ts has_content_access_via_group_permissions). */
private fun RealmState.canJoinPrivate(channel: Channel): Boolean =
    allows(channel.rules.canAddSubscribers, guests = false) || allows(channel.rules.canSubscribe, guests = false)

/**
 * Whether you could subscribe to [channel] again after leaving it (stream_settings_components.ts sub_or_unsub, which asks
 * first where you couldn't).
 */
fun RealmState.canRejoin(channel: Channel): Boolean = users[selfUserId]?.isGuest != true && (!channel.isPrivate || canJoinPrivate(channel))

/** Whether nobody could read [channel] or subscribe to it anymore once you left it (unsubscribe_from_private_stream there). */
fun RealmState.isLostWithoutYou(channel: Channel): Boolean = channel.isPrivate && channel.subscriberCount == 1 &&
    isNobody(channel.rules.canSubscribe) && isNobody(channel.rules.canAddSubscribers)

private fun RealmState.isNobody(setting: GroupSetting): Boolean =
    setting.userIds.isEmpty() && setting.groupIds.all { userGroups[it]?.name == "role:nobody" }

/** Whether you may subscribe others to [channel] (stream_data.ts can_subscribe_others). */
fun RealmState.canSubscribeOthers(channel: Channel): Boolean = canRead(channel) &&
    (
        users[selfUserId]?.isAdministrator == true ||
            allows(messageRules.canAddSubscribers, guests = false) ||
            allows(channel.rules.canAdminister, guests = false) ||
            allows(channel.rules.canAddSubscribers, guests = false)
        )

/** Whether you may unsubscribe others from [channel] (stream_data.ts can_unsubscribe_others). */
fun RealmState.canUnsubscribeOthers(channel: Channel): Boolean =
    canSeeSettings(channel) && (canAdminister(channel) || allows(channel.rules.canRemoveSubscribers))

/** Whether you may change the settings of [channel], except those that also need [canRead] (stream_data.ts can_administer_channel). */
fun RealmState.canAdminister(channel: Channel): Boolean =
    users[selfUserId]?.isAdministrator == true || allows(channel.rules.canAdminister, guests = false)

/** Whether you may see the settings of [channel] and who is subscribed to it, though maybe not its messages (has_metadata_access there). */
fun RealmState.canSeeSettings(channel: Channel): Boolean = canRead(channel) || canAdminister(channel)

/** Whether you may change who has [permission] in [channel] (stream_ui_updates.ts, streams.py update_stream_backend). */
fun RealmState.canChoose(permission: ChannelPermission, channel: Channel): Boolean = canAdminister(channel) && when (permission) {
    // They let people read the messages.
    ChannelPermission.SUBSCRIBE, ChannelPermission.ADD_SUBSCRIBERS -> canRead(channel)

    ChannelPermission.DELETE_ANY, ChannelPermission.DELETE_OWN -> canSetDeletePolicy

    else -> true
}

/**
 * Your bots that may post in [channel], by name: its emails can come from them
 * (get_current_user_and_their_bots_with_post_messages_permission).
 */
fun RealmState.botsPostingIn(channel: Channel): List<User> =
    users.values.filter { it.isActive && isYourBot(it) && includes(channel.rules.canSend, it.id) }.sortedBy { it.name.lowercase() }

/** What [channel] can be made, with what it is. Only that if you may not change it. */
fun RealmState.accessKinds(channel: Channel): List<ChannelKind> =
    ChannelKind.entries.filter { it == channel.accessKind || (it in creatableChannels && canAdminister(channel) && canRead(channel)) }

/** Whether you may delete the message (message_delete.ts get_deletability). */
fun RealmState.canDelete(message: Message, now: Instant): Boolean {
    if (!isInOpenConversation(message)) return false
    val channel = channelOf(message)
    if (allows(messageRules.canDeleteAny, guests = false) || (channel != null && allows(channel.rules.canDeleteAny))) return true
    if (message.senderId != selfUserId && !isFromYourBot(message)) return false
    val mayDeleteOwn = allows(messageRules.canDeleteOwn) || (channel != null && allows(channel.rules.canDeleteOwn))
    return mayDeleteOwn && timeLeft(message.sentAt, messageRules.deleteLimit, now) > Duration.ZERO
}

/** Whether a bot of yours sent the message (message_delete.ts is_message_sent_by_my_bot). */
private fun RealmState.isFromYourBot(message: Message): Boolean =
    users[message.senderId]?.let { it.isBot && it.botOwnerId == selfUserId } == true

/** Whether messages can be reported to moderators: any message you see, once the organization has a channel for it. */
val RealmState.canReport: Boolean get() = messageRules.moderationRequestChannelId != MessageRules.NO_CHANNEL

/** Whether you may see who read a message. Messages from Notification Bot have no read receipts even so. */
val RealmState.canViewReadReceipts: Boolean get() = messageRules.hasReadReceipts

/**
 * Whether the message has a history you may see (message_edit_history.ts, the click on EDITED or
 * MOVED). A poll whose question or options changed says EDITED but has no history.
 */
fun RealmState.canViewEditHistory(message: Message): Boolean = when (messageRules.editHistory) {
    EditHistoryVisibility.ALL -> message.isEdited || message.isMoved
    EditHistoryVisibility.MOVES -> message.isMoved
    EditHistoryVisibility.NONE -> false
}

/**
 * Whether the message has link previews to hide or show (popover_menus_data.ts
 * can_toggle_link_previews). Which of the two is in its [MessageFlag.HIDE_LINK_PREVIEWS].
 * This may parse the message's HTML.
 */
fun canToggleLinkPreviews(message: Message): Boolean = !message.isCollapsed && hasLinkPreview(message.html)

/**
 * Whether [setting] includes you (settings_data.ts user_has_permission_for_group_setting). Some
 * settings never include guests, whatever groups they're in: those the server says can't be set
 * to everyone, which at 13.5 are the ones checked here with [guests] false.
 */
internal fun RealmState.allows(setting: GroupSetting, guests: Boolean = true): Boolean = (guests || users[selfUserId]?.isGuest != true) &&
    (selfUserId in setting.userIds || setting.groupIds.any { it in selfGroupIds })

/** Whether you may mention [group] so that its people get a notification (user_groups.ts get_user_groups_allowed_to_mention). */
fun RealmState.canMention(group: UserGroup): Boolean = allows(group.canMention)

/** Whether you may mention everyone even where that's many people (compose_validate.ts user_can_mention_many_users). */
val RealmState.canMentionMany: Boolean get() = allows(messageRules.canMentionMany)

/** Whether topics have a summary to ask for (settings_data.ts user_can_summarize_topics), and you don't hide such features. */
val RealmState.canSummarizeTopics: Boolean
    get() = settings[AccountSettings.HIDES_AI] != true && messageRules.canSummarize?.let { allows(it) } == true

/**
 * The kinds of channels you may create, first the one a new channel is unless you choose (settings_data.ts
 * user_can_create_public_streams and the ones like it). For a web-public one, the server asks for the permission to create public
 * ones too. Creating is a request of its own since Zulip 11.0.
 */
val RealmState.creatableChannels: List<ChannelKind>
    get() = buildList {
        if (featureLevel < 417) return@buildList
        val rules = newChannelRules
        val canCreatePublic = allows(rules.canCreatePublic, guests = false)
        if (canCreatePublic) add(ChannelKind.PUBLIC)
        if (allows(rules.canCreatePrivate, guests = false)) add(ChannelKind.PRIVATE)
        if (canCreatePublic && rules.allowsWebPublic && allows(rules.canCreateWebPublic, guests = false)) add(ChannelKind.WEB_PUBLIC)
    }

/** Whether you may create a channel of any kind. */
val RealmState.canCreateChannels: Boolean get() = creatableChannels.isNotEmpty()

/** Whether you may choose the [TopicsPolicy] of a new channel (stream_data.ts user_can_set_topics_policy). */
val RealmState.canSetTopicsPolicy: Boolean
    get() = users[selfUserId]?.isAdministrator == true || allows(newChannelRules.canSetTopicsPolicy)

/** Whether you may choose who can delete messages in a new channel (stream_data.ts user_can_set_delete_message_policy). */
val RealmState.canSetDeletePolicy: Boolean
    get() = users[selfUserId]?.isAdministrator == true || allows(newChannelRules.canSetDeletePolicy, guests = false)

/** The types of bots you may create (settings_bots.ts). Embedded ones need a setting that only the server knows. */
val RealmState.creatableBots: List<BotType>
    get() = when {
        allows(botRules.canCreate, guests = false) -> listOf(BotType.INCOMING_WEBHOOK, BotType.OUTGOING_WEBHOOK, BotType.GENERIC)
        allows(botRules.canCreateIncoming, guests = false) -> listOf(BotType.INCOMING_WEBHOOK)
        else -> emptyList()
    }

/** Whether you may bring back [bot], one of yours: the server asks the same as for a new one. */
fun RealmState.canReactivate(bot: User): Boolean =
    if (bot.botType == BotType.EMBEDDED) allows(botRules.canCreate, guests = false) else bot.botType in creatableBots

/** Whether [setting] includes someone else. */
private fun RealmState.includes(setting: GroupSetting, userId: Int): Boolean =
    userId in setting.userIds || setting.groupIds.any { isUserInGroup(userGroups, it, userId) }

private fun RealmState.channelOf(message: Message): Channel? = (message.conversation as? Conversation.Topic)?.let { channel(it.channelId) }

/** Whether it's a direct message, or one in a channel that is known and not archived. */
private fun RealmState.isInOpenConversation(message: Message): Boolean =
    message.conversation is Conversation.Direct || channelOf(message)?.isArchived == false

/** How long until [limit] has passed since the message was sent; below zero once it has. */
private fun timeLeft(sentAt: Instant, limit: Duration?, now: Instant): Duration =
    if (limit == null) Duration.INFINITE else limit - JavaDuration.between(sentAt, now).toKotlinDuration()
