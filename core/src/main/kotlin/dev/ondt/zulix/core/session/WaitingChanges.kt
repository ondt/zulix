package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.api.SkippedChannelsException
import dev.ondt.zulix.core.api.UnreadableAnswerException
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.MessageFlag
import dev.ondt.zulix.core.model.Reaction
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.withReaction
import dev.ondt.zulix.core.model.withoutReaction
import dev.ondt.zulix.core.store.LocalChanges
import dev.ondt.zulix.core.store.MessageFlags
import dev.ondt.zulix.core.store.StoredMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * What you changed that the server hasn't confirmed: the one way changes of the kind "make this
 * be that" reach the server. Each is a [ChangeKey] with the value you want.
 *
 * A change shows at once and stays, without a connection, after you leave the screen and after
 * Android ends the app. The list has one entry for each thing, so of several changes to it
 * only the last is sent. The entry goes once the server has the value you want.
 *
 * **Showing.** A change shows by an event like the one the server sends for it ([eventsOf]), which goes
 * through the session as if it had come, to the state, the store and the windows ([show]).
 * Whatever the server says meanwhile is laid under it: [hear] drops from its events what you have changed again
 * since, and [Watch] puts the list over fetched messages and a new state. So nothing flickers
 * back. If another device changes the same thing while yours waits, yours wins, as it's sent last.
 *
 * **Sending.** One request at a time, in the order you made the changes; flags set alike go together. An
 * unclear answer (a lost connection, a proxy's error page, a server in trouble) means the server may have done it or not, so
 * the change is sent again, which does no harm: it asks for a value, not for a step. That's also why
 * sending messages, edits, moves, deletions, reports, reminders, votes and to-do lists aren't
 * here. Done twice they'd be done twice, or you should see how they went. While connected, a change that fails
 * waits longer each time ([backoff]) and the others go ahead of it; without a connection
 * nothing is tried until the event queue answers again ([connected]), or you read something in a
 * notification ([tryNow]). A request that hangs is given up after a while, so that it doesn't hold up the others.
 *
 * **Refusals.** Only when the server says no ([isRefusal]) is a change undone, back to what
 * the server last said it has. Whoever made it hears why from [makeAndWait], or if they're gone, or the app
 * ended since, [refusals] does. When a request for several messages is refused, it may be for one of them, so it's
 * halved until that one is alone.
 *
 * **Saving.** The list has a file of its own ([SavedChanges]), written before the saved messages show a change
 * ([beforeStore]), so they never show one the app forgot. It isn't in the messages' database, which goes whenever its
 * tables change or the saved data is reset. A change from an earlier run is sent again, as its request
 * may have been lost. Logging out deletes the file.
 *
 * Everything here runs on [confined].
 */
internal class WaitingChanges(
    private val api: ZulipApi,
    private val scope: CoroutineScope,
    private val confined: CoroutineDispatcher,
    /** Where to write the file, which blocks. */
    private val savingDispatcher: CoroutineDispatcher,
    private val saved: SavedChanges?,
    /** Runs a block on the store's thread, after what it was asked before and before what it's asked next. */
    private val beforeStore: (() -> Unit) -> Unit,
    private val state: () -> RealmState?,
    /** Whether events of an earlier queue are still to come, which may say that a topic was renamed. */
    private val isDraining: () -> Boolean,
    private val show: (Event) -> Unit,
    /** Called with what a change set, once the server has it. */
    private val onConfirmed: (ChangeKey, JsonElement) -> Unit,
) : LocalChanges {
    /** One change. Its value is [wanted] here and [onServer] there, as far as the app knows. */
    class Change(val key: ChangeKey, var wanted: JsonElement, var onServer: JsonElement) {
        /** Whether a request got no clear answer, so the server may have it either way, whatever [onServer] says. */
        var isUncertain = false
        var isSending = false

        /** Whether [sendTogether] should have done it, which an event is to confirm. */
        var isExpected = false

        /** What an event said since the last request went out. */
        var heard: JsonElement? = null

        /** How many requests in a row got no clear answer, and whether it waits before the next. */
        var failures = 0
        var isResting = false

        /** How many of [failures] in a row were the server's own errors. */
        var serverErrors = 0

        /** What may mean "no" or "already so", until [connected]. */
        var denial: ZulipException? = null

        /** With how many others at most it's sent, since a request for more was refused. */
        var batch = BATCH_SIZE

        /** For a message marked read or unread: where it is, to count it there. */
        var place: Event.MessageDetail? = null

        /** Whether [show] had a state to show it in. */
        var isShown = false

        /** Gets why the server refused it, or null once it's settled or changed again. */
        var outcome = CompletableDeferred<ZulipException?>()

        /** Whether someone hears of [outcome]. */
        var isAwaited = false
    }

    /** In the order you made them. */
    private val waiting = LinkedHashMap<ChangeKey, Change>()

    val isEmpty get() = waiting.isEmpty()

    private val _refusals = Channel<Refusal>(8, BufferOverflow.DROP_OLDEST)

    /** Refusals nobody waited for, each once. */
    val refusals: Flow<Refusal> = _refusals.receiveAsFlow()

    /** Whether [load] is done: before that, writing would lose what the file has. */
    private var isLoaded = saved == null
    private var isClosed = false

    // region Making changes

    /**
     * Makes each of [keys] be [value], where [current] is what it shows now unless a change of
     * it waits. Returns those that weren't so already. [place] tells where a message marked read or unread is.
     */
    fun set(
        keys: Collection<ChangeKey>,
        value: JsonElement,
        place: (ChangeKey) -> Event.MessageDetail? = { null },
        current: (ChangeKey) -> JsonElement,
    ): List<Change> {
        if (isClosed) return emptyList()
        val changed = ArrayList<Change>()
        for (key in keys) {
            val before = waiting[key]
            val now = before?.wanted ?: current(key)
            if (now == value) continue
            val change = before ?: Change(key, wanted = value, onServer = now).also { waiting[key] = it }
            change.wanted = value
            change.place = place(key) ?: change.place
            if (change.isExpected) change.isUncertain = true
            change.isResting = false
            change.denial = null
            change.isShown = false
            // The latest call is the one to tell.
            change.outcome.complete(null)
            change.outcome = CompletableDeferred()
            change.isAwaited = false
            changed += change
        }
        if (changed.isEmpty()) return changed
        // Before the store has what it shows.
        save()
        saved?.let { file -> beforeStore(file::write) }
        showPending()
        // Changed back before the server heard of it.
        for (change in changed) if (!change.isSending && !change.isUncertain && change.wanted == change.onServer) settle(change)
        save()
        wake()
        return changed
    }

    /**
     * Runs [make], which calls [set], even if the caller goes away right after a tap. Returns once
     * the server has the changes, which may take until there's a connection again, or throws why it
     * refused. They don't need the caller to stay for that.
     */
    suspend fun makeAndWait(make: suspend () -> List<Change>) {
        var awaited = emptyList<Pair<Change, CompletableDeferred<ZulipException?>>>()
        try {
            withContext(confined + NonCancellable) {
                awaited = make().onEach { it.isAwaited = true }.map { it to it.outcome }
            }
            val refusals = awaited.mapNotNull { (_, outcome) -> outcome.await() }
            refusals.firstOrNull()?.let { throw it }
        } catch (e: CancellationException) {
            withContext(confined + NonCancellable) { leave(awaited) }
            throw e
        }
    }

    /** Whoever waited is gone, so [refusals] has to tell, also of what they didn't hear any more. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun leave(awaited: List<Pair<Change, CompletableDeferred<ZulipException?>>>) {
        val untold = LinkedHashMap<ChangeKind, ZulipException>()
        for ((change, outcome) in awaited) {
            if (outcome.isCompleted) {
                outcome.getCompleted()?.let { untold[change.key.kind] = it }
            } else {
                change.isAwaited = false
            }
        }
        for ((kind, error) in untold) _refusals.trySend(Refusal(kind, error))
    }

    /** Takes up what an earlier run left. Changes made since are newer. */
    suspend fun load() {
        if (isLoaded) return
        val changes = withContext(savingDispatcher) { saved?.read() }.orEmpty()
        isLoaded = true
        for (old in changes) {
            if (old.key in waiting) continue
            // The request may have reached the server or not.
            waiting[old.key] = Change(old.key, old.wanted, old.onServer).also {
                it.isUncertain = true
                it.place = old.place
            }
        }
        save()
        wake()
    }

    /** There's a state now, so what waited for one shows and can be sent. */
    fun onState() {
        showPending()
        wake()
    }

    private fun showPending() {
        val self = state()?.selfUserId ?: return
        val hidden = waiting.values.filterNot { it.isShown }
        hidden.forEach { it.isShown = true }
        eventsOf(hidden.associate { it.key to it.wanted }, self, places()).forEach(show)
    }

    /** Where the messages marked read or unread are. */
    private fun places(): Map<Long, Event.MessageDetail> = buildMap {
        for ((key, change) in waiting) if (key.isRead) change.place?.let { put(key.messageId!!, it) }
    }

    // endregion

    // region Sending

    private var sender: Job? = null

    /** Whether the event queue answers, so that a failure is about the change rather than the connection. */
    private var isConnected = false

    /** Whether a request failed without a connection: then the next waits for [connected]. */
    private var isStopped = false

    /** The request under way, and the one that was when the connection was lost. */
    private var underWay: Job? = null
    private var doubtful: Job? = null

    /** The event queue answered, and [hear] had its events, so the server can be reached. [isReconnected] if it couldn't before. */
    fun connected(isReconnected: Boolean) {
        for (change in waiting.values.toList()) {
            val denial = change.denial ?: continue
            change.denial = null
            change.isResting = false
            change.isUncertain = false
            if (change.wanted != change.onServer) {
                refuse(change, change.wanted, denial)
                save()
            }
        }
        settleAgreed()
        // On a connection that's likely gone, it could hold up the others for a minute.
        doubtful?.cancel()
        doubtful = null
        if (isReconnected || !isConnected) waiting.values.forEach { it.isResting = false }
        isConnected = true
        isStopped = false
        wake()
    }

    fun disconnected() {
        isConnected = false
        doubtful = underWay
    }

    /** Tries once more without waiting for [connected], which doesn't come while the app isn't on screen. */
    fun tryNow() {
        isStopped = false
        wake()
    }

    private fun wake() {
        if (sender?.isActive == true) return // it looks again before it ends
        sender = scope.launch(confined) {
            while (true) {
                val first = next() ?: break
                // You read several in a moment, so they go together.
                if (first.first().isMarkingRead) delay(READ_BATCH_DELAY)
                send(next() ?: break)
            }
        }
    }

    private val Change.isMarkingRead get() = key.isRead && wanted.isOn

    /**
     * What to send next, with those that can go with it: the first in order, but what failed goes after
     * what didn't, and what you read, which there may be much of, after all else.
     */
    private fun next(): List<Change>? {
        if (isClosed || isStopped) return null
        // Without a state, a refusal couldn't be undone. The server refuses no mark as read.
        val canUndo = state() != null
        val due =
            waiting.values.filter {
                (canUndo || it.isMarkingRead) && !(it.key is ChangeKey.Topic && isDraining()) && !it.isSending && !it.isResting &&
                    (it.isUncertain || it.wanted != it.onServer)
            }
        val first = due.minWithOrNull(compareBy({ it.isMarkingRead }, { it.failures })) ?: return null
        val flag = (first.key as? ChangeKey.Flag)?.flag ?: return listOf(first)
        return due.filter { (it.key as? ChangeKey.Flag)?.flag == flag && it.wanted == first.wanted && it.batch == first.batch }.take(
            first.batch,
        )
    }

    /**
     * Has [request], which does more than these, tell the server of [changes] in place of a request of
     * their own. If it fails, that's thrown, and they're sent as usual. So are those no event says are
     * done soon after: the server may have some elsewhere, for example in a topic renamed just now.
     */
    suspend fun sendTogether(changes: List<Change>, request: suspend () -> Unit) {
        val sent = changes.filter { waiting[it.key] === it && !it.isSending }
        try {
            sending(sent, request)
            sent.forEach { it.isExpected = true }
            rest(sent, EVENT_PATIENCE)
        } catch (e: Exception) {
            // Part of it may be done.
            sent.forEach { it.isUncertain = true }
            throw e
        } finally {
            settleAgreed()
            save()
            wake()
        }
    }

    private suspend fun <T> sending(changes: List<Change>, request: suspend () -> T): T {
        changes.forEach {
            it.isSending = true
            it.isExpected = false
            it.heard = null
        }
        return try {
            request()
        } finally {
            changes.forEach { it.isSending = false }
        }
    }

    private suspend fun send(changes: List<Change>) {
        val first = changes.first()
        val value = first.wanted
        var ignored = emptySet<Int>()
        val error = try {
            ignored = sending(changes) {
                supervisorScope {
                    // Longer each time, for a slow connection. One that's dead mustn't hold up the others for long.
                    val patience = REQUEST_PATIENCE * (changes.minOf { it.failures } + 1)
                    val request = async { withTimeout(patience) { request(changes.map { it.key }, value) } }
                    underWay = request
                    request.await()
                }
            }
            null
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            e // given up by connected(), or timed out
        } catch (e: Exception) {
            e
        }
        when {
            error == null -> {
                val (refused, done) = changes.partition { it.key.isRead && it.place?.channelId in ignored }
                done.forEach { confirm(it, value) }
                refused.forEach { refuse(it, value, SkippedChannelsException(ignored)) }
            }

            // Told to wait, which goes for every request.
            error is ZulipException && error.retryAfter != null -> delay(error.retryAfter)

            // The server says "already so" and "no" to muting someone with the same code. If it's already so, it
            // also says that in an event or register, which may still be on its way: connected() decides.
            error is ZulipException && error.code == "BAD_REQUEST" && first.key is ChangeKey.User &&
                (first.isUncertain || !isConnected || first.onServer == value) -> if (first.wanted == value) {
                first.denial = error
                first.isUncertain = true
                first.isResting = true
            }

            error is ZulipException && isRefusal(error, changes) -> refuse(changes, value, error)

            else -> retryLater(changes, error)
        }
        settleAgreed()
        save()
    }

    /** Returns the channels whose messages the server left as they were, because you aren't in them. */
    private suspend fun request(keys: List<ChangeKey>, value: JsonElement): Set<Int> {
        when (val key = keys.first()) {
            is ChangeKey.Flag -> return api.updateFlag(keys.map { it.messageId!! }, key.flag, value.isOn)

            is ChangeKey.Reaction -> try {
                api.setReaction(key.messageId, key.emoji, value.isOn)
            } catch (e: ZulipException) {
                // Sent before, or another of your devices got there first: it's already how it should be.
                if (e.code != "REACTION_ALREADY_EXISTS" && e.code != "REACTION_DOES_NOT_EXIST") throw e
            }

            is ChangeKey.Topic -> api.setTopicVisibility(key.topic.channelId, key.topic.topic, value.int)

            is ChangeKey.Channel -> api.setChannelProperty(key.channelId, key.property, value)

            is ChangeKey.User -> api.setUserMuted(key.userId, value.isOn)

            ChangeKey.Status -> statusOf(value).let { api.setStatus(it.text, it.emoji) }

            is ChangeKey.Setting -> api.updateSettings(key.name to value.jsonPrimitive.content)
        }
        return emptySet()
    }

    /** The server has [value], unless an event since said otherwise: another device may have changed it. */
    private fun confirm(change: Change, value: JsonElement) {
        if (waiting[change.key] !== change) return // the message is gone
        change.onServer = change.heard ?: value
        change.isUncertain = false
        change.failures = 0
        change.serverErrors = 0
        if (change.wanted == change.onServer) settle(change)
    }

    /**
     * Whether the server itself said no, rather than something on the way to it. Its own errors
     * (500) may pass, so they count only once they keep coming. A login that no longer works (401) ends
     * the session anyway.
     */
    private fun isRefusal(error: ZulipException, changes: List<Change>): Boolean = when {
        error is UnreadableAnswerException -> false

        error.httpStatus == 500 -> {
            changes.forEach { it.serverErrors++ }
            // Reading can't be refused, so it's the server's trouble, and it goes on trying.
            changes.any { it.serverErrors > SERVER_ERRORS && !it.isMarkingRead }
        }

        else -> error.httpStatus in 400..499 && error.httpStatus != 401 && error.httpStatus != 429
    }

    private fun refuse(changes: List<Change>, value: JsonElement, error: ZulipException) {
        // Maybe only because of one of them, such as a deleted message. A server in trouble gets no more requests for it.
        if (changes.size > 1 && error.httpStatus != 500) {
            changes.forEach { it.batch = (changes.size + 1) / 2 }
        } else {
            changes.forEach { refuse(it, value, error) }
        }
    }

    private fun refuse(change: Change, value: JsonElement, error: ZulipException) {
        if (waiting[change.key] !== change) return
        change.isUncertain = false
        // Unless you changed it again meanwhile: then that's sent next.
        val isUndone = change.wanted == value && change.wanted != change.onServer
        if (isUndone) {
            change.wanted = change.onServer
            change.isShown = false
            showPending()
        }
        if (change.wanted == change.onServer) settle(change, error.takeIf { isUndone })
    }

    private fun retryLater(changes: List<Change>, error: Exception) {
        changes.forEach {
            it.isUncertain = true
            it.failures++
            if ((error as? ZulipException)?.httpStatus != 500) it.serverErrors = 0
        }
        when {
            // Given up, as there's a new connection.
            error is CancellationException && error !is TimeoutCancellationException -> Unit

            isConnected -> rest(changes, backoff(changes.minOf { it.failures }))

            else -> isStopped = true
        }
    }

    /** Has [changes] wait before they're sent. */
    private fun rest(changes: List<Change>, time: Duration) {
        changes.forEach { it.isResting = true }
        scope.launch(confined) {
            delay(time)
            changes.forEach { it.isResting = false }
            wake()
        }
    }

    /**
     * Settles what the server turned out to have already. Only once all events that came together
     * are heard, as a later one may take back what an earlier one said, and not what's uncertain: its
     * event may be of an earlier request.
     */
    private fun settleAgreed() {
        val agreed = waiting.values.filter { !it.isSending && !it.isUncertain && it.wanted == it.onServer }
        if (agreed.isEmpty()) return
        agreed.forEach { settle(it) }
        save()
    }

    /** [change] is done: the server has what shows, or [isGone], what it was about. */
    private fun settle(change: Change, refusal: ZulipException? = null, isGone: Boolean = false) {
        waiting -= change.key
        for (watch in watches) watch.known[change.key] = change.onServer
        if (refusal != null && !change.isAwaited) _refusals.trySend(Refusal(change.key.kind, refusal))
        if (refusal == null && !isGone) onConfirmed(change.key, change.onServer)
        change.outcome.complete(refusal)
    }

    // endregion

    // region What the server says

    /**
     * [event] as it should apply, or null if not at all: without what you have changed again since, which would undo
     * what you see until the server has your last change too. Notes what it says about the
     * server, and drops your changes to messages that are gone. For an event of an earlier queue, only call it
     * for what register doesn't tell ([isDrained]). Changes that agree now are settled by [connected].
     */
    fun hear(event: Event, isDrained: Boolean = false): Event? {
        if (waiting.isEmpty()) return event
        val self = state()?.selfUserId ?: return event
        if (event is Event.DeleteMessages) {
            // Also sent for messages moved to where you can't read them. The server would only refuse.
            val gone = (event.messageIds + listOfNotNull(event.messageId)).toSet()
            waiting.values.filter { it.key.messageId in gone }.forEach { settle(it, isGone = true) }
            save()
            return event
        }
        if (event is Event.UpdateMessage) follow(event, self)
        if (event is Event.NewMessage) {
            // Read in a notification before it came here.
            val isRead = waiting[ChangeKey.Flag(event.message.id, MessageFlag.READ)]?.wanted == ON && MessageFlag.READ !in event.flags
            return if (isRead) event.copy(flags = event.flags + MessageFlag.READ) else event
        }
        val outdated = HashSet<ChangeKey>()
        var isNews = false
        for ((key, value) in event.saidValues(self, waiting.keys)) {
            val change = waiting[key] ?: continue
            if (isDrained && key.isInRegister) continue
            isNews = true
            change.onServer = value
            change.heard = value
            if (change.wanted != value) outdated += key
        }
        if (isNews) save()
        return if (outdated.isEmpty()) event else event.without(outdated)
    }

    /**
     * Moved messages are counted where they went. When a whole topic moves, the server takes its
     * visibility along, so a change of it goes to the topic's new place.
     */
    private fun follow(event: Event.UpdateMessage, self: Int) {
        event.movedTo()?.let { to ->
            for (id in event.messageIds) {
                val change = waiting[ChangeKey.Flag(id, MessageFlag.READ)] ?: continue
                change.place = change.place?.copy(channelId = to.channelId, topic = to.topic)
            }
            save()
        }
        if (event.propagateMode != "change_all") return
        val (from, to) = event.topicMove(self) ?: return
        if (from == to) return
        val change = waiting[ChangeKey.Topic(from)] ?: return
        val moved = ChangeKey.Topic(to)
        val there = JsonPrimitive(state()?.visibility(to)?.apiValue ?: return)
        settle(change, isGone = true)
        if (moved !in waiting) waiting[moved] = Change(moved, change.wanted, there).also { it.isUncertain = true }
        eventsOf(mapOf(change.key to JsonPrimitive(TopicVisibility.INHERIT.apiValue)), self, emptyMap()).forEach(show)
        showPending()
        save()
        wake()
    }

    /** Whether register says what the server has, which is newer than any event of an earlier queue. */
    private val ChangeKey.isInRegister: Boolean
        get() = when (this) {
            is ChangeKey.Flag -> flag == MessageFlag.STARRED || flag == MessageFlag.READ
            is ChangeKey.Reaction -> false
            is ChangeKey.Topic, is ChangeKey.Channel, is ChangeKey.User, ChangeKey.Status, is ChangeKey.Setting -> true
        }

    /**
     * What register says the server has: [value] of each change, or null where it doesn't tell. A
     * request under way may still change that, and says so itself.
     */
    fun hearState(value: (ChangeKey) -> JsonElement?) {
        for (change in waiting.values.toList()) {
            if (change.isSending) continue
            change.onServer = value(change.key) ?: continue
            change.isUncertain = false
            if (change.wanted == change.onServer) settle(change)
        }
        save()
    }

    /** [state] with your changes. */
    fun over(state: RealmState): RealmState = state.with(waiting.mapValues { it.value.wanted })

    private fun RealmState.with(values: Map<ChangeKey, JsonElement>) =
        eventsOf(values, selfUserId, places()).fold(this) { state, event -> state.reduce(event) }

    /** [LocalChanges.Watch], also for a new state. */
    inner class Watch(
        /** The changes that waited when it began, with what became of them. */
        val known: HashMap<ChangeKey, JsonElement>,
    ) : LocalChanges.Watch {
        private fun values() = known + waiting.mapValues { it.value.wanted }

        /** [state], which register just told, as you left it. */
        fun over(state: RealmState): RealmState = state.with(values())

        override fun over(rows: List<StoredMessage>): List<StoredMessage> {
            val self = state()?.selfUserId ?: return rows
            val ids = rows.mapTo(HashSet()) { it.id }
            val changes = values().entries.filter { it.key.messageId in ids }.groupBy { it.key.messageId }
            if (changes.isEmpty()) return rows
            return rows.map { row ->
                changes[row.id].orEmpty().fold(row) { row, (key, value) ->
                    when (key) {
                        is ChangeKey.Flag -> {
                            val bit = MessageFlags.bit(key.flag) ?: 0
                            row.copy(flags = if (value.isOn) row.flags or bit else row.flags and bit.inv())
                        }

                        is ChangeKey.Reaction -> {
                            val yours = Reaction(key.emoji, self)
                            row.copy(
                                reactions = if (value.isOn) row.reactions.withReaction(yours) else row.reactions.withoutReaction(yours),
                            )
                        }

                        is ChangeKey.Topic, is ChangeKey.Channel, is ChangeKey.User, ChangeKey.Status, is ChangeKey.Setting -> row
                    }
                }
            }
        }

        override fun end() {
            watches -= this
        }
    }

    private val watches = ArrayList<Watch>()

    override fun watch() = Watch(waiting.mapValuesTo(HashMap()) { it.value.wanted }).also { watches += it }

    // endregion

    // region Saving

    private var writer: Job? = null
    private var needsWriting = false

    /** Writes the list to its file soon, off [confined]. */
    private fun save() {
        val saved = saved ?: return
        if (!isLoaded || isClosed) return
        saved.set(waiting.values.map { SavedChange(it.key, it.wanted, it.onServer, it.place.takeUnless { _ -> it.wanted.isOn }) })
        needsWriting = true
        if (writer?.isActive == true) return
        writer = scope.launch(confined) {
            while (needsWriting) {
                needsWriting = false
                withContext(savingDispatcher) { saved.write() }
            }
        }
    }

    /**
     * Nothing is sent or saved from here on. The list stays in its file for the next session,
     * which it's up to the caller to delete at logout.
     */
    suspend fun close() {
        isClosed = true
        withContext(savingDispatcher) {
            saved?.write()
            saved?.close()
        }
    }

    // endregion

    private companion object {
        val READ_BATCH_DELAY = 500.milliseconds

        val REQUEST_PATIENCE = 15.seconds

        /** How long after a request its events are waited for. */
        val EVENT_PATIENCE = 10.seconds

        /** The server takes more, but an answer should come soon. */
        const val BATCH_SIZE = 500

        /** How many errors of the server's own in a row are waited out before they count as a refusal, as in the web app. */
        const val SERVER_ERRORS = 5

        /** After [failures] failures in a row: 1 s, 2 s, 4 s and so on, up to 5 minutes. */
        fun backoff(failures: Int): Duration = (1 shl (failures - 1).coerceIn(0, 9)).seconds.coerceAtMost(5.minutes)
    }
}
