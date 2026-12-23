package dev.ondt.zulix.core.recent

import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.ChannelFolder
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState
import java.text.Collator
import java.text.Normalizer

// The web app's recent conversations view (web/src/recent_view_ui.ts, recent_view_data.ts,
// recent_senders.ts), worked out from the saved history and the live state.

/** The view menu, in the web app's order (views_util.filters_dropdown_options). */
enum class RecentView(val key: String) {
    /** Only topics you follow. Direct messages still show when they're included. */
    FOLLOWED_TOPICS("followed_topics"),

    /** All unmuted topics: the default. */
    STANDARD("unmuted_topics"),

    /** Includes muted channels and topics. */
    ALL_TOPICS("all_topics"),
    ;

    companion object {
        fun of(key: String?) = entries.find { it.key == key } ?: STANDARD
    }
}

/** The folder filter, with the web app's values for its two special choices (folder_dropdown_widget.ts). */
sealed interface FolderFilter {
    val value: Int

    data object Any : FolderFilter {
        override val value = -102
    }
    data object Uncategorized : FolderFilter {
        override val value = -101
    }
    data class Folder(val id: Int) : FolderFilter {
        override val value get() = id
    }

    companion object {
        /** A folder that no longer exists means any folder, as when the web app loads its saved filter. */
        fun of(value: Int?, folders: Map<Int, ChannelFolder>): FolderFilter = when {
            value == Uncategorized.value -> Uncategorized
            value != null && value in folders -> Folder(value)
            else -> Any
        }
    }
}

/** The filters the web app keeps in local storage, here kept on the phone. Off by default, as there. */
data class RecentFilters(
    val view: RecentView = RecentView.STANDARD,
    val includeDms: Boolean = false,
    val unread: Boolean = false,
    val participated: Boolean = false,
    val folder: FolderFilter = FolderFilter.Any,
)

enum class RecentSortBy(val key: String) {
    TIME("time"),
    CHANNEL("channel"),
    CONVERSATION("topic"),
    UNREAD("unread"),
    ;

    companion object {
        fun of(key: String?) = entries.find { it.key == key } ?: TIME
    }
}

/**
 * What the list is sorted by. As with the web app's table headers, each choice keeps its own
 * direction, also while another is chosen. Time starts newest first and the unread count with the
 * most, the others from A to Z. (The web app starts the unread count with the fewest.)
 */
data class RecentSort(
    val by: RecentSortBy = RecentSortBy.TIME,
    val descending: Set<RecentSortBy> = setOf(RecentSortBy.TIME, RecentSortBy.UNREAD),
) {
    val isDescending get() = by in descending

    /** Whether it's the other way round than [by] starts. */
    val isReversed get() = isDescending != (by in RecentSort().descending)

    fun reversed(reversed: Boolean) =
        copy(descending = if (reversed == (by in RecentSort().descending)) descending - by else descending + by)

    /** Newest first, whichever way the others would go. */
    val isDefault get() = by == RecentSortBy.TIME && !isReversed
}

/** A row of the list, before filtering. */
data class RecentConversation(
    val conversation: Conversation,
    /** The newest saved message: its topic's spelling is the one shown. */
    val lastMessage: Message,
    val unread: Int,
    val hasMention: Boolean,
    /** [TopicVisibility.INHERIT] for direct messages. */
    val visibility: TopicVisibility,
    /** Everyone who wrote in it, most recent first (recent_senders.ts). */
    val senders: List<Int>,
    /** Whether you wrote in it, as far as the saved history goes (recent_view_data.ts). */
    val participated: Boolean,
) {
    val lastId get() = lastMessage.id
}

/**
 * Every conversation in the saved history, newest first. [newest] has the newest saved message of
 * each, [senders] who wrote in each, most recent first. Conversations whose newest is from before
 * [from] are left out: those were saved one by one for the other lists, and would hide that the rest
 * of that time is missing here.
 */
