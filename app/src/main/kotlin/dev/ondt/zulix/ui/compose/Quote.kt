package dev.ondt.zulix.ui.compose

import android.icu.text.ListFormatter
import dev.ondt.zulix.core.content.topicLinkMarkdown
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.session.RealmState
import kotlinx.serialization.Serializable
import java.text.Collator
import java.util.Locale

/** What quoting a message takes besides its Markdown, for a screen to keep. */
@Serializable
data class QuotedMessage(val id: Long, val senderId: Int, val senderName: String, val conversation: Conversation) {
    constructor(message: Message) : this(message.id, message.senderId, message.senderName, message.conversation)
}

/** The same quote-and-reply text the web app writes. */
fun quoted(message: QuotedMessage, source: String, link: String): String = said(message, link) + ":\n" + quoteBlock(source)

/**
 * The text the web app writes to forward a message (compose_reply.ts
 * generate_channel_message_quote_context and generate_private_message_quote_context): the quote,
 * and where the message is from.
 */
fun forwarded(message: QuotedMessage, source: String, link: String, realm: RealmState): String {
    val place = when (val conversation = message.conversation) {
        is Conversation.Topic -> realm.channel(conversation.channelId)?.let { channel ->
            " in " + topicLinkMarkdown(channel.id, channel.name, conversation.topic, realm.topicName(conversation.topic), message.id)
        }.orEmpty()

        is Conversation.Direct -> {
            val people = (conversation.otherUserIds + realm.selfUserId).distinct()
            val others = people.filter { it != message.senderId }.ifEmpty { people }
            val mentions = others.map { realm.mention(it, isSilent = true) }.sortedWith(Collator.getInstance())
            // In English, like the words around it.
            " to " + ListFormatter.getInstance(Locale.ENGLISH).format(mentions)
        }
    }
    return said(message, link) + place + ":\n" + quoteBlock(source)
}

private fun said(message: QuotedMessage, link: String) = "@_**${message.senderName}|${message.senderId}** [said]($link)"

private fun quoteBlock(source: String): String {
    val longestFence = Regex("`{3,}").findAll(source).maxOfOrNull { it.value.length } ?: 2
    val fence = "`".repeat(maxOf(3, longestFence + 1))
    return "${fence}quote\n${source.trim()}\n$fence\n"
}

/** people.ts get_mention_syntax: with the ID where the name alone doesn't say who it is, as when it [isShared]. */
fun RealmState.mention(
    userId: Int,
    isSilent: Boolean,
    isShared: Boolean = userName(userId).let { name -> users.values.count { it.name == name } > 1 },
): String {
    val name = userName(userId)
    val start = if (isSilent) "@_**" else "@**"
    return if (isShared || userId !in users || name in WILDCARDS) "$start$name|$userId**" else "$start$name**"
}

private val WILDCARDS = setOf("all", "everyone", "stream", "channel", "topic")
