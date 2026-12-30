package dev.ondt.zulix.ui.feed

import android.content.Context
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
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
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

/** What to go on with once you've read a conversation: the web app's keys N, Shift+N and P. */
internal enum class NextUnread(@param:StringRes val label: Int, @param:DrawableRes val icon: Int, @param:StringRes val nothing: Int) {
    TOPIC(R.string.next_unread_topic, R.drawable.ic_symbol_arrow_forward, R.string.next_unread_topic_none),
    FOLLOWED_TOPIC(R.string.next_unread_followed, R.drawable.ic_follow, R.string.next_unread_followed_none),
    DIRECT(R.string.next_unread_direct, R.drawable.ic_symbol_arrow_forward, R.string.next_unread_direct_none),

    /** From a channel's feed, where the web app goes to one of the topics you've just read there. */
    CHANNEL(R.string.next_unread, R.drawable.ic_symbol_arrow_forward, R.string.next_unread_channel_none),
    ;

    companion object {
        /** What follows a feed of [narrow], or null for one of many channels (filter.ts can_show_next_unread_topic_conversation_button). */
        fun after(narrow: Narrow): NextUnread? = when {
            narrow == Narrow.AllDirect || (narrow as? Narrow.InConversation)?.conversation is Conversation.Direct -> DIRECT
            narrow is Narrow.InConversation -> TOPIC
            narrow is Narrow.InChannel -> CHANNEL
            else -> null
        }
    }
}

/**
 * The menu items that go from a feed of [narrow] to what's unread next, which is of the given [kind]. The one for followed topics
 * is there only if there's any to go to, as the menu opens.
 */
@Composable
internal fun nextUnreadActions(
    narrow: Narrow,
    isMenuOpen: Boolean,
    onNavigate: (Screen) -> Unit,
    kind: NextUnread? = NextUnread.after(narrow),
    viewModel: NextUnreadViewModel = hiltViewModel(),
): List<MenuAction> {
    val context = LocalContext.current
    val trail = LocalConversationTrail.current
    // Asked as the menu opens.
    val hasPrevious = remember(trail, narrow, isMenuOpen) { isMenuOpen && kind != null && trail?.previous != null }
    val isInChannels = narrow.channelId != null
    val hasFollowed = remember(narrow, isMenuOpen) { isMenuOpen && isInChannels && viewModel.hasFollowed(narrow) }
    return listOfNotNull(kind, NextUnread.FOLLOWED_TOPIC.takeIf { hasFollowed }).map {
        MenuAction(stringResource(it.label), it.icon) { viewModel.goOn(it, narrow, context, trail, onNavigate) }
    } + listOfNotNull(
        MenuAction(stringResource(R.string.previous_conversation), R.drawable.ic_symbol_arrow_back) { trail?.goToPrevious() }
            .takeIf { hasPrevious },
    )
}