fun RealmState.recentConversations(
    newest: Collection<Message>,
    senders: Map<Conversation, List<Int>>,
    from: Long,
): List<RecentConversation> = newest.filter { it.id >= from }.sortedByDescending { it.id }.map { message ->
    val conversation = message.conversation
    val who = senders[conversation] ?: listOf(message.senderId)
    RecentConversation(
        conversation = conversation,
        lastMessage = message,
        unread = unreads.count(conversation),
        hasMention = unreads.hasMention(conversation),
        visibility = (conversation as? Conversation.Topic)?.let(::visibility) ?: TopicVisibility.INHERIT,
        senders = who,
        participated = selfUserId in who,
    )
}

/** Why the filters leave a conversation out. */
enum class LeftOut { NOT_IN_FOLDER, DIRECT, MUTED, NOT_FOLLOWED, NOT_PARTICIPATED, READ }

/**
 * Every reason for which [filters] leave [row] out, the most telling first, and none for one they
 * show: the web app's filters_should_hide_row, without the text. Null for one that no filters show:
 * a channel you aren't subscribed to, or direct messages with only muted people.
 */
fun RealmState.leftOut(row: RecentConversation, filters: RecentFilters): List<LeftOut>? {
    val conversation = row.conversation
    val channel = (conversation as? Conversation.Topic)?.let { channels[it.channelId] ?: return null }
    if (conversation is Conversation.Direct && isMuted(conversation)) return null
    val inFolder = when (val folder = filters.folder) {
        FolderFilter.Any -> true

        // A folder filter hides every direct message.
        FolderFilter.Uncategorized -> channel != null && channel.folderId == null

        is FolderFilter.Folder -> channel != null && channel.folderId == folder.id
    }
    val isMuted = channel != null && when (row.visibility) {
        TopicVisibility.MUTED -> true
        TopicVisibility.UNMUTED, TopicVisibility.FOLLOWED -> false
        TopicVisibility.INHERIT -> channel.isMuted
    }
    val topicReason = when {
        channel == null || filters.view == RecentView.ALL_TOPICS -> null
        filters.view == RecentView.FOLLOWED_TOPICS && row.visibility == TopicVisibility.FOLLOWED -> null
        isMuted -> LeftOut.MUTED
        filters.view == RecentView.FOLLOWED_TOPICS -> LeftOut.NOT_FOLLOWED
        else -> null
    }
    // Nearly every row has none, and this runs for each of thousands: no list is made for those.
    val isDirectLeftOut = channel == null && !filters.includeDms
    val isNotParticipated = filters.participated && !row.participated
    val isRead = filters.unread && row.unread == 0
    if (inFolder && topicReason == null && !isDirectLeftOut && !isNotParticipated && !isRead) return emptyList()
    return buildList {
        if (!inFolder) add(LeftOut.NOT_IN_FOLDER)
        if (isDirectLeftOut) add(LeftOut.DIRECT)
        topicReason?.let(::add)
        if (isNotParticipated) add(LeftOut.NOT_PARTICIPATED)
        if (isRead) add(LeftOut.READ)
    }
}

/** Whether the name has [query] from the field in it: the channel's and the topic's, or the people's. */
fun RealmState.matches(row: RecentConversation, query: String): Boolean = matches(row.conversation, query)

fun RealmState.matches(conversation: Conversation, query: String): Boolean = query.isEmpty() ||
    when (conversation) {
        is Conversation.Topic -> topicMatches(query, channels[conversation.channelId]?.name.orEmpty(), topicName(conversation.topic))

        is Conversation.Direct -> {
            val people = conversation.recipientIds(selfUserId).let { if (selfUserId in it) it else it + selfUserId }
            directMatches(query, people.mapNotNull(users::get))
        }
    }

/** The rows to show, in order. */
fun RealmState.recentRows(
    all: List<RecentConversation>,
    filters: RecentFilters,
    query: String,
    sort: RecentSort,
): List<RecentConversation> =
    all.filter { leftOut(it, filters)?.isEmpty() == true && matches(it, query) }.sortedWith(recentComparator(sort))

/** A conversation the filters leave out, and the first reason why. */
data class LeftOutConversation(val row: RecentConversation, val reason: LeftOut)

