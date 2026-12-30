package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.api.EmptyTopicException
import dev.ondt.zulix.core.api.PropagateMode
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.resolved
import dev.ondt.zulix.core.model.unresolved
import dev.ondt.zulix.core.store.LIVE
import dev.ondt.zulix.core.store.ShownTopics
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.channels.Channel as Signals

/** Where a message is among the messages of its topic, counted in the saved ones. */
data class TopicPlace(
    /** How many are older. */
    val older: Int,
    /** It and how many are newer. */
    val fromIt: Int,
    /** Whether [older] is all of them. */
    val hasOldest: Boolean,
    /** Whether [fromIt] is all of them. */
    val hasNewest: Boolean,
    /** Nothing more is on its way that would tell more. */
    val isSettled: Boolean,
) {
    /**
     * What the web app suggests to move (stream_popover.ts get_message_placement_in_conversation):
     * everything from the topic's first message, only this one from its last, and otherwise this
     * and later ones. Null while that isn't known. If it can't be found out, only this one.
     */
    val suggested: PropagateMode?
        get() = when {
            older == 0 && hasOldest -> PropagateMode.ALL
            fromIt > 1 && older > 0 -> PropagateMode.LATER
            older > 0 && hasNewest -> PropagateMode.ONE
            isSettled -> PropagateMode.ONE
            else -> null
        }

    fun count(mode: PropagateMode): Int = when (mode) {
        PropagateMode.ONE -> 1
        PropagateMode.LATER -> fromIt
        PropagateMode.ALL -> older + fromIt
    }

    /** Whether [count] is exact. If not, there are at least as many. */
    fun isExact(mode: PropagateMode): Boolean = when (mode) {
        PropagateMode.ONE -> true
        PropagateMode.LATER -> hasNewest
        PropagateMode.ALL -> hasNewest && hasOldest
    }

    /** Whether nothing stays in the topic, as far as is known. */
    fun isWhole(mode: PropagateMode): Boolean = when (mode) {
        PropagateMode.ONE -> count(PropagateMode.ALL) == 1 && isExact(PropagateMode.ALL)
        PropagateMode.LATER -> older == 0 && hasOldest
        PropagateMode.ALL -> true
    }
}

/** What to ask the server to move. A [topic] or [channelId] of null stays as it is in [from]. */
data class MessageMove(
    val messageId: Long,
    val from: Conversation.Topic,
    val mode: PropagateMode,
    val topic: String?,
    val channelId: Int?,
    val notifyOldTopic: Boolean,
    val notifyNewTopic: Boolean,
    /** Whether nothing stays in [from], so a feed of it becomes one of [to]. */
    val isWhole: Boolean,
) {
    val to: Conversation.Topic get() = Conversation.Topic(channelId ?: from.channelId, topic ?: from.topic)
}

/** What moving messages takes besides the call itself. It lives as long as the session. */
class MessageMoves internal constructor(private val session: ZulipSession) {
    /** What you chose the last time you moved something, as the web app keeps it until it's reloaded. */
    @Volatile var notifyOldTopic = false
        private set

    @Volatile var notifyNewTopic = true
        private set

    private val onlyOne = ConcurrentHashMap.newKeySet<Conversation.Topic>()

    /** Whether you chose to move only the one message the last time, which then is suggested in this topic again. */
    fun prefersOne(topic: Conversation.Topic): Boolean = topic in onlyOne

    fun chose(topic: Conversation.Topic, mode: PropagateMode) {
        if (mode == PropagateMode.ONE) onlyOne += topic else onlyOne -= topic
    }

    private val _news = MutableStateFlow<MessageMove?>(null)

    /** A move that was done, for the feeds to tell about, as its form is gone. */
    val news: StateFlow<MessageMove?> = _news.asStateFlow()

    /** Whether [news] is yours to tell: only one feed gets it. */
    fun take(news: MessageMove): Boolean = _news.compareAndSet(news, null)

    private val _whole = MutableSharedFlow<TopicMove>(extraBufferCapacity = 8)

    /** Your own moves of whole topics, as soon as the server did them. */
    val whole: SharedFlow<TopicMove> = _whole.asSharedFlow()