@HiltViewModel
internal class NextUnreadViewModel @Inject constructor(shown: ShownLogin, private val inbox: InboxSettings, private val goingOn: GoingOn) :
    ViewModel() {
    private val login = shown.get()
    private val session = login.session

    val choices: StateFlow<GoingOnChoices> = goingOn.choices
    val knowsHold: StateFlow<Boolean> = goingOn.knowsHold

    /** Of the feed that this belongs to. */
    val memory = ReadingMemory()

    fun setKnowsHold() = goingOn.setKnowsHold()

    /**
     * [here] with what's unread after it, or with null if nothing is. It follows what's read and arrives a moment
     * later, as the screen of each is built.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun nextAfter(here: Narrow, trail: ConversationTrail?): Flow<Pair<Narrow, Narrow?>> = combine(
        session.state.filterNotNull(),
        snapshotFlow { trail?.aheadOf(here) },
    ) { realm, _ -> nextOf(here, trail, realm) }.distinctUntilChanged().mapLatest {
        delay(UNTIL_SETTLED)
        here to it
    }.flowOn(Dispatchers.Default)

    /** What's unread after [here], at once. */
    fun nextNow(here: Narrow, trail: ConversationTrail?): Narrow? = session.state.value?.let { nextOf(here, trail, it) }

    private fun nextOf(here: Narrow, trail: ConversationTrail?, realm: RealmState): Narrow? =
        NextUnread.after(here)?.let { nextOf(it, here, trail, realm) }

    /** What you went back from comes first, read or not. Only the next followed topic is always an unread one. */
    private fun nextOf(kind: NextUnread, here: Narrow, trail: ConversationTrail?, realm: RealmState): Narrow? =
        trail?.aheadOf(here)?.takeIf { kind != NextUnread.FOLLOWED_TOPIC } ?: find(kind, here, trail, realm)

    /** Whether something in [narrow] is still unread, to go there. */
    fun isUnread(narrow: Narrow): Flow<Boolean> =
        session.state.filterNotNull().map { it.unreadIn(narrow).any() }.distinctUntilChanged().flowOn(Dispatchers.Default)

    /** Opens the next of the [kind] after [narrow], or says that there's none. */
    fun goOn(kind: NextUnread, narrow: Narrow, context: Context, trail: ConversationTrail?, onNavigate: (Screen) -> Unit) {
        val next = session.state.value?.let { nextOf(kind, narrow, trail, it) }
        if (next == null) return Toast.makeText(context, kind.nothing, Toast.LENGTH_SHORT).show()
        goOn(narrow, next, trail, kind == NextUnread.FOLLOWED_TOPIC, onNavigate = onNavigate)
    }

    /**
     * Opens [next], which was found to follow [narrow]. The menu, the button and the swipe all go on this way. [isReading] with the
     * button, which then goes through that one's messages.
     */
    fun goOn(
        narrow: Narrow,
        next: Narrow,
        trail: ConversationTrail?,
        onlyFollowed: Boolean = false,
        isReading: Boolean = false,
        onNavigate: (Screen) -> Unit,
    ) {
        val realm = session.state.value
        if (realm != null && next.topic != null && trail?.aheadOf(narrow) != next) {
            login.leftUnread.goOn(realm.unreads::ids, narrow.topic, topicsAfter(narrow, trail, realm, onlyFollowed))
        }
        if (trail?.goOn(next, isReading) != true) onNavigate(Screen.Feed(next))
    }

    /** Where a topic is that has moved since it was [left], or null if it's still there. */
    suspend fun findMoved(left: ConversationTrail.Left): Conversation? {
        val topic = left.screen.narrow.topic ?: return null
        session.status.first { it == ConnectionStatus.LIVE }
        return session.moves.find(topic, left.newest).takeIf { it != topic }
    }

    /**
     * Those that were [left] whose topic has nothing left in it, with the topic it was moved to, or with null if it was deleted.
     * The server is asked only about topics without a saved message that's sure to be there, once for each.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun goneFrom(left: Flow<List<ConversationTrail.Left>>): Flow<Map<Narrow, Narrow?>> {
        // Where each is. Looked for again once it loses its last saved message or has one again, and after a time without a connection.
        val found = HashMap<LeftTopic, Conversation.Topic?>()
        val subscribed = session.state.filterNotNull().map { it.channels.keys }.distinctUntilChanged()
        return combine(left, session.store.newest.filterNotNull(), subscribed, session.status) { all, newest, channels, status ->
            val topics = all.mapNotNullTo(LinkedHashSet()) {
                it.screen.narrow.topic?.let { topic -> LeftTopic(topic, it.newest, topic in newest, topic.channelId in channels) }
            }
            topics to (status == ConnectionStatus.LIVE)
        }.distinctUntilChanged().mapLatest { (topics, isLive) ->
            if (!isLive) {
                found.clear()
                if (topics.isNotEmpty()) awaitCancellation()
            }
            found.keys.retainAll(topics)
            for (it in topics) {
                if (it in found) continue
                try {
                    found[it] = session.moves.findOrThrow(it.topic, it.newest)
                } catch (_: IOException) {
                    // Looked for again with the next change.
                } catch (_: ZulipException) {
                }
            }
            topics.filter { it in found && found[it] != it.topic }
                // In others it may be only the newest message that's gone.
                .filter { found[it] != null || it.isSubscribed }
                // If one entry of a topic tells where it was moved, that counts.
                .sortedBy { found[it] != null }
                .associate<LeftTopic, Narrow, Narrow?> { Narrow.InConversation(it.topic) to found[it]?.let(Narrow::InConversation) }
        }.flowOn(Dispatchers.Default)
    }

    private data class LeftTopic(val topic: Conversation.Topic, val newest: Long?, val isSaved: Boolean, val isSubscribed: Boolean)

    /** The newest saved message of a topic. */
    fun newestIn(narrow: Narrow): Long? = narrow.topic?.let { session.store.newest.value?.get(it)?.id }

    /** Whether you can still see the channel that [narrow] is in, if it's in one. */
    fun isThere(narrow: Narrow): Boolean {
        val channelId = narrow.channelId ?: return true
        return session.state.value?.let { it.channel(channelId) != null } ?: true
    }

    private fun find(kind: NextUnread, narrow: Narrow, trail: ConversationTrail?, realm: RealmState): Narrow? = when (kind) {
        NextUnread.DIRECT -> nextDirect(narrow, trail, realm)?.let(Narrow::InConversation)

        NextUnread.CHANNEL -> narrow.channelId?.let { nextChannel(it, trail, realm) }?.let(Narrow::InChannel)

        NextUnread.TOPIC, NextUnread.FOLLOWED_TOPIC ->
            login.leftUnread.find(realm.unreads::ids, topicsAfter(narrow, trail, realm, onlyFollowed = kind == NextUnread.FOLLOWED_TOPIC))
                ?.let(Narrow::InConversation)
    }

    fun hasFollowed(narrow: Narrow): Boolean = session.state.value?.let { realm ->
        val here = (narrow as? Narrow.InConversation)?.conversation
        realm.unreads.byConversation.keys.any {
            it is Conversation.Topic && it != here && it.channelId in realm.channels && realm.visibility(it) == TopicVisibility.FOLLOWED
        }
    } == true

    /** Without those you came through on the way here, unless more has arrived there since, so that it doesn't go in circles. */
    private fun topicsAfter(narrow: Narrow, trail: ConversationTrail?, realm: RealmState, onlyFollowed: Boolean): List<Conversation.Topic> {
        val newest = session.store.newest.value.orEmpty()
        val folded = inbox.foldedNow(login.account)
        return realm.unreadTopicsAfter(narrow.topic, narrow.channelId, onlyFollowed, { it.isFolded(folded) }) { newest[it]?.id }
            .filterNot { trail.hasPassed(Narrow.InConversation(it), realm) }
    }

    /** The channel with something unread that's next below [here] in the list of channels, and then from its top. */
    private fun nextChannel(here: Int, trail: ConversationTrail?, realm: RealmState): Int? {
        val folded = inbox.foldedNow(login.account)
        val unread = realm.unreads.byConversation.keys.mapNotNullTo(HashSet()) { conversation ->
            (conversation as? Conversation.Topic)?.takeIf { !realm.isMuted(it) }?.channelId
        }
        return realm.channelsAfter(here) { it.isFolded(folded) }
            .find { it != here && it in unread && !trail.hasPassed(Narrow.InChannel(it), realm) }
    }

    /** Those with the newest messages come first, and those before this one last (topic_generator.ts get_next_unread_pm_string). */
    private fun nextDirect(narrow: Narrow, trail: ConversationTrail?, realm: RealmState): Conversation.Direct? {
        val here = (narrow as? Narrow.InConversation)?.conversation
        val all = realm.recentDirect.entries.sortedByDescending { it.value }.map { it.key }
        val at = all.indexOf(here)
        return (all.drop(at + 1) + all.take(at.coerceAtLeast(0))).find {
            realm.unreads.count(it) > 0 && !realm.isMuted(it) && !trail.hasPassed(Narrow.InConversation(it), realm)
        }
    }

    private fun ConversationTrail?.hasPassed(narrow: Narrow, realm: RealmState): Boolean {
        val newest = this?.passed?.get(narrow) ?: return false
        return realm.unreadIn(narrow).none { it > newest }
    }
}

