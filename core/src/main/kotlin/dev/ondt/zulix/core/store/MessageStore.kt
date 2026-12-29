package dev.ondt.zulix.core.store

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.api.ApiMessage
import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.api.MessagesResult
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.MessageFlag
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.Reaction
import dev.ondt.zulix.core.model.withReaction
import dev.ondt.zulix.core.model.withoutReaction
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.Task
import dev.ondt.zulix.core.session.Tasks
import dev.ondt.zulix.core.session.isResolvingOnly
import dev.ondt.zulix.core.session.movedTo
import dev.ondt.zulix.core.widget.Submessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.completeWith
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * How much history to keep, and how fast to fetch it. The defaults are the web app's
 * (web/src/message_fetch.ts): at least [minimum] messages, then on until [maximum]
 * or [days] back, whichever comes first.
 */
data class HistoryLimits(
    val firstBatch: Int = 1000,
    val batch: Int = 2000,
    val minimum: Int = 9000,
    val maximum: Int = 25000,
    val days: Int = 180,
    val delay: Duration = 150.milliseconds,
    /** Saved messages fetched again at each start, because recent messages change most. */
    val refresh: Int = 400,
    /** New messages fetched at each start before it counts as a gap. */
    val catchUp: Int = 1000,
    /** Messages kept outside the continuous history: older pages, old starred ones, previews of old topics. */
    val extra: Int = 5000,
    /** Messages kept in all, whatever else says. */
    val cap: Int = 30000,
    /** Of each conversation opened lately, the newest this many are kept whatever the limits. */
    val openedKept: Int = 500,
    /** Messages fetched at once when older ones are asked for beyond the limits ([MessageStore.loadOlder]). */
    val olderAtOnce: Int = 10000,
    /** Pruning waits until nothing was read for a screen or fetched for this long. */
    val quiet: Duration = 30.seconds,
)

/** Whether older history is being fetched. */
sealed interface OlderLoad {
    data object None : OlderLoad
    data object Loading : OlderLoad

    /** What was asked for with [MessageStore.loadOlder] didn't come, or not all of it. */
    data class Failed(val error: Exception) : OlderLoad
}

/** What one commit of the [MessageStore] changed, for what shows messages to follow. */
data class Change(
    /** Counts commits, so that a collector that fell behind can tell. */
    val version: Long,
    val inserted: Map<Long, InsertedRow>,
    /** Rows that changed in any way, moved ones included. */
    val updated: Set<Long>,
    val deleted: Set<Long>,
    /** Of [updated], those now in another conversation. */
    val moved: Map<Long, Conversation>,
    /** Narrows, by [NarrowKey], whose spans changed. */
    val spans: Set<String>,
    /** Every op the store was asked for up to this one is in, as numbered by [MessageStore.onEvent] and [MessageStore.readAt]. */
    val upTo: Long,
    /** What [DbChanges.left] says: moves that no event told of. */
    val left: Map<String, Set<Conversation>> = emptyMap(),
)

/** The saved messages couldn't be read or written. Callers treat it as they do a server they can't reach. */
class StoreException(cause: Exception) : IOException("The saved messages can't be used: $cause", cause)

/**
 * The account's messages, saved on the phone so the deep download happens once, and the one
 * way they're written: live events and those of a drained queue, catch-up, backfill and repair
 * all go through here, in order.
 *
 * A start fetches what's new since the newest saved message, together with the last
 * [HistoryLimits.refresh] saved ones in case they changed. Then the history grows backwards
 * in batches until it reaches the limits. About once a day it's pruned to them, while nothing
 * else goes on. Events keep it current, including those a lasting event queue held while the
 * app wasn't running. When events were missed, [markGap] has the saved history fetched again, batch by batch, but only on networks
 * that don't count data. Every fetched range replaces what was saved in that range, so
 * messages that were deleted, moved, edited or reacted to meanwhile come right.
 *
 * Messages are saved whole: HTML, flags, reactions and when they were edited or moved.
 *
 * Fetching runs on the session's dispatcher; the database is only touched on [storeDispatcher],
 * one op at a time, so the order of writes is the order they were asked for. Ops that queue
 * up while one runs are run together in one transaction; after it commits, the store tells
 * [changes] and brings the lists up to date for the conversations it changed. HTML is parsed
 * for previews on [parsing], before a write is queued, so transactions stay short.
 *
 * The store keeps "spans" per narrow: ranges of IDs where it holds every message of the
 * narrow (see Spans.kt). So far only the one of all your messages, [NarrowKey.ALL], which
 * every fetch of all messages extends. It stays open at the top while events keep it current,
 * as long as the next start's catch-up is done; a gap closes it and marks what's below unchecked.
 *
 * The server sends no event when messages are restored, nor when some come from a channel with protected history to one with
 * public history that you're in, if they never reached you. So those stay missing until their range is fetched again. In a
 * channel with public history, a window does that as it opens, once after each daily download ([MessageWindow]). Elsewhere,
 * where only restored ones can be missing, it takes a gap.
 */
