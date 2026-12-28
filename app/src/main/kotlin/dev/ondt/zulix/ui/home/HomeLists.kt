package dev.ondt.zulix.ui.home

import dev.ondt.zulix.core.model.AccountSettings
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.recent.directMatches
import dev.ondt.zulix.core.recent.matches
import dev.ondt.zulix.core.session.InboxView
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.directCandidates
import dev.ondt.zulix.core.session.inboxConversations
import dev.ondt.zulix.ui.compose.folded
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
    /** A topic's own setting; INHERIT for direct conversations. */
    val visibility: TopicVisibility = TopicVisibility.INHERIT,
    val lastMessage: Message? = null,
    val lastMessageAt: Instant? = lastMessage?.sentAt,
    /** The newest message's ID, known even while [lastMessage] is still being fetched. */
    val newestId: Long? = lastMessage?.id,
)

data class InboxChannel(val channel: Channel, val unread: Int, val topics: List<ConversationRow>) {
    /** Like the web app's inbox, the bar shows @ when any of its topics does. */
    val hasMention get() = topics.any { it.hasMention }

    val mentionsOnlyMuted get() = topics.none { it.hasMention && !it.isMuted }

    /** Whether everything unread in it is muted. */
    val countsOnlyMuted get() = topics.all { it.isMuted }

    /** The topics its bar counts. Of a muted one those are its followed and unmuted topics, if any are unread, as in the left sidebar. */
    val counted get() = if (!channel.isMuted || countsOnlyMuted) topics else topics.filterNot { it.isMuted }
}

data class InboxList(val direct: List<ConversationRow>, val sections: List<Pair<ChannelSection, List<InboxChannel>>>) {
    val isEmpty get() = direct.isEmpty() && sections.isEmpty()
    val channels get() = sections.flatMap { (_, channels) -> channels }

    /** How many conversations it lists, folded away or not, and how much is unread in them. */
    val size = direct.size + channels.sumOf { it.topics.size }
    val unread = direct.sumOf { it.unread } + channels.sumOf { it.unread }
}

private fun RealmState.row(conversation: Conversation, lastMessage: Message? = null) = ConversationRow(
    conversation = conversation,
    unread = unreads.count(conversation),
    hasMention = unreads.hasMention(conversation),
    isMuted = isMuted(conversation),
    visibility = if (conversation is Conversation.Topic) visibility(conversation) else TopicVisibility.INHERIT,
    lastMessage = lastMessage?.let(::withSender),
)

/** Unread conversations that [view] lets through. */
fun RealmState.inbox(view: InboxView = InboxView()): InboxList = inboxOf(inboxConversations(view))

/**
 * What of the Inbox has [query] in its name: what [view] lets through, then what only its filters leave out, then what's muted and
 * isn't shown.
 */
data class FoundInbox(val query: String, val view: InboxView, val inbox: InboxList, val byFilters: InboxList, val byView: InboxList)

fun RealmState.foundInbox(view: InboxView, query: String): FoundInbox {
    fun found(view: InboxView) = inboxConversations(view).filter { matches(it, query) }
    val shown = found(view)
    val unfiltered = found(view.copy(mentions = false, followed = false))
    val all = found(InboxView(showsMuted = true))
    return FoundInbox(query, view, inboxOf(shown), inboxOf(unfiltered - shown.toSet()), inboxOf(all - unfiltered.toSet()))
}

/**
 * The Inbox with these conversations. A channel's count is only of the topics listed under it, and a channel without any isn't
 * listed, as in the web app.
 */
private fun RealmState.inboxOf(visible: List<Conversation>): InboxList {
    val topics = visible.filterIsInstance<Conversation.Topic>()
        .groupBy({ it.channelId }, { row(it) })
    val inboxChannels = topics.map { (id, rows) ->
        InboxChannel(channels.getValue(id), rows.sumOf { it.unread }, rows)
    }
    return InboxList(
        direct = visible.filterIsInstance<Conversation.Direct>().map { row(it) },
        sections = inSections(inboxChannels, settings[AccountSettings.INBOX_FOLDERS] ?: settings.showChannelFolders) { it.channel },
    )
}

data class ChannelRow(
    val channel: Channel,
    val unread: Int,
    /** In what's muted, also where the channel's row doesn't count it. */
    val mutedUnread: Int,
    /** The topics that [unread] counts. */
    val counted: List<Conversation.Topic>,
    /** Whether [unread] is only of what's muted. */
    val countsOnlyMuted: Boolean,
    val hasMention: Boolean,
    /** Whether every unread mention is in something muted, so that the @ is quiet. */
    val mentionsOnlyMuted: Boolean,
)

/**
 * The channels of a section. The [muted] and then the [inactive] ones, muted or not, come behind a row at its end, as in the
 * web app's left sidebar (stream_list.ts build_stream_list).
 */
data class ChannelGroup(
    val section: ChannelSection,
    val active: List<ChannelRow>,
    val muted: List<ChannelRow> = emptyList(),
    val inactive: List<ChannelRow> = emptyList(),
) {
    val hidden = muted + inactive
    val all = active + hidden

    /** Whether there's nothing to see without the hidden ones (stream_list.ts sections_with_only_inactive_or_muted). */
    val isOnlyHidden = active.isEmpty()

    /** A folder of that kind, which goes below all others (stream_list_sort.ts demoted_folder_sections). */
    val isDemoted = section is ChannelSection.Folder && isOnlyHidden
}