/** The conversations with [query] in their name that [filters] leave out, in the order of [all]. */
fun RealmState.leftOutRows(all: List<RecentConversation>, filters: RecentFilters, query: String): List<LeftOutConversation> =
    all.mapNotNull { row ->
        leftOut(row, filters)?.firstOrNull()?.takeIf { matches(row, query) }?.let { LeftOutConversation(row, it) }
    }

/** How many of [all] the filters show. */
fun RealmState.countShown(all: List<RecentConversation>, filters: RecentFilters): Int =
    all.count { leftOut(it, filters)?.isEmpty() == true }

/** What to count the shown conversations against: with the same muted topics and direct messages, but nothing narrowed down. */
val RecentFilters.widest: RecentFilters
    get() = RecentFilters(
        view = if (view == RecentView.ALL_TOPICS) RecentView.ALL_TOPICS else RecentView.STANDARD,
        includeDms = includeDms && folder == FolderFilter.Any,
    )

/** Taking [reason] out of the filters would show [count] conversations more, for a list that has none. */
data class Widening(val reason: LeftOut, val count: Int)

/** Each single change that would show something, other than showing what's read. */
fun RealmState.widenings(all: List<RecentConversation>, filters: RecentFilters): List<Widening> = buildList {
    if (filters.view == RecentView.FOLLOWED_TOPICS) add(LeftOut.NOT_FOLLOWED to filters.copy(view = RecentView.STANDARD))
    if (filters.view == RecentView.STANDARD) add(LeftOut.MUTED to filters.copy(view = RecentView.ALL_TOPICS))
    if (!filters.includeDms && filters.folder == FolderFilter.Any) add(LeftOut.DIRECT to filters.copy(includeDms = true))
    if (filters.folder != FolderFilter.Any) add(LeftOut.NOT_IN_FOLDER to filters.copy(folder = FolderFilter.Any))
    if (filters.participated) add(LeftOut.NOT_PARTICIPATED to filters.copy(participated = false))
}.map { (reason, wider) -> Widening(reason, countShown(all, wider)) }.filter { it.count > 0 }

// region Sorting

/**
 * The web app's sort functions for the table's columns. Its list keeps the sorts applied before as
 * tie-breakers, and the first one is time, newest first, so ties go to the newest.
 */
fun RealmState.recentComparator(sort: RecentSort): Comparator<RecentConversation> {
    val newestFirst = compareByDescending<RecentConversation> { it.lastId }
    val down = sort.isDescending
    // Worked out once for each row rather than at every comparison: for direct messages, that's sorting their names.
    val sortNames = HashMap<Conversation, String>()
    fun sortName(row: RecentConversation) = sortNames.getOrPut(row.conversation) { channelSortName(row) }
    fun Comparator<RecentConversation>.directed() = if (down) reversed() else this
    return when (sort.by) {
        RecentSortBy.TIME -> compareBy<RecentConversation> { it.lastId }.directed()

        // Recency stays newest first within a channel, whichever way the channels go.
        RecentSortBy.CHANNEL -> compareBy<RecentConversation> { it.typeKey }.thenBy { sortName(it) }.directed()
            .then(newestFirst)

        RecentSortBy.CONVERSATION -> compareBy<RecentConversation> { it.typeKey }.thenBy { sortName(it) }
            .thenBy { (it.conversation as? Conversation.Topic)?.topic?.lowercase() ?: "" }.directed()
            .then(newestFirst)

        // Conversations with unread messages come first either way.
        RecentSortBy.UNREAD -> compareBy<RecentConversation> { it.unread == 0 }
            .then(compareBy<RecentConversation> { it.unread }.thenBy { it.lastId }.directed())
    }
}

/** The web app compares "private" and "stream", so direct messages come first when ascending. */
private val RecentConversation.typeKey get() = if (conversation is Conversation.Direct) 0 else 1

/** The channel's name, or for direct messages the names of the others: lowercase, as the web app compares them. */
private fun RealmState.channelSortName(row: RecentConversation): String = when (val c = row.conversation) {
    is Conversation.Topic -> channels[c.channelId]?.name.orEmpty().lowercase()
    is Conversation.Direct -> directNames(c).joinToString(", ").lowercase()
}