    /** Moves messages. If it [tells], [news] then has it for the feeds. */
    suspend fun move(move: MessageMove, tells: Boolean = true) {
        notifyOldTopic = move.notifyOldTopic
        notifyNewTopic = move.notifyNewTopic
        with(move) { session.api.moveMessages(messageId, mode, topic, channelId, notifyOldTopic, notifyNewTopic) }
        // A single message was the whole topic only if none came meanwhile, which the event tells.
        if (move.isWhole && move.mode != PropagateMode.ONE) wentWhole(move.from, move.to)
        if (tells) _news.value = move
    }

    /**
     * The newest message of [topic], which the server has to be told to change the whole topic (message_edit.ts
     * with_first_message_id). It's asked for, as a saved one may have been moved or deleted since.
     */
    suspend fun newestIn(topic: Conversation.Topic): Long? {
        val self = session.state.value?.selfUserId ?: return null
        return session.api.messages(Narrow.InConversation(topic), self, Anchor.Newest, before = 1, after = 0).messages.lastOrNull()?.id
    }

    /**
     * Where [topic] is now, which had the message [lastSeen] earlier: still there, where that message was moved to if nothing is
     * left there, or null if it's gone. If the server can't tell, it's still there.
     */
    suspend fun find(topic: Conversation.Topic, lastSeen: Long?): Conversation.Topic? = try {
        findOrThrow(topic, lastSeen)
    } catch (_: IOException) {
        topic
    } catch (_: ZulipException) {
        topic
    }

    /** Like [find], but throws an [IOException] or a [ZulipException] if the server can't tell. */
    suspend fun findOrThrow(topic: Conversation.Topic, lastSeen: Long?): Conversation.Topic? {
        val realm = session.state.value ?: return topic
        val isKnown = topic.channelId in realm.channels
        return try {
            // One from below the history may have been moved or deleted unseen.
            val saved = session.store.newest.value?.get(topic)?.takeIf { isKnown }
            if (saved != null && session.savedMessage(saved.id) != null) return topic
            if (isKnown && newestIn(topic) != null) return topic
            lastSeen?.let { session.api.message(it).toMessage(realm.selfUserId).conversation as? Conversation.Topic }
        } catch (e: ZulipException) {
            // 400 is how it refuses a message that's gone or that you may not read.
            if (e.httpStatus == 400) null else throw e
        }
    }

    /** Marks [topic] as resolved, or takes that back, with a notice there, as the web app (message_edit.ts do_toggle_resolve_topic). */
    suspend fun setResolved(topic: Conversation.Topic, resolved: Boolean) {
        val messageId = newestIn(topic) ?: throw EmptyTopicException()
        val to = if (resolved) topic.resolved() else topic.unresolved()
        rename(messageId, topic, to)
    }

    /** Gives all of [topic], which [messageId] is in, the name of [to], with a notice there. */
    suspend fun rename(messageId: Long, topic: Conversation.Topic, to: Conversation.Topic) {
        session.api.moveMessages(messageId, PropagateMode.ALL, to.topic, notifyOldTopic = false, notifyNewTopic = true)
        wentWhole(topic, to)
    }

    private fun wentWhole(from: Conversation.Topic, to: Conversation.Topic) {
        _whole.tryEmit(TopicMove(from, to, isYours = true, isWhole = true))
    }

    /** How many messages all of [topic] has: its [place] from the newest one. */
    fun wholePlace(topic: Conversation.Topic): Flow<TopicPlace> = flow {
        val saved = session.store.newest.value?.get(topic)?.id
        val newest = saved?.takeIf { session.savedMessage(it) != null } ?: try {
            newestIn(topic)
        } catch (_: IOException) {
            null
        } catch (_: ZulipException) {
            null
        }
        if (newest != null) emitAll(place(newest, topic))
    }

    /**
     * Where [messageId] is in [topic], and how that changes. If the saved messages don't tell
     * everything, this also fetches those around it, once.
     */
    fun place(messageId: Long, topic: Conversation.Topic): Flow<TopicPlace> = channelFlow {
        val narrow = Narrow.InConversation(topic)
        // What the fetch reached. In a channel you aren't in, no events tell what comes later.
        var foundOldest = false
        var foundNewest = false
        var isSettled = false
        val again = Signals<Unit>(Signals.CONFLATED)
        launch { session.store.changes.onSubscription { again.send(Unit) }.collect { again.send(Unit) } }
        var hasFetched = false
        for (signal in again) {
            val (older, fromIt) = session.store.countAround(topic, messageId)
            val span = session.state.value?.let { session.store.trusted(narrow, it).find(messageId) }
            val place = TopicPlace(
                older,
                fromIt.coerceAtLeast(1),
                hasOldest = foundOldest || span?.first == 0L,
                hasNewest = foundNewest || (span?.isLive == true && session.isStoreCurrent),
                isSettled,
            )
            val isComplete = place.hasOldest && place.hasNewest
            send(if (isComplete) place.copy(isSettled = true) else place)
            if (isComplete || hasFetched) continue
            hasFetched = true
            launch {
                try {
                    val result = fetchAround(messageId, narrow)
                    foundOldest = result?.foundOldest == true
                    foundNewest = result?.foundNewest == true
                } catch (_: IOException) {
                    // The move would fail too, and say why.
                } catch (_: ZulipException) {
                }
                isSettled = true
                again.send(Unit)
            }
        }
    }

