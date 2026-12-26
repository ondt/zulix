package dev.ondt.zulix.ui.feed

import android.content.Context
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
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.ConversationTrail
import dev.ondt.zulix.ui.LocalConversationTrail
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.home.ChannelGroup
import dev.ondt.zulix.ui.home.InboxSettings
import dev.ondt.zulix.ui.home.channelGroups
import dev.ondt.zulix.ui.home.isFolded
import dev.ondt.zulix.ui.toScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

/** What to go on with once you've read a conversation: the web app's keys N, Shift+N and P. */
internal enum class NextUnread(@param:StringRes val label: Int, @param:DrawableRes val icon: Int, @param:StringRes val nothing: Int) {
    TOPIC(R.string.next_unread_topic, R.drawable.ic_symbol_arrow_forward, R.string.next_unread_topic_none),
    FOLLOWED_TOPIC(R.string.next_unread_followed, R.drawable.ic_follow, R.string.next_unread_followed_none),
    DIRECT(R.string.next_unread_direct, R.drawable.ic_symbol_arrow_forward, R.string.next_unread_direct_none),
    ;

    companion object {
        /** What follows a feed of [narrow], or null for one of many channels (filter.ts can_show_next_unread_topic_conversation_button). */
        fun after(narrow: Narrow): NextUnread? = when {
            narrow == Narrow.AllDirect || (narrow as? Narrow.InConversation)?.conversation is Conversation.Direct -> DIRECT
            narrow.channelId != null -> TOPIC
            else -> null
        }
    }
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
    val trail = LocalConversationTrail.current
    // Asked as the menu opens.
    val hasPrevious = remember(trail, narrow, isMenuOpen) { isMenuOpen && narrow is Narrow.InConversation && trail?.previous != null }
    val kind = NextUnread.after(narrow)
    val hasFollowed = remember(narrow, isMenuOpen) { isMenuOpen && kind == NextUnread.TOPIC && viewModel.hasFollowed(narrow) }
    return listOfNotNull(kind, NextUnread.FOLLOWED_TOPIC.takeIf { hasFollowed }).map {
        MenuAction(stringResource(it.label), it.icon) { viewModel.goOn(it, narrow, context, trail, onNavigate) }
    } + listOfNotNull(
        MenuAction(stringResource(R.string.previous_conversation), R.drawable.ic_symbol_arrow_back) { trail?.goToPrevious() }
            .takeIf { hasPrevious },
    )
}