// endregion

// region Names

private val collator: Collator get() = Collator.getInstance()

/**
 * The names in a direct conversation's row: everyone else, or you alone in a conversation with
 * yourself, sorted as the web app sorts them (by the browser's collation).
 */
fun RealmState.directNames(conversation: Conversation.Direct): List<String> =
    conversation.recipientIds(selfUserId).map(::userName).sortedWith(collator)

// endregion

// region Participants

/** Who to show in a row: [shown], most recent first, then [more] as "+N". */
data class Participants(val shown: List<Int>, val more: Int)

/** Desktop shows up to [max] people and "+N", or all of them when there is just one more than that. */
fun participants(senders: List<Int>, max: Int = MAX_AVATARS): Participants =
    if (senders.size <= max + 1) Participants(senders, 0) else Participants(senders.take(max), senders.size - max)

/** The web app's --recent-view-max-avatars. */
const val MAX_AVATARS = 4

// endregion

// region Filter field

/**
 * The web app's topic_in_search_results: every word of the query must start a different word of
 * the channel's name and the topic's, in any order, ignoring case and accents.
 */
fun topicMatches(query: String, channelName: String, topicName: String): Boolean {
    if (query.isEmpty()) return true
    return matchesInAnyOrder(query, "$channelName $topicName", ' ')
}

/** typeahead.query_matches_string_in_any_order. */
fun matchesInAnyOrder(query: String, source: String, separator: Char): Boolean {
    val searchWords = withoutAccents(query.lowercase()).split(separator).filter { it.isNotEmpty() }
    val sourceWords = withoutAccents(source.lowercase()).split(separator).filter { it.isNotEmpty() }.sorted().toMutableList()
    if (searchWords.size > sourceWords.size) return false
    // The longest words first, each taking the last source word it starts, so shorter ones keep the best chance.
    for (word in searchWords.sortedDescending()) {
        val index = sourceWords.indexOfLast { it.startsWith(word) }
        if (index < 0) return false
        sourceWords.removeAt(index)
    }
    return true
}

/**
 * The web app's people.filter_people_by_search_terms for a direct conversation's people, you
 * included: terms separated by commas or bars, any of which matches a person by ID, by the start
 * of their email address, or by every word starting a word of their name.
 */
fun directMatches(query: String, people: List<User>): Boolean {
    val terms = query.lowercase().split(Regex("[,|]+")).map { it.trim() }
    return terms.any { term -> people.any { personMatches(term, it) } }
}

private fun personMatches(query: String, user: User): Boolean {
    val term = query.trim()
    if (user.id.toString() == term) return true
    if (user.email.lowercase().startsWith(term)) return true
    return term.lowercase().split(Regex("\\s+")).all { termlet ->
        val name = if (hasAccents(termlet)) user.name else withoutAccents(user.name)
        name.lowercase().split(' ').any { it.startsWith(termlet.trim()) }
    }
}

private val marks = Regex("\\p{M}")

fun withoutAccents(s: String): String = marks.replace(Normalizer.normalize(s, Normalizer.Form.NFKD), "")

private fun hasAccents(s: String) = withoutAccents(s) != s

// endregion

// region Folders

/** Whether to offer the folder filter: some channel you're subscribed to is in a folder (channel_folders.user_has_folders). */
val RealmState.hasFolders: Boolean get() = channels.values.any { it.folderId != null }

/**
 * The folder filter's choices, as the web app lists them: any folder, uncategorized if some
 * channel is in none, then the folders that have channels, in their set order. Archived folders aren't offered.
 */
fun RealmState.folderChoices(): List<FolderFilter> {
    val used = channels.values.mapNotNullTo(HashSet(), Channel::folderId)
    return buildList {
        add(FolderFilter.Any)
        if (channels.values.any { it.folderId == null }) add(FolderFilter.Uncategorized)
        folders.values.filter { !it.isArchived && it.id in used }.sortedBy { it.order }.forEach { add(FolderFilter.Folder(it.id)) }
    }
}

// endregion
