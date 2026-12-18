package dev.ondt.zulix.core.history

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.api.ApiMessage
import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.api.MessagesResult
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Reaction
import dev.ondt.zulix.core.session.movedTo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.completeWith
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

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
)

/**
 * The account's message history, saved on the phone so the deep download happens once.
 *
 * A start fetches what's new since the newest saved message, together with the last
 * [HistoryLimits.refresh] saved ones in case they changed. Then the history grows backwards
 * in batches until it reaches the limits, and is pruned to them. Events keep it current,
 * including those a lasting event queue held while the app wasn't running. When events were
 * missed, [markGap] has the saved history fetched again, batch by batch, but only on networks
 * that don't count data. Every fetched range replaces what was saved in that range, so
 * messages that were deleted, moved, edited or reacted to meanwhile come right.
 *
 * Fetching runs on the session's dispatcher; the store is only touched on [storeDispatcher],
 * one call at a time, so the order of writes is the order they were asked for.
 */
class History(
    private val store: HistoryStore,
    private val scope: CoroutineScope,
    /** The session's own dispatcher, which runs one thing at a time. */
    private val confined: CoroutineDispatcher,
    storeDispatcher: CoroutineDispatcher,
    private val now: () -> Long,
    private val limits: HistoryLimits = HistoryLimits(),
    private val onError: (Throwable) -> Unit = {},
    /** Whether the phone is on Wi-Fi or another network that doesn't count data. */
    private val unmetered: Flow<Boolean> = flowOf(true),
) {
    private class Op(val writes: Boolean, val run: HistoryStore.() -> Unit)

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

    private val _senders = MutableStateFlow<Map<Conversation, List<Int>>>(emptyMap())

    /**
     * Who wrote in each saved conversation, most recent first, like the web app's recent_senders.ts:
     * the people a list of recent conversations shows. Changes with [newest].
     */
    val senders: StateFlow<Map<Conversation, List<Int>>> = _senders.asStateFlow()

    private var published = emptyMap<Long, Pair<SavedMessage, Message>>()

    init {
        post { meta = meta() }
        scope.launch(storeDispatcher.limitedParallelism(1)) {
            for (first in ops) {
                var op: Op? = first
                var wrote = false
                while (op != null) {
                    try {
                        op.run(store)
                    } catch (e: Exception) {
                        onError(e) // a cache: going without beats stopping
                    }
                    wrote = wrote || op.writes
                    op = ops.tryReceive().getOrNull()
                }
                if (wrote) publish()
            }
        }
    }

    private fun publish() {
        val (rows, senders) = try {
            store.newestByConversation() to store.senders()
        } catch (e: Exception) {
            onError(e)
            return
        }
        // Keep the same objects for what didn't change, so screens can skip them.
        val next = HashMap<Long, Pair<SavedMessage, Message>>(rows.size)
        for (row in rows) next[row.id] = published[row.id]?.takeIf { it.first == row } ?: (row to row.toMessage())
        published = next
        _from.value = meta?.from
        _senders.value = senders.groupBy { it.conversation }
            .mapValues { (_, people) -> people.sortedByDescending { it.newestId }.map { it.senderId } }
        _newest.value = rows.associate { it.conversation to next.getValue(it.id).second }
    }

    private fun post(op: HistoryStore.() -> Unit) {
        ops.trySend(Op(writes = true, op))
    }

    /** Runs [block] on the store after everything asked before it. */
    private suspend fun <T> read(writes: Boolean = false, block: HistoryStore.() -> T): T {
        val result = CompletableDeferred<T>()
        ops.trySend(Op(writes) { result.completeWith(runCatching { block() }) })
        return result.await()
    }

    // region Events

    /** Events seen while a fetch was out, by fetch. Only touched on [confined]. */
    private val missedByFetch = ArrayList<MutableList<Event>>()

    /** Keeps the saved history current. Call it on [confined], for every event, in order. */
    fun onEvent(event: Event, selfUserId: Int) {
        if (!event.changesHistory()) return
        missedByFetch.forEach { it += event }
        post { apply(event, selfUserId) }
    }

    private fun Event.changesHistory() =
        this is Event.NewMessage || this is Event.UpdateMessage || this is Event.DeleteMessages || this is Event.Reaction

    private fun HistoryStore.apply(event: Event, selfUserId: Int) {
        when (event) {
            is Event.NewMessage -> save(SavedMessage.from(event.message, selfUserId))
            is Event.UpdateMessage -> {
                event.movedTo()?.let { move(event.messageIds, it) }
                event.renderedContent?.let { setPreview(event.messageId, SavedMessage.previewOf(it)) }
            }
            is Event.DeleteMessages -> delete(event.messageIds + listOfNotNull(event.messageId))
            is Event.Reaction -> get(listOf(event.messageId)).firstOrNull()?.let { message ->
                val reaction = Reaction(Emoji(event.type, event.code, event.name), event.userId)
                val reactions = when {
                    event.op == "remove" -> message.reactions - reaction
                    reaction in message.reactions -> return@let
                    else -> message.reactions + reaction
                }
                setReactions(message.id, reactions)
            }
            else -> Unit
        }
    }

    // endregion

    // region Fetching

    private var caughtUp = false
    private var resumeFrom: Long? = null
    private var refreshedFrom: Long? = null
    private var job: Job? = null
    private var isPruned = false

    /** Whether this start's catch-up is done, so the lists show what the server has. */
    val isCaughtUp get() = caughtUp

    /**
     * Call when the session registers a new event queue, before applying its events:
     * events may have been missed, so the next [catchUp] asks the server what changed.
     */
    fun restart() {
        job?.cancel()
        caughtUp = false
        isPruned = false
        refreshedFrom = null
        // Before any event of the new queue can save a newer message.
        post { resumeFrom = newestId() }
    }

    /** What changed since the newest saved message. On [confined]. Throws if the server can't be reached. */
    suspend fun catchUp(api: ZulipApi, selfUserId: Int) {
        if (caughtUp) return
        val (meta, newest) = read { meta to resumeFrom }
        if (meta == null || newest == null) {
            fetchNewest(api, selfUserId, older = null)
        } else {
            val result = fetch(api, Anchor.At(newest), limits.refresh, limits.catchUp, includeAnchor = true)
            val low = result.low ?: newest
            refreshedFrom = low
            if (result.messages.foundNewest) {
                write(low..Long.MAX_VALUE, result, selfUserId) { it.copy(from = minOf(it.from, low)).bridged() }
            } else {
                // More came while the app was away than one request brings. Start again from
                // the newest, and fill the gap going back until it reaches what's saved.
                val high = result.messages.messages.maxOfOrNull { it.id } ?: newest
                write(low..high, result, selfUserId) { it.copy(from = minOf(it.from, low)).bridged() }
                val saved = read { this@History.meta }!!
                refreshedFrom = null // what's current starts at the newest batch instead
                saved.older?.let { older -> write(older.first..older.last, null, selfUserId) { it.copy(older = null) } }
                fetchNewest(api, selfUserId, Stretch(saved.from, high, saved.isComplete))
            }
        }
        read { this@History.publish() } // so the lists have it as soon as this returns
        caughtUp = true
    }

    private suspend fun fetchNewest(api: ZulipApi, selfUserId: Int, older: Stretch?) {
        val result = fetch(api, Anchor.Newest, limits.firstBatch, 0, includeAnchor = true)
        val low = result.low ?: 0
        if (refreshedFrom == null) refreshedFrom = low
        // With nothing older worth keeping, whatever is saved goes.
        val range = if (older == null) 0..Long.MAX_VALUE else low..Long.MAX_VALUE
        write(range, result, selfUserId) { HistoryMeta(from = low, older = older, unchecked = it.unchecked).bridged() }
    }

    /**
     * Fetches older history in the background until the limits are reached, prunes, and
     * fetches again what a gap left unchecked. Does nothing until [catchUp] is done or while
     * it's already running. A failure waits for the next call.
     */
    fun continueInBackground(api: ZulipApi, selfUserId: Int) {
        if (!caughtUp || job?.isActive == true || isSettled()) return
        job = scope.launch(confined) {
            try {
                while (true) {
                    val meta = checkLimits(read { meta } ?: return@launch)
                    if (meta.isComplete) break
                    delay(limits.delay)
                    fetchOlder(api, selfUserId, meta)
                }
                prune()
                isPruned = true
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
        return caughtUp && isPruned && meta.isComplete && meta.older == null && meta.unchecked == null
    }

    private suspend fun fetchOlder(api: ZulipApi, selfUserId: Int, meta: HistoryMeta) {
        val result = fetch(api, Anchor.At(meta.from), limits.batch, 0, includeAnchor = false)
        val low = result.low
        if (low == null) { // nothing older, though the server didn't say so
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
        val (count, oldest) = read { count(meta.from) to oldest(meta.from)?.timestamp }
        val reached = count >= limits.maximum || count >= limits.minimum && oldest != null && oldest < cutoff()
        if (!reached) return meta
        // An older stretch beyond the limits would only be pruned.
        write(meta.older?.let { it.first..it.last } ?: LongRange.EMPTY, null, 0) { it.copy(isComplete = true, older = null) }
        return read { this@History.meta }!!
    }

    /**
     * Keeps the newest [HistoryLimits.maximum] messages, and of those beyond the first
     * [HistoryLimits.minimum], only ones from the last [HistoryLimits.days].
     */
    private suspend fun prune() {
        val cut = read {
            val meta = meta ?: return@read null
            if (!meta.isComplete || meta.older != null) return@read null
            val count = count(meta.from)
            var cut = meta.from
            if (count > limits.maximum) cut = maxOf(cut, nthNewestId(limits.maximum - 1) ?: cut)
            if (count > limits.minimum) {
                val keepMinimum = nthNewestId(limits.minimum - 1) ?: cut
                val keepRecent = firstIdSince(meta.from, cutoff()) ?: Long.MAX_VALUE
                cut = maxOf(cut, minOf(keepMinimum, keepRecent))
            }
            cut.takeIf { it > meta.from && count(cut) < count }
        } ?: return
        // Single messages saved below it for the lists stay.
        write(read { meta!!.from }..<cut, null, 0) { it.copy(from = cut) }
    }

    /**
     * Call when events were missed, because no event queue was there to hold them: the
     * saved messages below what this start fetched again may have changed anywhere, so
     * they're all unchecked until [repair] got to them. On [confined].
     */
    fun markGap() {
        val refreshed = refreshedFrom
        post {
            val meta = meta ?: return@post
            val newest = newestId() ?: return@post
            val last = minOf(newest, refreshed?.let { it - 1 } ?: newest)
            val first = meta.older?.first ?: meta.from
            if (last < first) return@post
            val next = meta.copy(unchecked = Unchecked(first, maxOf(last, meta.unchecked?.last ?: last)))
            replace(LongRange.EMPTY, emptyList(), next)
            this@History.meta = next
        }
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
            val kept = result.copy(messages = result.messages.copy(messages = result.messages.messages.filter { it.id in start..span.last }))
            write(start..span.last, kept, selfUserId) { it }
        }
    }

    private fun cutoff() = now() / 1000 - limits.days * 24 * 60 * 60L

    /** A fetched batch, with the events that came while it was out. */
    private data class Fetched(val messages: MessagesResult, val missed: List<Event>) {
        /** The lowest ID the batch vouches for: 0 if it reached the first message, null if it's empty otherwise. */
        val low: Long? get() = if (messages.foundOldest) 0 else messages.messages.minOfOrNull { it.id }
    }

    private suspend fun fetch(api: ZulipApi, anchor: Anchor, before: Int, after: Int, includeAnchor: Boolean): Fetched {
        val missed = ArrayList<Event>()
        missedByFetch += missed
        try {
            return Fetched(api.history(anchor, before, after, includeAnchor), missed)
        } finally {
            missedByFetch.remove(missed)
        }
    }

    /**
     * Replaces what's saved in [range] with [fetched], then applies again the events that came
     * while it was out, which the server's answer may predate. [change] makes the new meta.
     */
    private suspend fun write(range: LongRange, fetched: Fetched?, selfUserId: Int, change: (HistoryMeta) -> HistoryMeta) =
        read(writes = true) {
            val next = change(meta ?: HistoryMeta(from = 0)).checked(range)
            val messages = fetched?.messages?.messages.orEmpty().map { SavedMessage.from(it, selfUserId) }
            replace(range, messages, next)
            meta = next
            fetched?.missed?.forEach { apply(it, selfUserId) }
        }

    // endregion

    // region Reading

    /**
     * Saves messages fetched by ID, such as the newest of a topic older than the history,
     * so the lists have them at the next start too. Fetches of the range they're in later
     * replace them, and events keep them current meanwhile.
     */
    fun saveFetched(messages: List<ApiMessage>, selfUserId: Int) {
        if (messages.isNotEmpty()) post { messages.forEach { save(SavedMessage.from(it, selfUserId)) } }
    }

    /**
     * The saved messages with reactions, and which of [ids] are saved. Only the continuous
     * history counts, like the web app's, without single messages saved for the lists.
     */
    suspend fun reactions(ids: Collection<Long>): Pair<List<ReactedMessage>, Set<Long>> = read {
        val from = meta?.from ?: Long.MAX_VALUE
        reacted(from) to ids.filter { it >= from }.chunked(500).flatMapTo(HashSet()) { chunk -> get(chunk).map { it.id } }
    }

    /** Who sent those of these messages that are saved. */
    suspend fun senders(ids: Collection<Long>): Map<Long, Int> = read {
        ids.chunked(500).flatMap { get(it) }.associate { it.id to it.senderId }
    }

    // region Event queues

    /** The event queues saved by this run or an earlier one. */
    suspend fun queues(): SavedQueues? = read { queues() }

    /** Saves the event queues, after the events asked to be applied before, and returns once it's done. */
    suspend fun saveQueues(queues: SavedQueues?) = read { setQueues(queues) }

    // endregion

    /** For tests and for showing how much is saved. */
    suspend fun meta(): HistoryMeta? = read { meta }

    suspend fun count(): Int = read { count(0) }

    // endregion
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
    return if (from <= older.first) copy(older = null) // went past it all
    else copy(from = older.first, isComplete = older.isComplete, older = null)
}