@HiltViewModel
internal class NextUnreadViewModel @Inject constructor(shown: ShownLogin, private val inbox: InboxSettings, goingOn: GoingOn) :
    ViewModel() {
    private val login = shown.get()
    private val session = login.session

    val hasArrow: StateFlow<Boolean> = goingOn.hasArrow
    val hasSwipe: StateFlow<Boolean> = goingOn.hasSwipe

    /**
     * [here] with the unread conversation that follows it, or with null if none does. It follows what's read and arrives a moment
     * later, as the screen of each is built.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun nextAfter(here: Conversation): Flow<Pair<Conversation, Conversation?>> = session.state.filterNotNull().map { realm ->
        nextOf(here, realm)
    }.distinctUntilChanged().mapLatest {
        delay(UNTIL_SETTLED)
        here to it
    }.flowOn(Dispatchers.Default)

    /** The unread conversation that follows [here], for a swipe that begins before [nextAfter] has told. */
    fun nextNow(here: Conversation): Conversation? = session.state.value?.let { nextOf(here, it) }

    private fun nextOf(here: Conversation, realm: RealmState): Conversation? {
        val narrow = Narrow.InConversation(here)
        return NextUnread.after(narrow)?.let { find(it, narrow, realm) }
    }

    /** Opens the next conversation of the [kind] after [narrow], or says that there's none. */
    fun goOn(kind: NextUnread, narrow: Narrow, context: Context, trail: ConversationTrail?, onNavigate: (Screen) -> Unit) {
        val next = session.state.value?.let { find(kind, narrow, it) }
        if (next == null) return Toast.makeText(context, kind.nothing, Toast.LENGTH_SHORT).show()
        goOn(narrow, next, trail, kind == NextUnread.FOLLOWED_TOPIC, onNavigate)
    }

    /** Opens [next], which was found to follow [narrow]. The menu, the button and the swipe all go on this way. */
    fun goOn(narrow: Narrow, next: Conversation, trail: ConversationTrail?, onlyFollowed: Boolean = false, onNavigate: (Screen) -> Unit) {
        val realm = session.state.value
        if (realm != null && next is Conversation.Topic) {
            login.leftUnread.goOn(realm.unreads::ids, narrow.topic, topicsAfter(narrow, realm, onlyFollowed))
        }
        if (trail != null && narrow is Narrow.InConversation) trail.goOn(next) else onNavigate(next.toScreen())
    }

    /** Where a topic is that has moved since it was [left], or null if it's still there. */
    suspend fun findMoved(left: ConversationTrail.Left): Conversation? {
        val topic = left.screen.narrow.topic ?: return null
        session.status.first { it == ConnectionStatus.LIVE }
        return session.moves.find(topic, left.newest).takeIf { it != topic }
    }

    private fun find(kind: NextUnread, narrow: Narrow, realm: RealmState): Conversation? = when (kind) {
        NextUnread.DIRECT -> nextDirect(narrow, realm)

        NextUnread.TOPIC, NextUnread.FOLLOWED_TOPIC ->
            login.leftUnread.find(realm.unreads::ids, topicsAfter(narrow, realm, onlyFollowed = kind == NextUnread.FOLLOWED_TOPIC))
    }

    /** Whether there's a conversation to go on to from [narrow]. */
    fun hasNext(narrow: Narrow): Flow<Boolean> = session.state.filterNotNull().map { realm ->
        when (NextUnread.after(narrow)) {
            NextUnread.DIRECT -> nextDirect(narrow, realm) != null

            // Their order doesn't matter for that.
            NextUnread.TOPIC -> realm.unreadTopicsAfter(narrow.topic, narrow.channelId, false, { false }) { null }.isNotEmpty()

            else -> false
        }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    fun hasFollowed(narrow: Narrow): Boolean = session.state.value?.let { realm ->
        val here = (narrow as? Narrow.InConversation)?.conversation
        realm.unreads.byConversation.keys.any {
            it is Conversation.Topic && it != here && it.channelId in realm.channels && realm.visibility(it) == TopicVisibility.FOLLOWED
        }
    } == true

    private fun topicsAfter(narrow: Narrow, realm: RealmState, onlyFollowed: Boolean): List<Conversation.Topic> {
        val newest = session.store.newest.value.orEmpty()
        val folded = inbox.foldedNow(login.account)
        return realm.unreadTopicsAfter(narrow.topic, narrow.channelId, onlyFollowed, { it.isFolded(folded) }) { newest[it]?.id }
    }

    /** Those with the newest messages come first, and those before this one last (topic_generator.ts get_next_unread_pm_string). */
    private fun nextDirect(narrow: Narrow, realm: RealmState): Conversation.Direct? {
        val here = (narrow as? Narrow.InConversation)?.conversation
        val all = realm.recentDirect.entries.sortedByDescending { it.value }.map { it.key }
        val at = all.indexOf(here)
        return (all.drop(at + 1) + all.take(at.coerceAtLeast(0))).find { realm.unreads.count(it) > 0 && !realm.isMuted(it) }
    }
}

/** Reading a conversation changes what's unread several times in a row. */
private val UNTIL_SETTLED = 300.milliseconds

private val Narrow.topic get() = (this as? Narrow.InConversation)?.conversation as? Conversation.Topic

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
    isFolded: (ChannelGroup) -> Boolean,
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

    val (folded, open) = channelGroups().partition(isFolded)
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
    // Asked for from another thread too.
    private val firstUnread: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    /** The first of [topics] to go to. */
    fun find(unread: (Conversation) -> Set<Long>, topics: List<Conversation.Topic>): Conversation.Topic? =
        // If all were left before, it's their turn.
        topics.find { topic -> unread(topic).none { it in firstUnread } } ?: topics.firstOrNull()

    /** You go on from [here], to what [find] gave of these [topics], and pass over those before it. */
    fun goOn(unread: (Conversation) -> Set<Long>, here: Conversation.Topic?, topics: List<Conversation.Topic>) {
        here?.let(unread)?.minOrNull()?.let(firstUnread::add)
        val passed = topics.takeWhile { topic -> unread(topic).any { it in firstUnread } }
        for (topic in passed) firstUnread -= unread(topic)
    }
}