    private suspend fun fetchAround(messageId: Long, narrow: Narrow) = withContext(session.confined) {
        val realm = session.state.value ?: return@withContext null
        session.store.fetchNarrow(
            session.api,
            narrow,
            Anchor.At(messageId),
            AROUND,
            AROUND,
            includeAnchor = true,
            realm,
        ).result
    }

    /** The people, not bots, who sent the messages of [topic], among the saved ones, and are still here. */
    suspend fun senders(topic: Conversation.Topic): Set<Int> = people(session.store.sendersFrom(topic, 0))

    /** The same for a move that starts from a message. */
    suspend fun senders(messageId: Long, senderId: Int, topic: Conversation.Topic, mode: PropagateMode): Set<Int> {
        val senders = when (mode) {
            PropagateMode.ONE -> emptySet()
            PropagateMode.LATER -> session.store.sendersFrom(topic, messageId)
            PropagateMode.ALL -> session.store.sendersFrom(topic, 0)
        }
        return people(senders + senderId)
    }

    private fun people(ids: Set<Int>): Set<Int> {
        val users = session.state.value?.users ?: return emptySet()
        return ids.filterTo(LinkedHashSet()) { id -> users[id]?.let { !it.isBot && it.isActive } == true }
    }

    /** Whether the general chat of a channel has messages, as far as this phone knows. */
    fun hasGeneralChat(channelId: Int): Boolean = session.store.topicLists.value[channelId]?.topics?.any { it.name.isEmpty() } == true ||
        session.store.newest.value?.containsKey(Conversation.Topic(channelId, "")) == true

    private companion object {
        const val AROUND = 100
    }
}

/** What stands in the way of a move, to be told. */
enum class MoveProblem {
    /** You may not start topics in the channel, and this would be a new one. */
    NEW_TOPIC,
    TOPIC_TIME_UP,
    CHANNEL_TIME_UP,
}

/** What the fields of the move form come to. */
data class MoveCheck(
    /** Where the messages would go. */
    val to: Conversation.Topic,
    /** Whether the topic can't be changed. */
    val isTopicFixed: Boolean,
    val isChannelFixed: Boolean,
    /** Whether an empty topic means the general chat there, and isn't just missing. */
    val allowsGeneralChat: Boolean,
    val problem: MoveProblem?,
    val canMove: Boolean,
    /** Whether [to] has messages already, so the two topics become one. */
    val merges: Boolean,
)

/**
 * Checks a move of messages from [from] to the topic typed as [typed] in the channel [channelId],
 * by the rules of the web app's form (stream_popover.ts build_move_topic_to_stream_popover).
 *
 * [sentAt] is when the message was sent that the move starts from, or null to leave the time limits
 * to the server, as the web app does for whole topics. Its form checks them only as it opens. Here
 * a field you haven't changed is fixed once its time is up, and one you have stays open, so that
 * you can put it back. Moving all messages may still go through then, or in part, so the server decides.
 *
 * Unlike the web app, this also notices that the topic exists when it keeps its name in another channel.
 */