/** The unread messages of a conversation or channel. */
internal fun RealmState.unreadIn(narrow: Narrow): Sequence<Long> = when (narrow) {
    is Narrow.InConversation -> unreads.ids(narrow.conversation).asSequence()

    is Narrow.InChannel -> unreads.byConversation.keys.asSequence()
        .filter { it is Conversation.Topic && it.channelId == narrow.channelId && !isMuted(it) }.flatMap(unreads::ids)

    else -> emptySequence()
}

/** The unread messages that a feed of [narrow] shows, as far as that's known without the server. */
internal fun RealmState.unreadShownIn(narrow: Narrow): Sequence<Long> = when (narrow) {
    Narrow.Mentions -> unreads.mentions.asSequence().filter { id -> unreads.conversationOf(id)?.let { !leavesOut(it, narrow) } == true }

    Narrow.Starred -> starred.asSequence().filter { it in unreads }

    else -> unreads.byConversation.keys.asSequence().flatMap { conversation ->
        when {
            showsAllOf(conversation, narrow) -> unreads.ids(conversation)

            // Of a muted topic, the feed of its channel has only what mentions you.
            showsMentionsOf(conversation, narrow) -> unreads.ids(conversation).filter { it in unreads.mentions }

            else -> emptyList()
        }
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

    val rest = here?.let { byChannel[it.channelId].orEmpty().partition { topic -> newestOf(topic) < newestOf(it) } }
        ?.let { (older, newer) -> older + newer } ?: byChannel[channelId].orEmpty()
    return (rest + channelsAfter(channelId, isFolded).flatMap { byChannel[it].orEmpty() }).distinct()
}

/** The channels below [here] in their list, then those from its top, and those in folded sections last. */
private fun RealmState.channelsAfter(here: Int?, isFolded: (ChannelGroup) -> Boolean): List<Int> {
    val (folded, open) = channelGroups().partition(isFolded).toList().map { groups ->
        groups.flatMap { it.all }.map { it.channel.id }
    }
    return (open.drop(open.indexOf(here) + 1) + open + folded).distinct()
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
