package dev.ondt.zulix.push

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.data.AccountKey

/**
 * What Android knows the notifications, notification channels and shortcuts of an account by. Every
 * organization numbers its channels and people alike, so all of these start with the account's id.
 */
internal class AndroidNames(account: AccountKey) {
    /** Also the group that the account's notification channels are in. */
    val account = account.id
    private val prefix = "${account.id}:"

    fun channel(reason: NotificationReason) = prefix + reason.channelId

    /** Of a conversation's notification. Also its shortcut's id, and what Android matches a bubble with the screen that shows it by. */
    fun tag(conversation: Conversation) = prefix + when (conversation) {
        is Conversation.Topic -> "topic:${conversation.channelId}:${conversation.topic.lowercase()}"
        is Conversation.Direct -> "dm:${conversation.otherUserIds.joinToString(",")}"
    }

    /** Of a test one about a conversation. */
    fun testTag(conversation: Conversation) = tag(conversation).replaceFirst(prefix, "${prefix}test:")

    /** Of the server's test. */
    val serverTest = "${prefix}test"

    /** Of the notification that holds the account's others together. */
    val summary = "${prefix}summary"

    /** The id of a channel's shortcut. */
    fun channelShortcut(channelId: Int) = "${prefix}channel:$channelId"

    /** Whether it's one of this account's names. */
    fun isOwn(name: String?) = name?.startsWith(prefix) == true
}
