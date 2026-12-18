package dev.ondt.zulix.ui.home

import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.session.RealmState
import java.time.Instant

// What the home tabs show, worked out from the live state. Ordering follows the web app.

sealed interface ChannelSection {
    data object Pinned : ChannelSection
    data class Folder(val id: Int, val name: String) : ChannelSection
    /** Titled "Other" when there are sections above it. */
    data class Rest(val hasOthers: Boolean) : ChannelSection
}

data class ConversationRow(
    val conversation: Conversation,
    val unread: Int,
    val hasMention: Boolean = false,
    val isMuted: Boolean = false,
    val isFollowed: Boolean = false,
    val lastMessage: Message? = null,
    val lastMessageAt: Instant? = lastMessage?.sentAt,
)

data class InboxChannel(val channel: Channel, val unread: Int, val topics: List<ConversationRow>) {
    /** Like the web app's inbox, the bar shows @ when any of its topics does. */
    val hasMention get() = topics.any { it.hasMention }
}

data class InboxList(
    val direct: List<ConversationRow>,
    val sections: List<Pair<ChannelSection, List<InboxChannel>>>,
) {
    val isEmpty get() = direct.isEmpty() && sections.isEmpty()
    val unread get() = direct.sumOf { it.unread } + sections.sumOf { (_, channels) -> channels.sumOf { it.unread } }
}

private fun RealmState.row(conversation: Conversation, lastMessage: Message? = null) = ConversationRow(
    conversation = conversation,
    unread = unreads.count(conversation),
    hasMention = unreads.hasMention(conversation),
    isMuted = isMuted(conversation),
    isFollowed = conversation is Conversation.Topic && visibility(conversation) == TopicVisibility.FOLLOWED,
    lastMessage = lastMessage)

/** Unread conversations, without muted ones. */
fun RealmState.inbox(): InboxList {
    val newestFirst = unreads.byConversation.entries.sortedByDescending { it.value.max() }.map { it.key }
    val visible = newestFirst.filterNot(::isMuted)
    val topics = visible.filterIsInstance<Conversation.Topic>()
        .filter { channels[it.channelId]?.isArchived == false }
        .groupBy({ it.channelId }, { row(it) })
    val inboxChannels = topics.map { (id, rows) ->
        InboxChannel(channels.getValue(id), rows.sumOf { it.unread }, rows)
    }
    return InboxList(
        direct = visible.filterIsInstance<Conversation.Direct>().map { row(it) },
        sections = inSections(inboxChannels) { it.channel })
}

data class ChannelRow(val channel: Channel, val unread: Int, val hasMention: Boolean)

data class ChannelGroup(val section: ChannelSection, val active: List<ChannelRow>, val inactive: List<ChannelRow>)

fun RealmState.channelGroups(): List<ChannelGroup> {
    val unreadTopics = unreads.byConversation.keys.filterIsInstance<Conversation.Topic>().groupBy { it.channelId }
    val rows = channels.values.filterNot { it.isArchived }.map { channel ->
        val topics = unreadTopics[channel.id].orEmpty()
        // A muted channel counts everything, but quietly. Otherwise muted topics don't count.
        val counted = if (channel.isMuted) topics else topics.filterNot(::isMuted)
        ChannelRow(channel, counted.sumOf(unreads::count), counted.any(unreads::hasMention))
    }
    val hidesInactive = when (settings.demoteInactiveChannels) {
        1 -> rows.size >= 20 // "automatic", with the web app's threshold
        2 -> true
        else -> false
    }
    return inSections(rows) { it.channel }.map { (section, sectionRows) ->
        val (active, inactive) = sectionRows.partition {
            !hidesInactive || it.channel.isPinned || it.channel.isRecentlyActive
        }
        ChannelGroup(section, active, inactive)
    }
}

/** Pinned first, then folders in their set order, then the rest. Muted channels sink within each. */
private fun <T> RealmState.inSections(items: List<T>, channelOf: (T) -> Channel): List<Pair<ChannelSection, List<T>>> {
    val groups = items.groupBy { item ->
        val channel = channelOf(item)
        val folder = channel.folderId?.let(folders::get)?.takeIf { settings.showChannelFolders && !it.isArchived }
        when {
            channel.isPinned -> ChannelSection.Pinned
            folder != null -> ChannelSection.Folder(folder.id, folder.name)
            else -> ChannelSection.Rest(hasOthers = false)
        }
    }
    val order = compareBy<ChannelSection> {
        when (it) {
            ChannelSection.Pinned -> 0
            is ChannelSection.Folder -> 1
            is ChannelSection.Rest -> 2
        }
    }.thenBy { (it as? ChannelSection.Folder)?.let { folder -> folders[folder.id]?.order } ?: 0 }
    return groups.toSortedMap(order.thenBy { (it as? ChannelSection.Folder)?.id ?: 0 }).map { (section, members) ->
        val sorted = members.sortedWith(
            compareBy<T> { channelOf(it).isMuted }.thenBy(String.CASE_INSENSITIVE_ORDER) { channelOf(it).name })
        (if (section is ChannelSection.Rest) ChannelSection.Rest(groups.size > 1) else section) to sorted
    }
}

/**
 * Conversations with recent messages, newest first. Topics you muted or left are skipped,
 * and so are direct messages from before [directSince]: they're only known for the list of
 * direct conversations, and would hide that the topics from that time are missing here.
 */
fun RealmState.recentConversations(messages: Collection<Message>, directSince: Long): List<ConversationRow> =
    messages.groupingBy { it.conversation }
        .reduce { _, newest, message -> if (message.id > newest.id) message else newest }
        .values
        .filterNot { isMuted(it.conversation) || it.conversation is Conversation.Direct && it.id < directSince }
        .sortedByDescending { it.id }
        .map { row(it.conversation, it) }

fun RealmState.directConversations(messages: Map<Long, Message>): List<ConversationRow> =
    recentDirect.entries.sortedByDescending { it.value }.map { (conversation, newestId) -> row(conversation, messages[newestId]) }
