package dev.ondt.zulix.ui.channel

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.RESOLVED_TOPIC_PREFIX
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.isResolved
import dev.ondt.zulix.core.recent.topicMatches
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.store.ListedTopic
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.AppScope
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.home.ConversationRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.text.Collator
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

// What a channel's list of topics shows, worked out from the live state.

enum class ResolvedFilter(val key: String?) { ALL(null), UNRESOLVED("unresolved"), RESOLVED("resolved") }

enum class FollowedFilter(val key: String?) { ALL(null), FOLLOWED("followed"), NOT_FOLLOWED("not followed") }

enum class TopicSort(val key: String?) { LAST_MESSAGE(null), NAME("by name"), UNREAD("by unread") }

/** What the View sheet sets, apart from the text to find. */
data class TopicView(
    val resolved: ResolvedFilter = ResolvedFilter.ALL,
    val followed: FollowedFilter = FollowedFilter.ALL,
    val onlyUnread: Boolean = false,
    val hideMuted: Boolean = false,
    val sort: TopicSort = TopicSort.LAST_MESSAGE,
)

/**
 * Each channel's [TopicView], kept on this phone for each account, as the web app keeps its filter for
 * each channel in the browser (inbox_ui.ts ls_per_channel_filters_key).
 */
@Singleton
class TopicViewSettings @Inject constructor(@ApplicationContext context: Context, @AppScope private val scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("topic_views") }

    fun view(account: Account, channelId: Int): Flow<TopicView> =
        store.data.map { read(it[key(account, channelId)].orEmpty()) }.distinctUntilChanged()

    fun change(account: Account, channelId: Int, change: (TopicView) -> TopicView) {
        scope.launch {
            store.edit {
                val key = key(account, channelId)
                val choices = write(change(read(it[key].orEmpty())))
                if (choices.isEmpty()) it -= key else it[key] = choices
            }
        }
    }

    suspend fun delete(account: AccountKey) {
        store.edit { saved -> saved.asMap().keys.filter { it.name.startsWith("${account.name} ") }.forEach { saved.remove(it) } }
    }

    private fun read(saved: Set<String>) = TopicView(
        ResolvedFilter.entries.find { it.key in saved } ?: ResolvedFilter.ALL,
        FollowedFilter.entries.find { it.key in saved } ?: FollowedFilter.ALL,
        ONLY_UNREAD in saved,
        HIDE_MUTED in saved,
        TopicSort.entries.find { it.key in saved } ?: TopicSort.LAST_MESSAGE,
    )

    private fun write(view: TopicView): Set<String> = setOfNotNull(
        view.resolved.key,
        view.followed.key,
        ONLY_UNREAD.takeIf { view.onlyUnread },
        HIDE_MUTED.takeIf { view.hideMuted },
        view.sort.key,
    )

    private fun key(account: Account, channelId: Int) = stringSetPreferencesKey("${account.key.name} $channelId")

    private companion object {
        const val ONLY_UNREAD = "unread"
        const val HIDE_MUTED = "no muted"
    }
}

/** In the order of the list. [OTHERS] is everything under [NEW] while the list is sorted by name, or when nobody knows yet how old it is. */
enum class TopicSection { NEW, TODAY, YESTERDAY, LAST_WEEK, OLDER, OTHERS }

data class TopicGroup(val section: TopicSection, val rows: List<ConversationRow>)

/**
 * Which topics had unread messages since you opened the list, with the most each had. One you've read since keeps
 * its place among the new ones, so that nothing moves away under your finger or while you work through them.
 */
class SeenUnread {
    private val most = HashMap<Conversation, Int>()

    fun update(rows: List<ConversationRow>) {
        for (row in rows) if (row.unread > (most[row.conversation] ?: 0)) most[row.conversation] = row.unread
    }

    operator fun contains(row: ConversationRow) = row.conversation in most

    fun most(row: ConversationRow) = most[row.conversation] ?: 0

    fun clear() = most.clear()
}

/**
 * The server's topic list as saved and kept current, brought up to date with what the store
 * has, with each topic's newest message from the store. Where that one can't be read,
 * [previews] has the newest one that can. The newest first.
 */