/** A row for each of the [shown] channels, with what it counts. */
private fun RealmState.channelRows(shown: List<Channel>): List<ChannelRow> {
    val unreadTopics = unreads.byConversation.keys.filterIsInstance<Conversation.Topic>().groupBy { it.channelId }
    return shown.map { channel ->
        val topics = unreadTopics[channel.id].orEmpty()
        // Muted topics don't count. With nothing else unread, a muted channel counts them quietly, and so does any other
        // with a mention in them, as in the web app: its @ isn't shown without a count.
        val notMuted = topics.filterNot(::isMuted)
        val countsOnlyMuted = notMuted.isEmpty() && (channel.isMuted || topics.any(unreads::hasMention))
        val counted = if (countsOnlyMuted) topics else notMuted
        // Mentions count in muted topics too, as in the web app's left sidebar.
        val mentioned = topics.filter(unreads::hasMention)
        ChannelRow(
            channel,
            counted.sumOf(unreads::count),
            mutedUnread = topics.sumOf(unreads::count) - notMuted.sumOf(unreads::count),
            counted,
            countsOnlyMuted,
            hasMention = mentioned.isNotEmpty(),
            mentionsOnlyMuted = mentioned.all(::isMuted),
        )
    }
}

/** The channels of a folder, first those you're subscribed to, the muted ones last, then the others that you can see. */
fun RealmState.channelsIn(folderId: Int): Pair<List<ChannelRow>, List<Channel>> {
    val byName = compareBy(String.CASE_INSENSITIVE_ORDER, Channel::name)
    fun Collection<Channel>.inFolder() = filter { it.folderId == folderId && !it.isArchived }
    return channelRows(channels.values.inFolder().sortedWith(compareBy(Channel::isMuted).then(byName))) to
        otherChannels.values.inFolder().sortedWith(byName)
}

fun RealmState.channelGroups(): List<ChannelGroup> {
    val rows = channelRows(channels.values.filterNot { it.isArchived })
    val hidesInactive = when (settings.demoteInactiveChannels) {
        // "automatic", with the web app's threshold
        1 -> rows.size >= 20

        2 -> true

        else -> false
    }
    val groups = inSections(rows, settings.showChannelFolders) { it.channel }.map { (section, sectionRows) ->
        if (section == ChannelSection.Pinned) return@map ChannelGroup(section, sectionRows)
        val (inactive, others) = sectionRows.partition { hidesInactive && !it.channel.hasRecentActivity }
        val (muted, active) = others.partition { it.channel.isMuted }
        ChannelGroup(section, active, muted, inactive.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.channel.name }))
    }
    return groups.sortedBy { it.isDemoted }
}

/** Pinned first, then folders in their set order, then the rest. Muted channels sink within each. */
private fun <T> RealmState.inSections(items: List<T>, hasFolders: Boolean, channelOf: (T) -> Channel): List<Pair<ChannelSection, List<T>>> {
    val groups = items.groupBy { item ->
        val channel = channelOf(item)
        val folder = channel.folderId?.let(folders::get)?.takeIf { hasFolders && !it.isArchived }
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
            compareBy<T> { channelOf(it).isMuted }.thenBy(String.CASE_INSENSITIVE_ORDER) { channelOf(it).name },
        )
        (if (section is ChannelSection.Rest) ChannelSection.Rest(groups.size > 1) else section) to sorted
    }
}

/** Every direct conversation, with its newest message from the store. */
fun RealmState.directConversations(saved: Map<Conversation, Message>): List<ConversationRow> =
    recentDirect.entries.sortedByDescending { it.value }.map { (conversation, newestId) ->
        row(conversation, saved[conversation]?.takeIf { it.id >= newestId })
    }

/**
 * The channels with [query] in their name: every word of it begins one of the name's, in any order. A folder
 * named so has all of its channels. As the web app's filter of the channel list (stream_list_sort.ts), which
 * brings the hidden ones along.
 */
fun List<ChannelGroup>.found(query: String): List<ChannelGroup> = mapNotNull { group ->
    val rows = group.all
    val isFolderFound = (group.section as? ChannelSection.Folder)?.name?.hasWords(query) == true
    val found = if (isFolderFound) rows else rows.filter { it.channel.name.hasWords(query) }
    if (found.isEmpty()) null else ChannelGroup(group.section, found)
}

fun String.hasWords(query: String): Boolean {
    val words = folded().split(WordEnds)
    return query.folded().split(WordEnds).all { part -> words.any { it.startsWith(part) } }
}

private val WordEnds = Regex("[\\s:/_-]+")

/** Whether one of the people in it is who [query] names, yourself only in the one with yourself (pm_list_data.ts). */
fun RealmState.isFound(conversation: Conversation.Direct, query: String): Boolean =
    directMatches(query, conversation.recipientIds(selfUserId).mapNotNull(users::get))

/** The people [query] names that you have no conversation with yet, in their order in New conversation. */
fun RealmState.peopleToWriteTo(query: String): List<User> {
    val mayWriteTo = directCandidates(emptyList())
    return users.values.filter { user ->
        user.id != selfUserId && user.isActive && !user.isInaccessible && !user.isBot && user.id !in mutedUserIds &&
            Conversation.Direct.of(listOf(user.id), selfUserId) !in recentDirect && directMatches(query, listOf(user)) &&
            mayWriteTo?.invoke(user.id) != false
    }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
}
