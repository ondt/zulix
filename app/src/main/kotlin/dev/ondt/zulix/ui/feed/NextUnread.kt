package dev.ondt.zulix.ui.feed

import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.home.ChannelSection
import dev.ondt.zulix.ui.home.InboxSettings
import dev.ondt.zulix.ui.home.channelGroups
import dev.ondt.zulix.ui.home.key
import dev.ondt.zulix.ui.toScreen
import javax.inject.Inject

/** What to go on with once you've read a conversation: the web app's keys N, Shift+N and P. */
private enum class NextUnread(@param:StringRes val label: Int, @param:DrawableRes val icon: Int, @param:StringRes val nothing: Int) {
    TOPIC(R.string.next_unread_topic, R.drawable.ic_symbol_arrow_forward, R.string.next_unread_topic_none),
    FOLLOWED_TOPIC(R.string.next_unread_followed, R.drawable.ic_follow, R.string.next_unread_followed_none),
    DIRECT(R.string.next_unread_direct, R.drawable.ic_symbol_arrow_forward, R.string.next_unread_direct_none),
}

/**
 * The menu items that go from a feed of [narrow] to the next unread conversation. The one for followed topics is there only
 * if there's any to go to, as the menu opens.
 */
@Composable
internal fun nextUnreadActions(
    narrow: Narrow,
    isMenuOpen: Boolean,
    onNavigate: (Screen) -> Unit,
    viewModel: NextUnreadViewModel = hiltViewModel(),
): List<MenuAction> {
    val context = LocalContext.current
    val isDirect = narrow == Narrow.AllDirect || (narrow as? Narrow.InConversation)?.conversation is Conversation.Direct
    val hasFollowed = remember(narrow, isMenuOpen) { isMenuOpen && !isDirect && viewModel.hasFollowed(narrow) }
    val kinds = when {
        isDirect -> listOf(NextUnread.DIRECT)
        narrow.channelId == null -> emptyList()
        else -> listOfNotNull(NextUnread.TOPIC, NextUnread.FOLLOWED_TOPIC.takeIf { hasFollowed })
    }
    return kinds.map { kind ->
        MenuAction(stringResource(kind.label), kind.icon) {
            val next = when (kind) {
                NextUnread.DIRECT -> viewModel.nextDirect(narrow)
                else -> viewModel.nextTopic(narrow, onlyFollowed = kind == NextUnread.FOLLOWED_TOPIC)
            }
            if (next != null) onNavigate(next.toScreen()) else Toast.makeText(context, kind.nothing, Toast.LENGTH_SHORT).show()
        }
    }
}

@HiltViewModel
internal class NextUnreadViewModel @Inject constructor(shown: ShownLogin, private val inbox: InboxSettings) : ViewModel() {
    private val login = shown.get()
    private val session = login.session

    fun hasFollowed(narrow: Narrow): Boolean = session.state.value?.let { realm ->
        val here = (narrow as? Narrow.InConversation)?.conversation
        realm.unreads.byConversation.keys.any {
            it is Conversation.Topic && it != here && it.channelId in realm.channels && realm.visibility(it) == TopicVisibility.FOLLOWED
        }
    } == true

    fun nextTopic(narrow: Narrow, onlyFollowed: Boolean): Conversation.Topic? {
        val realm = session.state.value ?: return null
        val here = (narrow as? Narrow.InConversation)?.conversation as? Conversation.Topic
        val newest = session.store.newest.value.orEmpty()
        val folded = inbox.foldedNow(login.account)
        val topics = realm.unreadTopicsAfter(here, narrow.channelId, onlyFollowed, { it.key in folded }) { newest[it]?.id }
        return login.leftUnread.next(realm.unreads::ids, here, topics)
    }

    /** Those with the newest messages come first, and those before this one last (topic_generator.ts get_next_unread_pm_string). */
    fun nextDirect(narrow: Narrow): Conversation.Direct? {
        val realm = session.state.value ?: return null
        val here = (narrow as? Narrow.InConversation)?.conversation
        val all = realm.recentDirect.entries.sortedByDescending { it.value }.map { it.key }
        val at = all.indexOf(here)
        return (all.drop(at + 1) + all.take(at.coerceAtLeast(0))).find { realm.unreads.count(it) > 0 && !realm.isMuted(it) }
    }
}

/**
 * The topics with something unread but [here], in the order in which the web app goes to them (topic_generator.ts next_topic): the rest of the channel
 * [channelId] from [here] on, then from its top, then the channels below it in the list of channels, then from the top of that
 * list. Folded sections come last. Muted topics are left out, except that from a muted topic you go on to others that are only
 * muted with their channel.
 */
private fun RealmState.unreadTopicsAfter(
    here: Conversation.Topic?,
    channelId: Int?,
    onlyFollowed: Boolean,
    isFolded: (ChannelSection) -> Boolean,
    newest: (Conversation.Topic) -> Long?,
): List<Conversation.Topic> {
    fun newestOf(topic: Conversation.Topic) = maxOf(newest(topic) ?: 0, unreads.newest[topic] ?: 0)
    val goesOnInMuted = here != null && visibility(here).let { it != TopicVisibility.UNMUTED && it != TopicVisibility.FOLLOWED }
    val byChannel = unreads.byConversation.keys.filterIsInstance<Conversation.Topic>().filter { topic ->
        when {
            topic == here -> false
            onlyFollowed -> visibility(topic) == TopicVisibility.FOLLOWED
            goesOnInMuted && topic.channelId == here?.channelId -> visibility(topic) != TopicVisibility.MUTED
            else -> !isMuted(topic)
        }
    }.groupBy { it.channelId }.mapValues { (_, topics) -> topics.sortedByDescending(::newestOf) }

    val (folded, open) = channelGroups().partition { isFolded(it.section) }
        .let { (folded, open) -> folded.flatMap { it.active + it.inactive } to open.flatMap { it.active + it.inactive } }
    val openIds = open.map { it.channel.id }
    val rest = here?.let { byChannel[it.channelId].orEmpty().partition { topic -> newestOf(topic) < newestOf(it) } }
        ?.let { (older, newer) -> older + newer } ?: byChannel[channelId].orEmpty()
    val after = openIds.drop(openIds.indexOf(channelId) + 1)
    val channels = after + openIds + folded.map { it.channel.id }
    return (rest + channels.flatMap { byChannel[it].orEmpty() }).distinct()
}

/**
 * The topics you went on from before you had read all of them, by their first unread message. They're passed over once, as you
 * likely want them later (topic_generator.ts topics_kept_unread_by_user).
 */
class LeftUnread {
    private val firstUnread = HashSet<Long>()

    /** The first of [topics] to go to from [here]. */
    fun next(unread: (Conversation) -> Set<Long>, here: Conversation.Topic?, topics: List<Conversation.Topic>): Conversation.Topic? {
        here?.let(unread)?.minOrNull()?.let(firstUnread::add)
        for (topic in topics) {
            val left = unread(topic).filter { it in firstUnread }
            if (left.isEmpty()) return topic
            firstUnread -= left.toSet()
        }
        // All were left before, so it's their turn.
        return topics.firstOrNull()
    }
}
