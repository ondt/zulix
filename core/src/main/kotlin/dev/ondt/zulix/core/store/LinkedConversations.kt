package dev.ondt.zulix.core.store

import dev.ondt.zulix.core.content.parseInternalLink
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.RealmState

/** A topic at the other end of a link, and the message to open it at: the one linked to, or the one with the link in it. */
data class LinkedConversation(val topic: Conversation.Topic, val messageId: Long?)

/** The topics that a topic's messages link to, and those with links to it. */
data class LinkedConversations(val linksTo: List<LinkedConversation>, val linkedFrom: List<LinkedConversation>)

/**
 * The links between topics in some messages, as the web app keeps them (message_store.ts save_topic_links). Like there, links in
 * direct messages, from and to people you muted, and to a channel as a whole don't count.
 */
internal class ConversationLinks(messages: List<StoredMessage>, private val realm: RealmState, realmUrl: String) {
    private class Link(val from: StoredMessage, val to: Conversation.Topic, val messageId: Long?, val isToMessage: Boolean)

    private val links = messages.filter { it.senderId !in realm.mutedUserIds }.flatMap { message ->
        LINK.findAll(message.content).mapNotNull { match ->
            val url = match.groupValues[1].replace("&amp;", "&")
            val link = parseInternalLink(url, realmUrl, realm.selfUserId)
            val topic = (link?.narrow as? Narrow.InConversation)?.conversation as? Conversation.Topic ?: return@mapNotNull null
            // A link "with" a message is to the topic, wherever that message is now.
            Link(message, topic, link.messageId, isToMessage = "/near/" in url)
        }
    }

    /** The messages the links name, which tell where their topics are now. */
    val targets: Set<Long> = links.mapNotNullTo(HashSet()) { it.messageId }

    /** The links from and to [topic], the oldest first. [saved] has those of [targets] that are saved. */
    fun of(topic: Conversation.Topic, saved: Map<Long, StoredMessage>): LinkedConversations {
        val linksTo = LinkedHashMap<Conversation.Topic, LinkedConversation>()
        val linkedFrom = LinkedHashMap<Conversation.Topic, LinkedConversation>()
        for (link in links) {
            val from = link.from.conversation as? Conversation.Topic ?: continue
            val target = link.messageId?.let(saved::get)
            if (target != null && link.isToMessage && target.senderId in realm.mutedUserIds) continue
            val to = if (target == null) link.to else target.conversation as? Conversation.Topic ?: continue
            if (from == to || realm.channel(from.channelId) == null || realm.channel(to.channelId) == null) continue
            if (from == topic) linksTo.getOrPut(to) { LinkedConversation(to, link.messageId.takeIf { link.isToMessage }) }
            if (to == topic) linkedFrom.getOrPut(from) { LinkedConversation(from, link.from.id) }
        }
        return LinkedConversations(linksTo.values.toList(), linkedFrom.values.toList())
    }

    private companion object {
        val LINK = Regex("href=\"([^\"]*#narrow/[^\"]*)\"")
    }
}