class MessageStore(
    private val db: MessageDb,
    private val scope: CoroutineScope,
    /** The session's own dispatcher, which runs one thing at a time. */
    private val confined: CoroutineDispatcher,
    storeDispatcher: CoroutineDispatcher,
    /** Where to parse HTML, which takes a while for a batch: not the store's thread, nor [confined]. */
    private val parsing: CoroutineDispatcher,
    private val now: () -> Long,
    private val limits: HistoryLimits = HistoryLimits(),
    private val onError: (Throwable) -> Unit = {},
    /** Whether the phone is on Wi-Fi or another network that doesn't count data. */
    private val unmetered: Flow<Boolean> = flowOf(true),
    /** What you changed that the server hasn't confirmed, which a fetch doesn't undo either. */
    private val localChanges: LocalChanges = LocalChanges.None,
    /**
     * Asked on [confined] before pruning, for the messages open screens show, which stay. From
     * then on, the screens may only count on those, and on what [trusted] says.
     */
    private val hold: () -> Set<Long> = { emptySet() },
    /** Where the catch-up shows that it's under way. */
    private val tasks: Tasks = Tasks(),
) {
    /**
     * [done] runs once the transaction [run] was part of is over, with what made it fail, if it
     * did: then nothing of it was saved.
     */
    private class Op(
        val writes: Boolean,
        val run: MessageDb.() -> Unit,
        /** Whether to run it again if its transaction failed, by itself: it only reads. */
        val runsAgain: Boolean = false,
        /** Whether somebody waits for how it went. If not, a failure means the store misses something. */
        val isWaitedFor: Boolean = false,
        val done: ((Exception?) -> Unit)? = null,
    ) {
        var seq = 0L
    }

    /** Set on the store's thread when a write that nobody waits for failed, such as an event's. */
    @Volatile
    var missesWrites = false
        private set

    /** The number of the last op asked for. Guarded by [ops]. */
    private var lastSeq = 0L

    /** Asks for [op], returning its number: ops run in that order. */
    private fun send(op: Op): Long = synchronized(ops) {
        op.seq = ++lastSeq
        ops.trySend(op)
        op.seq
    }

    private val ops = Channel<Op>(Channel.UNLIMITED)

    /** Only changed on the store's dispatcher, together with the store. */
    @Volatile private var meta: HistoryMeta? = null

    private val _newest = MutableStateFlow<Map<Conversation, Message>?>(null)

    /** The newest saved message of every conversation. Null until read from the store. */
    val newest: StateFlow<Map<Conversation, Message>?> = _newest.asStateFlow()

    private val _from = MutableStateFlow<Long?>(null)

    /**
     * Where the continuous history starts. Saved messages below it were fetched one by one,
     * as the newest of older conversations. Null while nothing is saved.
     */
    val from: StateFlow<Long?> = _from.asStateFlow()

    private val _since = MutableStateFlow<Instant?>(null)

    /** When the oldest message of the continuous history was sent. Null while there's none. */
    val since: StateFlow<Instant?> = _since.asStateFlow()

    private val _senders = MutableStateFlow<Map<Conversation, List<Int>>>(emptyMap())

    /**
     * Who wrote in each saved conversation, most recent first, like the web app's recent_senders.ts:
     * the people a list of recent conversations shows. Changes with [newest].
     */
    val senders: StateFlow<Map<Conversation, List<Int>>> = _senders.asStateFlow()

    private val _changes = MutableSharedFlow<Change>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * What each commit changed, as it happens. A collector that falls far behind misses some,
     * which [Change.version] shows; then it should read what it shows again.
     */
    val changes: SharedFlow<Change> = _changes.asSharedFlow()

    private var version = 0L

    /** Which topics have links to which others, as far as the saved messages go. The server keeps no such list. */
    val links = ConversationLinks(this, onError)

    /** Every narrow's spans, by [NarrowKey]. Only touched on the store's thread, and saved in the same transaction. */
    private var spanState: Map<String, Spans> = emptyMap()
    private val changedSpans = HashSet<String>()

    private val _spans = MutableStateFlow<Map<String, Spans>>(emptyMap())

    /** Every narrow's spans as of the last commit, by [NarrowKey]. */
    val spans: StateFlow<Map<String, Spans>> = _spans.asStateFlow()

    /** The database's [MessageDb.generation] the store's state is from. */
    private var generation = 0

    private val wasReset = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Whether the database was made anew since the last call, because its file went, so that
     * the session starts over: what was saved is gone, the event queue included.
     */
    fun takeReset(): Boolean = wasReset.getAndSet(false)

    /** Forgets what the store's thread knew of a database that's gone. */
    private fun forgetAll() {
        meta = null
        spanState = emptyMap()
        receivedState = emptyMap()
        changedSpans.clear()
        isPublished = false
        topicState = emptyMap()
        changedTopics += loadedTopics
        starredMissing = emptySet()
        missesWrites = false // everything is fetched anew
        wasReset.set(true)
        links.startOver()
    }

    /** Runs [batch] in one transaction, then tells what changed. On the store's thread. */
    private fun run(batch: List<Op>) {
        if (db.generation != generation) {
            generation = db.generation
            forgetAll()
        }
        var failure: Exception? = null
        try {
            db.transaction {
                for (op in batch) {
                    try {
                        op.run(db)
                    } catch (e: Exception) {
                        onError(e) // a cache: going without beats stopping
                        if (op.writes) missesWrites = true
                    }
                }
            }
        } catch (e: Exception) {
            onError(e)
            failure = e
            if (batch.any { it.writes && !it.isWaitedFor }) missesWrites = true
            // Rolled back: what's known of the messages is as the database has it.
            changedSpans += spanState.keys
            meta = runCatching { db.meta() }.getOrDefault(meta)
            spanState = runCatching { db.spans() }.getOrDefault(spanState)
            receivedState = runCatching { db.receivedFrom() }.getOrDefault(receivedState)
            changedSpans += spanState.keys
            changedTopics += loadedTopics
            // What was read may be of writes that didn't stay.
            for (op in batch) if (op.runsAgain) runCatching { db.transaction { op.run(db) } }.onFailure { (it as? Exception)?.let(onError) }
        }
        if (db.generation != generation) {
            generation = db.generation
            forgetAll()
            runCatching { db.takeChanges() }
            publish(null)
            publishTopics()
        } else if (batch.any { it.writes }) {
            commit(batch.maxOf { it.seq })
        }
        batch.forEach { it.done?.invoke(failure) }
    }

    private fun commit(upTo: Long) {
        val changes = runCatching { db.takeChanges() }.onFailure(onError).getOrNull()
        publish(changes)
        links.onChange(changes, db)
        if (starredMissing.isNotEmpty() && changes != null) starredMissing -= changes.inserted.keys
        starredHoles = starredMissing
        _spans.value = spanState
        _receivedFrom.value = receivedState
        publishTopics()
        if (changes == null || (changes.isEmpty() && changedSpans.isEmpty())) return
        _changes.tryEmit(
            Change(++version, changes.inserted, changes.updated, changes.deleted, changes.moved, changedSpans.toSet(), upTo, changes.left),
        )
        changedSpans.clear()
    }

    /** Changes a narrow's spans, saving them in the transaction under way. */
    private fun MessageDb.updateSpans(narrow: String, change: (Spans) -> Spans) {
        val old = spanState[narrow] ?: Spans.EMPTY
        val new = change(old)
        if (new == old) return
        setSpans(narrow, new)
        spanState = if (new.isEmpty()) spanState - narrow else spanState + (narrow to new)
        changedSpans += narrow
    }

    // region Lists

    /** What the lists show of each conversation, by key, and its newest message as a [Message]. */
    private val newestByKey = HashMap<String, Pair<ListedConversation, Message>>()
    private var isPublished = false

    /** [newestByKey]'s values, newest first, as [newest] has them. */
    private var newestInOrder: List<Pair<ListedConversation, Message>> = emptyList()

    /** What [setNewest] took out of [newestByKey] and put in since [newestInOrder] was last brought up to date. */
    private val newestGone = Collections.newSetFromMap(IdentityHashMap<Pair<ListedConversation, Message>, Boolean>())
    private val newestCame = ArrayList<Pair<ListedConversation, Message>>()

    /**
     * Brings [newest] and [senders] up to date. After the first time, only for the conversations
     * [changes] touched.
     */
    private fun publish(changes: DbChanges?) {
        try {
            if (changes == null || !isPublished) {
                setNewest(newestByKey.keys.toSet(), db.conversations())
                isPublished = true
            } else if (changes.conversations.isNotEmpty()) {
                setNewest(changes.conversations, db.conversations(changes.conversations))
            }
        } catch (e: Exception) {
            onError(e)
            return
        }
        _senders.value = newestByKey.values.associate { (row, _) -> row.conversation to row.senders }
        _newest.value = newestInOrder().associate { (row, message) -> row.conversation to message }
        // Last: once it's there, no conversations in [newest] means that there are none.
        val from = meta?.from
        if (from != _from.value || _since.value == null) _since.value = from?.let(::sentAt)
        _from.value = from
    }

    /** When the first saved message from this ID on was sent. */
    private fun sentAt(from: Long): Instant? = try {
        val time = db.timestamp(from) ?: db.allIds().let { it.getOrNull(it.indexFrom(from)) }?.let(db::timestamp)
        time?.let(Instant::ofEpochSecond)
    } catch (e: Exception) {
        onError(e)
        null
    }

    /**
     * [newestByKey]'s values, newest first. With thousands of conversations and a message a
     * second, sorting them all each time adds up, so only what changed is sorted, and merged
     * into the rest, which is in order already.
     */
    private fun newestInOrder(): List<Pair<ListedConversation, Message>> {
        val newestFirst = compareByDescending<Pair<ListedConversation, Message>> { it.first.id }
        val came = newestCame.filter { it !in newestGone }.sortedWith(newestFirst)
        val kept = newestInOrder.filter { it !in newestGone }
        newestGone.clear()
        newestCame.clear()
        val merged = ArrayList<Pair<ListedConversation, Message>>(kept.size + came.size)
        var i = 0
        var j = 0
        while (i < kept.size || j < came.size) {
            merged += if (j == came.size || (i < kept.size && newestFirst.compare(kept[i], came[j]) <= 0)) kept[i++] else came[j++]
        }
        newestInOrder = merged
        return merged
    }

    private fun setNewest(keys: Set<String>, rows: List<ListedConversation>) {
        val old = keys.mapNotNull { newestByKey.remove(it) }
        val oldById = old.associateBy { it.first.id }
        // Keep the same objects for what didn't change, so screens can skip them.
        val kept = Collections.newSetFromMap(IdentityHashMap<Pair<ListedConversation, Message>, Boolean>())
        for (row in rows) {
            // A topic is the same whatever its case, but shows as it's written now.
            val same = oldById[row.id]?.takeIf { it.first == row && it.first.conversation.toString() == row.conversation.toString() }
            val entry = same ?: (row to row.toMessage())
            newestByKey.put(MessageCodec.key(row.conversation), entry)?.let { replaced -> if (replaced !== entry) newestGone += replaced }
            if (same != null) kept += same else newestCame += entry
        }
        old.filterNot { it in kept }.forEach { newestGone += it }
    }

    // endregion

    private fun post(op: MessageDb.() -> Unit): Long = send(Op(writes = true, op))

    /** Runs [block] on the store after everything asked before it, and returns once its transaction is over. */
    internal suspend fun <T> read(writes: Boolean = false, runsAgain: Boolean = !writes, block: MessageDb.() -> T): T =
        ask(writes, runsAgain, block).first

    /**
     * Runs [block] on the store after everything asked before it, and returns once its
     * transaction is over, with the op's number: what it read is as of every op before it.
     * Throws [StoreException] if the database can't be read or written, for example because the
     * phone's storage is full.
     */
    suspend fun <T> readAt(block: MessageDb.() -> T): Pair<T, Long> {
        reads.incrementAndGet()
        return ask(writes = false, runsAgain = true, block)
    }

    private suspend fun <T> ask(writes: Boolean, runsAgain: Boolean, block: MessageDb.() -> T): Pair<T, Long> {
        val result = CompletableDeferred<T>()
        var value: Result<T>? = null
        val op = Op(writes, run = { value = runCatching { block() } }, runsAgain, isWaitedFor = true) { failure ->
            val read = value.takeIf { failure == null || runsAgain } ?: Result.failure(failure ?: IllegalStateException("Not run"))
            read.onSuccess(result::complete).onFailure { error ->
                result.completeExceptionally(if (error is Exception) StoreException(error) else error)
            }
        }
        val seq = send(op)
        return result.await() to seq
    }

    // region Events and flags

    /** What the events seen while a fetch was out do to the store, in order. */
    private class Missed : ArrayList<MessageDb.() -> Unit>() {
        /** The new messages among them. Read on the store's thread too. */
        val came: MutableSet<Long> = ConcurrentHashMap.newKeySet()

        /** False once a [restart] came in between, as some may be missing then. */
        @Volatile var hasAll = true
    }

    /** One for each fetch. Only touched on [confined]. */
    private val missedByFetch = ArrayList<Missed>()

    /**
     * Keeps the store current. Call it on [confined], for every live event, in order. Returns
     * the number of the op that applies it, or null if it changes nothing here.
     */
    fun onEvent(event: Event, selfUserId: Int, historyPublic: (Int) -> Boolean? = { null }): Long? {
        if (event is Event.NewMessage) {
            missedByFetch.forEach { it.came += event.message.id }
            cameSinceJoined?.add(event.message.id)
        }
        return effectOf(event, selfUserId, historyPublic)?.let { (effect, holes) -> record(effect, holes) }
    }

    /**
     * For an event from the queue of an earlier run, drained after this run's register. Its
     * read and starred flags are older than register's, which [reconcile] brought in, so
     * events for those are left out, and a new message takes them from [now]: register's lists
     * and the live events since. Everything else applies as it would live, the other flags too,
     * which register says nothing about. [applied] runs on
     * the store's thread once the op that applies it is done, unless it changes nothing here.
     */
    fun onDrainedEvent(event: Event, selfUserId: Int, now: RealmState, applied: (() -> Unit)? = null): Long? {
        val historyPublic = { channelId: Int -> now.channels[channelId]?.historyPublicToSubscribers }
        var holes: MoveHoles? = null
        val effect: MessageDb.() -> Unit = when (event) {
            is Event.UpdateFlags if event.flag == MessageFlag.READ || event.flag == MessageFlag.STARRED -> return null

            is Event.NewMessage -> {
                val row = StoredMessage.from(event.message, selfUserId, event.flags)
                val id = row.id
                missedByFetch.forEach { it.came += id }
                cameSinceJoined?.add(id)
                val flags = row.flags and (MessageFlags.READ or MessageFlags.STARRED).inv() or
                    (if (id in now.unreads) 0 else MessageFlags.READ) or (if (id in now.starred) MessageFlags.STARRED else 0)
                (
                    {
                        upsert(listOf(row.copy(flags = flags)))
                        listed(row)
                    }
                    )
            }

            else -> effectOf(event, selfUserId, historyPublic)?.also { holes = it.second }?.first ?: return null
        }
        return record(effect, holes, applied)
    }

    /** [holes], of a move, is told once the op that applied it is done, and so is [done]. */
    private fun record(effect: MessageDb.() -> Unit, holes: MoveHoles? = null, done: (() -> Unit)? = null): Long {
        missedByFetch.forEach { it += effect }
        holes?.let { movedIn += it }
        val told = { _: Exception? ->
            holes?.applied?.complete(Unit)
            done?.invoke()
            Unit
        }
        return send(Op(writes = true, effect, done = told))
    }

    /**
     * Brings the read and starred flags in line with register's lists, which are the server's
     * as of this queue, before any of its events. Call it on [confined] right after register.
     *
     * Where [oldUnreadsMissing], the server listed only the newest unread messages, so older
     * ones keep the flags they have. Unread messages that mention you but whose
     * flags don't say so get [MessageFlags.MENTIONED]; no mention is taken away, because the
     * list leaves out mentions of everyone in muted topics.
     */
    fun reconcile(unread: Set<Long>, oldUnreadsMissing: Boolean, starred: Set<Long>, unreadMentions: Set<Long>) = post {
        val lowest = unread.minOrNull()
        fun isListed(id: Long) = !oldUnreadsMissing || (lowest != null && id >= lowest)
        setFlags(idsWithFlags(MessageFlags.READ, set = false).filter { it !in unread && isListed(it) }, MessageFlags.READ, on = true)
        setFlags(idsWithFlags(MessageFlags.READ, set = true, unread), MessageFlags.READ, on = false)
        setFlags(idsWithFlags(MessageFlags.STARRED, set = true).filter { it !in starred }, MessageFlags.STARRED, on = false)
        setFlags(starred, MessageFlags.STARRED, on = true)
        starredMissing = starred - idsWithFlags(MessageFlags.STARRED, set = true).toSet()
        val unmarked = unreadMentions.chunked(500).flatMap { get(it) }.filter { it.flags and MessageFlags.MENTIONS == 0 }
        setFlags(unmarked.map { it.id }, MessageFlags.MENTIONED, on = true)
    }

    /**
     * Deletes what register shows to be gone: saved messages newer than the newest one of their conversation, by [recentDirect].
     * Direct messages never move, so they were deleted. Call it as [reconcile], but only after a register. Below the
     * history nothing else would find out, as no fetch of all messages gets there.
     */
    fun reconcileDirect(recentDirect: Map<Conversation.Direct, Long>) = post {
        for ((conversation, newest) in recentDirect) {
            val key = MessageCodec.key(conversation)
            val saved = newestByKey[key]?.first?.id ?: continue
            if (saved > newest) delete(ids(RowFilter.InConversation(key), newest + 1, LIVE, false, Int.MAX_VALUE))
        }
    }

    /**
     * What [event] does to the store, or null if nothing. HTML is parsed here, so that the
     * store's thread only writes. [historyPublic] tells of the channels you're in whether
     * their history is public to subscribers, and is null for the others.
     */
    private fun effectOf(event: Event, selfUserId: Int, historyPublic: (Int) -> Boolean?): Pair<MessageDb.() -> Unit, MoveHoles?>? =
        when (event) {
            is Event.UpdateMessage -> effectOfUpdate(event, historyPublic)
            else -> effectOf(event, selfUserId)?.let { it to null }
        }

    /** What an edit or a move does, and for a move, what it cut out of the spans of where it went. */
    private fun effectOfUpdate(event: Event.UpdateMessage, historyPublic: (Int) -> Boolean?): Pair<MessageDb.() -> Unit, MoveHoles?>? {
        val move = event.movedTo()?.let { to ->
            Move(
                to,
                movedAt = event.editTimestamp.takeUnless { event.isResolvingOnly(to) },
                topicLinks = event.topicLinks?.let(MessageCodec::encodeRaw),
                replacesTopicLinks = event.topicLinks != null,
            )
        }
        val from = event.channelId?.let { channelId -> event.origTopic?.let { Conversation.Topic(channelId, it) } }
        val into = move?.let { move ->
            MovingIn(
                event.messageIds,
                from,
                move.to,
                wholeTopic = event.propagateMode == "change_all",
                fromPublic = from?.let { historyPublic(it.channelId) },
                toPublic = historyPublic(move.to.channelId),
                holes = MoveHoles(move.to.channelId),
            )
        }
        val edit = event.renderedContent?.let { html ->
            ContentEdit(
                html,
                event.isMeMessage,
                editedAt = event.editTimestamp.takeUnless { event.renderingOnly },
                contentFlags = if (event.renderingOnly) null else MessageFlags.of(event.flags),
            )
        }
        if (move == null && edit == null) return null
        val effect: MessageDb.() -> Unit = {
            into?.let { moveIn(it) }
            move?.let { move ->
                val newest = topicsWithMaxIn(event.messageIds)
                move(event.messageIds, move)
                movedInLists(event.messageIds, from, move.to, wholeTopic = event.propagateMode == "change_all", newest)
            }
            edit?.let { edit ->
                edit(event.messageId, edit)
                val mentions = (edit.contentFlags ?: 0) and MessageFlags.MENTIONS != 0
                val mayHaveFiles = "<img" in edit.content || "<video" in edit.content || "/user_uploads/" in edit.content
                if ((mentions || mayHaveFiles) && missing(listOf(event.messageId)).isNotEmpty()) {
                    if (mentions) joinedUnseen(NarrowKey.MENTIONS, event.messageId)
                    if (mayHaveFiles) gotFilesUnseen(event.messageId)
                }
            }
        }
        return effect to into?.holes
    }

    /** What [event] does to the store, or null if nothing, for events other than [Event.UpdateMessage]. */
    private fun effectOf(event: Event, selfUserId: Int): (MessageDb.() -> Unit)? = when (event) {
        is Event.NewMessage -> StoredMessage.from(event.message, selfUserId, event.flags).let { row ->
            {
                upsert(listOf(row))
                listed(row)
            }
        }

        is Event.DeleteMessages -> (event.messageIds + listOfNotNull(event.messageId)).let { ids ->
            {
                val newest = topicsWithMaxIn(ids)
                delete(ids)
                if (starredMissing.isNotEmpty()) starredMissing -= ids.toSet()
                lostNewest(newest)
            }
        }

        is Event.Reaction -> {
            {
                val message = get(listOf(event.messageId)).firstOrNull()
                if (message == null) {
                    if (event.op != "remove") joinedUnseen(NarrowKey.REACTIONS, event.messageId)
                } else {
                    val reaction = Reaction(Emoji(event.type, event.code, event.name), event.userId)
                    val reactions = if (event.op == "remove") {
                        message.reactions.withoutReaction(reaction)
                    } else {
                        message.reactions.withReaction(reaction)
                    }
                    if (reactions !== message.reactions) setReactions(message.id, reactions)
                }
            }
        }

        is Event.Submessage -> {
            {
                get(listOf(event.messageId)).firstOrNull()?.let { message ->
                    Submessage.appended(message.submessages, message.id, event.submessage)?.let { setSubmessages(message.id, it) }
                }
            }
        }

        is Event.UpdateFlags -> MessageFlags.bit(event.flag)?.let { bit ->
            val on = event.op == "add"
            // "All" only ever marks everything read.
            val ids = if (event.all) null else event.messages
            (
                {
                    setFlags(ids, bit, on)
                    if (bit == MessageFlags.STARRED) touches.incrementAndGet()
                    if (bit == MessageFlags.STARRED && ids != null) {
                        starredMissing = if (on) starredMissing + missing(ids) else starredMissing - ids.toSet()
                    }
                }
                )
        }

        else -> null
    }

    // endregion

    // region Messages that joined a view unseen

    /**
     * Starred messages that aren't saved, for example older than the history or from before you
     * joined their channel. The server lists every starred message at register and events tell of
     * the rest, so the starred view is complete but for these. On the store's thread.
     */
    private var starredMissing: Set<Long> = emptySet()

    /** [starredMissing] as of the last commit. */
    @Volatile private var starredHoles: Set<Long> = emptySet()

    private fun MessageDb.missing(ids: Collection<Long>): List<Long> {
        val have = ids.chunked(500).flatMapTo(HashSet()) { chunk -> get(chunk).map { it.id } }
        return ids.filter { it !in have }
    }

    /**
     * An event said something of a message that isn't saved which may put it in the view [key]:
     * the view no longer counts as complete there. Where the store has every message you
     * received, it's one you never did, which that view leaves out.
     */
    private fun MessageDb.joinedUnseen(key: String, id: Long) {
        if (spanState[NarrowKey.ALL]?.find(id)?.checked == true) return
        updateSpans(key) { it.removeIds(listOf(id)) }
        for (search in FileSearch.entries) updateSpans(search.key(key)) { it.removeIds(listOf(id)) }
    }

    /** An edit may have given files to a message that isn't saved. The event doesn't always say where it is. */
    private fun MessageDb.gotFilesUnseen(id: Long) {
        for (key in spanState.keys) if (FileSearch.narrowKey(key) != null) updateSpans(key) { it.removeIds(listOf(id)) }
    }

    // endregion

    // region Fetching

    private var caughtUp = false
    private var resumeFrom: Long? = null
    private var refreshedFrom: Long? = null
    private var job: Job? = null

    /** Whether this start's catch-up is done, so the lists show what the server has. */
    val isCaughtUp get() = caughtUp

    private val _caughtUpFlow = MutableStateFlow(false)

    /**
     * [isCaughtUp], to follow: until then, spans that reach the newest message only did as of
     * the last time the app was connected.
     */
    val caughtUpFlow: StateFlow<Boolean> = _caughtUpFlow.asStateFlow()

    /**
     * Call when the session registers a new event queue, before applying its events:
     * events may have been missed, so the next [catchUp] asks the server what changed.
     */
    fun restart() {
        job?.cancel()
        val wasCaughtUp = caughtUp
        missedByFetch.forEach { it.hasAll = false }
        missedByFetch.clear()
        caughtUp = false
        _caughtUpFlow.value = false
        pruning?.cancel()
        refreshedFrom = null
        // Before any event of the new queue can save a newer message. Where the last catch-up isn't
        // done, or fetches came first, what's missing starts further back.
        post { if (wasCaughtUp || resumeFrom == null) resumeFrom = knownUntil() }
    }

    /**
     * Call when the app shows what an earlier run saved, before anything is fetched: the first
     * [catchUp] starts from the newest message known by then without a hole below it.
     */
    fun resumeHere() {
        post { if (resumeFrom == null) resumeFrom = knownUntil() }
    }

    /**
     * Call once every event since the saved messages were current is applied, with none missed: then there's nothing for
     * [catchUp] to ask. Returns false if an earlier gap at the newest messages is still there, which it has to fill. On [confined].
     */
    suspend fun resume(): Boolean {
        if (caughtUp) return true
        val isGapless = read { meta != null && spanState[NarrowKey.ALL]?.list?.lastOrNull()?.isLive == true }
        if (!isGapless) return false
        post { resumeFrom = null }
        caughtUp = true
        _caughtUpFlow.value = true
        return true
    }

    /**
     * Up to where nothing is missing: the newest saved message, or where the span of all messages
     * ends if a catch-up didn't get to finish. Newer ones may be saved by then, one by one, by
     * events and opened conversations, with a hole below them.
     */
    private fun MessageDb.knownUntil(): Long? {
        val newest = newestId() ?: return null
        return minOf(newest, spanState[NarrowKey.ALL]?.list?.lastOrNull()?.last ?: newest)
    }

    /**
     * What changed since the newest saved message. On [confined]. Says how many newer ones came, or
     * null if it was done already. Throws if the server can't be reached.
     */
    suspend fun catchUp(api: ZulipApi, selfUserId: Int): Int? {
        if (caughtUp) return null
        val new = HashSet<Long>()
        val (meta, newest) = read { meta to resumeFrom }
        if (meta == null || newest == null) {
            tasks.during(Task.LoadingNewMessages(isFirst = true)) {
                new += fetchNewest(api, selfUserId, older = null)
            }
        } else {
            tasks.during(Task.LoadingNewMessages(isFirst = false)) {
                val result = fetch(api, Anchor.At(newest), limits.refresh, limits.catchUp, includeAnchor = true)
                tasks.show(Task.LoadingNewMessages(isFirst = false, received = result.messages.messages.size))
                result.messages.messages.mapNotNullTo(new) { message -> message.id.takeIf { it > newest } }
                val low = result.low ?: newest
                refreshedFrom = low
                if (result.messages.foundNewest) {
                    write(low..Long.MAX_VALUE, result, selfUserId) { it.copy(from = minOf(it.from, low)).bridged() }
                } else {
                    // More came while the app was away than one request brings. Start again from
                    // the newest, and fill the gap going back until it reaches what's saved.
                    val high = result.messages.messages.maxOfOrNull { it.id } ?: newest
                    // Nothing that came after the newest saved message was received.
                    post { for (narrow in spanState.keys) updateSpans(narrow) { it.close(newest) } }
                    write(low..high, result, selfUserId) { it.copy(from = minOf(it.from, low)).bridged() }
                    val saved = read { this@MessageStore.meta }!!
                    refreshedFrom = null // what's current starts at the newest batch instead
                    saved.older?.let { older -> write(older.first..older.last, null, selfUserId) { it.copy(older = null) } }
                    tasks.show(Task.LoadingNewMessages(isFirst = false))
                    new += fetchNewest(api, selfUserId, Stretch(saved.from, high, saved.isComplete)).filter { it > newest }
                }
            }
        }
        caughtUp = true
        _caughtUpFlow.value = true
        return new.size
    }

    /** Returns the IDs of the messages that came. */
    private suspend fun fetchNewest(api: ZulipApi, selfUserId: Int, older: Stretch?): List<Long> {
        val result = fetch(api, Anchor.Newest, limits.firstBatch, 0, includeAnchor = true)
        tasks.show(Task.LoadingNewMessages(isFirst = older == null, received = result.messages.messages.size))
        val low = result.low ?: 0
        if (refreshedFrom == null) refreshedFrom = low
        // With nothing older worth keeping, whatever is saved goes.
        val range = if (older == null) 0..Long.MAX_VALUE else low..Long.MAX_VALUE
        write(range, result, selfUserId, proven = low..LIVE) {
            HistoryMeta(from = low, older = older, unchecked = it.unchecked, prunedAt = it.prunedAt, limited = it.limited).bridged()
        }
        return result.messages.messages.map { it.id }
    }

    /**
     * Fetches older history in the background until the limits are reached, and fetches again
     * what a gap left unchecked. Then, and about once a day, prunes. Does nothing until
     * [catchUp] is done or while it's already running. A failure waits for the next call.
     */
    fun continueInBackground(api: ZulipApi, selfUserId: Int) {
        if (!caughtUp) return
        pruneWhenIdle()
        if (job?.isActive == true || isSettled()) return
        job = scope.launch(confined) {
            try {
                while (true) {
                    val meta = checkLimits(read { meta } ?: return@launch)
                    if (meta.isComplete) break
                    _olderLoad.value = OlderLoad.Loading
                    delay(limits.delay)
                    fetchOlder(api, selfUserId, meta)
                    hasGrown = true
                }
                _olderLoad.value = OlderLoad.None
                pruneWhenIdle()
                repair(api, selfUserId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(e)
            } finally {
                if (_olderLoad.value == OlderLoad.Loading) _olderLoad.value = OlderLoad.None
            }
        }
    }

    private val _olderLoad = MutableStateFlow<OlderLoad>(OlderLoad.None)

    /** Whether older history is on its way, because of the limits or of [loadOlder]. */
    val olderLoad: StateFlow<OlderLoad> = _olderLoad.asStateFlow()

    /** Where the history started after the last [loadOlder], or null if there was none. */
    @Volatile
    private var askedFrom: Long? = null

    /**
     * Fetches [HistoryLimits.olderAtOnce] older messages, whatever the limits say. They're kept until the app is started anew.
     * Then the next pruning cuts the history to the limits again.
     */
    fun loadOlder(api: ZulipApi, selfUserId: Int) {
        scope.launch(confined) {
            if (!caughtUp || _olderLoad.value == OlderLoad.Loading) return@launch
            _olderLoad.value = OlderLoad.Loading
            // It may be waiting to check saved messages again, which goes on after this.
            job?.cancelAndJoin()
            job = scope.launch(confined) { fetchAsked(api, selfUserId) }
        }
    }

    private suspend fun fetchAsked(api: ZulipApi, selfUserId: Int) {
        var failure: Exception? = null
        try {
            for (batch in 1..limits.olderAtOnce / limits.batch) {
                val before = read { meta } ?: break
                if (before.from == 0L) break
                if (batch > 1) delay(limits.delay)
                // Before it's saved, so that no pruning comes in between.
                askedFrom = 0
                fetchOlder(api, selfUserId, before)
                if (read { meta }?.from == before.from) break
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e)
            failure = e
        } finally {
            if (askedFrom != null) askedFrom = meta?.from
            _olderLoad.value = failure?.let(OlderLoad::Failed) ?: OlderLoad.None
        }
        if (failure == null) {
            try {
                repair(api, selfUserId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(e)
            }
        }
    }

    /** Whether everything is fetched that should be, for now. */
    fun isSettled(): Boolean {
        val meta = meta ?: return false
        return caughtUp && meta.isComplete && meta.older == null && meta.unchecked == null
    }

    private suspend fun fetchOlder(api: ZulipApi, selfUserId: Int, meta: HistoryMeta) {
        val result = fetch(api, Anchor.At(meta.from), limits.batch, 0, includeAnchor = false)
        val low = result.low
        if (low == null) { // nothing older, though the server didn't say so
            result.release()
            write(LongRange.EMPTY, null, selfUserId) { it.copy(isComplete = true) }
            return
        }
        write(low..<meta.from, result, selfUserId) {
            val next = it.copy(from = low).bridged()
            if (result.messages.foundOldest) next.copy(isComplete = true, older = null) else next
        }
    }

    /** Marks the history complete once it holds as much as the limits ask. */
    private suspend fun checkLimits(meta: HistoryMeta): HistoryMeta {
        if (meta.isComplete) return meta
        val (count, oldest) = read {
            val all = allIds()
            val first = all.indexFrom(meta.from)
            all.size - first to all.getOrNull(first)?.let { timestamp(it) }
        }
        val reached = count >= limits.maximum || (count >= limits.minimum && oldest != null && oldest < cutoff())
        if (!reached) return meta
        // An older stretch beyond the limits would only be pruned.
        write(meta.older?.let { it.first..it.last } ?: LongRange.EMPTY, null, 0) { it.copy(isComplete = true, older = null) }
        return read { this@MessageStore.meta }!!
    }

    private var pruning: Job? = null

    /** Whether older history came since the last pruning, which may be a lot at once. */
    private var hasGrown = false

    /** Counts what may need messages that [prune] is about to delete: fetches, and messages that were moved or starred. */
    private val touches = AtomicLong()

    /** Counts what screens read. */
    private val reads = AtomicLong()

    /**
     * [prune]s once a day, or after older history came, when nothing was read for a screen or
     * fetched for [HistoryLimits.quiet]. If days went by without such a moment, it doesn't wait
     * for one any more, so that the limits hold in the end for an app that's only open briefly.
     */
    private fun pruneWhenIdle() {
        val meta = meta ?: return
        if (pruning?.isActive == true || !meta.isComplete || meta.older != null) return
        if (!hasGrown && now() - meta.prunedAt in 0..<PRUNE_AFTER) return
        pruning = scope.launch(confined) {
            try {
                // The days count from the first time it's due.
                if (meta.prunedAt == 0L) {
                    val due = now() - PRUNE_AFTER
                    read(writes = true) { this@MessageStore.meta?.let { update(it.copy(prunedAt = due)) } }
                }
                do {
                    val isOverdue = now() - (read { this@MessageStore.meta }?.prunedAt ?: return@launch) > PRUNE_OVERDUE
                    do {
                        val asOf = touches.get() + reads.get()
                        delay(if (isOverdue) PRUNE_PAUSE else limits.quiet)
                    } while (fetches > 0 || missedByFetch.isNotEmpty() || (!isOverdue && touches.get() + reads.get() != asOf))
                } while (!prune())
                hasGrown = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(e)
            }
        }
    }

    /** Call when the app goes away: what's left to prune waits for the next [continueInBackground]. */
    fun stopPruning() {
        pruning?.cancel()
    }

    /**
     * Keeps the newest [HistoryLimits.maximum] messages, and of those beyond the first
     * [HistoryLimits.minimum], only ones from the last [HistoryLimits.days]. Of the messages
     * outside that, keeps the newest [HistoryLimits.extra], and of all, at most
     * [HistoryLimits.cap]. Whatever those say, the newest [HistoryLimits.openedKept] of each
     * conversation opened lately stay, and starred messages and what [loadOlder] fetched do. Spans are cut to what stays:
     * a conversation's at its oldest message kept, the others' above everything pruned. Those of a [FileSearch] in a conversation or
     * channel are cut above what was pruned there, as they reach far below the rest.
     *
     * It goes in short steps, so that whatever a screen asks for meanwhile waits for one at
     * most. The first cuts the history and the spans, so what's still to be deleted is only
     * more than the store promises to have, and stopping anywhere does no harm. Once a fetch
     * went out, or a message was moved or starred, the rest may be wanted after all: returns
     * false, to start again from the top.
     */
    private suspend fun prune(): Boolean {
        val shown = hold()
        val asOf = touches.get()
        val rest = read(writes = true) { if (touches.get() == asOf) transaction { cutToLimits(shown) } else null } ?: return false
        for (step in rest.chunked(PRUNE_STEP)) {
            delay(PRUNE_PAUSE)
            if (!read(writes = true) { (touches.get() == asOf).also { if (it) delete(step) } }) return false
        }
        val at = now()
        read(writes = true) { meta?.let { update(it.copy(prunedAt = at)) } }
        return true
    }

    private fun MessageDb.update(next: HistoryMeta) {
        setMeta(next)
        this@MessageStore.meta = next
    }

    /** The first step of [prune]. Returns the messages it leaves to be deleted. */
    private fun MessageDb.cutToLimits(shown: Set<Long>): List<Long> {
        val meta = meta ?: return emptyList()
        // Every question about the size is answered from this, without reading the messages.
        val all = allIds()
        val limit = if (meta.isComplete && meta.older == null) cutFor(all, meta.from) else meta.from
        // What was asked for beyond the limits stays, on top of the cap.
        val cut = askedFrom?.let { minOf(limit, maxOf(it, meta.from)) } ?: limit
        val asked = all.indexFrom(limit) - all.indexFrom(cut)
        val opened = opened(OPENED_KEPT)
        val keptOfOpened = opened.associateWith { ids(RowFilter.InConversation(it), 0, LIVE, true, limits.openedKept) }
        val kept = keptOfOpened.values.flatten().toHashSet()
        kept += idsWithFlags(MessageFlags.STARRED, set = true)
        kept += shown
        fun unkept(from: Long, until: Long) = (all.indexFrom(from)..<all.indexFrom(until)).map { all[it] }.filter { it !in kept }
        var from = cut
        // Beyond the history's limits, and outside it all but the newest few.
        val pruned = (unkept(meta.from, cut) + unkept(0, cut).dropLast(limits.extra)).toHashSet()
        // And never more than the cap, the oldest going first.
        val over = all.size - pruned.size - limits.cap - asked
        if (over > 0) {
            val oldest = all.asSequence().filter { it !in kept && it !in pruned }.take(over).toList()
            pruned += oldest
            oldest.lastOrNull()?.let { if (it >= from) from = it + 1 }
        }
        if (from != meta.from) {
            update(meta.copy(from = from).checked(meta.from..<from))
            updateSpans(NarrowKey.ALL) { it.clipBelow(from) }
        }
        val oldestFirst = pruned.sorted()
        val highest = oldestFirst.lastOrNull() ?: return emptyList()
        for (narrow in spanState.keys - NarrowKey.ALL - NarrowKey.STARRED) {
            val searched = FileSearch.narrowKey(narrow)
            if (searched == NarrowKey.STARRED) continue
            if (searched != null) {
                val filter = when {
                    MessageCodec.isConversation(searched) -> RowFilter.InConversation(searched)
                    else -> NarrowKey.channelId(searched)?.let(RowFilter::InChannel)
                }
                val last = if (filter == null) highest else ids(filter, 0, highest, true, Int.MAX_VALUE).firstOrNull { it in pruned }
                if (last != null) updateSpans(narrow) { it.clipBelow(last + 1) }
                continue
            }
            val oldestKept = keptOfOpened[narrow]?.lastOrNull()
            updateSpans(narrow) { it.clipBelow(if (oldestKept != null) minOf(oldestKept, highest + 1) else highest + 1) }
        }
        delete(oldestFirst.take(PRUNE_STEP))
        return oldestFirst.drop(PRUNE_STEP)
    }

    /** Where the history has to start to keep to the limits: [from] or a later one of [all], every saved message's ID. */
    private fun MessageDb.cutFor(all: LongArray, from: Long): Long {
        val first = all.indexFrom(from)
        val count = all.size - first
        var cut = first
        if (count > limits.maximum) cut = all.size - limits.maximum
        if (count > limits.minimum) {
            // IDs grow with time, but for imported messages, so this needs only a few of the times.
            val cutoff = cutoff()
            var low = first
            var high = all.size - limits.minimum
            while (low < high) {
                val middle = (low + high) ushr 1
                if ((timestamp(all[middle]) ?: 0) >= cutoff) high = middle else low = middle + 1
            }
            cut = maxOf(cut, low)
        }
        return if (cut > first) all[cut] else from
    }

    /** The index of the first ID of at least [id] in sorted IDs, or their number if there's none. */
    private fun LongArray.indexFrom(id: Long): Int = binarySearch(id).let { if (it < 0) -it - 1 else it }

    /**
     * Call when events were missed, because no event queue was there to hold them. The
     * saved messages below what this start fetched again may have changed anywhere, so
     * they're all unchecked until [repair] got to them. On [confined].
     */
    fun markGap() {
        val refreshed = refreshedFrom
        post {
            // Messages may have come into any channel without reaching you: moved there, or sent while you had left it.
            for (channelId in receivedState.keys) setReceived(channelId, null)
            val newest = newestId() ?: return@post
            // Until the catch-up fetched it again, nothing after the newest saved before this
            // queue is known; after it, what's below what it fetched may be stale.
            val resumed = resumeFrom ?: newest
            updateSpans(NarrowKey.ALL) { spans ->
                // A catch-up that didn't get to finish may have left a page above that.
                if (refreshed == null) spans.close(resumed).markUnchecked(0, LIVE) else spans.markUnchecked(0, refreshed - 1)
            }
            // The catch-up doesn't fetch other narrows again: a window verifies its own page when it opens. Also above what's
            // resumed from: pages from the middle of what a catch-up still lacked may be there.
            for (narrow in spanState.keys - NarrowKey.ALL) updateSpans(narrow) { it.close(resumed).markUnchecked(0, LIVE) }
            // Events were missed that could have changed any list of topics.
            markTopicListsStale(null)
            changedTopics += loadedTopics
            val meta = meta ?: return@post
            val last = minOf(newest, refreshed?.let { it - 1 } ?: newest)
            val first = meta.older?.first ?: meta.from
            if (last < first) return@post
            val next = meta.copy(unchecked = Unchecked(first, maxOf(last, meta.unchecked?.last ?: last)))
            setMeta(next)
            this@MessageStore.meta = next
        }
    }

    /**
     * No event told of changes to some messages, and which isn't known: the views of messages from everywhere are unchecked
     * up to now, or up to [reached] if that's newer, and [repair] fetches the history again. The spans of single conversations
     * and channels stay.
     */
    private fun MessageDb.uncheckHistory(reached: Long = 0) {
        val newest = maxOf(newestId() ?: return, reached)
        val views = listOf(NarrowKey.ALL, NarrowKey.MENTIONS, NarrowKey.STARRED, NarrowKey.REACTIONS)
        for (narrow in spanState.keys) {
            val key = FileSearch.narrowKey(narrow) ?: narrow
            if (key in views || key.startsWith(NarrowKey.SENT_BY)) updateSpans(narrow) { it.markUnchecked(0, newest) }
        }
        meta?.let { update(it.copy(unchecked = Unchecked(it.older?.first ?: it.from, newest))) }
    }

    /**
     * Fetches the unchecked part of the history again, a batch at a time from the newest
     * down, and replaces what's saved there, until all of it was checked once. Only while
     * the phone is on a network that doesn't count data; otherwise it waits for one.
     * Where it got to is saved with each batch, so it goes on after a restart.
     */
    private suspend fun repair(api: ZulipApi, selfUserId: Int) {
        while (read { meta }?.unchecked != null) {
            delay(limits.delay)
            unmetered.first { it }
            val meta = read { meta } ?: return
            val span = meta.unchecked ?: return
            if (!meta.isComplete || meta.older != null) return // fetching older history comes first
            val result = fetch(api, Anchor.At(span.last), limits.batch, 0, includeAnchor = true)
            val start = maxOf(result.low ?: span.first, span.first)
            val kept =
                result.copy(messages = result.messages.copy(messages = result.messages.messages.filter { it.id in start..span.last }))
            write(start..span.last, kept, selfUserId) { it }
        }
    }

    private fun cutoff() = now() / 1000 - limits.days * 24 * 60 * 60L

    /**
     * A fetched batch, with the events that came while it was out. Those are gathered until
     * [write] queues it, so that none comes between the answer and its write unseen.
     */
    private data class Fetched(val messages: MessagesResult, val missed: Missed, val changes: LocalChanges.Watch) {
        /** The lowest ID the batch vouches for: 0 if it reached the first message, null if it's empty otherwise. */
        val low: Long? get() = if (messages.foundOldest) 0 else messages.messages.minOfOrNull { it.id }
    }

    /** Call [write] or [Fetched.release] with the answer right after, without suspending in between. */
    private suspend fun fetch(api: ZulipApi, anchor: Anchor, before: Int, after: Int, includeAnchor: Boolean): Fetched =
        tracked { api.history(anchor, before, after, includeAnchor) }

    /** How many [fetchNarrow]s are under way, until who asked has what they prove. Only on [confined]. */
    private var fetches = 0

    private inline fun <T> fetching(fetch: () -> T): T {
        fetches++
        try {
            return fetch()
        } finally {
            fetches--
        }
    }

    /**
     * Makes a request, gathering what the events that come meanwhile do. If a new event queue came meanwhile, some may be
     * missing, so it asks again. On [confined].
     */
    private suspend fun tracked(request: suspend () -> MessagesResult): Fetched {
        while (true) {
            touches.incrementAndGet()
            val missed = Missed()
            missedByFetch += missed
            val changes = localChanges.watch()
            val fetched = try {
                Fetched(request(), missed, changes)
            } catch (e: Throwable) {
                missed.end()
                changes.end()
                throw e
            }
            if (missed.hasAll) return fetched
            changes.end()
        }
    }

    /** By identity, as two without events are equal. */
    private fun Missed.end() {
        missedByFetch.removeAll { it === this }
    }

    /**
     * Parses the answer off [confined], then hands it to [write] with the events to apply again after it, on [confined]. If it
     * [goesOn], [Fetched.missed] keeps gathering them until [Missed.end]. Returns false, without having written anything, if a new
     * event queue came meanwhile: then some events may be missing, and the server has to be asked again.
     */
    private suspend fun Fetched.parsed(
        selfUserId: Int,
        goesOn: Boolean = false,
        write: MessageDb.(List<StoredMessage>, List<MessageDb.() -> Unit>) -> Unit,
    ): Boolean {
        val parsed = try {
            withContext(parsing) { messages.messages.map { StoredMessage.from(it, selfUserId) } }
        } catch (e: Throwable) {
            release()
            throw e
        }
        val missed = missed.toList()
        val rows = changes.over(parsed)
        release(goesOn)
        if (!this.missed.hasAll) return false
        read(writes = true) { transaction { write(rows, missed) } }
        return true
    }

    /**
     * Saves what [request] brings, such as the newest message of a topic older than the history, with the events that came
     * meanwhile applied on top, so the lists have it, now and at the next start. Returns once they show it. On [confined].
     */
    suspend fun fetchSaved(selfUserId: Int, request: suspend () -> List<ApiMessage>): List<ApiMessage> {
        while (true) {
            val fetched = tracked { MessagesResult(request()) }
            val isSaved = fetched.parsed(selfUserId) { rows, missed ->
                upsert(rows)
                missed.forEach { it() }
            }
            if (isSaved) return fetched.messages.messages
        }
    }

    private fun Fetched.release(goesOn: Boolean = false) {
        touches.incrementAndGet() // it's saved from here on
        if (!goesOn) missed.end()
        changes.end()
    }

    /**
     * Replaces what's saved in [range] with [fetched], then applies again the events that came
     * while it was out, which the server's answer may predate. Without [fetched], drops what's
     * saved in [range], and no span holds it any more. [change] makes the new meta. Returns
     * once it's committed and the lists show it.
     *
     * [proven] is where the answer shows the store has every message you received, which
     * becomes the span of all messages there: [range] unless said otherwise, open at the top
     * when it reaches [LIVE]. Events keep that current, since this session's queue existed
     * before the fetch.
     */
    private suspend fun write(
        range: LongRange,
        fetched: Fetched?,
        selfUserId: Int,
        proven: LongRange? = range.takeIf { fetched != null },
        change: (HistoryMeta) -> HistoryMeta,
    ) {
        val parsed = try {
            fetched?.messages?.messages?.let { messages ->
                withContext(parsing) { messages.map { StoredMessage.from(it, selfUserId) } }
            }
        } catch (e: Throwable) {
            fetched?.release()
            throw e
        }
        // Back on confined: the events that came while parsing are in missed too.
        val missed = fetched?.missed?.toList().orEmpty()
        val messages = fetched?.let { fetch -> parsed?.let(fetch.changes::over) }
        fetched?.release()
        read(writes = true) {
            transaction {
                val next = change(meta ?: HistoryMeta(from = 0)).checked(range)
                if (messages == null) {
                    deleteRange(range)
                    if (!range.isEmpty()) for (narrow in spanState.keys) updateSpans(narrow) { it.remove(range.first, range.last) }
                } else {
                    replace(range, messages)
                    // Below the batch, everything went, also what other fetches saved meanwhile.
                    if (proven != null && range.first < proven.first) {
                        for (narrow in spanState.keys - NarrowKey.ALL) updateSpans(narrow) { it.remove(range.first, proven.first - 1) }
                    }
                    updateSpans(NarrowKey.ALL) { spans ->
                        val cleared = if (range.isEmpty()) spans else spans.remove(range.first, range.last)
                        if (proven == null || proven.isEmpty()) cleared else cleared.add(Span(proven.first, proven.last))
                    }
                }
                setMeta(next)
                meta = next
                fetched?.messages?.let { noteLimit(NarrowKey.ALL, it) }
                missed.forEach { it() }
            }
        }
    }

    // endregion

    // region Feeds

    /** By channel: every message sent to it from this ID on reached you. As of the last commit. */
    val receivedFrom: StateFlow<Map<Int, Long>> get() = _receivedFrom.asStateFlow()

    private val _receivedFrom = MutableStateFlow<Map<Int, Long>>(emptyMap())

    /** On the store's thread. */
    private var receivedState: Map<Int, Long> = emptyMap()

    private fun MessageDb.setReceived(channelId: Int, from: Long?) {
        if (receivedState[channelId] == from) return
        setReceivedFrom(channelId, from)
        receivedState = if (from == null) receivedState - channelId else receivedState + (channelId to from)
    }

    /**
     * Where the store has every message of [narrow], as of the last commit: its own spans, and
     * the span of all messages where that holds the narrow's messages too (see [received]).
     * Spans that reach the newest message did so as of the last time the app was connected
     * until [caughtUpFlow]. With [checkedOnly] false, also spans that a gap left to be verified.
     *
     * In a channel you aren't in, no event tells of edits, deletions or moves, so what was
     * fetched there counts for nothing later: only the window that fetched it goes by it.
     */
    fun trusted(narrow: Narrow, realm: RealmState, checkedOnly: Boolean = true): Spans {
        val spans = spans.value
        val received = received(narrow) { channelId ->
            realm.channels[channelId]?.let { ChannelHistory(it.historyPublicToSubscribers, receivedFrom.value[channelId]) }
        }
        val own = spans[NarrowKey.of(narrow)]?.takeIf { isEventFed(narrow, realm.channels::containsKey) } ?: Spans.EMPTY
        val all = spans[NarrowKey.ALL] ?: Spans.EMPTY
        val found = if (checkedOnly) trusted(own, all, received) else own.union(all.intersect(received))
        return if (narrow == Narrow.Starred) found.removeIds(starredHoles) else found
    }

    /**
     * Where the store's messages of [narrow] are right as far as they go, as of the last commit:
     * its own checked spans and the checked span of all messages, whether or not every message
     * of the narrow reached you there. In a channel whose history is public, messages sent while
     * you weren't in it may be missing. Only for going on below a span [trusted] vouches for,
     * while a fetch checks them.
     */
    fun plausible(narrow: Narrow): Spans {
        val spans = spans.value
        val own = spans[NarrowKey.of(narrow)] ?: Spans.EMPTY
        val all = spans[NarrowKey.ALL] ?: Spans.EMPTY
        return own.checked().union(all.checked())
    }

    /** Where the store has every message of [narrow] that may have images or videos, as [trusted] says it of all its messages. */
    fun trustedMedia(narrow: Narrow, realm: RealmState): Spans =
        FileSearch.entries.map { trusted(it, narrow, realm) }.reduce(Spans::intersect).union(trusted(narrow, realm))

    private fun trusted(search: FileSearch, narrow: Narrow, realm: RealmState): Spans {
        val spans = spans.value
        val received = received(narrow) { channelId ->
            realm.channels[channelId]?.let { ChannelHistory(it.historyPublicToSubscribers, receivedFrom.value[channelId]) }
        }
        val own = spans[search.key(NarrowKey.of(narrow))]?.takeIf { isEventFed(narrow, realm.channels::containsKey) } ?: Spans.EMPTY
        val found = trusted(own, spans[search.key(NarrowKey.ALL)] ?: Spans.EMPTY, received)
        return if (narrow == Narrow.Starred) found.removeIds(starredHoles) else found
    }

    /**
     * Fetches the messages around [at] that may have images or videos, [before] older and [after] newer ones, and saves them, with
     * where they're now all known. Asks only for the [FileSearch]es that don't cover one of [lacking] yet. On [confined].
     */
    suspend fun fetchMedia(api: ZulipApi, narrow: Narrow, at: Long, before: Int, after: Int, lacking: List<Long>, realm: RealmState) =
        coroutineScope {
            FileSearch.entries.filter { search -> trusted(search, narrow, realm).let { known -> lacking.any { it !in known } } }
                .map { async { fetchFiles(api, it, narrow, at, before, after, realm) } }
                .awaitAll()
        }

    /**
     * Saved messages that [search] should have found where it looked, but didn't, are fetched by ID before anything is written: gone
     * ones go, moved ones move. The ones whose pictures came with a link's preview stay, as the server's search never finds those.
     * As in [fetchNarrow], that's at most a request each way, and what lies past the last ones checked isn't vouched for.
     */
    private suspend fun fetchFiles(
        api: ZulipApi,
        search: FileSearch,
        narrow: Narrow,
        at: Long,
        before: Int,
        after: Int,
        realm: RealmState,
    ) = fetching {
        val selfUserId = realm.selfUserId
        // For the combined feed, muted ones too, so that the answer holds however muting changes.
        val asked = narrow.takeIf { it != Narrow.CombinedFeed }
        val includesAnchor = before > 0 && after > 0
        do {
            val fetched = tracked {
                api.messages(asked, selfUserId, Anchor.At(at), before, after, includesAnchor, search.has, search.hasNo)
            }
            var span = proven(at, includesAnchor, before, after, fetched.messages, isEventFed(narrow, realm.channels::containsKey))
            try {
                if (span != null) {
                    val (below, above) = unanswered(search, narrow, span, fetched, selfUserId).partition { it <= at }
                    val low = below.dropLast(ID_BATCH).lastOrNull()?.plus(1) ?: 0
                    val high = above.drop(ID_BATCH).firstOrNull()?.minus(1) ?: LIVE
                    span = Spans.of(span).intersect(Spans.of(Span(low, high))).list.firstOrNull()
                    val stale = below.takeLast(ID_BATCH) + above.take(ID_BATCH)
                    if (stale.isNotEmpty()) checkById(api, stale, selfUserId)
                }
            } catch (e: Throwable) {
                fetched.release()
                throw e
            }
            // The events since the request count, those during the check too.
            val isSaved = fetched.parsed(selfUserId) { rows, missed ->
                upsert(rows)
                span?.let { proven -> updateSpans(search.key(NarrowKey.of(narrow))) { it.add(proven) } }
                missed.forEach { it() }
            }
        } while (!isSaved)
    }

    /** The saved messages of [narrow] in [span] that look like ones for [search] but aren't in the answer, oldest first. */
    private suspend fun unanswered(search: FileSearch, narrow: Narrow, span: Span, fetched: Fetched, selfUserId: Int): List<Long> {
        val returned = fetched.messages.messages.mapTo(HashSet()) { it.id }
        return read { ids(RowFilter.of(narrow, selfUserId), span.first, span.last, false, Int.MAX_VALUE) }
            .filter { it !in returned && it !in fetched.missed.came }
            .chunked(500)
            .flatMap { ids -> read { get(ids) }.filter { search.mayFind(it.content) }.map { it.id } }
            .sorted()
    }

    /** Returns once the store has read what it saved, so that [spans] and the like are as saved. */
    suspend fun awaitLoaded() {
        read { }
    }

    /** Records that [conversation] was opened at [at], in milliseconds, keeping the [OPENED_KEPT] latest. */
    fun opened(conversation: Conversation, at: Long) {
        post { touch(MessageCodec.key(conversation), at, OPENED_KEPT) }
    }

    /** The conversations opened last, by [MessageCodec.key], the latest first. */
    suspend fun openedLately(limit: Int): List<String> = read { opened(limit) }

    /**
     * The store fetched every message register listed as starred, [ids]: if it has them all,
     * starred, the starred view is complete here, and starring events keep it so.
     */
    suspend fun haveAllStarred(ids: Collection<Long>) = read(writes = true) {
        val have = ids.chunked(500).flatMap { get(it) }.count { it.flags and MessageFlags.STARRED != 0 }
        if (have == ids.size) updateSpans(NarrowKey.STARRED) { Spans.of(Span(0, LIVE)) }
    }

    /** Remembers whether [result], which was fetched for the narrow with this [key], ends at the limit of the organization's plan. */
    private fun MessageDb.noteLimit(key: String, result: MessagesResult) {
        val meta = meta ?: return
        if (!result.foundOldest || meta.limited[key] == result.historyLimited) return
        if (!result.historyLimited && meta.limited.none { it.value }) return
        update(meta.copy(limited = meta.limited + (key to result.historyLimited)))
    }

    /**
     * Whether the organization's plan leaves out messages of [narrow] older than all it shows, or null if only the server knows. As
     * of the last commit.
     */
    fun isHistoryLimited(narrow: Narrow): Boolean? {
        val limited = meta?.limited.orEmpty()
        return limited[NarrowKey.of(narrow)] ?: if (limited.any { it.value }) null else false
    }

    /** What a fetch of a narrow brought, and the IDs where it showed every message of the narrow. */
    class NarrowFetch(
        val result: MessagesResult,
        val proven: Span?,
        /** Whether it proves less than the answer said: too many saved messages there didn't come, or events took some of it back. */
        val isCut: Boolean = false,
    )

    /**
     * Fetches messages of [narrow] for a feed and saves them, like a fetch of all messages:
     * events that came meanwhile are applied again on top, and messages marked read here stay
     * read. The range it proves becomes a span of the narrow, open at the top if events keep
     * the narrow current. A fetch of a whole channel that reached the newest
     * without messages from before you joined shows that every message from its lowest on
     * reached you. Saved messages of the narrow in that range that didn't come are fetched by
     * ID: gone ones go, moved ones move. Only then does the span count, so that being interrupted leaves
     * nothing stale in it. Returns once that's all saved. On [confined].
     */
    suspend fun fetchNarrow(
        api: ZulipApi,
        narrow: Narrow,
        anchor: Anchor,
        before: Int,
        after: Int,
        includeAnchor: Boolean,
        realm: RealmState,
    ): NarrowFetch = fetching {
        val selfUserId = realm.selfUserId
        val live = isEventFed(narrow, realm.channels::containsKey)
        val isProtected = narrow is Narrow.InChannel && realm.channels[narrow.channelId]?.historyPublicToSubscribers == false
        val fetched = tracked { api.messages(narrow, selfUserId, anchor, before, after, includeAnchor) }
        val result = fetched.messages
        val span = proven((anchor as? Anchor.At)?.messageId, includeAnchor, before, after, result, live)
        val key = NarrowKey.of(narrow)
        val returned = result.messages.mapTo(HashSet()) { it.id }
        // Where the answer says which messages the narrow has. The combined feed leaves out what's muted, so it says nothing of the store.
        val answered = when {
            narrow == Narrow.CombinedFeed -> null
            result.foundNewest && (span != null || result.foundOldest) -> (span?.first ?: 0)..LIVE
            else -> span?.let { it.first..it.last }
        }
        var stale = emptyList<Long>()
        // An ID of the answer's page: in a channel you aren't in, "newest" may lie far above what it proves.
        val page = minOf((anchor as? Anchor.At)?.messageId ?: result.anchor ?: LIVE, span?.last ?: LIVE)
        var cut: LongRange? = null
        var vouched: Span? = null

        fun MessageDb.vouch(rows: List<StoredMessage>, missed: List<MessageDb.() -> Unit>) {
            // Without every event since, the next fetch has to say.
            if (!fetched.missed.hasAll) return missed.forEach { it() }
            val checked = cut
            if (checked != null && answered != null) {
                // Not even what was trusted there, as it has messages the answer lacks.
                val unchecked = Spans.of(Span(answered.first, answered.last)).remove(checked.first, checked.last)
                updateSpans(key) { spans -> unchecked.list.fold(spans) { all, part -> all.markUnchecked(part.first, part.last) } }
            }
            val span = when {
                span == null || checked == null -> span
                else -> Spans.of(span).intersect(Spans.of(Span(checked.first, checked.last))).list.firstOrNull()
            }
            if (span != null && narrow != Narrow.CombinedFeed) updateSpans(key) { it.add(span) }
            // Those that didn't come there aren't ones you can see.
            if (narrow == Narrow.Starred && span != null) starredMissing = starredMissing.filterTo(HashSet()) { it !in span }
            // A protected channel needs the mark only where older messages were dropped.
            val needsMark =
                narrow is Narrow.InChannel && receivedState[narrow.channelId].let { it != ASKING && (it != null || !isProtected) }
            if (narrow is Narrow.InChannel && needsMark && span != null && result.foundNewest && live) {
                // Every message of the channel in the span came, and those that never reached you
                // say so: every one after the newest of those reached you.
                val notReceived = rows.filter { it.flags and MessageFlags.HISTORICAL != 0 }.maxOfOrNull { it.id }
                setReceived(
                    narrow.channelId,
                    notReceived?.let { maxOf(it + 1, span.first) }
                        ?: minOf(span.first, receivedState[narrow.channelId] ?: Long.MAX_VALUE),
                )
            }
            // Last, as they may take back what the answer showed: cut holes, or end what's known of the channel.
            missed.forEach { it() }
            vouched = when {
                span == null || narrow == Narrow.CombinedFeed -> span

                else -> {
                    val left = (spanState[key] ?: Spans.EMPTY).checked().intersect(Spans.of(span)).list
                    left.lastOrNull { it.first <= page } ?: left.firstOrNull()
                }
            }
        }
        try {
            var saved = emptyList<StoredMessage>()
            val isSaved = fetched.parsed(selfUserId, goesOn = true) { rows, missed ->
                saved = rows
                upsert(rows)
                noteLimit(key, result)
                if (answered != null) {
                    stale = ids(RowFilter.of(narrow, selfUserId), answered.first, answered.last, false, Int.MAX_VALUE)
                        .filter { it !in returned && it !in fetched.missed.came }
                    // Without a channel, the server leaves out most of those that never reached you.
                    if (narrow is Narrow.SentBy || narrow == Narrow.Reactions) {
                        stale = stale.chunked(500).flatMap { idsWithFlags(MessageFlags.HISTORICAL, false, it) }
                    }
                }
                // Nobody waits for more than a request each way: what lies past the last ones checked isn't vouched for, and
                // paging there fetches and checks it.
                val (below, above) = stale.partition { it <= page }
                val low = below.dropLast(ID_BATCH).lastOrNull()?.plus(1) ?: 0
                val high = above.drop(ID_BATCH).firstOrNull()?.minus(1) ?: LIVE
                if (low > 0 || high != LIVE) {
                    cut = low..high
                    stale = below.takeLast(ID_BATCH) + above.take(ID_BATCH)
                }
                if (stale.isEmpty()) vouch(rows, missed) else missed.forEach { it() }
            }
            if (!isSaved) return fetchNarrow(api, narrow, anchor, before, after, includeAnchor, realm)
            if (stale.isNotEmpty()) {
                checkById(api, stale, selfUserId)
                val missed = fetched.missed.toList()
                read(writes = true) { transaction { vouch(saved, missed) } }
            }
        } finally {
            fetched.missed.end()
        }
        val left = vouched.takeIf { fetched.missed.hasAll }
        val isCut = cut != null || left != span
        val shown = if (!isCut) {
            result
        } else {
            result.copy(foundOldest = result.foundOldest && left?.first == 0L, foundNewest = result.foundNewest && left?.last == span?.last)
        }
        NarrowFetch(shown, left, isCut)
    }

    /**
     * Keeps what's known of channels right as you leave them, as their history changes and
     * as they go. Call it on [confined] with the events, in order. Leaving a channel ends the
     * spans that events kept current, as no events come any more; leaving a private one takes
     * away what you could only read while in it, the messages from before you joined. A
     * channel whose history becomes readable to subscribers has messages nobody asked for yet. A
     * deleted channel takes its messages along; that is also what the server says of a private
     * one you can no longer see.
     *
     * While you aren't in a private channel, no event tells of changes to the messages that reached you there, and the server
     * leaves them out of all your messages, so a fetch of those drops them. Once you're back, the store's history may lack
     * them or have them as they were, so all of it is unchecked. That you were in one shows by its
     * saved messages, or else the server has to say ([askAboutJoined]).
     *
     * [historyPublic] tells whether a channel's history was public to subscribers before the
     * event, or null if that isn't known.
     */
    fun onChannels(event: Event, isPrivate: (Int) -> Boolean, historyPublic: (Int) -> Boolean?): Long? {
        val effect: MessageDb.() -> Unit = when (event) {
            is Event.SubscriptionsRemoved -> {
                val left = event.subscriptions.map { it.id to isPrivate(it.id) }
                (
                    {
                        val newest = newestId() ?: 0
                        markTopicListsStale(left.map { it.first })
                        changedTopics += left.map { it.first }
                        for ((channelId, private) in left) {
                            setReceived(channelId, null)
                            for (key in channelKeys(channelId)) {
                                if (private) updateSpans(key) { Spans.EMPTY } else updateSpans(key) { it.close(newest) }
                            }
                            if (private) {
                                delete(
                                    ids(RowFilter.InChannel(channelId), 0, LIVE, false, Int.MAX_VALUE)
                                        .chunked(500)
                                        .flatMap { get(it) }
                                        .filter { it.flags and MessageFlags.HISTORICAL != 0 }
                                        .map { it.id },
                                )
                            }
                        }
                    }
                    )
            }

            is Event.SubscriptionsAdded -> {
                // Events of its messages came only from now on, so what was fetched before may be stale.
                val joined = event.subscriptions.map { it.id }
                val private = event.subscriptions.filter { it.inviteOnly }.map { it.id }
                if (private.isNotEmpty()) {
                    hasJoined = true
                    if (cameSinceJoined == null) cameSinceJoined = HashSet()
                }
                // Only as it's applied first: later, the channel's messages may be there because you joined.
                var isBack: Boolean? = null
                (
                    {
                        val isFirst = isBack == null
                        val wasIn = isBack ?: private.any { hasReceivedFrom(it) }
                        isBack = wasIn
                        if (wasIn) uncheckHistory()
                        for (channelId in joined) {
                            if (isFirst) {
                                setReceived(channelId, ASKING.takeIf { !wasIn && channelId in private })
                            } else if (receivedState[channelId] != ASKING) {
                                setReceived(channelId, null)
                            }
                        }
                        markTopicListsStale(joined)
                        changedTopics += joined
                        for (channelId in joined) for (key in channelKeys(channelId)) updateSpans(key) { it.markUnchecked(0, LIVE) }
                    }
                    )
            }

            is Event.ChannelChanged -> if (event.historyPublicToSubscribers != true || historyPublic(event.channelId) == true) {
                return null
            } else {
                {
                    setReceived(event.channelId, null)
                    for (key in channelKeys(event.channelId)) updateSpans(key) { Spans.EMPTY }
                }
            }

            is Event.ChannelsDeleted -> {
                {
                    for (channelId in event.channelIds) {
                        setReceived(channelId, null)
                        setTopicList(channelId, null)
                        changedTopics += channelId
                        for (key in channelKeys(channelId)) updateSpans(key) { Spans.EMPTY }
                        delete(ids(RowFilter.InChannel(channelId), 0, LIVE, false, Int.MAX_VALUE))
                    }
                }
            }

            else -> return null
        }
        return record(effect)
    }

    /** Whether you joined a private channel since [askAboutJoined] last ran, or may have in an earlier run. Only on [confined]. */
    private var hasJoined = true

    /** The messages events brought since you joined the private channels to ask about, or null without any. Only on [confined]. */
    private var cameSinceJoined: MutableSet<Long>? = null
    private var asking: Job? = null

    /**
     * Asks the server whether messages of the private channels you just joined had reached you before, while you were in them
     * earlier: then the saved history lacks them, as the server left them out while you weren't, and is unchecked. One request
     * for each, only where nothing saved says it already. Until it's answered, the channel's [receivedFrom] is [ASKING], also
     * over a restart. Where a request fails, the next call tries again. On [confined].
     */
    fun askAboutJoined(api: ZulipApi, selfUserId: Int) {
        if (!hasJoined || asking?.isActive == true) return
        hasJoined = false
        asking = scope.launch(confined) {
            try {
                for (channelId in read { receivedState.filterValues { it == ASKING }.keys }) askAboutJoined(api, channelId, selfUserId)
                if (!hasJoined) cameSinceJoined = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(e)
                // The next call may come with the next event.
                delay((e as? ZulipException)?.retryAfter ?: BUSY_PAUSE)
                hasJoined = true
            }
        }
    }

    private suspend fun askAboutJoined(api: ZulipApi, channelId: Int, selfUserId: Int) {
        val answer = try {
            api.messages(Narrow.InChannel(channelId), selfUserId, Anchor.Newest, JOINED_PAGE, 0, onlyReceived = true)
        } catch (e: ZulipException) {
            // Refused, so nobody knows.
            if (e.httpStatus !in 400..499 || e.httpStatus == 401 || e.httpStatus == 429 || e.retryAfter != null) throw e
            null
        }
        // The answer may have messages sent since you joined whose events are still on their way.
        delay(EVENTS_WAIT)
        val came = cameSinceJoined.orEmpty()
        val before = answer?.messages.orEmpty().filter { MessageFlag.HISTORICAL !in it.flags && it.id !in came }
        val mayLack = answer == null || !answer.foundOldest || before.isNotEmpty()
        val reached = before.maxOfOrNull { it.id } ?: 0
        // Again after fetches that are out, as they may have been answered before you joined. The question is over the first time.
        var isOpen: Boolean? = null
        val effect: MessageDb.() -> Unit = {
            val wasOpen = isOpen ?: (receivedState[channelId] == ASKING)
            isOpen = wasOpen
            if (wasOpen && mayLack) uncheckHistory(reached)
            if (receivedState[channelId] == ASKING) setReceived(channelId, null)
        }
        record(effect)
    }

    /** Whether messages are saved that reached you in the channel, and weren't only read there. */
    private fun MessageDb.hasReceivedFrom(channelId: Int) =
        ids(RowFilter.InChannel(channelId), 0, LIVE, true, Int.MAX_VALUE).chunked(500).any {
            idsWithFlags(MessageFlags.HISTORICAL, false, it).isNotEmpty()
        }

    /** The keys of the channel's narrow and of its topics'. */
    private fun channelKeys(channelId: Int): List<String> = spanState.keys.filter {
        val key = FileSearch.narrowKey(it) ?: it
        key == NarrowKey.channel(channelId) || key.startsWith("t$channelId:")
    }

    /**
     * Fetches saved messages by ID that may have changed unseen: what comes is saved, what
     * doesn't is gone, unless it was saved in another channel meanwhile. Channel messages are asked within their channel, which
     * also finds the ones from before you joined. One request after the other.
     */
    private suspend fun checkById(api: ZulipApi, ids: List<Long>, selfUserId: Int) {
        val rows = read { get(ids) }
        for ((channelId, inChannel) in rows.groupBy { (it.conversation as? Conversation.Topic)?.channelId }) {
            for (batch in inChannel.map { it.id }.chunked(ID_BATCH)) {
                do {
                    val fetched = tracked {
                        val found = try {
                            api.messages(batch, channelId?.let(Narrow::InChannel), selfUserId)
                        } catch (e: ZulipException) {
                            // A channel that's gone, or that you can't read any more.
                            if (channelId == null || e.httpStatus != 400) throw e
                            emptyList()
                        }
                        MessagesResult(found)
                    }
                    val found = fetched.messages.messages.mapTo(HashSet()) { it.id }
                    val isSaved = fetched.parsed(selfUserId) { found2, missed ->
                        upsert(found2)
                        val left = get(batch.filter { it !in found })
                        delete(left.filter { (it.conversation as? Conversation.Topic)?.channelId == channelId }.map { it.id })
                        missed.forEach { it() }
                    }
                } while (!isSaved)
            }
        }
    }

    // endregion

    // region Lists of topics

    private val _topicLists = MutableStateFlow<Map<Int, TopicList>>(emptyMap())

    /**
     * The saved lists of topics of the channels [loadTopicList] asked for, by channel, as of
     * the last commit. Events keep them current: new messages raise their topics, messages
     * that moved take theirs along, and a list whose topic lost its newest message is stale.
     */
    val topicLists: StateFlow<Map<Int, TopicList>> = _topicLists.asStateFlow()

    /** On the store's thread, like the rest. */
    private var topicState: Map<Int, TopicList> = emptyMap()
    private val loadedTopics = HashSet<Int>()
    private val changedTopics = HashSet<Int>()

    private fun publishTopics() {
        if (changedTopics.isEmpty()) return
        for (channelId in changedTopics) {
            if (channelId !in loadedTopics) continue
            val list = runCatching { db.topicList(channelId) }.onFailure(onError).getOrNull()
            topicState = if (list == null) topicState - channelId else topicState + (channelId to list)
        }
        changedTopics.clear()
        _topicLists.value = topicState
    }

    /** Reads the saved list of the channel's topics into [topicLists], and keeps it there. Returns once it's there. */
    suspend fun loadTopicList(channelId: Int) = read(writes = true, runsAgain = true) {
        if (loadedTopics.add(channelId)) changedTopics += channelId
    }

    /**
     * Fetches the channel's list of topics and saves it, with what the events that came
     * meanwhile did to it. Saved messages newer than it says are then fetched by ID in the background: below the
     * history, nothing else finds out that they're gone or moved. On [confined]. Throws if the server can't be reached.
     */
    suspend fun fetchTopicList(api: ZulipApi, channelId: Int, selfUserId: Int) {
        val missed = Missed()
        missedByFetch += missed
        val topics = try {
            api.topics(channelId)
        } finally {
            missed.end()
        }
        val gone = read(writes = true) {
            transaction {
                setTopicList(channelId, TopicList(topics.map { ListedTopic(it.name, it.maxId) }, isStale = !missed.hasAll))
                changedTopics += channelId
                missed.forEach { it() }
                // Until the next fetch finds none, so that one is due if the check fails or the app ends.
                newerThanListed(channelId).also { if (it.isNotEmpty()) markTopicListsStale(listOf(channelId)) }
            }
        }
        this.gone += gone
        checkGone(api, selfUserId)
    }

    /** Saved messages that a list of topics says aren't where they were. Only on [confined]. */
    private val gone = LinkedHashSet<Long>()
    private var checkingGone: Job? = null

    /** Checks [gone] a batch at a time, with a pause between, as a topic renamed unseen may have any number of messages. */
    private fun checkGone(api: ZulipApi, selfUserId: Int) {
        if (gone.isEmpty() || checkingGone?.isActive == true) return
        checkingGone = scope.launch(confined) {
            while (true) {
                val batch = gone.take(ID_BATCH).ifEmpty { break }
                try {
                    checkById(api, batch, selfUserId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val busy = (e as? ZulipException)?.takeIf { it.httpStatus == 429 || it.retryAfter != null }
                    if (busy != null) {
                        delay(busy.retryAfter ?: BUSY_PAUSE)
                        continue
                    }
                    onError(e)
                    gone.clear() // the lists are stale, and their next fetch finds them again
                    break
                }
                gone -= batch.toSet()
                delay(limits.delay)
            }
        }
    }

    /** The saved messages of the channel that its list of topics, just fetched, says aren't where they were. */
    private fun MessageDb.newerThanListed(channelId: Int): List<Long> {
        val listed =
            topicList(channelId)?.topics.orEmpty().associate { MessageCodec.key(Conversation.Topic(channelId, it.name)) to it.maxId }
        return newestByKey.entries.filter { (key, newest) ->
            (newest.first.conversation as? Conversation.Topic)?.channelId == channelId && newest.first.id > (listed[key] ?: -1)
        }.flatMap { (key, _) -> ids(RowFilter.InConversation(key), (listed[key] ?: -1) + 1, LIVE, false, Int.MAX_VALUE) }
    }

    /** A new message raises its topic in its channel's list. */
    private fun MessageDb.listed(row: StoredMessage) {
        val topic = row.conversation as? Conversation.Topic ?: return
        setTopicMax(topic.channelId, topic.topic, row.id)
        changedTopics += topic.channelId
    }

    /**
     * After the newest messages of these listed topics went: each falls back to the newest the
     * store still has of it, if any, and its list is stale, since the store may lack newer ones.
     */
    private fun MessageDb.lostNewest(topics: List<Pair<Int, ListedTopic>>) {
        for ((channelId, topic) in topics) {
            val left = ids(RowFilter.InConversation(MessageCodec.key(Conversation.Topic(channelId, topic.name))), 0, LIVE, true, 1)
            left.firstOrNull()?.let { setTopicMax(channelId, topic.name, it, raiseOnly = false) }
            changedTopics += channelId
        }
        markTopicListsStale(topics.map { it.first }.distinct())
    }

    /**
     * After messages moved from [from] to [to]: [to] is raised, and a whole topic that moved
     * leaves its list. Other topics that lost their newest message ([newest], from before the
     * move) fall back as in [lostNewest].
     */
    private fun MessageDb.movedInLists(
        ids: List<Long>,
        from: Conversation.Topic?,
        to: Conversation.Topic,
        wholeTopic: Boolean,
        newest: List<Pair<Int, ListedTopic>>,
    ) {
        val lost = newest.filter { (channelId, topic) -> Conversation.Topic(channelId, topic.name) != to }
        if (wholeTopic && from != null && (from.channelId != to.channelId || from.topic != to.topic)) {
            removeTopic(from.channelId, from.topic)
            changedTopics += from.channelId
        }
        lostNewest(lost.filter { (channelId, topic) -> !wholeTopic || Conversation.Topic(channelId, topic.name) != from })
        ids.maxOrNull()?.let { setTopicMax(to.channelId, to.topic, it) }
        changedTopics += to.channelId
    }

    // endregion

    // region Moves into a narrow

    /** A move as the store's thread applies it. */
    private class MovingIn(
        val ids: List<Long>,
        val from: Conversation.Topic?,
        val to: Conversation.Topic,
        /** Whether the whole topic moved (change_all). */
        val wholeTopic: Boolean,
        /** Whether the history of [from]'s channel is public to subscribers, or null if you aren't in it. */
        val fromPublic: Boolean?,
        /** The same of [to]'s channel. */
        val toPublic: Boolean?,
        val holes: MoveHoles,
    )

    /**
     * What a move cut out of the spans of where it went, for the messages the store lacked:
     * those are fetched by ID within [channelId], and the spans get back what comes. Written on
     * the store's thread, more than once if the move is applied again after a fetch; read after
     * [applied], under its own lock.
     */
    private class MoveHoles(val channelId: Int) {
        val applied = CompletableDeferred<Unit>()

        /** The moved messages the store lacked. */
        val missing = LinkedHashSet<Long>()

        /** Of those, the ones cut out of each narrow's spans, by [NarrowKey]. */
        val cut = HashMap<String, MutableSet<Long>>()

        /** The channel's [receivedFrom] before the move raised it, and what to. */
        var receivedBefore: Long? = null
        var receivedRaisedTo: Long? = null
    }

    /** Moves whose missing messages are still to be fetched, oldest first. Only on [confined]. */
    private val movedIn = ArrayDeque<MoveHoles>()
    private var movingIn: Job? = null

    /**
     * Before the rows move: the store no longer vouches for where they went where it lacks
     * some of the moved messages. Those are cut out of the spans of the topic and the channel
     * they went to, as holes. Where the whole topic moved, the topic it went to is only complete
     * where both it and the topic it came from were.
     *
     * The spans of all your messages count for that channel too (see [received]). Messages moved
     * into a channel whose history is protected were given to every subscriber, you included,
     * so they're cut out of those as well. Into a channel whose history is public, they were
     * not, so the mark from which every message of the channel reached you goes up past them.
     */
    private fun MessageDb.moveIn(move: MovingIn) {
        touches.incrementAndGet()
        val to = move.to
        val topicKey = MessageCodec.key(to)
        val from = move.from
        if (move.wholeTopic && from != null && MessageCodec.key(from) != topicKey) {
            val fromHistory = { channelId: Int -> move.fromPublic?.let { ChannelHistory(it, receivedState[channelId]) } }
            val source = (spanState[MessageCodec.key(from)] ?: Spans.EMPTY)
                .union((spanState[NarrowKey.ALL] ?: Spans.EMPTY).intersect(received(Narrow.InConversation(from), fromHistory)))
            updateSpans(topicKey) { it.intersect(source) }
            // Not where only a search covered the topic they came from: its answer may be from after the move.
            for (search in FileSearch.entries) updateSpans(search.key(topicKey)) { it.intersect(source) }
        }
        val have = move.ids.chunked(500).flatMapTo(HashSet()) { chunk -> get(chunk).map { it.id } }
        val missing = move.ids.filter { it !in have }
        if (missing.isEmpty()) return
        val holes = move.holes
        synchronized(holes) {
            holes.missing += missing
            fun cutOne(key: String) {
                val spans = spanState[key] ?: return
                val inside = missing.filter { it in spans }
                if (inside.isEmpty()) return
                holes.cut.getOrPut(key, ::HashSet) += inside
                updateSpans(key) { it.removeIds(inside) }
            }

            fun cut(key: String) {
                cutOne(key)
                for (search in FileSearch.entries) cutOne(search.key(key))
            }
            cut(topicKey)
            cut(NarrowKey.channel(to.channelId))
            when (move.toPublic) {
                false -> cut(NarrowKey.ALL)

                true -> {
                    val mark = receivedState[to.channelId] ?: return
                    val all = (listOf(NarrowKey.ALL) + FileSearch.entries.map { it.key(NarrowKey.ALL) }).mapNotNull(spanState::get)
                    val vouched = missing.filter { id -> id >= mark && all.any { id in it } }
                    if (vouched.isEmpty()) return
                    if (holes.receivedRaisedTo == null) holes.receivedBefore = mark
                    holes.receivedRaisedTo = vouched.max() + 1
                    setReceived(to.channelId, vouched.max() + 1)
                }

                null -> Unit
            }
        }
    }

    /**
     * Fetches the messages that moves brought into channels while the store lacked them, by ID
     * within the channel they went to, a batch at a time, and gives the spans back what came.
     * Where a request fails, the holes stay, and the next call tries again. On [confined].
     */
    fun fetchMovedIn(api: ZulipApi, selfUserId: Int) {
        if (movedIn.isEmpty() || movingIn?.isActive == true) return
        movingIn = scope.launch(confined) {
            while (true) {
                val holes = movedIn.firstOrNull() ?: break
                holes.applied.await()
                try {
                    fetchMovedIn(api, holes, selfUserId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onError(e)
                    // Refused, not down: the holes stay, and the server is asked when a window gets there.
                    val refused = e is ZulipException && e.httpStatus in 400..499 && e.httpStatus != 401 &&
                        e.httpStatus != 429 && e.retryAfter == null
                    if (!refused) break
                }
                movedIn.removeFirst()
            }
        }
    }

    private suspend fun fetchMovedIn(api: ZulipApi, holes: MoveHoles, selfUserId: Int) {
        val missing = synchronized(holes) { holes.missing.toList() }
        for (batch in missing.chunked(ID_BATCH)) {
            do {
                val fetched = tracked { MessagesResult(api.messages(batch, Narrow.InChannel(holes.channelId), selfUserId)) }
                val found = fetched.messages.messages.mapTo(HashSet()) { it.id }
                val isSaved = fetched.parsed(selfUserId) { rows, missed ->
                    upsert(rows)
                    synchronized(holes) {
                        for ((key, cut) in holes.cut) {
                            // What didn't come isn't there for you: no message of yours lacks then. A narrow keeps its hole.
                            val back = batch.filter { it in cut && (it in found || key == NarrowKey.ALL) }.sorted()
                            // Only where it joins what's there, so a run of holes fills from either side.
                            updateSpans(key) { spans ->
                                var result = spans
                                var left = back
                                while (left.isNotEmpty()) {
                                    val (joins, rest) = left.partition { result.find(it - 1) != null || result.find(it + 1) != null }
                                    if (joins.isEmpty()) break
                                    result = joins.fold(result) { all, id -> all.add(Span(id, id)) }
                                    left = rest
                                }
                                result
                            }
                        }
                    }
                    missed.forEach { it() }
                }
            } while (!isSaved)
        }
        // Every message the mark vouched for is saved now, or isn't one you can read.
        val (before, raised) = synchronized(holes) { holes.receivedBefore to holes.receivedRaisedTo }
        if (raised != null) {
            read(writes = true) {
                if (receivedState[holes.channelId] == raised) setReceived(holes.channelId, before)
            }
        }
    }

    // endregion

    // region Reading

    /**
     * Saves messages fetched by ID, such as the newest of a topic older than the history,
     * so the lists have them, now and at the next start. Returns once the lists show them. Fetches of the range they're in later
     * replace them, and events keep them current meanwhile.
     */
    suspend fun saveFetched(messages: List<ApiMessage>, selfUserId: Int) {
        if (messages.isEmpty()) return
        val parsed = withContext(parsing) { messages.map { StoredMessage.from(it, selfUserId) } }
        val changes = localChanges.watch()
        val rows = changes.over(parsed)
        changes.end()
        touches.incrementAndGet()
        read(writes = true) { upsert(rows) }
    }

    /**
     * The saved messages with reactions, and which of [ids] are saved. Only the continuous
     * history counts, like the web app's, without single messages saved for the lists.
     */
    suspend fun reactions(ids: Collection<Long>): Pair<List<ReactedMessage>, Set<Long>> = read {
        val from = meta?.from ?: Long.MAX_VALUE
        reacted(from) to ids.filter { it >= from }.chunked(500).flatMapTo(HashSet()) { chunk -> get(chunk).map { it.id } }
    }

    /** The saved message [id], or null if it isn't saved. */
    suspend fun message(id: Long): StoredMessage? = read { get(listOf(id)).firstOrNull() }

    /**
     * The same, but null too if it may have changed unseen. Those below the history are only as they were when they were saved, or
     * at the last gap, unless a fetch of their conversation or channel vouches for them.
     */
    suspend fun currentMessage(id: Long): StoredMessage? = read {
        get(listOf(id)).firstOrNull()?.takeIf { row ->
            val channel = (row.conversation as? Conversation.Topic)?.let { NarrowKey.channel(it.channelId) }
            val all = NarrowKey.ALL.takeIf { row.flags and MessageFlags.HISTORICAL == 0 }
            listOfNotNull(all, MessageCodec.key(row.conversation), channel).any { spanState[it]?.find(id)?.checked == true }
        }
    }

    /** Who sent those of these messages that are saved. */
    suspend fun senders(ids: Collection<Long>): Map<Long, Int> = read {
        ids.chunked(500).flatMap { get(it) }.associate { it.id to it.senderId }
    }

    /** How many saved messages of [conversation] are older than [messageId], and how many aren't. */
    suspend fun countAround(conversation: Conversation, messageId: Long): Pair<Int, Int> = read {
        val filter = RowFilter.InConversation(MessageCodec.key(conversation))
        count(filter, 0, messageId - 1) to count(filter, messageId, LIVE)
    }

    /** Who sent the saved messages of [conversation] from the ID [from] on. */
    suspend fun sendersFrom(conversation: Conversation, from: Long): Set<Int> = read {
        senders(listOf(MessageCodec.key(conversation))).filter { it.newestId >= from }.mapTo(HashSet()) { it.senderId }
    }

    /**
     * Runs [block] on the store's thread, after what was asked before and before what's asked next, for
     * something else that has to be saved first. It deals with its own errors.
     */
    fun inOrder(block: () -> Unit) {
        send(Op(writes = false, { block() }))
    }

    // region Event queues

    /** The event queues saved by this run or an earlier one. */
    suspend fun queues(): SavedQueues? = read { queues() }

    /**
     * Saves the event queues, after the events asked to be applied before, and returns once it's
     * done. While the store [missesWrites], it keeps no queue, which would go on after what's
     * missing: the next start then counts as a gap.
     */
    suspend fun saveQueues(queues: SavedQueues?) = saveQueues(queues, emptyMap(), queues?.live?.lastEventId)

    /**
     * The same after an answer of the queue in use, with [news], the events of it that may change the account's state, by ID:
     * they go to the journal in the same transaction as the queue's last event. [after] is the last event before them. If the
     * journal doesn't reach that one, for example because an earlier write failed, it starts over after [news].
     */
    suspend fun saveQueues(queues: SavedQueues?, news: Map<Long, String>, after: Long?) = read(runsAgain = false) {
        transaction {
            val live = queues?.live?.takeUnless { missesWrites }
            val saved = queues()?.live
            val goesOn = live != null && saved?.id == live.id && saved.lastEventId == after && journalSize() + news.size <= JOURNAL_LIMIT
            if (goesOn) addToJournal(news) else trimJournal(null)
            val journalFrom = if (goesOn) saved!!.journalFrom else live?.lastEventId
            setQueues(
                if (missesWrites) {
                    queues?.copy(live = null, draining = emptyList())
                } else {
                    queues?.copy(live = live?.copy(journalFrom = journalFrom!!))
                },
            )
        }
    }

    /** Sets only [SavedQueues.isTakingIn] of what's saved, and returns once it's done. */
    suspend fun markTakingIn(isTakingIn: Boolean) = read(runsAgain = false) {
        val saved = queues()
        if (saved != null && saved.isTakingIn != isTakingIn) setQueues(saved.copy(isTakingIn = isTakingIn))
    }

    /** The events after the one with the ID [after] in the journal of the queue in use, as JSON, or null if it doesn't have all. */
    suspend fun journal(after: Long): Collection<String>? = read {
        val live = queues()?.live
        if (live == null ||
            after !in live.journalFrom..live.lastEventId
        ) {
            null
        } else {
            journal(after).filterKeys { it <= live.lastEventId }.values
        }
    }

    /** The account's state is saved with the events of [queueId] up to [eventId], so the journal doesn't need them any more. */
    suspend fun trimJournal(queueId: String, eventId: Long) = read(runsAgain = false) {
        transaction {
            val queues = queues()
            val live = queues?.live
            if (live != null && live.id == queueId && eventId in live.journalFrom..live.lastEventId) {
                trimJournal(eventId)
                setQueues(queues.copy(live = live.copy(journalFrom = eventId)))
            }
        }
    }

    /** The missed writes were made up for: call it after [restart], [reconcile] and [markGap]. */
    fun forgetMissedWrites() = post { missesWrites = false }

    // endregion

    /** For tests and for showing how much is saved. */
    suspend fun meta(): HistoryMeta? = read { meta }

    suspend fun count(): Int = read { count(0) }

    // endregion

    // Last, so that everything the store's thread touches is set up before it starts.
    init {
        post {
            meta = meta()
            spanState = spans()
            receivedState = receivedFrom()
            this@MessageStore.generation = generation
        }
        scope.launch(storeDispatcher.limitedParallelism(1)) {
            for (first in ops) {
                val batch = arrayListOf(first)
                while (true) batch += ops.tryReceive().getOrNull() ?: break
                run(batch)
            }
        }
    }

    private companion object {
        /** With more events than this, the journal starts over: the state's file can't be written, or it would have been trimmed. */
        const val JOURNAL_LIMIT = 5000

        /** The server takes more, but the IDs have to fit in a URL. */
        const val ID_BATCH = 200

        /** As [receivedFrom] of a channel: whether messages reached you there before you joined is still to be asked. */
        const val ASKING = LIVE

        /** How many messages [askAboutJoined] asks for: enough to tell older ones from a few sent since. */
        const val JOINED_PAGE = 10

        /** How long the events of messages an answer has may take to come. */
        val EVENTS_WAIT = 2.seconds

        /** The pause when the server is busy and doesn't say for how long. */
        val BUSY_PAUSE = 30.seconds

        /** How many conversations opened lately are remembered. */
        const val OPENED_KEPT = 20

        /** How long after a pruning the next is due, and after how long it no longer waits for a quiet moment. */
        val PRUNE_AFTER = 1.days.inWholeMilliseconds
        val PRUNE_OVERDUE = 3.days.inWholeMilliseconds

        /** How many messages one step deletes, and the pause after it. */
        const val PRUNE_STEP = 200
        val PRUNE_PAUSE = 100.milliseconds
    }
}

/**
 * Takes [range], which was just fetched or emptied, out of what's unchecked where it covers
 * either end, and keeps that within the continuous history. A range in the middle stays
 * unchecked: that costs one batch fetched twice at most.
 */
private fun HistoryMeta.checked(range: LongRange): HistoryMeta {
    var span = unchecked ?: return this
    if (!range.isEmpty()) {
        val coversTop = range.first <= span.last && range.last >= span.last
        val coversBottom = range.first <= span.first && range.last >= span.first
        span = when {
            coversTop && coversBottom -> return copy(unchecked = null)
            coversTop -> span.copy(last = range.first - 1)
            coversBottom -> span.copy(first = range.last + 1)
            else -> span
        }
    }
    val first = maxOf(span.first, older?.first ?: from)
    return copy(unchecked = if (first > span.last) null else span.copy(first = first))
}

/** Joins the older stretch once the history reaches back into it. */
private fun HistoryMeta.bridged(): HistoryMeta {
    val older = older ?: return this
    if (from > older.last) return this
    return if (from <= older.first) {
        copy(older = null) // went past it all
    } else {
        copy(from = older.first, isComplete = older.isComplete, older = null)
    }
}