internal fun RealmState.topicRows(
    channelId: Int,
    fetched: List<ListedTopic>,
    saved: Map<Conversation, Message>,
    previews: Map<Long, Long> = emptyMap(),
): List<ConversationRow> {
    val newest = LinkedHashMap<Conversation.Topic, Long>()
    for (topic in fetched) newest[Conversation.Topic(channelId, topic.name)] = topic.maxId
    fun bump(message: Message) {
        val topic = message.conversation as? Conversation.Topic ?: return
        if (topic.channelId == channelId && message.id > (newest[topic] ?: 0)) newest[topic] = message.id
    }
    saved.values.forEach(::bump)
    return newest.entries.sortedByDescending { it.value }.map { (topic, newestId) ->
        // Only a message still in this topic: one moved away since the list was fetched is another's.
        fun known(id: Long) = saved[topic]?.takeIf { it.id >= id }
        ConversationRow(
            topic,
            unreads.count(topic),
            unreads.hasMention(topic),
            isMuted = visibility(topic) == TopicVisibility.MUTED,
            visibility = visibility(topic),
            lastMessage = (known(newestId) ?: previews[newestId]?.let(::known))?.let(::withSender),
            newestId = newestId,
        )
    }
}

/**
 * [rows], the newest first, as the list shows them: topics with unread messages, then the rest by when
 * they were last written in. Muted ones are always among the rest. Without [hasTimes] no messages are saved
 * yet, so when that was isn't known, nor that it's long ago.
 */
internal fun RealmState.topicGroups(
    rows: List<ConversationRow>,
    view: TopicView,
    query: String,
    seen: SeenUnread,
    today: LocalDate,
    hasTimes: Boolean,
): List<TopicGroup> {
    val (new, rest) = rows.filter { shows(it, view, query, seen) }.partition { it in seen && !it.isMuted }
    return buildList {
        fun group(section: TopicSection, rows: List<ConversationRow>) {
            if (rows.isNotEmpty()) add(TopicGroup(section, rows))
        }
        when (view.sort) {
            TopicSort.NAME -> {
                group(TopicSection.NEW, byName(new))
                group(TopicSection.OTHERS, byName(rest))
            }

            // What's read has nothing to sort by.
            TopicSort.UNREAD, TopicSort.LAST_MESSAGE -> {
                group(TopicSection.NEW, if (view.sort == TopicSort.UNREAD) new.sortedByDescending(seen::most) else new)
                val sections = if (hasTimes) periods(rest, today) else rest.map { TopicSection.OTHERS }
                rest.indices.groupBy { sections[it] }.toSortedMap().forEach { (section, indices) -> group(section, indices.map(rest::get)) }
            }
        }
    }
}

private fun RealmState.shows(row: ConversationRow, view: TopicView, query: String, seen: SeenUnread): Boolean {
    val topic = row.conversation as Conversation.Topic
    return when (view.resolved) {
        ResolvedFilter.ALL -> true
        ResolvedFilter.UNRESOLVED -> !topic.isResolved
        ResolvedFilter.RESOLVED -> topic.isResolved
    } && when (view.followed) {
        FollowedFilter.ALL -> true
        FollowedFilter.FOLLOWED -> row.visibility == TopicVisibility.FOLLOWED
        FollowedFilter.NOT_FOLLOWED -> row.visibility != TopicVisibility.FOLLOWED
    } && (!view.onlyUnread || row in seen) && !(view.hideMuted && row.isMuted) && topicMatches(query, "", topicName(topic.topic))
}

private fun RealmState.byName(rows: List<ConversationRow>): List<ConversationRow> {
    val collator = Collator.getInstance()
    return rows.map { it to collator.getCollationKey(nameWithoutCheck(it.conversation as Conversation.Topic)) }
        .sortedBy { it.second }.map { it.first }
}

/** The topic's name as shown, for where a resolved one is marked by an icon of its own. */
internal fun RealmState.nameWithoutCheck(topic: Conversation.Topic): String = topicName(topic.topic.removePrefix(RESOLVED_TOPIC_PREFIX))

/**
 * The period of each of [rows]. A topic whose newest message isn't known yet, so neither is its time, is
 * no newer than the ones above it and no older than the ones below, and counts as old as those: messages
 * that aren't saved on the phone are almost always from before the saved history.
 */
private fun periods(rows: List<ConversationRow>, today: LocalDate): List<TopicSection> {
    val periods = MutableList(rows.size) { TopicSection.OLDER }
    var below = TopicSection.OLDER
    for (index in rows.indices.reversed()) {
        val day = rows[index].lastMessageAt?.let(Times::day)
        val own = when {
            day == null -> below
            day >= today -> TopicSection.TODAY
            day == today.minusDays(1) -> TopicSection.YESTERDAY
            day > today.minusDays(7) -> TopicSection.LAST_WEEK
            else -> TopicSection.OLDER
        }
        below = minOf(below, own)
        periods[index] = below
    }
    return periods
}