fun RealmState.checkMove(
    from: Conversation.Topic,
    sentAt: Instant?,
    channelId: Int,
    typed: String,
    mode: PropagateMode,
    /** Those of the channel [channelId], or null until they're here. */
    topics: ShownTopics?,
    now: Instant,
): MoveCheck {
    val source = channel(from.channelId)
    val target = channel(channelId)
    val movesChannel = channelId != from.channelId
    val isTopicTimeUp = isMoveTimeUp(sentAt, messageRules.moveWithinChannelLimit, now)
    val isChannelTimeUp = isMoveTimeUp(sentAt, messageRules.moveBetweenChannelsLimit, now)
    val isChannelFixed = source == null || !canMoveOutOf(source) || (isChannelTimeUp && !movesChannel)
    if (source == null || target == null) {
        return MoveCheck(
            from,
            isTopicFixed = true,
            isChannelFixed,
            allowsGeneralChat = false,
            problem = null,
            canMove = false,
            merges = false,
        )
    }

    val mayChangeTopic = canMoveWithin(source) || canMoveWithin(target)
    val typedTopic = topicToSend(typed)
    val topic = when {
        target.isGeneralChatOnly -> ""
        !mayChangeTopic -> from.topic
        else -> typedTopic
    }
    val renames = topic != from.topic
    val to = Conversation.Topic(channelId, topic)
    val known = topics?.takeUnless { it.isFromHistory }?.topics
    val exists = topics?.topics?.any { it.name.equals(topic, ignoreCase = true) } == true
    val allowsGeneralChat = canUseGeneralChat(target, hasGeneralChat = known == null || known.any { it.name.isEmpty() })
    val problem = when {
        !canCreateTopics(target) && known != null && !exists -> MoveProblem.NEW_TOPIC
        mode == PropagateMode.ALL -> null
        movesChannel && isChannelTimeUp -> MoveProblem.CHANNEL_TIME_UP
        renames && isTopicTimeUp -> MoveProblem.TOPIC_TIME_UP
        else -> null
    }
    val isMissing = topic.isEmpty() && !allowsGeneralChat
    val canMove = problem == null && !isMissing && (movesChannel || renames) &&
        (!movesChannel || canMoveOutOf(source)) && !target.isArchived
    return MoveCheck(
        to = to,
        isTopicFixed = target.isGeneralChatOnly || !mayChangeTopic || (isTopicTimeUp && typedTopic == from.topic),
        isChannelFixed = isChannelFixed,
        allowsGeneralChat = allowsGeneralChat,
        problem = problem,
        canMove = canMove,
        // A change of only upper and lower case merges nothing.
        merges = canMove && mode != PropagateMode.ONE && exists && to != from,
    )
}

/**
 * The channels messages from [from] may move to, and its own: those you may post in, without
 * the ones whose topic rules don't fit if you can't change the topic. The ones you're in come first.
 */
fun RealmState.moveTargets(from: Conversation.Topic, sentAt: Instant?, now: Instant, hasGeneralChat: (Int) -> Boolean): List<Channel> {
    val source = channel(from.channelId) ?: return emptyList()
    val isTopicTimeUp = isMoveTimeUp(sentAt, messageRules.moveWithinChannelLimit, now)
    val mayRename = canMoveWithin(source)
    fun fits(channel: Channel): Boolean {
        if (channel.id == source.id) return true
        if (!canRead(channel) || !canPostIn(channel)) return false
        if (!isTopicTimeUp && (mayRename || canMoveWithin(channel))) return true
        return if (from.topic.isEmpty()) canUseGeneralChat(channel, hasGeneralChat(channel.id)) else !channel.isGeneralChatOnly
    }
    return (channels.values + otherChannels.values).filter(::fits)
        .sortedWith(compareBy({ it.id !in channels }, { it.name.lowercase() }))
}

/** How long until another of the time limits for moving a message passes, or null if none will. */
fun RealmState.nextMoveLimit(sentAt: Instant, now: Instant): Duration? =
    listOf(messageRules.moveWithinChannelLimit, messageRules.moveBetweenChannelsLimit)
        .map { moveTimeLeft(sentAt, it, now) + GRACE }
        .filter { it.isPositive() && it.isFinite() }.minOrNull()

private fun RealmState.isMoveTimeUp(sentAt: Instant?, limit: Duration?, now: Instant): Boolean =
    sentAt != null && !(moveTimeLeft(sentAt, limit, now) + GRACE).isPositive()

/** What the server calls the general chat, whose topic is empty, where it can't say so, as in a push. No other topic can have this name. */
const val GENERAL_CHAT = "general chat"

/** As the server reads a topic's name: both of these are the general chat, whose name is empty. */
fun topicToSend(typed: String): String = typed.trim().let { if (it == GENERAL_CHAT || it == "(no topic)") "" else it }

/** What the web app's form allows past a time limit. The server allows 20 seconds. */
private val GRACE = 5.seconds
