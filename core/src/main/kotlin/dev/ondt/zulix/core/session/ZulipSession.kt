package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.api.ApiMessage
import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.api.Progress
import dev.ondt.zulix.core.api.SkippedChannelsException
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.api.ZulipJson
import dev.ondt.zulix.core.model.AccountSetting
import dev.ondt.zulix.core.model.ChannelNotification
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.EmojiPick
import dev.ondt.zulix.core.model.EmojiSection
import dev.ondt.zulix.core.model.IsKind
import dev.ondt.zulix.core.model.MarkReadOnScroll
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.MessageFlag
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.Reaction
import dev.ondt.zulix.core.model.Search
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserSettings
import dev.ondt.zulix.core.model.UserStatus
import dev.ondt.zulix.core.model.WEB_EMOJI_ROW
import dev.ondt.zulix.core.model.WEB_FREQUENT_ROWS
import dev.ondt.zulix.core.model.emojiSections
import dev.ondt.zulix.core.model.everyonesMostUsedEmoji
import dev.ondt.zulix.core.model.frequentEmoji
import dev.ondt.zulix.core.model.yourMostUsedEmoji
import dev.ondt.zulix.core.store.Change
import dev.ondt.zulix.core.store.HistoryLimits
import dev.ondt.zulix.core.store.InMemoryMessageDb
import dev.ondt.zulix.core.store.LIVE
import dev.ondt.zulix.core.store.MessageCodec
import dev.ondt.zulix.core.store.MessageDb
import dev.ondt.zulix.core.store.MessageFlags
import dev.ondt.zulix.core.store.MessageStore
import dev.ondt.zulix.core.store.RowFilter
import dev.ondt.zulix.core.store.SavedQueue
import dev.ondt.zulix.core.store.SavedQueues
import dev.ondt.zulix.core.store.ShownTopics
import dev.ondt.zulix.core.store.StoreException
import dev.ondt.zulix.core.store.TopicList
import dev.ondt.zulix.core.store.topicsInHistory
import dev.ondt.zulix.core.widget.LocalSubmessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import java.time.Instant
import java.util.Locale
import java.util.PriorityQueue
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** What the app says about the connection. Brief trouble isn't worth telling, so it shows as [LIVE]. */
enum class ConnectionStatus {
    /** Fetching the account's state, with nothing saved to show meanwhile. */
    CONNECTING,

    /** What shows is from an earlier time, and the server is being asked what changed since. */
    UPDATING,

    /** Connected, or trying again for too short a time to be worth telling, or not running. */
    LIVE,

    /** The server has been out of reach for a few seconds. */
    RECONNECTING,

    /** Like [RECONNECTING], while the phone has no network the app may use. */
    WAITING_FOR_NETWORK,
}

/** A message you sent that the server hasn't echoed back yet. */
data class OutgoingMessage(
    val localId: String,
    val conversation: Conversation,
    val content: String,
    /** Set once the server accepted the message. */
    val sentId: Long? = null,
    val error: Throwable? = null,
)

/** The server has a message you sent. [newVisibility] is what its topic is set to since, if writing there changed that. */
data class SentMessage(val localId: String, val id: Long, val conversation: Conversation, val newVisibility: TopicVisibility?)

/**
 * One logged-in account, kept live.
 *
 * [run] fetches the server's state, then holds a request open until something
 * changes and folds each event into [state] and [messages]. The server pushes
 * changes down that open request; nothing here asks on a timer.
 *
 * All changes happen on [confined], one at a time, so feeds and state never
 * see an event twice or out of order.
 *
 * With [savedParts], a start shows the state and the messages as they were last time ([openSaved])
 * until the server answers. Then the new state takes its place, and what's open goes on from
 * where it was. [status] says [ConnectionStatus.UPDATING] meanwhile.
 */
class ZulipSession(
    val api: ZulipApi,
    internal val scope: CoroutineScope,
    /** Also where HTML is parsed, off [confined]. */
    internal val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    /** The phone's clock, in milliseconds. */
    private val now: () -> Long = System::currentTimeMillis,
    private val onUnparseableEvent: (Event.Ignored) -> Unit = {},
    /** Where the account's messages are saved. */
    messageDb: MessageDb = InMemoryMessageDb(),
    /** Where to read and write [messageDb] and [savedParts], which blocks. */
    storeDispatcher: CoroutineDispatcher = dispatcher,
    historyLimits: HistoryLimits = HistoryLimits(),
    onHistoryError: (Throwable) -> Unit = {},
    /** Which network the phone is on, so that fetching the history again waits for Wi-Fi. */
    private val connectivity: Connectivity = Connectivity.Unmetered,
    /** For messages that help find out why something didn't work, for debugging only. */
    private val debugLog: (String) -> Unit = {},
    /** Called when a topic went from the first place to the second, with the messages to come. */
    private val onTopicMoved: (TopicMove) -> Unit = {},
    /** Called with the local ID of a message once the server has it, maybe twice, just before it leaves [outgoing]. */
    private val onSent: (String) -> Unit = {},
    /** Where [state] is kept for the next start to open from, or null to always ask the server first. */
    private val savedParts: SavedParts? = null,
    /** Hears what happens to the connection, for a log. Called on [confined], so it mustn't block. */
    private val onConnection: (ConnectionEvent) -> Unit = {},
) {
    internal val confined = dispatcher.limitedParallelism(1)

    private val savingDispatcher = storeDispatcher

    /** What you changed that the server hasn't confirmed. */
    internal val waiting: WaitingChanges = WaitingChanges(
        api,
        scope,
        confined,
        savingDispatcher,
        savedParts?.let { parts -> SavedChanges(parts) { debugLog("Waiting changes: not read or written: $it") } },
        beforeStore = { store.inOrder(it) },
        state = { _state.value },
        isDraining = { draining.isNotEmpty() },
        show = ::apply, onConfirmed = ::onConfirmed,
    )

    /** What you changed that the server refused, so it was undone, where no screen was there to say so. Each comes once. */
    val refusals: Flow<Refusal> get() = waiting.refusals

    internal val tasks = Tasks()

    /**
     * What the session is busy with that the first screen may be waiting for, in the order
     * the tasks started: while it connects, catches up and loads the newest messages.
     * Empty while it isn't running.
     */
    val running: StateFlow<List<Task>> get() = tasks.running

    /** The saved messages, for the lists of conversations and the emoji you use. */
    val store = MessageStore(
        messageDb, scope, confined, storeDispatcher, dispatcher, now, historyLimits, onHistoryError,
        connectivity.isUnmetered,
        localChanges = waiting, hold = { windows.flatMapTo(HashSet()) { it.hold() } }, tasks = tasks,
    )

    private val _state = MutableStateFlow<RealmState?>(null)

    /** Null until the server's first answer, or until [openSaved] found what an earlier run saved. */
    val state: StateFlow<RealmState?> = _state.asStateFlow()

    private val queueCurrent = MutableStateFlow(false)

    /** Whether there are [draining] queues, whose events may change what's saved, or turn out to be gone. */
    private val isDraining = MutableStateFlow(false)

    /**
     * Whether the store is as current as events make it: this run had its first answer on the
     * event queue, with what the queues of earlier runs held, or its catch-up is done. Until
     * then, spans that reach the newest message did so as of the last time the app was
     * connected. Where events were missed, those spans were closed when the queue was made.
     */
    internal val isStoreCurrent: Boolean get() = !isDraining.value && (queueCurrent.value || store.isCaughtUp)

    /** [isStoreCurrent], to follow. */
    internal val storeCurrent: Flow<Boolean> =
        combine(isDraining, queueCurrent, store.caughtUpFlow) { draining, events, caughtUp -> !draining && (events || caughtUp) }
            .distinctUntilChanged()

    private val _outgoing = MutableStateFlow<List<OutgoingMessage>>(emptyList())
    val outgoing: StateFlow<List<OutgoingMessage>> = _outgoing.asStateFlow()

    private val _sent = MutableSharedFlow<SentMessage>(extraBufferCapacity = 16)

    private val _uploadsChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Whenever the list of the files you uploaded is another one. */
    val uploadsChanged: SharedFlow<Unit> = _uploadsChanged.asSharedFlow()

    private val _invitationsChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Whenever the list of invitations may be another one, also when events about it were missed. */
    val invitationsChanged: SharedFlow<Unit> = _invitationsChanged.asSharedFlow()

    /** Each message you send, once the server has it. */
    val sent: SharedFlow<SentMessage> = _sent.asSharedFlow()

    private val _status = MutableStateFlow(ConnectionStatus.CONNECTING)
    val status: StateFlow<ConnectionStatus> = _status.asStateFlow()

    /** Why the connection is down, or null while it's fine. */
    private val _connectionError = MutableStateFlow<Throwable?>(null)
    val connectionError: StateFlow<Throwable?> = _connectionError.asStateFlow()

    private val _typing = MutableStateFlow<Map<Conversation, Set<Int>>>(emptyMap())
    val typing: StateFlow<Map<Conversation, Set<Int>>> = _typing.asStateFlow()
    private val _beingEdited = MutableStateFlow<Set<Long>>(emptySet())

    /** The messages someone is typing an edit of right now. */
    val beingEdited: StateFlow<Set<Long>> = _beingEdited.asStateFlow()

    private val presenceExchange = PresenceExchange(this, now)

    /**
     * Who is around, as of the server's last word. Collect it only while someone can see it: that makes
     * it follow the clock, and in invisible mode it's what asks the server.
     */
    val presence: StateFlow<Presence?> = presenceExchange.presence

    private val _lastActive = MutableStateFlow<Map<Int, Instant>>(emptyMap())

    /** When people were last active, by user ID, as [findLastActive] last heard. */
    val lastActive: StateFlow<Map<Int, Instant>> = _lastActive.asStateFlow()

    /**
     * Asks the server when [user] was last active, for someone who isn't around now. Counts from when
     * they joined if they never were since, or if the server has nothing on them, which it answers with
     * an error (presence.ts status_from_raw, user_card_popover.ts fetch_presence_for_popover).
     */
    suspend fun findLastActive(user: User) {
        val seen = try {
            api.lastSeen(user.id).presence.let { it.activeAt ?: it.latest?.timestamp }
        } catch (e: ZulipException) {
            if (e.httpStatus != 400) throw e
            null
        }
        val at = listOfNotNull(seen, user.joinedAt).maxOrNull() ?: return
        _lastActive.update { it + (user.id to Instant.ofEpochSecond(at)) }
    }

    private val peoplesChannels = PeoplesChannels(api, confined)

    /** The IDs of the channels people are subscribed to, for whom [findChannelsOf] found out, kept in step with events. */
    val channelsOfPeople: StateFlow<Map<Int, Set<Int>>> get() = peoplesChannels.known

    /** Finds out which channels someone is subscribed to, unless that's known. Ask again once connected again, as events may be missing. */
    suspend fun findChannelsOf(userId: Int) = peoplesChannels.find(userId)

    /**
     * Tells the server you're active while [isOnScreen] says so, like the other Zulip apps.
     * [hadUserInput] is set by the app at each touch or key, and cleared here once reported.
     * Runs until cancelled.
     */
    suspend fun reportPresence(isOnScreen: Flow<Boolean>, hadUserInput: AtomicBoolean): Nothing =
        presenceExchange.report(isOnScreen, hadUserInput)

    /** The windows open on the messages. Only on [confined]. */
    internal val windows = LinkedHashSet<FeedWindow>()

    /** The messages windows show, parsed. Only on [confined]. */
    internal val cache = MessageCache()

    /** For each [reload] under way, what changed in the store meanwhile, with the op it's as of. Only on [confined]. */
    private val changedWhileReading = ArrayList<HashMap<Long, Long>>()

    init {
        scope.launch(confined) { store.changes.collect(::onChange) }
        scope.launch(confined) { presenceExchange.run() }
    }

    /** After the store committed [change]: what windows hold is read again where it changed. */
    private suspend fun onChange(change: Change) {
        // Before anything else reads the moved messages, which then no longer show there.
        if (change.moved.isNotEmpty()) windows.toList().forEach { it.followMove(change.moved) }
        if (change.left.isNotEmpty()) scope.launch(confined) { findMoved(change.left) }
        cache.committed(change.upTo)
        for (changed in changedWhileReading) change.updated.associateWithTo(changed) { change.upTo }
        cache.remove(change.deleted)
        val stale = change.updated.filter { it in cache && cache.isOlderThan(it, change.upTo) }
        if (stale.isNotEmpty()) {
            reload(stale)
            windows.toList().forEach { it.republish() }
        }
        windows.toList().forEach { it.onChange(change) }
        // Yours, that came with a fetch or from an earlier queue rather than as an event of this one.
        if (_outgoing.value.any { it.sentId in change.inserted }) {
            _outgoing.update { outgoing -> outgoing.filterNot { it.sentId in change.inserted } }
        }
    }

    /**
     * Messages came again and were no longer in the topics [left]: they moved while no queue heard of it. A topic that has
     * no messages now went there as a whole, which [onTopicMoved] would have heard from the event.
     */
    private suspend fun findMoved(left: Map<String, Set<Conversation>>) {
        val self = _state.value?.selfUserId ?: return
        for ((key, places) in left) {
            val from = MessageCodec.conversationOfKey(key, self) as? Conversation.Topic ?: continue
            val to = places.singleOrNull() as? Conversation.Topic ?: continue
            val isEmpty = try {
                moves.newestIn(from) == null
            } catch (_: IOException) {
                false
            } catch (_: ZulipException) {
                false
            }
            if (isEmpty) onTopicMoved(TopicMove(from, to, isYours = false, isWhole = true))
        }
    }

    /**
     * Reads these messages from the store into [cache], parsing them off [confined]. Those that
     * changed in the store meanwhile are read again: [onChange] only does that for held ones.
     */
    private suspend fun reload(ids: Collection<Long>) {
        val changed = HashMap<Long, Long>()
        changedWhileReading += changed
        val seq = try {
            val (rows, seq) = store.readAt { ids.chunked(500).flatMap { get(it) } }
            val held = rows.associate { it.id to cache[it.id] }
            val parsed = withContext(dispatcher) { rows.map { MessageCache.Parsed.of(it, held[it.id]) } }
            cache.put(parsed, seq)
            seq
        } finally {
            changedWhileReading.removeAll { it === changed }
        }
        val stale = ids.filter { (changed[it] ?: 0) > seq && cache.isOlderThan(it, changed.getValue(it)) }
        if (stale.isNotEmpty()) reload(stale)
    }

    /** Makes sure [cache] has these messages, as far as the store does. */
    internal suspend fun loadIntoCache(ids: Collection<Long>) {
        val missing = ids.filter { it !in cache }
        if (missing.isNotEmpty()) reload(missing)
    }

    /** [heardAt] is when it last answered, by [now]. */
    private class Queue(val id: String, val lastEventId: Long, val longPoll: Duration, val timeoutSeconds: Int, val heardAt: Long)

    private var queue: Queue? = null

    /** Queues of earlier runs, oldest first, whose events the saved history still needs. */
    private var draining: List<SavedQueue> = emptyList()
        set(value) {
            field = value
            isDraining.value = value.isNotEmpty()
        }

    /** Whether [takeUp] was done. */
    private var isLoaded = false

    /** Whether the server dropped the queue in use, so its events since were missed. */
    private var lostQueue = false

    private var featureLevel: Int? = null

    /** Set by [closeQueues], for logging out, and by [retire]: no queue is made any more, and nothing is saved. */
    private var isClosed = false

    /** Whether [state] came from the server since the app started. Until then it's what [openSaved] found, if anything. */
    private var isRegistered = false

    /** Whether [openSaved] found something to show. */
    private var isFromSaved = false

    /**
     * Whether windows open on what's saved without waiting: the state is an earlier run's, or
     * was until a moment ago, and the store isn't current yet. Once it is, they go on from there.
     */
    internal val showsSaved: Boolean get() = isFromSaved && !isStoreCurrent

    /**
     * Whether more than a moment's changes may be missing in what shows: until the first answer
     * on the event queue, after the server dropped the queue, and after a longer time away.
     */
    private var isBehind = true

    /** Whether there were events no queue held, so that messages are missing until the store's catch-up is done. */
    private var missedEvents = false

    /** Whether there was something to show before the last register: what an earlier run or an earlier queue left. */
    private var wasShown = false

    /** Whether only that catch-up is left before what shows is current. */
    private var awaitsCatchUp = false

    /** When [run] last ended, or when the trouble it had then began, by [now]. */
    private var leftAt: Long? = null

    /** Whether the phone has a network the app may use, as far as [run] last heard. */
    private val online = MutableStateFlow(true)

    /** Whether a request is likely to reach the server now. */
    internal val isReachable: Boolean
        get() = online.value && _status.value != ConnectionStatus.RECONNECTING && _status.value != ConnectionStatus.WAITING_FOR_NETWORK

    /** Sent by [reconnectNow], for [run]. */
    private val cameBack = Channel<Unit>(Channel.CONFLATED)

    /**
     * For when the app comes back on screen: a connection that's down is tried again at once,
     * and what went wrong before is forgotten, so nothing shows unless the new tries fail too.
     */
    fun reconnectNow() {
        cameBack.trySend(Unit)
    }

    /**
     * Runs until cancelled. Calling it again resumes from the last event seen.
     * Throws [ZulipException] with status 401 if the login was revoked.
     *
     * When a request fails, it's tried again at once, then after [retryDelay]. Most troubles
     * pass within a second, for example right after the app comes back on screen, so [status]
     * says so only after [TROUBLE_GRACE] without an answer. While what shows is from an earlier
     * run or a longer time ago, it says that at once.
     */
    suspend fun run(): Nothing = withContext(confined) {
        openSaved()
        coroutineScope {
            launch {
                val self = _state.filterNotNull().first().selfUserId
                delay(LINKS_DELAY)
                store.links.start(this@ZulipSession.scope, dispatcher, api.credentials.realmUrl, self)
            }
            launch {
                connectivity.isOnline.distinctUntilChanged().collect {
                    debugLog("Connection: the phone is ${if (it) "online" else "offline"}")
                    online.value = it
                }
            }
            var failures = 0
            var resuming = true

            /** When the first of the failures in a row happened, by [now]. */
            var troubleSince: Long? = null

            /** Tells about the trouble once [TROUBLE_GRACE] is over. */
            var telling: Job? = null

            /** Whether [telling] is past its wait, and keeps [status] right. */
            var isTelling = false

            /** Counts the tries that failed. */
            val failed = MutableStateFlow(0)

            /** Counts the times the app came back on screen. */
            val returns = MutableStateFlow(0)

            // For [onConnection]: since when there has been no connection, or null while there is one,
            // with the failures since then and which kinds of them were told.
            var downSince: Long? = now()
            var failuresSince = 0
            val told = HashSet<Trouble>()
            var isResumed = true

            /** After longer trouble, or time away, what shows is old, whatever the next try brings. */
            fun noteAbsence(since: Long?) {
                if (since != null && now() - since > ABSENCE.inWholeMilliseconds) isBehind = true
            }

            fun forgetTrouble() {
                telling?.cancel()
                telling = null
                isTelling = false
                troubleSince = null
                _status.value = when {
                    _state.value == null -> ConnectionStatus.CONNECTING
                    isBehind && _status.value == ConnectionStatus.WAITING_FOR_NETWORK && !online.value -> _status.value
                    isBehind -> ConnectionStatus.UPDATING
                    else -> ConnectionStatus.LIVE
                }
            }

            // Nothing an earlier run said is shown until this one has trouble of its own.
            forgetTrouble()

            // After a time away, the first answer usually comes within a second. Only if it doesn't,
            // it's worth telling that what shows is old.
            val absent = if (isBehind) {
                null
            } else {
                launch {
                    val since = leftAt
                    delay(ABSENCE_GRACE)
                    noteAbsence(since)
                    if (isBehind && _status.value == ConnectionStatus.LIVE) _status.value = ConnectionStatus.UPDATING
                }
            }
            launch {
                // While it waits to tell about trouble, what shows is old already. So whether there's
                // a network at all is said soon.
                combine(online, _status) { isOnline, status -> isOnline to status }.collectLatest { (isOnline, status) ->
                    if (isTelling) return@collectLatest
                    if (!isOnline && status == ConnectionStatus.UPDATING) {
                        delay(OFFLINE_GRACE)
                        // The server may have answered just now.
                        if (_status.value == ConnectionStatus.UPDATING) _status.value = ConnectionStatus.WAITING_FOR_NETWORK
                    } else if (isOnline && status == ConnectionStatus.WAITING_FOR_NETWORK) {
                        _status.value = ConnectionStatus.UPDATING
                    }
                }
            }
            launch {
                for (unit in cameBack) {
                    debugLog(
                        "Connection: back on screen${if (troubleSince != null) " after $failures failures, trying again at once" else ""}",
                    )
                    failures = 0
                    noteAbsence(troubleSince)
                    forgetTrouble()
                    returns.value++
                }
            }
            try {
                while (true) {
                    if (isClosed) awaitCancellation()
                    val startedAt = now()
                    var step = "register"
                    try {
                        val current = queue ?: run {
                            isResumed = false
                            register().also { onConnection(ConnectionEvent.Registered((now() - startedAt).milliseconds)) }
                        }
                        step = if (resuming) "events (answer at once)" else "events (long poll)"
                        // Right after (re)connecting, ask for an immediate answer to learn that we're live.
                        val events = coroutineScope {
                            // Fetched side by side, so catching up costs no extra time.
                            val drained = if (draining.isEmpty()) {
                                null
                            } else {
                                async {
                                    // Until it's done, even across failures: what's being waited for.
                                    if (tasks.running.value.none { it is Task.CatchingUp }) tasks.show(Task.CatchingUp())
                                    fetchDrained(draining)
                                }
                            }
                            val events =
                                api.events(current.id, current.lastEventId, dontBlock = resuming || drained != null, current.longPoll)
                            drained?.await()?.let { applyDrained(it) }
                            events
                        }
                        if (isClosed) awaitCancellation()
                        for (json in events) waiting.hear(Event.parse(ZulipJson, json))?.let(::apply)
                        queueCurrent.value = true
                        queue =
                            Queue(
                                current.id,
                                events.maxOfOrNull(Event::id) ?: current.lastEventId,
                                current.longPoll,
                                current.timeoutSeconds,
                                heardAt = now(),
                            )
                        // Before the next request tells the server these events can go.
                        if (saveQueues() && store.missesWrites) recoverStore()
                        downSince?.let {
                            onConnection(ConnectionEvent.Connected(isResumed, events.size, (now() - it).milliseconds, failuresSince))
                            downSince = null
                            failuresSince = 0
                            told.clear()
                        }
                        isResumed = true
                        troubleSince?.let { debugLog("Connection: live again, ${now() - it} ms after the first of $failures failures") }
                        absent?.cancel()
                        // The lists show saved messages, which may lack the newest until then.
                        awaitsCatchUp = wasShown && missedEvents && !store.isCaughtUp
                        isBehind = awaitsCatchUp
                        forgetTrouble()
                        _connectionError.value = null
                        waiting.connected(isReconnected = resuming)
                        resuming = false
                        failures = 0
                        fillInHistory()
                        prepare()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed.value++
                        waiting.disconnected()
                        if (e is ZulipException && e.httpStatus == 401) throw e
                        resuming = true
                        val wasConnected = downSince == null
                        if (wasConnected) downSince = now()
                        if (e is ZulipException && e.code == "BAD_EVENT_QUEUE_ID") {
                            onConnection(ConnectionEvent.QueueExpired(isEarlier = false))
                            debugLog("Connection: the server dropped queue ${queue?.id}, starting over")
                            // The server dropped us, for example after a long time away: start over.
                            queue = null
                            lostQueue = true
                            // The server answered, so there's no trouble, but what shows is old.
                            isBehind = true
                            awaitsCatchUp = false
                            forgetTrouble()
                            continue
                        }
                        failures++
                        failuresSince++
                        val trouble = Trouble.of(e, online.value)
                        if (told.add(trouble)) {
                            val at = if (wasConnected) ConnectionEvent.Failed.Step.WAITING else ConnectionEvent.Failed.Step.CONNECTING
                            val status = (e as? ZulipException)?.httpStatus
                            onConnection(ConnectionEvent.Failed(at, trouble, status, (now() - startedAt).milliseconds))
                        }
                        val since = troubleSince ?: now().also { troubleSince = it }
                        if (telling == null) {
                            telling = launch {
                                delay(TROUBLE_GRACE)
                                // The try under way, or one about to start, may yet work: rather than
                                // flash the bar, it gets a moment. Success cancels this.
                                val before = failed.value
                                withTimeoutOrNull(ATTEMPT_PATIENCE) { failed.first { it > before } }
                                debugLog("Connection: still down after ${now() - since} ms, telling")
                                isTelling = true
                                // The failures there were when the first state came, which ends the trouble unless more follow.
                                var failedBefore: Int? = null
                                combine(online, _state, failed) { isOnline, state, count ->
                                    if (state == null) failedBefore = count
                                    when {
                                        failedBefore == count -> ConnectionStatus.CONNECTING
                                        !isOnline -> ConnectionStatus.WAITING_FOR_NETWORK
                                        else -> ConnectionStatus.RECONNECTING
                                    }
                                }.distinctUntilChanged().collectLatest {
                                    // A network is back: the try it starts likely works, so the bar
                                    // doesn't switch to "Reconnecting" for that moment.
                                    if (it == ConnectionStatus.RECONNECTING && _status.value == ConnectionStatus.WAITING_FOR_NETWORK) {
                                        noteAbsence(since)
                                        if (isBehind) {
                                            _status.value = ConnectionStatus.UPDATING
                                            val tried = failed.value
                                            failed.first { count -> count > tried }
                                        } else {
                                            delay(ATTEMPT_PATIENCE)
                                        }
                                    }
                                    _status.value = it
                                }
                            }
                        }
                        _connectionError.value = e
                        val retryAfter = (e as? ZulipException)?.retryAfter
                        val wait = retryAfter ?: retryDelay(failures)
                        debugLog(
                            "Connection: $step failed after ${now() - startedAt} ms, failure $failures, " +
                                "${now() - since} ms into the trouble, ${if (online.value) "online" else "offline"}, " +
                                "trying again in $wait: ${e.javaClass.name}: ${e.message}",
                        )
                        // The server asked for that long, so neither a network nor coming back cuts it short.
                        if (retryAfter != null) {
                            delay(retryAfter)
                        } else if (pause(wait, online, returns)) {
                            failures = 0 // a new network: quick tries again
                        }
                    }
                }
            } finally {
                onConnection(ConnectionEvent.Closed)
                waiting.disconnected()
                leftAt = troubleSince ?: now()
                forgetTrouble()
                store.stopPruning()
                // Those of connecting. The history's go on without, as it does.
                for (task in listOf(Task.OpeningSaved, Task.Connecting, Task.LoadingAccount(), Task.CatchingUp())) tasks.end(task)
            }
        }
        @Suppress("UNREACHABLE_CODE")
        error("unreachable")
    }

    /**
     * Waits [duration], or less: until a network comes back after there was none, or the app
     * comes back on screen, by [returns]. Says whether it was the network.
     */
    private suspend fun pause(duration: Duration, online: StateFlow<Boolean>, returns: StateFlow<Int>): Boolean {
        if (duration <= Duration.ZERO) return false
        return withTimeoutOrNull(duration) {
            merge(
                flow {
                    if (online.value) online.first { !it }
                    online.first { it }
                    emit(true)
                },
                returns.drop(1).map { false },
            ).first()
        } ?: false
    }

    /**
     * Fetches the account's state and opens a new event queue. The queue lasts a day without
     * the app where the server allows that, so that the next start can fetch from it what
     * changed meanwhile. The queue of the last run is drained after this, not resumed,
     * because the state on screen comes from this snapshot.
     */
    private suspend fun register(): Queue {
        val saved = if (isLoaded) null else tasks.during(Task.OpeningSaved) { store.queues() }
        if (featureLevel == null) {
            featureLevel = saved?.featureLevel ?: tasks.during(Task.Connecting) {
                try {
                    api.featureLevel()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null // then this queue lasts the server's default
                }
            }
        }
        val lasting = (featureLevel ?: 0) >= LASTING_QUEUE_FEATURE_LEVEL
        // Not ended by a failure: the tries after it are the same task, which is what the screen waits for.
        tasks.show(Task.LoadingAccount(Task.LoadingAccount.Phase.Waiting))
        val times = RegisterTimes(api.timeSource)
        val watch = waiting.watch()
        val snapshot = try {
            api.register(idleQueueTimeout = if (lasting) LASTING_QUEUE.inWholeSeconds.toInt() else null) { progress ->
                times.on(progress)
                tasks.update(
                    when (progress) {
                        is Progress.Receiving ->
                            Task.LoadingAccount(Task.LoadingAccount.Phase.Downloading, progress.received, progress.total)

                        is Progress.Reading -> Task.LoadingAccount(Task.LoadingAccount.Phase.Reading)
                    },
                )
            }
        } catch (e: Throwable) {
            // Until the next try, the screen waits for the account, not for a step of a try that failed.
            tasks.update(Task.LoadingAccount())
            if (e !is CancellationException) debugLog("Register: failed ${times.failed()}")
            watch.end()
            throw e
        }
        times.decoded()
        if (isClosed) {
            deleteQueues(listOf(snapshot.queueId))
            awaitCancellation()
        }
        featureLevel = snapshot.featureLevel
        val shown = _state.value
        val before = shown?.channels?.keys
        if (shown != null) wasShown = true
        // What you changed that the server didn't know of yet when it made this stays as you left it.
        val told = RealmState.from(snapshot)
        waiting.hearState { key ->
            when (key) {
                is ChangeKey.Flag -> when (key.flag) {
                    MessageFlag.STARRED -> onOrOff(key.messageId in told.starred)

                    // The server may leave out old unread messages.
                    MessageFlag.READ -> onOrOff(key.messageId !in told.unreads).takeUnless { it.isOn && told.oldUnreadsMissing }

                    else -> null
                }

                is ChangeKey.Reaction -> null

                is ChangeKey.Topic -> JsonPrimitive(told.visibility(key.topic).apiValue)

                is ChangeKey.Channel -> told.channels[key.channelId]?.valueOf(key.property)

                is ChangeKey.User -> onOrOff(key.userId in told.mutedUserIds)

                ChangeKey.Status -> told.userStatus[told.selfUserId].toJson()

                is ChangeKey.Setting -> snapshot.userSettings[key.name]
            }
        }
        peoplesChannels.onRegister()
        val state = watch.over(told)
        watch.end()
        _state.value = state
        _invitationsChanged.tryEmit(Unit)
        val isFirst = !isRegistered
        isRegistered = true
        tasks.end(Task.LoadingAccount())
        debugLog("Register: ${times.done()}")
        _typing.value = emptyMap()
        _beingEdited.value = emptySet()
        // Sent ones the store doesn't have yet stay until it does: until its catch-up at the latest.
        val sent = _outgoing.value.mapNotNullTo(HashSet()) { it.sentId }
        if (!isFromSaved) {
            _outgoing.update { outgoing -> outgoing.filter { it.sentId == null } }
        } else if (sent.isNotEmpty()) {
            sentBefore += sent
        }
        forgetFeeds()
        windows.toList().forEach { it.restart() }
        filling?.cancel()
        uncertainDirect.clear()
        askedPreviews.clear()
        _topicPreviews.value = emptyMap()
        store.restart()
        // Before any event of this queue, which may change flags again.
        store.reconcile(state.unreads.ids, state.oldUnreadsMissing, state.starred, state.unreads.mentions)
        takeUp(saved)
        waiting.onState()
        waiting.connected(isReconnected = true)
        // As if the event had come that said so.
        val gone = (shown?.channels?.keys.orEmpty() + shown?.otherChannels?.keys.orEmpty()).filter { state.channel(it) == null }
        if (gone.isNotEmpty()) {
            store.onChannels(Event.ChannelsDeleted(gone), { false }) { shown?.channel(it)?.historyPublicToSubscribers }
        }
        // Without a queue from before, there's no knowing what changed meanwhile.
        if (isFirst && draining.isEmpty()) {
            missedEvents = true
            store.markGap(inAllAlong(subscribedBefore))
        }
        if (lostQueue) {
            lostQueue = false
            missedEvents = true
            store.markGap(inAllAlong(before))
        }
        val timeout = snapshot.idleQueueTimeoutSeconds ?: DEFAULT_QUEUE_TIMEOUT_SECONDS
        return Queue(snapshot.queueId, snapshot.lastEventId, snapshot.longPollTimeoutSeconds.seconds, timeout, heardAt = now()).also {
            queue = it
            saveQueues()
            fillInHistory()
        }
    }

    /**
     * Takes up what an earlier run left with its queues, once: the queues to drain. Comes before
     * any [saveQueues], which would write over what wasn't taken up.
     */
    private fun takeUp(saved: SavedQueues?) {
        if (isLoaded) return
        isLoaded = true
        if (featureLevel == null) featureLevel = saved?.featureLevel
        draining = saved?.draining.orEmpty() + listOfNotNull(saved?.live)
        subscribedBefore = saved?.subscribed
    }

    /** Messages sent before the queue in use was made, which it may bring no event for. */
    private val sentBefore = HashSet<Long>()

    /** The channels you were in when the queues being drained were saved. */
    private var subscribedBefore: Set<Int>? = null

    /** Of the channels you were in [before], those you're in now, or null if that isn't known. */
    private fun inAllAlong(before: Set<Int>?): Set<Int>? = before?.intersect(_state.value?.channels?.keys.orEmpty())

    /** What a queue of an earlier run held: its events, or null if it's gone. */
    private class Drained(val queue: SavedQueue, val events: List<JsonObject>?, val exists: Boolean)

    /**
     * Fetches what the queues of earlier runs hold. One request each is enough: they were
     * asked after the new queue was made, so whatever comes later is in that one too.
     * Throws only when the server can't be reached, to try again.
     */
    private suspend fun fetchDrained(queues: List<SavedQueue>): List<Drained> = queues.map { old ->
        // The server keeps a queue for its timeout after the last request, which began before polledAt.
        if (now() - old.polledAt > (old.timeoutSeconds.seconds + DRAIN_MARGIN).inWholeMilliseconds) {
            return@map Drained(old, null, exists = false)
        }
        try {
            Drained(old, api.events(old.id, old.lastEventId, dontBlock = true, Duration.ZERO, answerWithin = 60.seconds), exists = true)
        } catch (e: ZulipException) {
            val isGone = e.httpStatus in 400..499 && e.httpStatus != 401 && e.httpStatus != 429 && e.retryAfter == null
            if (!isGone) throw e
            // Dropped, or it can't give every event since the last one applied.
            Drained(old, null, exists = e.code != "BAD_EVENT_QUEUE_ID")
        }
    }

    /**
     * Applies to the saved messages what changed while the app wasn't running, and deletes
     * those queues. Only to the store: the state on screen is newer, and so are its read and
     * starred flags, which the store took from register. Events that also came on the new
     * queue are applied twice, which leaves the store as it was.
     */
    private suspend fun applyDrained(drained: List<Drained>) {
        val startedAt = now()
        val state = _state.value ?: return tasks.end(Task.CatchingUp())
        val changes = drained.sumOf { it.events?.size ?: 0 }
        if (changes > 0) tasks.show(Task.CatchingUp(changes))
        // Counted as the store takes each in, on its thread, while the next ones are parsed here.
        val applied = AtomicInteger()
        val counted = {
            val count = applied.incrementAndGet()
            tasks.update(Task.CatchingUp(changes, count)) { it is Task.CatchingUp && it.changes == changes && it.applied < count }
        }
        for (old in drained) {
            if (old.events == null) {
                missedEvents = true
                store.markGap(inAllAlong(subscribedBefore))
            } else {
                for (json in old.events) {
                    val event = waiting.hear(Event.parse(ZulipJson, json), isDrained = true)
                    if (event == null) {
                        counted()
                        continue
                    }
                    store.onDrainedEvent(event, state.selfUserId, _state.value ?: state, applied = counted) ?: counted()
                    // To a queue made without the archived_channels capability, an archived channel was deleted.
                    val isGone = event !is Event.ChannelsDeleted || event.channelIds.none { state.channel(it) != null }
                    // The state is newer than the event, so what the channel was before isn't known.
                    if (isGone) store.onChannels(event, { state.channels[it]?.isPrivate == true }) { null }
                    (event as? Event.UpdateMessage)?.topicMove(state.selfUserId)?.let(onTopicMoved)
                }
            }
        }
        // Windows go by what the store knows once nothing is left to drain, so it takes all this in first.
        store.awaitLoaded()
        draining = emptyList()
        store.fetchMovedIn(api, state.selfUserId)
        // Once the store has applied them all, which this waits for.
        saveQueues()
        tasks.end(Task.CatchingUp())
        if (drained.any { it.events == null }) onConnection(ConnectionEvent.QueueExpired(isEarlier = true))
        if (drained.any { it.events != null }) onConnection(ConnectionEvent.ChangesApplied(changes, (now() - startedAt).milliseconds))
        val existing = drained.filter { it.exists }.map { it.queue.id }
        if (existing.isNotEmpty()) scope.launch(confined) { deleteQueues(existing) }
    }

    /** Returns whether it's saved. Without, the server has events the next start can't ask for again, which it notices. */
    private suspend fun saveQueues(): Boolean {
        val live = queue?.let { SavedQueue(it.id, it.lastEventId, it.timeoutSeconds, it.heardAt) }
        // Until the server answered, the state is one saved a little earlier than the queues.
        val subscribed = if (isRegistered) _state.value?.channels?.keys?.toSet() else subscribedBefore
        return try {
            store.saveQueues(SavedQueues(featureLevel, live, draining, subscribed))
            true
        } catch (e: StoreException) {
            debugLog("Connection: the event queue wasn't saved: ${e.cause}")
            false
        }
    }

    /** When [recoverStore] last ran. */
    private var recoveredAt: Long? = null

    /**
     * Writes to the store failed, for example with the phone's storage full, and work again:
     * what they'd have changed is fetched again, as after missed events. At most once in
     * [RECOVERY_PAUSE], so that storage that keeps failing doesn't keep asking the server.
     */
    private suspend fun recoverStore() {
        val state = _state.value ?: return
        val last = recoveredAt
        if (last != null && now() - last < RECOVERY_PAUSE.inWholeMilliseconds) return
        recoveredAt = now()
        debugLog("Saved messages: some writes failed, fetching what they missed")
        filling?.cancel()
        missedEvents = true
        store.restart()
        store.reconcile(state.unreads.ids, state.oldUnreadsMissing, state.starred, state.unreads.mentions)
        store.markGap(state.channels.keys.toSet())
        store.forgetMissedWrites()
        saveQueues()
    }

    /** Asks the server to drop queues now rather than at their timeout. Gives up quietly. */
    suspend fun deleteQueues(ids: Collection<String>) {
        for (id in ids) {
            try {
                api.deleteQueue(id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The server drops it at its timeout anyway.
            }
        }
    }

    // region What the next start opens from

    /** Held while something is written. */
    private val saving = Mutex()

    /** The state as last written, or null if none was in this run. Guarded by [saving]. */
    private var savedState: RealmState? = null

    private var openingSaved: Deferred<Unit>? = null

    /**
     * Shows the account as the last run saved it, with what the saved messages know better, and
     * returns once it did, or once it's clear that there's nothing to show. [run] does it too,
     * but called before anything shows, it spares the loading screen. A second call waits for the first.
     */
    suspend fun openSaved() {
        val saved = savedParts ?: return
        withContext(confined) { openingSaved ?: scope.async(confined) { open(saved) }.also { openingSaved = it } }.await()
    }

    private suspend fun open(saved: SavedParts) {
        val started = api.timeSource.markNow()
        waiting.load()
        openFrom(saved, started)
        onConnection(ConnectionEvent.Opened(isFromSaved, started.elapsedNow()))
    }

    private suspend fun openFrom(saved: SavedParts, started: TimeMark) {
        try {
            val bytes = withContext(savingDispatcher) { saved.read(SavedParts.Part.STATE) }
            if (bytes == null) return
            val realm = withContext(dispatcher) { SavedRealm.decode(bytes, now()) }
            // Without its messages, or beside those of another server version, it isn't worth much.
            val queues = store.queues()
            val current = realm?.takeIf { it.featureLevel == queues?.featureLevel }?.let { withStored(it) }
            if (current == null || _state.value != null || isClosed) return
            _state.value = waiting.over(current)
            isFromSaved = true
            store.resumeHere()
            takeUp(queues)
            waiting.onState()
            if (_status.value == ConnectionStatus.CONNECTING) _status.value = ConnectionStatus.UPDATING
            debugLog("Saved state: ${bytes.size / 1000} kB, open after ${started.elapsedNow()}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            debugLog("Saved state: unreadable: $e")
        }
    }

    /**
     * [realm] with what the store knows better, which every event goes into right away, while the
     * state is saved now and then: which messages are unread, and the newest of direct conversations.
     */
    private suspend fun withStored(realm: RealmState): RealmState {
        store.awaitLoaded()
        val saved = realm.unreads.ids
        val lowest = if (realm.oldUnreadsMissing) saved.minOrNull() ?: Long.MAX_VALUE else 0
        val (read, came) = store.readAt {
            val unread = idsWithFlags(MessageFlags.READ, set = false).filter { it !in saved && it >= lowest }
            idsWithFlags(MessageFlags.READ, set = true, saved) to unread.chunked(500).flatMap { get(it) }
        }.first
        return withContext(dispatcher) {
            val unreads = came.groupBy { it.conversation }.entries.fold(realm.unreads.remove(read)) { unreads, (conversation, rows) ->
                val (mentions, others) = rows.partition { realm.isUnreadMention(MessageFlags.names(it.flags), conversation) }
                unreads.add(mentions.map { it.id }, conversation, mentioned = true).add(others.map { it.id }, conversation)
            }
            val direct = store.newest.value.orEmpty().entries.fold(realm.recentDirect) { direct, (conversation, newest) ->
                if (conversation !is Conversation.Direct || (direct[conversation] ?: -1) >= newest.id) {
                    direct
                } else {
                    direct.put(conversation, newest.id)
                }
            }
            realm.copy(unreads = unreads, recentDirect = direct)
        }
    }

    /**
     * Saves [state] for the next start: call it when the app
     * leaves the screen. While it's on screen, the session does it now and then by itself.
     */
    suspend fun saveState() {
        val saved = savedParts ?: return
        saving.withLock {
            // What openSaved found is there already. Only what the server said since is worth saving.
            val state = withContext(confined) { _state.value.takeIf { isRegistered && !isClosed } } ?: return
            if (state === savedState) return
            try {
                val bytes = withContext(dispatcher) { SavedRealm.encode(state) }
                withContext(savingDispatcher) { saved.write(SavedParts.Part.STATE, bytes) }
                savedState = state
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                debugLog("Saved state: not written: $e")
            }
        }
    }

    /**
     * Saves the state soon after something other than messages changed it, but not more often than
     * every [SAVE_PACE]: unread messages and the like are in the store anyway.
     */
    private suspend fun keepState() {
        while (true) {
            _state.first { it != null && isRegistered && it.isWorthSaving(savedState) }
            delay(SAVE_DELAY)
            saveState()
            delay(SAVE_PACE)
        }
    }

    init {
        if (savedParts != null) {
            scope.launch(confined) { keepState() }
        }
    }

    // endregion

    /**
     * For logging out: stops making event queues and forgets the saved ones. Returns them for [deleteQueues], which
     * works for as long as the login does, also once this session is over.
     */
    suspend fun closeQueues(): List<String> = withContext(confined + NonCancellable) {
        isClosed = true
        waiting.close()
        val saved = store.queues()
        val ids = listOfNotNull(queue?.id) + draining.map { it.id } +
            listOfNotNull(saved?.live?.id) + saved?.draining.orEmpty().map { it.id }
        queue = null
        draining = emptyList()
        store.saveQueues(null)
        ids.distinct()
    }

    /**
     * For starting over with nothing saved but the same login: stops making event queues and saving
     * the state. What the server may not have heard of yet outlives this session, in [SavedParts.Part.CHANGES].
     * Returns the event queues on the server that nothing needs any more.
     */
    suspend fun retire(): List<String> {
        openSaved() // takes up what an earlier run left
        return withContext(confined + NonCancellable) {
            isClosed = true
            // First, as it works even if the saved messages can't be read.
            waiting.close()
            val saved = store.queues()
            val ids = listOfNotNull(queue?.id, saved?.live?.id) + (draining + saved?.draining.orEmpty()).map { it.id }
            queue = null
            draining = emptyList()
            store.saveQueues(null)
            ids.distinct()
        }
    }

    // region History for the lists of conversations

    private var filling: Job? = null

    /** Direct conversations whose newest message turned out to be gone. */
    private val uncertainDirect = LinkedHashSet<Conversation.Direct>()

    /**
     * Fetches whatever the lists of conversations still lack: what's new since the saved
     * history, then the newest message of each older direct conversation, then older
     * history in the background. Runs again after every answer on the event queue,
     * so a failure is retried while connected, without a timer of its own.
     */
    private fun fillInHistory() {
        if (store.takeReset()) {
            // The saved messages went, for example with "Clear cache": download them again.
            filling?.cancel()
            store.restart()
            uncertainDirect.clear()
        }
        if (filling?.isActive == true) return
        val self = _state.value?.selfUserId ?: return
        // Moved messages a failed request left out, again.
        store.fetchMovedIn(api, self)
        if (store.isCaughtUp && uncertainDirect.isEmpty() && unknownNewestDirect().isEmpty()) {
            store.continueInBackground(api, self)
            return
        }
        filling = scope.launch(confined) {
            try {
                var failures = 0
                while (true) {
                    try {
                        val startedAt = now()
                        store.catchUp(api, self)?.let {
                            onConnection(ConnectionEvent.MessagesCaughtUp(it, (now() - startedAt).milliseconds))
                        }
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Else the notice would stay until the next event, which may be a minute away.
                        if (!wasShown || !missedEvents || ++failures >= CATCH_UP_TRIES) throw e
                        delay(retryDelay(failures + 1))
                    }
                }
                missedEvents = false
                if (awaitsCatchUp) {
                    awaitsCatchUp = false
                    isBehind = false
                    if (_status.value == ConnectionStatus.UPDATING) _status.value = ConnectionStatus.LIVE
                }
                if (sentBefore.isNotEmpty()) {
                    _outgoing.update { outgoing -> outgoing.filterNot { it.sentId in sentBefore } }
                    sentBefore.clear()
                }
                for (batch in unknownNewestDirect().entries.sortedByDescending { it.value }.chunked(ID_BATCH_SIZE)) {
                    val found = fetchByIds(batch.map { it.value }, self)
                    batch.filterNot { it.value in found }.forEach { uncertainDirect += it.key }
                }
                for (conversation in uncertainDirect.toList()) findNewest(conversation, self)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The lists work without, only with less in them, until the next try.
            }
            store.continueInBackground(api, self)
            prepare()
        }
    }

    private fun unknownNewestDirect(): Map<Conversation.Direct, Long> {
        val saved = store.newest.value.orEmpty()
        return _state.value?.recentDirect.orEmpty().filter { (conversation, id) ->
            (saved[conversation]?.id ?: -1) < id && id !in cache && conversation !in uncertainDirect
        }
    }

    /**
     * Fetches messages by ID, in batches that fit in a URL, into the store, so the lists have
     * them now and at the next start. Returns the IDs found.
     */
    private suspend fun fetchByIds(ids: Collection<Long>, self: Int): Set<Long> {
        val found = HashSet<Long>()
        for (batch in ids.chunked(ID_BATCH_SIZE)) {
            val messages = api.messages(batch)
            store.saveFetched(messages, self)
            messages.mapTo(found) { it.id }
        }
        return found
    }

    /** Newest messages of topics asked for since connecting: found, being fetched, or not there for you. */
    private val askedPreviews = HashSet<Long>()

    private val _topicPreviews = MutableStateFlow<Map<Long, Long>>(emptyMap())

    /**
     * For topics whose newest message by the server's topic list can't be read, because it
     * was deleted or moved since, or is older than what you may see: that ID, to the newest
     * message of the topic that you can read, which is in [messages]. Starts empty at each
     * connection, like [messages].
     */
    val topicPreviews: StateFlow<Map<Long, Long>> = _topicPreviews.asStateFlow()

    /**
     * Fetches the newest messages of [topics], given by the ID the server's topic list has,
     * that the store doesn't have: those older than the history. Asks for
     * each once per connection, so a topic without a message you can read isn't asked again.
     * A failure is logged, and asked again at the next call. Carries on when the caller is
     * cancelled, so the rows that come in while it runs don't stop it.
     */
    suspend fun fetchTopicPreviews(topics: Map<Conversation.Topic, Long>) {
        val work = withContext(confined) {
            val self = _state.value?.selfUserId ?: return@withContext null
            val saved = store.newest.value.orEmpty()
            val missing = topics.filter { (topic, id) ->
                (saved[topic]?.id ?: -1) < id && askedPreviews.add(id)
            }
            if (missing.isEmpty()) {
                null
            } else {
                scope.async(confined) {
                    try {
                        fetchPreviews(missing, self)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        debugLog("Topic previews: failed: $e")
                        askedPreviews -= missing.values.toSet()
                    }
                }
            }
        }
        work?.await()
    }

    private suspend fun fetchPreviews(topics: Map<Conversation.Topic, Long>, self: Int) {
        val unfound = LinkedHashMap<Conversation.Topic, Long>()
        for ((channelId, inChannel) in topics.entries.groupBy { it.key.channelId }) {
            for (batch in inChannel.chunked(ID_BATCH_SIZE)) {
                val ids = batch.map { it.value }
                val messages = try {
                    // Narrowed to the channel, so that messages sent while you weren't in it come too.
                    api.messages(ids, Narrow.InChannel(channelId))
                } catch (e: CancellationException) {
                    askedPreviews -= ids.toSet()
                    throw e
                } catch (e: ZulipException) {
                    debugLog("Topic previews: fetching ${ids.size} messages of channel $channelId failed: $e")
                    if (e.httpStatus in 400..499 && e.httpStatus != 401 && e.httpStatus != 429 && e.retryAfter == null) {
                        // Refused, not down: each topic on its own then.
                        batch.forEach { (topic, id) -> unfound[topic] = id }
                    } else {
                        askedPreviews -= ids.toSet()
                    }
                    continue
                } catch (e: Exception) {
                    debugLog("Topic previews: fetching ${ids.size} messages of channel $channelId failed: $e")
                    askedPreviews -= ids.toSet()
                    continue
                }
                store.saveFetched(messages, self)
                val byId = messages.associateBy { it.id }
                for ((topic, id) in batch) if (byId[id]?.conversation(self) != topic) unfound[topic] = id
            }
        }
        if (unfound.isEmpty()) return
        debugLog("Topic previews: ${unfound.size} of ${topics.size} not found by ID, asking by topic")
        val permits = Semaphore(PREVIEW_REQUESTS_AT_ONCE)
        coroutineScope {
            for ((topic, id) in unfound) launch { permits.withPermit { findTopicNewest(topic, id, self) } }
        }
    }

    /** For a topic whose newest message by the topic list, [unreadable], didn't come: the newest one you can read. */
    private suspend fun findTopicNewest(topic: Conversation.Topic, unreadable: Long, self: Int) {
        val newest = try {
            api.messages(Narrow.InConversation(topic), self, Anchor.Newest, 1, 0).messages.maxByOrNull { it.id }
        } catch (e: CancellationException) {
            askedPreviews -= unreadable
            throw e
        } catch (e: Exception) {
            debugLog("Topic previews: fetching the newest message of $topic failed: $e")
            askedPreviews -= unreadable
            return
        }
        if (newest == null) {
            // Stays asked for this connection: there's nothing in it you can read.
            debugLog("Topic previews: $topic has no message you can read (message $unreadable by the topic list)")
            return
        }
        debugLog("Topic previews: $topic: message $unreadable isn't there for you, the newest that is is ${newest.id}")
        store.saveFetched(listOf(newest), self)
        _topicPreviews.update { it + (unreadable to newest.id) }
    }

    private suspend fun findNewest(conversation: Conversation.Direct, self: Int) {
        val newest = api.messages(Narrow.InConversation(conversation), self, Anchor.Newest, 1, 0).messages.maxByOrNull { it.id }
        if (newest != null) store.saveFetched(listOf(newest), self)
        uncertainDirect -= conversation
        val saved = store.newest.value?.get(conversation)?.id
        _state.update { state ->
            // A known ID is either an older message or one that arrived just now.
            val known = state?.recentDirect?.get(conversation)?.takeIf { it in cache || it == saved }
            val id = listOfNotNull(known, newest?.id).maxOrNull()
            state?.copy(
                recentDirect = if (id == null) state.recentDirect.remove(conversation) else state.recentDirect.put(conversation, id),
            )
        }
    }

    /**
     * Falls back to the newest message the store still has, once it applied the deletion, and
     * has the server say whether there's a newer one.
     */
    private fun replaceDeletedNewest(deleted: Set<Long>) {
        val affected = _state.value?.recentDirect.orEmpty().filterValues { it in deleted }.keys
        if (affected.isEmpty()) return
        uncertainDirect += affected
        scope.launch(confined) {
            store.awaitLoaded()
            val saved = store.newest.value.orEmpty()
            _state.update { state ->
                state?.copy(
                    recentDirect = affected.fold(state.recentDirect) { recent, conversation ->
                        val id = recent[conversation]
                        val fallback = saved[conversation]?.id
                        if (id in deleted && fallback != null && fallback < id!!) recent.put(conversation, fallback) else recent
                    },
                )
            }
        }
    }

    // endregion

    private fun apply(event: Event) {
        val before = _state.value ?: return
        val after = before.reduce(event)
        if (event is Event.SubscribersChanged) peoplesChannels.hear(event)
        _state.value = after
        val seq = store.onEvent(event, after.selfUserId) { after.channels[it]?.historyPublicToSubscribers } ?: 0
        store.onChannels(event, { before.channels[it]?.isPrivate == true }) { before.channel(it)?.historyPublicToSubscribers }
        cache.apply(event, after.selfUserId, seq)
        if (lookingUp.isNotEmpty()) changedWhileLookingUp += event.messageIds().filter { it in lookingUp }
        when (event) {
            is Event.Typing -> applyTyping(event, after)

            is Event.TypingInEdit -> applyTypingInEdit(event, after)

            is Event.PresenceChanged -> presenceExchange.hear(event)

            Event.UploadsChanged -> _uploadsChanged.tryEmit(Unit)

            Event.InvitationsChanged -> _invitationsChanged.tryEmit(Unit)

            is Event.NewMessage -> {
                stopTyping(event.message.conversation(after.selfUserId), event.message.senderId)
                if (event.localId != null) {
                    onSent(event.localId)
                }
                // One sent before this queue was made has no local ID in the event.
                if (_outgoing.value.isNotEmpty()) {
                    _outgoing.update { outgoing ->
                        outgoing.filterNot { (event.localId != null && it.localId == event.localId) || it.sentId == event.message.id }
                    }
                }
            }

            is Event.DeleteMessages -> replaceDeletedNewest((event.messageIds + listOfNotNull(event.messageId)).toSet())

            is Event.UpdateMessage -> {
                store.fetchMovedIn(api, after.selfUserId)
                event.topicMove(after.selfUserId)?.let(onTopicMoved)
            }

            is Event.Submessage -> onSubmessage(event, after.selfUserId)

            is Event.ChannelChanged -> if (event.historyPublicToSubscribers != null) probed -= event.channelId

            is Event.Ignored -> if (event.error != null) onUnparseableEvent(event)

            else -> Unit
        }
        windows.toList().forEach { it.onEvent(event, seq) }
        edits.onEvent(event)
    }

    // region Ready to open

    /** The views you have as tabs, as [ensureReady] last said. Only on [confined]. */
    private var tabs: List<Narrow> = emptyList()

    /**
     * Whether [ensureReady] was called, as the app does once it shows the tabs: only then are
     * more than the conversations opened last and the newest direct ones made ready, and the
     * channels prepared. Only on [confined].
     */
    private var wantsReady = false

    /** Narrows made ready on this connection. Only on [confined]. */
    private val readied = HashSet<Narrow>()

    /**
     * What a window of each narrow showed last, opening at the first unread message, so that
     * the next one shows it from its first frame while it reads the store. Guarded by itself:
     * screens open windows from the main thread.
     */
    private val pages = HashMap<Narrow, FeedState>()

    private var readier: Job? = null

    /** The conversations opened last, by key, once read from the store. Only on [confined]. */
    private var openedLately: List<String>? = null

    /** Whether this connection's own work is done, so narrows may be made ready in the background. */
    private var mayPrepare = false

    /**
     * Keeps these views, your tabs, ready to open at once, together with the conversations you
     * opened last and your newest direct conversations; see [prepare].
     */
    fun ensureReady(narrows: List<Narrow>) {
        scope.launch(confined) {
            tabs = narrows.distinct()
            wantsReady = true
            prepare()
        }
    }

    /**
     * A window on [narrow] opening at [anchor], for as long as [scope] lives. One opening at the
     * first unread message shows what the last one showed until it has read the store, which
     * takes a moment, but only while the store vouches for the narrow's newest end: elsewhere the
     * server's answer could differ from that page and would replace it. Opening a conversation
     * counts it among the ones kept ready. A search opens where it says, not at the first unread message.
     *
     * With [awaitShown], which returns once the feed shows, it's opened ahead of that: it asks the server nothing until then.
     * What the last window showed may lack the first unread message, and nobody waits, so it only reads the store.
     */
    fun openFeed(narrow: Narrow, anchor: Anchor.Opening, scope: CoroutineScope, awaitShown: (suspend () -> Unit)? = null): FeedWindow {
        if (narrow is Narrow.Search) return SearchWindow(this, narrow, anchor.takeIf { it != Anchor.FirstUnread }, scope)
        val prepared = if (anchor == Anchor.FirstUnread && awaitShown == null) claimPrepared(narrow, scope) else null
        val mayShowLast = anchor == Anchor.FirstUnread && awaitShown == null && isNewestTrusted(narrow)
        val page = if (mayShowLast) synchronized(pages) { pages[narrow] } else null
        val window = prepared ?: MessageWindow(this, narrow, anchor, scope, page?.let(::reopened), awaitShown = awaitShown)
        if (narrow is Narrow.InConversation) {
            if (awaitShown == null) {
                opened(narrow)
            } else {
                scope.launch {
                    awaitShown()
                    opened(narrow)
                }
            }
        }
        return window
    }

    private fun opened(narrow: Narrow.InConversation) {
        store.opened(narrow.conversation, now())
        scope.launch(confined) {
            val key = MessageCodec.key(narrow.conversation)
            openedLately = openedLately?.let { (listOf(key) + it).distinct().take(OPENED_READY) }
        }
    }

    /** A window waiting for its screen, for as long as [job] is active. */
    private class PreparedFeed(val window: MessageWindow, val job: Job)

    private val prepared = ConcurrentHashMap<Narrow, PreparedFeed>()

    /**
     * Opens [narrow] for a screen that goes there by itself, and returns once it shows, or the server couldn't be asked. The
     * next [openFeed] of it gets this window, so also what the store doesn't vouch for shows from the first frame. It waits
     * for that while [holder] lives.
     */
    suspend fun prepareFeed(narrow: Narrow, holder: CoroutineScope) {
        val job = Job(scope.coroutineContext.job)
        val feed = PreparedFeed(MessageWindow(this, narrow, Anchor.FirstUnread, scope + job), job)
        holder.coroutineContext.job.invokeOnCompletion { if (prepared.remove(narrow, feed)) job.cancel() }
        try {
            feed.window.state.first { it.isLoaded || it.error != null }
        } catch (e: CancellationException) {
            job.cancel()
            throw e
        }
        prepared.put(narrow, feed)?.job?.cancel()
    }

    /** The window [prepareFeed] opened, now for [scope], unless the first unread message is another one by now. */
    private fun claimPrepared(narrow: Narrow, scope: CoroutineScope): MessageWindow? {
        val feed = prepared.remove(narrow) ?: return null
        val state = feed.window.state.value
        val unreads = _state.value?.unreads
        if (!state.isLoaded || state.initialAnchor != state.messages.firstOrNull { unreads != null && it.id in unreads }?.id) {
            feed.job.cancel()
            return null
        }
        scope.coroutineContext.job.invokeOnCompletion { feed.job.cancel() }
        return feed.window
    }

    private fun isNewestTrusted(narrow: Narrow): Boolean {
        val realm = _state.value ?: return false
        return (isStoreCurrent || showsSaved) && store.trusted(narrow, realm).find(LIVE) != null
    }

    /** A page shown before, opening at the first message unread by now. */
    private fun reopened(page: FeedState): FeedState {
        val unreads = _state.value?.unreads
        return page.copy(
            initialAnchor = page.messages.firstOrNull { unreads != null && it.id in unreads }?.id,
            isLoadingOlder = false,
            isLoadingNewer = false,
            isCheckingOlder = false,
            error = null,
            movedTo = null,
        )
    }

    /** What a window opening at the first unread message showed, as it closes. */
    internal fun remember(narrow: Narrow, page: FeedState) {
        if (page.isLoaded && page.movedTo == null) synchronized(pages) { pages[narrow] = page }
    }

    /**
     * The conversations to keep ready, besides the tabs, in this order: the [OPENED_READY]
     * opened last, the [DIRECT_READY] direct conversations with the newest messages, the
     * [UNREAD_READY] with the newest unread messages and the [RECENT_READY] newest of Recent,
     * leaving out what's muted and channels you aren't in; [READY_CAP] in all.
     */
    private suspend fun readyConversations(): List<Conversation> {
        val realm = _state.value ?: return emptyList()
        val saved = store.newest.value.orEmpty()
        val keys = openedLately ?: store.openedLately(OPENED_READY).also { openedLately = it }
        val opened = keys.mapNotNull { key -> MessageCodec.conversationOfKey(key, realm.selfUserId)?.let { saved[it]?.conversation } }
        fun wanted(conversation: Conversation) = !realm.isMuted(conversation) &&
            (conversation !is Conversation.Topic || conversation.channelId in realm.channels)
        val direct = realm.recentDirect.newest(DIRECT_READY)
        if (!wantsReady) return (opened + direct).distinct()
        val unread = realm.unreads.newest.newest(UNREAD_READY, ::wanted)
        // The newest first, as Recent has them.
        val recent = saved.keys.asSequence().filter(::wanted).take(RECENT_READY).toList()
        return (opened + direct + unread + recent).distinct().take(READY_CAP)
    }

    /**
     * The [count] keys with the highest values that [wanted] lets through, highest first, without
     * sorting them all: the ready set asks after every event, among thousands of conversations.
     */
    private fun <K> Map<K, Long>.newest(count: Int, wanted: (K) -> Boolean = { true }): List<K> {
        val kept = PriorityQueue<Map.Entry<K, Long>>(count, compareBy { it.value })
        for (entry in entries) {
            if (kept.size == count && entry.value <= kept.peek().value) continue
            if (!wanted(entry.key)) continue
            if (kept.size == count) kept.poll()
            kept.add(entry)
        }
        return kept.sortedByDescending { it.value }.map { it.key }
    }

    /** The narrows to keep ready: the tabs, then [readyConversations]. */
    private suspend fun readySet(): List<Narrow> = (tabs + readyConversations().map(Narrow::InConversation)).distinct()

    /**
     * Makes the ready set ready, one narrow at a time, once the session is live, the catch-up
     * is done and the lists have what they need: each opens a window as a screen would, without
     * showing it, so where the store can't vouch for the opening page it's fetched (that's the
     * only request), and what it shows is parsed in the cache. Starred messages older than the
     * history are fetched by ID, so the starred view needs no request at all. No window opened
     * here marks anything read: only screens do.
     *
     * The tabs come first. Then, for the channels of the conversations in the ready set first,
     * which messages reached you is learned ([learnWhatReachedYou]), so that the saved history
     * vouches for their recent messages without a request for each topic. Then the rest of the
     * ready set, then the lists of topics of the channels you're in ([TOPIC_LISTS_READY] at
     * most). Requests are [READY_PACE] apart.
     */
    private fun prepare() {
        if (readier?.isActive == true || _status.value != ConnectionStatus.LIVE || !store.isCaughtUp) return
        readier = scope.launch(confined) {
            if (!mayPrepare) {
                delay(PRELOAD_DELAY)
                // The lists of conversations come first.
                while (true) filling?.takeIf { it.isActive }?.join() ?: break
                mayPrepare = true
            }
            while (true) makeReady(tabs.firstOrNull { it !in readied } ?: break)
            if (!wantsReady) {
                while (true) makeReady(readySet().firstOrNull { it !in readied } ?: break)
                return@launch
            }
            val realm = _state.value ?: return@launch
            if (isPrepared) {
                // After every answer on the event queue: only what came into the ready set since,
                // and channels you joined since.
                for (channelId in realm.channels.values.filterNot { it.isArchived }.map { it.id }) {
                    if (probed.size >= PROBE_CAP) break
                    if (learnWhatReachedYou(channelId)) delay(READY_PACE)
                }
                while (true) makeReady(readySet().firstOrNull { it !in readied } ?: break)
                return@launch
            }
            val conversations = readyConversations()
            val channels = (
                conversations.mapNotNull { (it as? Conversation.Topic)?.channelId } +
                    store.newest.value.orEmpty().keys.mapNotNull { (it as? Conversation.Topic)?.channelId } +
                    realm.channels.keys
                ).distinct().filter { realm.channels[it]?.isArchived != true }
            for (channelId in channels) {
                if (probed.size >= PROBE_CAP) break
                if (learnWhatReachedYou(channelId)) delay(READY_PACE)
            }
            while (true) makeReady(readySet().firstOrNull { it !in readied } ?: break)
            for (channelId in channels.filter { it in realm.channels }.take(TOPIC_LISTS_READY)) {
                // Tried again at the next connection.
                if (topicListsFailed) break
                if (channelId in freshTopicLists) continue
                try {
                    refreshTopicList(channelId, learn = false)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    debugLog("Fetching the topics of channel $channelId failed: $e")
                    topicListsFailed = true
                    break
                }
                delay(READY_PACE)
            }
            isPrepared = true
        }
    }

    /** Whether [prepare] went through everything once on this connection. Only on [confined]. */
    private var isPrepared = false

    /** Opens a window on [narrow] as a screen would, without showing it, until it has shown and checked its opening page. */
    private suspend fun makeReady(narrow: Narrow) {
        readied += narrow
        if (narrow == Narrow.Starred) fetchStarred()
        val job = Job(scope.coroutineContext.job)
        try {
            val window = MessageWindow(this@ZulipSession, narrow, Anchor.FirstUnread, scope + job, prefetches = false)
            val state = window.state.first { it.error != null || (it.isLoaded && !it.isCheckingOlder) }
            if (state.error != null) {
                debugLog("Making $narrow ready failed: ${state.error}")
            } else if (window.asked) {
                delay(READY_PACE)
            }
        } finally {
            job.cancel()
        }
    }

    /** Whether fetching a list of topics ahead failed on this connection. */
    private var topicListsFailed = false

    /** Channels whose messages that reached you were asked about on this connection. */
    private val probed = HashSet<Int>()

    /**
     * In a channel you're in whose history is public, messages sent before you joined never
     * reached you, so the saved history of all your messages vouches for the channel only from
     * where every message of it did. Register doesn't say where that is, nor does any other
     * part of the API short of the messages themselves, so this asks for the channel's newest
     * [PROBE_SIZE], once per connection and only while the store doesn't know: those that
     * reached you are marked so, and the store keeps knowing while events come
     * ([MessageStore.fetchNarrow]). Returns whether it asked. On [confined].
     */
    internal suspend fun learnWhatReachedYou(channelId: Int): Boolean {
        val realm = _state.value ?: return false
        val channel = realm.channels[channelId] ?: return false
        if (!channel.historyPublicToSubscribers || channelId in store.receivedFrom.value || !probed.add(channelId)) return false
        try {
            store.fetchNarrow(
                api,
                Narrow.InChannel(channelId),
                Anchor.Newest,
                PROBE_SIZE,
                0,
                includeAnchor = true,
                realm,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            probed -= channelId
            debugLog("Asking which messages of channel $channelId reached you failed: $e")
        }
        return true
    }

    /** Fetches by ID the starred messages the store lacks, so it has them all. */
    private suspend fun fetchStarred() {
        val realm = _state.value ?: return
        val starred = realm.starred.sortedDescending()
        if (starred.size > STARRED_READY) return
        try {
            val saved = store.senders(starred).keys
            fetchByIds(starred.filter { it !in saved }, realm.selfUserId)
            store.haveAllStarred(starred)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            debugLog("Fetching starred messages failed: $e")
        }
    }

    /** At a new connection: the ready set is made ready again after its startup. */
    private fun forgetFeeds() {
        readier?.cancel()
        mayPrepare = false
        isPrepared = false
        readied.clear()
        probed.clear()
        freshTopicLists.clear()
        topicListsFailed = false
        lookUps?.cancel()
        toLookUp.clear()
        lookingUp.clear()
        changedWhileLookingUp.clear()
    }

    // endregion

    // region Lists of topics

    /** Channels whose list of topics was fetched on this connection, which events have kept current since. Only on [confined]. */
    private val freshTopicLists = HashSet<Int>()

    /** Lists of topics being fetched, by channel, and how it went. Only on [confined]. */
    private val topicListFetches = HashMap<Int, Deferred<Result<Unit>>>()

    /**
     * The channel's topics as saved, newest first, kept current by events, or null while none
     * is saved: see [MessageStore.topicLists]. Shows at once; [refreshTopicList] fetches it.
     */
    fun topicList(channelId: Int): Flow<TopicList?> = flow {
        store.loadTopicList(channelId)
        emitAll(store.topicLists.map { it[channelId] })
    }.distinctUntilChanged()

    /**
     * The channel's topics to show at once: the saved list as [topicList] has it, or while none
     * is saved, the topics of the channel's saved messages, which [refreshTopicList] replaces.
     */
    fun shownTopics(channelId: Int): Flow<ShownTopics> = combine(topicList(channelId), store.newest) { list, newest ->
        list?.let { ShownTopics(it.topics, isFromHistory = false) }
            ?: ShownTopics(topicsInHistory(channelId, newest.orEmpty()), isFromHistory = true)
    }.distinctUntilChanged()

    /** The topics known of each channel you're in, newest first: for suggestions while you type a search. */
    fun knownTopics(): Map<Int, List<String>> {
        val inHistory = store.newest.value.orEmpty().keys.filterIsInstance<Conversation.Topic>().groupBy({ it.channelId }, { it.topic })
        val lists = store.topicLists.value
        return _state.value?.channels?.keys.orEmpty().associateWith { id ->
            lists[id]?.topics?.map { it.name } ?: inHistory[id].orEmpty()
        }
    }

    /**
     * Fetches the channel's list of topics, unless this connection did and events have kept it
     * current since: in a channel you're in, and as long as nothing made it stale. One fetch at
     * a time per channel. With [learn], also learns which of the channel's messages reached you,
     * as its topics are likely opened next. Throws if the server can't be reached.
     */
    suspend fun refreshTopicList(channelId: Int, learn: Boolean = true) {
        val fetch = withContext(confined) {
            // You're likely to open one of its topics next.
            if (learn) scope.launch(confined) { learnWhatReachedYou(channelId) }
            val isFresh = channelId in freshTopicLists && _state.value?.channels?.containsKey(channelId) == true &&
                store.topicLists.value[channelId]?.isStale != true
            if (isFresh) return@withContext null
            topicListFetches[channelId]?.takeIf { it.isActive } ?: scope.async(confined) {
                try {
                    store.fetchTopicList(api, channelId)
                    freshTopicLists += channelId
                    Result.success(Unit)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                } finally {
                    topicListFetches -= channelId
                }
            }.also { topicListFetches[channelId] = it }
        }
        fetch?.await()?.getOrThrow()
    }

    // endregion

    // region Messages that may have joined a feed

    /** By the narrow they may have joined. */
    private val toLookUp = LinkedHashMap<Narrow, LinkedHashSet<Long>>()

    /** Being fetched now. */
    private val lookingUp = HashSet<Long>()

    /** Of [lookingUp], those an event changed meanwhile, so the answer may be out of date. */
    private val changedWhileLookingUp = HashSet<Long>()

    /**
     * The first message of [narrow] from [start] on, or the newest if none came since. Without
     * [start], the oldest. Null if it has no messages. The store answers where it has every message
     * around there; elsewhere the server does, and what it sends is saved, for the feed to open on.
     */
    suspend fun messageSince(narrow: Narrow, start: Instant?): Long? = withContext(confined) {
        val realm = _state.filterNotNull().first()
        val anchor = start?.let(Anchor::Since) ?: Anchor.Oldest
        if (narrow is Narrow.Search) {
            val result = api.messages(narrow, realm.selfUserId, anchor, before = 0, after = 0)
            return@withContext result.messages.firstOrNull()?.id
        }
        savedSince(narrow, start ?: Instant.EPOCH, realm)?.let { return@withContext it }
        val result = store.fetchNarrow(api, narrow, anchor, MessageWindow.BEFORE, MessageWindow.AFTER, includeAnchor = true, realm).result
        val ids = result.messages.map { it.id }
        ids.find { it == result.anchor } ?: ids.minOrNull()
    }

    private suspend fun savedSince(narrow: Narrow, start: Instant, realm: RealmState): Long? {
        // It leaves out what's muted, which the store doesn't tell apart.
        if (narrow == Narrow.CombinedFeed) return null
        val spans = store.trusted(narrow, realm).list
        val filter = RowFilter.of(narrow, realm.selfUserId)
        return try {
            store.readAt {
                spans.firstNotNullOfOrNull { span ->
                    val ids = ids(filter, span.first, span.last, descending = false, limit = Int.MAX_VALUE)
                    val next = ids.binarySearch { if ((timestamp(it) ?: 0) < start.epochSecond) -1 else 1 }.inv()
                    when {
                        // One from before the span may be the first.
                        next == 0 && span.first > 0 -> null

                        next < ids.size -> ids[next]

                        span.last == LIVE && isStoreCurrent -> ids.lastOrNull()

                        else -> null
                    }
                }
            }.first
        } catch (_: StoreException) {
            null
        }
    }

    /** When saved messages of [narrow] were sent, oldest first: all of them, or [most] spread evenly over them. */
    suspend fun savedTimes(narrow: Narrow, most: Int): List<Instant> {
        if (narrow is Narrow.Search) return emptyList()
        val filter = RowFilter.of(narrow, state.filterNotNull().first().selfUserId)
        return try {
            store.readAt {
                val ids = ids(filter, 0, LIVE, descending = false, limit = Int.MAX_VALUE)
                val step = ids.size / most + 1
                ids.indices.step(step).mapNotNull { timestamp(ids[it])?.let(Instant::ofEpochSecond) }
            }.first
        } catch (_: StoreException) {
            emptyList()
        }
    }

    /**
     * The ID of the message of [narrow] with an image or video next to [from], older or newer, or null
     * if there's none, for the media viewer to skip stretches without any.
     * The server's has:image counts images and the previews of sites' videos, but not a message with only
     * an uploaded video. That one is looked for among the messages with files, up to the next image, by [hasMedia].
     * It's saved like other single messages ([MessageStore.saveFetched]): such an answer
     * shows nothing about the narrow's other messages, so it proves no span.
     */
    suspend fun nextWithMedia(narrow: Narrow, from: Long, older: Boolean, hasMedia: (Message) -> Boolean): Long? = coroutineScope {
        val self = state.filterNotNull().first().selfUserId
        fun List<ApiMessage>.past(id: Long) = filter { if (older) it.id < id else it.id > id }
        fun List<ApiMessage>.nearest() = if (older) maxByOrNull { it.id } else minByOrNull { it.id }

        suspend fun fetch(from: Long, count: Int, has: String, hasNo: String?) =
            api.messages(narrow, self, Anchor.At(from), if (older) count else 0, if (older) 0 else count, includeAnchor = false, has, hasNo)

        suspend fun files(from: Long) = fetch(from, FILES_PAGE, has = "attachment", hasNo = "image")
        val firstFiles = async { files(from) }
        val image = fetch(from, 1, has = "image", hasNo = null).messages.past(from).nearest()
        var page = firstFiles.await()
        var at = from
        var video: ApiMessage? = null
        while (true) {
            val messages = page.messages.past(at)
            val nearer = messages.filter { image == null || if (older) it.id > image.id else it.id < image.id }
            video = withContext(Dispatchers.Default) { nearer.filter { hasMedia(it.toMessage(self)) } }.nearest()
            val isEnd = if (older) page.foundOldest else page.foundNewest
            if (video != null || nearer.size < messages.size || messages.isEmpty() || isEnd) break
            at = if (older) messages.minOf { it.id } else messages.maxOf { it.id }
            page = files(at)
        }
        val found = video ?: image
        if (narrow !is Narrow.Search) store.saveFetched(listOfNotNull(found), self)
        found?.id
    }

    private var lookUps: Job? = null

    /**
     * Fetches a message this phone doesn't have, which may have just come to belong in
     * [narrow], for example one of yours that got its first reaction, and gives it to the
     * feeds of [narrow] if it does. Gathers what comes in a burst into one request. Only on [confined].
     */
    internal fun lookUp(narrow: Narrow, messageId: Long) {
        if (messageId in lookingUp) return // then it's in changedWhileLookingUp, and asked again
        toLookUp.getOrPut(narrow, ::LinkedHashSet) += messageId
        if (lookUps?.isActive == true) return
        lookUps = scope.launch(confined) {
            delay(LOOK_UP_DELAY)
            while (true) {
                val (narrow, waiting) = toLookUp.entries.firstOrNull() ?: break
                val batch = waiting.take(ID_BATCH_SIZE)
                waiting -= batch.toSet()
                if (waiting.isEmpty()) toLookUp -= narrow
                val self = _state.value?.selfUserId ?: break
                lookUpBatch(narrow, batch, self)
            }
        }
    }

    private suspend fun lookUpBatch(narrow: Narrow, batch: List<Long>, self: Int) {
        // The store tells the windows about what it has; the rest is fetched into it.
        val saved = store.senders(batch)
        val ask = batch.filter { it !in saved }
        if (ask.isEmpty()) return
        lookingUp += ask
        try {
            val found = api.messages(ask, narrow, self)
            val changed = ask.filter { it in changedWhileLookingUp }
            if (changed.isNotEmpty()) toLookUp.getOrPut(narrow, ::LinkedHashSet) += changed
            store.saveFetched(found.filter { it.id !in changed }, self)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            debugLog("Looking up ${ask.size} messages for $narrow failed: $e")
        } finally {
            lookingUp -= ask.toSet()
            changedWhileLookingUp -= ask.toSet()
        }
    }

    private fun Event.messageIds(): Collection<Long> = when (this) {
        is Event.Reaction -> listOf(messageId)
        is Event.Submessage -> listOf(messageId)
        is Event.UpdateFlags -> messages
        is Event.UpdateMessage -> messageIds + messageId
        is Event.DeleteMessages -> messageIds + listOfNotNull(messageId)
        else -> emptyList()
    }

    // endregion

    // region Typing

    private val typingSender = TypingSender(this)

    /** Tells others that you're typing in one text box, if your settings let them know. */
    fun typingReporter(): TypingReporter = typingSender.reporter()

    /** Whether others are just being told so, which the session is still needed for. */
    val isTellingTyping: Flow<Boolean> get() = typingSender.isSending

    private val typingExpiry = HashMap<Pair<Conversation, Int>, Job>()

    private fun applyTyping(event: Event.Typing, state: RealmState) {
        if (event.sender.id == state.selfUserId) return
        val conversation = event.channelId?.let { Conversation.Topic(it, event.topic) }
            ?: Conversation.Direct.of(event.recipients.map { it.id }, state.selfUserId)
        if (event.op != "start") return stopTyping(conversation, event.sender.id)

        _typing.update { it + (conversation to it[conversation].orEmpty() + event.sender.id) }
        val key = conversation to event.sender.id
        typingExpiry.remove(key)?.cancel()
        typingExpiry[key] = scope.launch(confined) {
            delay(state.typingTimes.expireAfter) // in case the "stop" event never comes
            stopTyping(conversation, event.sender.id)
        }
    }

    private val editExpiry = HashMap<Long, Job>()

    private fun applyTypingInEdit(event: Event.TypingInEdit, state: RealmState) {
        if (event.senderId == state.selfUserId) return // it comes to the one who edits, too
        editExpiry.remove(event.messageId)?.cancel()
        if (event.op != "start") return _beingEdited.update { it - event.messageId }
        _beingEdited.update { it + event.messageId }
        editExpiry[event.messageId] = scope.launch(confined) {
            delay(state.typingTimes.expireAfter) // as above
            editExpiry -= event.messageId
            _beingEdited.update { it - event.messageId }
        }
    }

    private fun stopTyping(conversation: Conversation, userId: Int) {
        typingExpiry.remove(conversation to userId)?.cancel()
        _typing.update { typing ->
            val users = typing[conversation] ?: return@update typing
            if (users - userId == emptySet<Int>()) typing - conversation else typing + (conversation to users - userId)
        }
    }

    // endregion

    // region Sending

    /**
     * Sends in the background, surviving navigation. Watch [outgoing] for failures. It isn't one of the
     * [WaitingChanges], which are sent again after a lost answer: a message would then come twice, or hours later.
     */
    fun send(content: String, to: Conversation, localId: String = UUID.randomUUID().toString()) {
        val message = OutgoingMessage(localId, to, content)
        _outgoing.update { it + message }
        deliver(message)
    }

    fun retrySend(localId: String) {
        val message = _outgoing.value.find { it.localId == localId && it.error != null } ?: return
        updateOutgoing(localId) { it.copy(error = null) }
        deliver(message)
    }

    /** The messages you're editing. */
    val edits = MessageEdits(api, scope, status, now)

    /** Moving messages to another topic or channel. */
    val moves = MessageMoves(this)

    fun discardOutgoing(localId: String) = _outgoing.update { outgoing -> outgoing.filterNot { it.localId == localId } }

    /**
     * Returns once the message [localId], which may still be about to be sent, has failed and is gone from [outgoing]. One that
     * the server has goes from there too, maybe before [sent] tells, but not after an error.
     */
    suspend fun awaitDiscard(localId: String) {
        var hasFailed = false
        outgoing.first { all ->
            val message = all.find { it.localId == localId }
            if (message != null) hasFailed = message.error != null
            message == null && hasFailed
        }
    }

    private fun deliver(message: OutgoingMessage) = scope.launch(confined) {
        val self = _state.value?.selfUserId ?: return@launch
        try {
            val result = api.sendMessage(message.conversation, message.content, self, queue?.id, message.localId)
            val id = result.id
            onSent(message.localId)
            _sent.tryEmit(SentMessage(message.localId, id, message.conversation, result.newVisibility?.let(TopicVisibility::of)))
            // The event that replaces this entry usually arrives before this answer does.
            updateOutgoing(message.localId) { it.copy(sentId = id) }
            // Nor does any come for one sent before the queue was made: then the store has it by now, or tells once it does.
            if (id in cache || store.message(id) != null) discardOutgoing(message.localId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            updateOutgoing(message.localId) { it.copy(error = e) }
        }
    }

    private fun updateOutgoing(localId: String, change: (OutgoingMessage) -> OutgoingMessage) =
        _outgoing.update { outgoing -> outgoing.map { if (it.localId == localId) change(it) else it } }

    // endregion

    // region Flags

    private val _markReadOnScroll = MutableStateFlow(MarkReadOnScroll.DEFAULT)

    /** This phone's "Automatically mark messages as read" for the account. The app keeps it and sets it. */
    val markReadOnScroll: StateFlow<MarkReadOnScroll> = _markReadOnScroll.asStateFlow()

    fun setMarkReadOnScroll(policy: MarkReadOnScroll) {
        _markReadOnScroll.value = policy
    }

    /**
     * Messages a feed of [narrow] showed on screen. They become read only where [markReadOnScroll]
     * allows it for that feed, at the moment they're seen: for "Same as desktop", by the account's
     * setting as the latest user_settings event left it. Feeds kept in the background never call
     * this: only a screen does.
     */
    fun markSeen(narrow: Narrow, messageIds: Collection<Long>) {
        val desktop = _state.value?.settings?.desktopMarkReadOnScroll ?: MarkReadOnScroll.ofDesktop(null)
        if (_markReadOnScroll.value.marksSeen(narrow, desktop)) markRead(messageIds)
    }

    /** Marks messages read, as [WaitingChanges], whatever [markReadOnScroll] says. */
    fun markRead(messageIds: Collection<Long>) {
        scope.launch(confined) { read(messageIds) }
    }

    /** Shows those that are unread as read, and has the server mark them, soon. On [confined]. */
    private fun read(messageIds: Collection<Long>): List<WaitingChanges.Change> {
        val unreads = _state.value?.unreads ?: return emptyList()
        val keys = messageIds.filter { it in unreads }.map { ChangeKey.Flag(it, MessageFlag.READ) }
        return waiting.set(keys, ON, place = { key -> unreads.conversationOf(key.messageId!!)?.place(key.messageId in unreads.mentions) }) {
            OFF
        }
    }

    /**
     * Marks messages read that you saw outside the app, in a notification, so this session may not
     * have them yet. Returns once the server has it, which may take long. Works without [run], too.
     */
    suspend fun markReadOutside(messageIds: Collection<Long>) {
        openSaved()
        waiting.makeAndWait {
            val marked = read(messageIds) + waiting.set(messageIds.map { ChangeKey.Flag(it, MessageFlag.READ) }, ON) { OFF }
            waiting.tryNow()
            marked
        }
    }

    /** Where a message is, as the server says it of one that became unread. */
    private fun Conversation.place(isMentioned: Boolean) = when (this) {
        is Conversation.Topic -> Event.MessageDetail("stream", isMentioned, channelId = channelId, topic = topic)
        is Conversation.Direct -> Event.MessageDetail("private", isMentioned, userIds = otherUserIds)
    }

    /**
     * Marks a whole conversation read, as the count in the web app's recent conversations does
     * (unread_ops.mark_topic_as_read and mark_pm_as_read). Shows at once. A direct conversation sends
     * the messages it knows, as the web app does. So does a topic while what shows may be
     * old: you can't mean messages you haven't been told about.
     */
    fun markConversationRead(conversation: Conversation) {
        scope.launch(confined) {
            val ids = _state.value?.unreads?.ids(conversation).orEmpty().toList()
            if (conversation !is Conversation.Topic || _status.value != ConnectionStatus.LIVE) {
                read(ids)
                return@launch
            }
            try {
                markNarrowRead(Narrow.InConversation(conversation), ids)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                debugLog("Marking a topic read failed: $e")
            }
        }
    }

    /**
     * Marks everything in [narrow] read, what's known to be unread at once. While what shows may be
     * old, only that. Finishes even if the caller goes away.
     */
    suspend fun markAllRead(narrow: Narrow) = withContext(confined + NonCancellable) {
        val realm = _state.value ?: return@withContext
        val known = knownUnread(narrow, realm)
        if (_status.value == ConnectionStatus.LIVE) markNarrowRead(narrow, known) else read(known)
    }

    /** The same for everything that's unread, muted or not (unread_ops.ts mark_all_as_read). */
    suspend fun markEverythingRead() = withContext(confined + NonCancellable) {
        val known = _state.value?.unreads?.ids?.toSet() ?: return@withContext
        if (_status.value == ConnectionStatus.LIVE) markNarrowRead(EVERYTHING_UNREAD, known) else read(known)
    }

    /**
     * Asks the server to mark [narrow] read, which reaches unread messages this session doesn't
     * know of. That isn't one of the [WaitingChanges], as later it could mark messages you haven't seen, but
     * the [known] ones are: should it fail, they go by ID. So it throws only if there are none.
     */
    private suspend fun markNarrowRead(narrow: Narrow, known: Collection<Long>) = withContext(confined + NonCancellable) {
        val self = _state.value?.selfUserId ?: return@withContext
        val marked = read(known)
        try {
            waiting.sendTogether(marked) {
                var anchor: Long? = null
                do {
                    anchor = api.markNarrow(narrow, self, anchor, isRead = true)
                } while (anchor != null)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (marked.isEmpty()) throw e
        }
    }

    /** A request to mark everything in [narrow] unread, or a part of it. */
    class MadeUnread(val narrow: Narrow) {
        @Volatile
        var hasFailed = false
            internal set
    }

    private val _madeUnread = MutableSharedFlow<MadeUnread>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** What [markAllUnread] is about to mark, for a feed that shows it not to mark it read again at once. It comes again if that failed. */
    val madeUnread: SharedFlow<MadeUnread> = _madeUnread.asSharedFlow()

    /**
     * Marks everything in [narrow] unread, or only from the message [from] on, as the web app does. It isn't one of the [WaitingChanges], as only the server
     * knows which messages those are: they show as unread once it says so. Finishes even if the caller goes away.
     */
    suspend fun markAllUnread(narrow: Narrow, from: Long? = null) = withContext(confined + NonCancellable) {
        val skipped = HashSet<Int>()
        val self = _state.value?.selfUserId ?: return@withContext
        val made = MadeUnread(narrow)
        _madeUnread.emit(made)
        var anchor = from
        try {
            do {
                val isFirst = anchor != null && anchor == from
                anchor = api.markNarrow(narrow, self, anchor, isRead = false, includesAnchor = isFirst) { skipped += it }
            } while (anchor != null)
        } catch (e: Exception) {
            made.hasFailed = true
            _madeUnread.emit(made)
            throw e
        }
        if (skipped.isNotEmpty()) throw naming(skipped)
    }

    /** That messages in these channels stayed read (unread_ops.ts handle_skipped_unsubscribed_streams). */
    private fun naming(skipped: Set<Int>): SkippedChannelsException {
        val names = skipped.mapNotNull { id ->
            _state.value?.channel(id)?.let { if (it.isArchived) "#${it.name} (archived)" else "#${it.name}" }
        }
        if (names.isEmpty()) return SkippedChannelsException(skipped)
        val message = "Messages in unsubscribed channels (${names.joinToString(", ")}) were not marked as unread."
        return SkippedChannelsException(skipped, message)
    }

    /** The messages of [narrow] known to be unread. */
    private suspend fun knownUnread(narrow: Narrow, realm: RealmState): Collection<Long> = when (narrow) {
        is Narrow.InConversation -> realm.unreads.ids(narrow.conversation)

        is Narrow.InChannel ->
            realm.unreads.byConversation.filterKeys { (it as? Conversation.Topic)?.channelId == narrow.channelId }.values.flatten()

        Narrow.CombinedFeed -> realm.unreads.byConversation.filterKeys { !realm.isMuted(it) }.values.flatten()

        Narrow.Mentions -> realm.unreads.mentions

        Narrow.Starred -> realm.starred.filter { it in realm.unreads }

        Narrow.AllDirect -> realm.unreads.byConversation.filterKeys { it is Conversation.Direct && !realm.isMuted(it) }.values.flatten()

        // Only the store knows what was reacted to, and who wrote what.
        Narrow.Reactions, is Narrow.SentBy -> store.readAt {
            ids(RowFilter.of(narrow, realm.selfUserId), 0, LIVE, false, Int.MAX_VALUE, unreadOnly = true)
        }.first

        // Nor does anyone but the server know what a search finds.
        is Narrow.Search -> emptyList()
    }

    /**
     * Marks messages unread, as [WaitingChanges]. Returns once the server has it, or throws why it
     * refused some, with [SkippedChannelsException] for channels you aren't in.
     */
    suspend fun markUnread(messageIds: Collection<Long>) = try {
        waiting.makeAndWait {
            loadIntoCache(messageIds)
            val realm = _state.value ?: return@makeAndWait emptyList()
            val keys = messageIds.filter { it !in realm.unreads }.map { ChangeKey.Flag(it, MessageFlag.READ) }
            waiting.set(
                keys,
                OFF,
                place = { key ->
                    cache[key.messageId!!]?.let { it.conversation.place(realm.isUnreadMention(it.flags, it.conversation)) }
                },
            ) { ON }
        }
    } catch (e: SkippedChannelsException) {
        throw naming(e.channelIds)
    }

    /** Stars a message, or takes the star off, as [setFlag] does. That also marks it read, so that no starred message is unread. */
    suspend fun setStarred(messageId: Long, starred: Boolean) {
        markRead(listOf(messageId))
        setFlag(messageId, MessageFlag.STARRED, starred)
    }

    /** The messages of [topic] you starred, as far as they're saved. */
    suspend fun starredIn(topic: Conversation.Topic): List<Long> {
        val realm = _state.value ?: return emptyList()
        if (realm.starred.isEmpty()) return emptyList()
        val filter = RowFilter.of(Narrow.InConversation(topic), realm.selfUserId)
        return try {
            store.readAt { ids(filter, 0, LIVE, descending = false, limit = Int.MAX_VALUE) }.first.filter { it in realm.starred }
        } catch (_: StoreException) {
            emptyList()
        }
    }

    /**
     * Takes the star off every message of [topic] (message_flags.ts unstar_all_messages_in_topic). The server is asked only
     * about starred messages that aren't saved, before anything changes, so it's all of them or none.
     */
    suspend fun unstarAll(topic: Conversation.Topic) {
        val realm = _state.value ?: return
        val saved = store.senders(realm.starred).keys
        val others = realm.starred.filter { it !in saved }.chunked(ID_BATCH_SIZE)
            .flatMap { batch -> api.messages(batch, Narrow.InConversation(topic), realm.selfUserId).map { it.id } }
        unstar(starredIn(topic) + others)
    }

    /** Takes the star off every message you starred. */
    suspend fun unstarAll() = unstar(_state.value?.starred.orEmpty())

    private suspend fun unstar(ids: Collection<Long>) =
        waiting.makeAndWait { waiting.set(ids.map { ChangeKey.Flag(it, MessageFlag.STARRED) }, OFF) { ON } }

    /** Collapses a message to a bar, or shows it again, as [setFlag] does. */
    suspend fun setCollapsed(messageId: Long, collapsed: Boolean) = setFlag(messageId, MessageFlag.COLLAPSED, collapsed)

    /** Hides a message's link previews, or shows them again, as [setFlag] does. */
    suspend fun setLinkPreviewsHidden(messageId: Long, hidden: Boolean) = setFlag(messageId, MessageFlag.HIDE_LINK_PREVIEWS, hidden)

    /**
     * Sets a flag of a message, or takes it off, as one of the [WaitingChanges]: it shows at once, and
     * stays that way without a connection. Returns once the server has it, which may take long, or throws why it
     * refused. The change doesn't need the caller to stay for that.
     */
    private suspend fun setFlag(messageId: Long, flag: String, on: Boolean) {
        val value = onOrOff(on)
        waiting.makeAndWait {
            loadIntoCache(listOf(messageId))
            // One that's gone has nothing to change.
            waiting.set(listOf(ChangeKey.Flag(messageId, flag)), value) { cache[messageId]?.let { onOrOff(flag in it.flags) } ?: value }
        }
    }

    // endregion

    // region Polls and to-do lists

    private val _localSubmessages = MutableStateFlow<Map<Long, List<LocalSubmessage>>>(emptyMap())

    /**
     * Your votes, options, tasks and so on that the server hasn't sent back yet, by message, for
     * [dev.ondt.zulix.core.widget.Widgets.of] to show them at once. Each goes when the server
     * sends it back, or when it refuses it.
     */
    val localSubmessages: StateFlow<Map<Long, List<LocalSubmessage>>> = _localSubmessages.asStateFlow()

    private var nextLocalSubmessage = 0L

    /**
     * Sends [event] to the widget of the message, as the web app does (POST /submessage). It shows
     * at once, and goes again if it can't be sent. Finishes even if the caller goes away.
     *
     * It isn't one of the [WaitingChanges]: the server keeps every event it gets, and checking a
     * task twice unchecks it, so a lost answer can't be made good by sending again. A vote alone could be,
     * but it may be for an option that's itself still on its way.
     */
    suspend fun sendWidgetEvent(messageId: Long, event: JsonObject) = withContext(confined + NonCancellable) {
        loadIntoCache(listOf(messageId))
        val after = cache[messageId]?.submessages?.maxOfOrNull { it.id } ?: 0
        val local = LocalSubmessage(messageId, event.toString(), after, nextLocalSubmessage++)
        _localSubmessages.update { it + (messageId to it[messageId].orEmpty() + local) }
        try {
            api.sendSubmessage(messageId, "widget", local.content)
        } catch (e: Exception) {
            dropLocalSubmessage { it.localId == local.localId }
            throw e
        }
    }

    /** The server sent back one of yours: the copy shown meanwhile goes. */
    private fun onSubmessage(event: Event.Submessage, selfUserId: Int) {
        if (event.senderId != selfUserId) return
        dropLocalSubmessage { it.messageId == event.messageId && it.content == event.content && it.after < event.submessageId }
    }

    private fun dropLocalSubmessage(which: (LocalSubmessage) -> Boolean) = _localSubmessages.update { all ->
        val found = all.values.firstNotNullOfOrNull { list -> list.firstOrNull(which) } ?: return@update all
        val left = all.getValue(found.messageId) - found
        if (left.isEmpty()) all - found.messageId else all + (found.messageId to left)
    }

    // endregion

    // region Reactions

    /**
     * Adds your reaction, or takes it back, as one of the [WaitingChanges]: it shows at once, and stays that
     * way without a connection. Returns once the server has it, or throws why it refused. The
     * change doesn't need the caller to stay for that, for example when you leave the screen right after tapping.
     */
    suspend fun toggleReaction(messageId: Long, emoji: Emoji) = waiting.makeAndWait {
        loadIntoCache(listOf(messageId))
        val self = _state.value?.selfUserId
        val message = cache[messageId]
        if (self == null || message == null) return@makeAndWait emptyList()
        val isAdded = Reaction(emoji, self) in message.reactions
        waiting.set(listOf(ChangeKey.Reaction(messageId, emoji)), onOrOff(!isAdded)) { onOrOff(isAdded) }
    }

    /** The server has a change of yours. The emoji you react with count for the picker. */
    private fun onConfirmed(key: ChangeKey, value: JsonElement) {
        if (key !is ChangeKey.Reaction) return
        val pick = EmojiPick(key.messageId, key.emoji.type, key.emoji.code)
        _emojiPicks.update { picks -> if (value.isOn) (picks - pick + pick).takeLast(MAX_PICKS) else picks - pick }
    }

    /**
     * Draws standard emoji with another [dev.ondt.zulix.core.model.Emojiset], on every device of yours, as [changeSetting] does.
     */
    suspend fun setEmojiset(key: String) = changeSetting("emojiset", JsonPrimitive(key)) { JsonPrimitive(it.emojiset) }

    /**
     * The web app's "Send mobile notifications even if I'm online", on every device of yours, as [changeSetting] does.
     */
    suspend fun setPushesWhileOnline(enabled: Boolean) =
        changeSetting("enable_online_push_notifications", JsonPrimitive(enabled)) { JsonPrimitive(it.pushesWhileOnline) }

    /**
     * Mutes, unmutes or follows a topic, or sets it back to its channel's default, on every device of
     * yours, as one of the [WaitingChanges]. Returns once the server has it, or throws why it refused.
     */
    suspend fun setTopicVisibility(topic: Conversation.Topic, visibility: TopicVisibility) = waiting.makeAndWait {
        waiting.set(listOf(ChangeKey.Topic(topic)), JsonPrimitive(visibility.apiValue)) {
            // Nothing to change while there's no state.
            JsonPrimitive((_state.value?.visibility(topic) ?: visibility).apiValue)
        }
    }

    /** The ID of the last channel you unsubscribed from in this app, or null if none. */
    @Volatile
    var channelLeftHere: Int? = null
        private set

    /** Unsubscribes you. The lists change once the server says so in an event. */
    suspend fun unsubscribeFrom(channelId: Int, name: String) {
        // Before the event, which may come sooner than the answer.
        channelLeftHere = channelId
        api.unsubscribe(name)
    }

    /**
     * Mutes or unmutes a channel you're subscribed to, on every device of yours, as one of the [WaitingChanges]. It
     * doesn't wait for the server: [refusals] tells if it refuses.
     */
    suspend fun setChannelMuted(channelId: Int, isMuted: Boolean) = setForChannel(channelId, ChangeKey.Channel.MUTED, onOrOff(isMuted))

    /** Pins a channel to the top of the list of channels, or takes it back, as [setChannelMuted] does. */
    suspend fun setChannelPinned(channelId: Int, isPinned: Boolean) = setForChannel(channelId, ChangeKey.Channel.PINNED, onOrOff(isPinned))

    /** Gives a channel another color, such as "#76ce90", as [setChannelMuted] does. */
    suspend fun setChannelColor(channelId: Int, color: String) = setForChannel(channelId, ChangeKey.Channel.COLOR, JsonPrimitive(color))

    private suspend fun setForChannel(channelId: Int, property: String, value: JsonPrimitive) {
        withContext(confined + NonCancellable) {
            waiting.set(listOf(ChangeKey.Channel(channelId, property)), value) {
                // Nothing to change without a state, or once you've left the channel.
                _state.value?.channels?.get(channelId)?.valueOf(property) ?: value
            }
        }
    }

    /**
     * Mutes or unmutes someone, on every device of yours, as one of the [WaitingChanges]. It doesn't wait
     * for the server: [refusals] tells if it refuses.
     */
    suspend fun setUserMuted(userId: Int, isMuted: Boolean) {
        withContext(confined + NonCancellable) {
            waiting.set(listOf(ChangeKey.User(userId)), onOrOff(isMuted)) {
                // Nothing to change while there's no state.
                onOrOff(_state.value?.let { userId in it.mutedUserIds } ?: isMuted)
            }
        }
    }

    /**
     * Sets your status, or clears it with an empty one, on every device of yours, as one of the [WaitingChanges]. It doesn't
     * wait for the server: [refusals] tells if it refuses.
     */
    suspend fun setStatus(text: String, emoji: Emoji?) {
        withContext(confined + NonCancellable) {
            val status = UserStatus(text, emoji).toJson()
            waiting.set(listOf(ChangeKey.Status), status) { _state.value?.let { it.userStatus[it.selfUserId].toJson() } ?: status }
        }
    }

    /** Whether others can see when you're active. Off is the web app's invisible mode. As [setStatus]. */
    suspend fun setPresenceShared(isShared: Boolean) {
        withContext(confined + NonCancellable) {
            waiting.set(listOf(ChangeKey.Setting("presence_enabled")), JsonPrimitive(isShared)) {
                JsonPrimitive(_state.value?.settings?.isPresenceShared ?: isShared)
            }
        }
    }

    /** Changes a setting of the account, as one of the [WaitingChanges]. Returns once the server has it, or throws why it refused. */
    private suspend fun changeSetting(name: String, value: JsonPrimitive, current: (UserSettings) -> JsonPrimitive) =
        waiting.makeAndWait { waiting.set(listOf(ChangeKey.Setting(name)), value) { _state.value?.settings?.let(current) ?: value } }

    /** Changes one of the account's settings, on every device of yours, as [changeSetting] does. */
    suspend fun <T : Any> change(setting: AccountSetting<T>, value: T) = setting.write(value).let { wanted ->
        changeSetting(setting.name, wanted) { it.values[setting.name] ?: wanted }
    }

    /** Whether one channel notifies in some way, whatever is set for all channels, as [setChannelMuted] does. */
    suspend fun setChannelNotification(channelId: Int, kind: ChannelNotification, isOn: Boolean) =
        setForChannel(channelId, kind.property, onOrOff(isOn))

    /**
     * Makes a channel notify as all channels do, and unmutes it, as the web app does. The server can't forget that something was
     * set for the channel, so it's set to the same as for all.
     */
    suspend fun resetChannelNotifications(channelId: Int) {
        setChannelMuted(channelId, false)
        val state = _state.value ?: return
        val channel = state.channels[channelId] ?: return
        for (kind in channel.notifications.keys) {
            state.settings[kind.general]?.let { setChannelNotification(channelId, kind, it) }
        }
    }

    private var emojiNames: Map<String, List<String>>? = null

    /** The emoji the picker lists as frequently used, without waiting for the names of the rest. */
    suspend fun frequentlyUsedEmoji(rowLength: Int = WEB_EMOJI_ROW, rows: Int = WEB_FREQUENT_ROWS): List<Emoji> = withContext(confined) {
        val realm = _state.filterNotNull().first()
        val picks = _emojiPicks.value
        frequentEmoji(reactionsToCount(realm, picks), realm.selfUserId, picks, rowLength, rows)
    }

    /**
     * The emoji you react with most, or with [everyone] the ones everybody does, you included,
     * over the saved messages. Your own also count where this app no longer has the message.
     */
    suspend fun mostUsedEmoji(everyone: Boolean): List<Emoji> = withContext(confined) {
        val realm = _state.filterNotNull().first()
        val picks = _emojiPicks.value
        val most = withContext(dispatcher) {
            val reactions = reactionsToCount(realm, picks)
            if (everyone) everyonesMostUsedEmoji(reactions) else yourMostUsedEmoji(reactions, realm.selfUserId, picks)
        }
        usable(realm, most)
    }

    /** Those of [emoji] you can still react with, by their current names. */
    suspend fun usableEmoji(emoji: List<Emoji>): List<Emoji> = withContext(confined) { usable(_state.filterNotNull().first(), emoji) }

    /**
     * It asks the server nothing. So until the picker has the standard emoji's names, one with no
     * name of its own (see [EmojiPick.emoji]) is left out.
     */
    private fun usable(realm: RealmState, emoji: List<Emoji>): List<Emoji> {
        val names = emojiNames
        return emoji.mapNotNull {
            when {
                it.type == Emoji.CUSTOM ->
                    realm.customEmoji[it.code]?.takeIf { custom -> custom.isActive }?.let { custom ->
                        Emoji(Emoji.CUSTOM, custom.id, custom.name)
                    }

                it.type != Emoji.UNICODE -> Emoji.zulip.takeIf { zulip -> zulip == it }

                names != null -> names[it.code]?.firstOrNull()?.let { name -> Emoji(Emoji.UNICODE, it.code, name) }

                else -> Emoji.popular.find { popular -> popular == it } ?: it.takeIf { it.name != it.code }
            }
        }
    }

    /** Everything you can react with, with Frequently used in at most [rows] rows of [rowLength]. */
    suspend fun emojiSections(rowLength: Int = WEB_EMOJI_ROW, rows: Int = WEB_FREQUENT_ROWS): List<EmojiSection> = withContext(confined) {
        val realm = _state.filterNotNull().first()
        val names = emojiNames ?: api.emojiNames(realm.emojiDataUrl).also { emojiNames = it }
        val custom = realm.customEmoji.values.filter { it.isActive }.sortedBy { it.id.toIntOrNull() ?: Int.MAX_VALUE }
            .map { Emoji(Emoji.CUSTOM, it.id, it.name) } + Emoji.zulip
        val picks = _emojiPicks.value
        withContext(dispatcher) {
            emojiSections(names, custom, frequentEmoji(reactionsToCount(realm, picks), realm.selfUserId, picks, rowLength, rows))
        }
    }

    /**
     * [emojiSections] as long as the picker's, kept as [lastPickerEmoji]. Other lengths aren't kept, or the picker would
     * grow right after it opens.
     */
    suspend fun pickerEmoji(rowLength: Int, rows: Int): List<EmojiSection> = emojiSections(rowLength, rows).also { lastPickerEmoji = it }

    /**
     * What [pickerEmoji] last answered, for the picker to show from its first frame, as reading the history's reactions
     * takes a moment.
     */
    @Volatile
    var lastPickerEmoji: List<EmojiSection>? = null
        private set

    // endregion

    // region Emoji you use

    private val _emojiPicks = MutableStateFlow<List<EmojiPick>>(emptyList())

    /** Your reactions from this app, oldest first, for the app to keep between runs. */
    val emojiPicks: StateFlow<List<EmojiPick>> = _emojiPicks.asStateFlow()

    /** Brings back [emojiPicks] kept from an earlier run. Ones made since stay the newest. */
    fun restoreEmojiPicks(saved: List<EmojiPick>) = _emojiPicks.update { picks -> (saved - picks.toSet() + picks).takeLast(MAX_PICKS) }

    /**
     * The reactions to count, by message, like the web app: over the saved history, which
     * reaches as far back as the web app loads, but none in muted channels, topics or
     * conversations, and none by people you muted. A saved message you picked an emoji for
     * is in the list even without reactions, so that taking yours back there counts. Call it off
     * [confined]: with thousands of them, this takes a while.
     */
    private suspend fun reactionsToCount(realm: RealmState, picks: List<EmojiPick>): Map<Long, List<Reaction>> {
        val (reacted, pickedSaved) = store.reactions(picks.map { it.messageId })
        val counted = HashMap<Long, List<Reaction>>()
        val muted = HashSet<Long>()
        for (message in reacted) {
            if (realm.isMuted(message.conversation)) muted += message.id else counted[message.id] = message.reactions
        }
        for (id in pickedSaved) if (id !in muted) counted.putIfAbsent(id, emptyList())
        return if (realm.mutedUserIds.isEmpty()) {
            counted
        } else {
            counted.mapValues { (_, reactions) -> reactions.filterNot { it.userId in realm.mutedUserIds } }
        }
    }

    // endregion

    private companion object {
        val EVERYTHING_UNREAD = Narrow.Search(Search(listOf(SearchTerm.Is(IsKind.UNREAD))))

        /** About a year of reacting for most people. */
        const val MAX_PICKS = 1000

        /** The server takes more, but the IDs have to fit in a URL. */
        const val ID_BATCH_SIZE = 200

        /** Messages with files looked through at a time for a video. */
        const val FILES_PAGE = 100

        /** How many topics are asked for their newest message at once, when it doesn't come by ID. */
        const val PREVIEW_REQUESTS_AT_ONCE = 4

        /** How long after connecting feeds start loading in the background. */
        val PRELOAD_DELAY = 3.seconds

        /** How long after there's something to show the links between topics are collected, which reads the saved messages. */
        val LINKS_DELAY = 1.seconds

        /** How many of the conversations opened last are kept ready. */
        const val OPENED_READY = 10

        /** How many direct conversations with the newest messages are kept ready. */
        const val DIRECT_READY = 5

        /** How many conversations with unread messages are kept ready, the newest first. */
        const val UNREAD_READY = 30

        /** How many of the newest conversations of Recent are kept ready. */
        const val RECENT_READY = 20

        /**
         * How many conversations are kept ready in all. Most cost nothing, as the store vouches
         * for them; the others one request of a page each, so this keeps a start with many
         * unread conversations to about a megabyte, on any network.
         */
        const val READY_CAP = 50

        /** How far apart the requests of making things ready are, so they don't crowd out what you open. */
        val READY_PACE = 200.milliseconds

        /** How many channels a connection asks which messages reached you, at most. */
        const val PROBE_CAP = 20

        /** How many of a channel's newest messages that asks for. */
        const val PROBE_SIZE = 100

        /** How many channels' lists of topics are fetched ahead, the most active first. */
        const val TOPIC_LISTS_READY = 30

        /** With more starred messages than this, the starred view fetches what it lacks as it goes. */
        const val STARRED_READY = 1000

        /** For gathering the reactions of a burst into one request. */
        val LOOK_UP_DELAY = 1.seconds

        /** After this long without the server, what shows counts as old. */
        val ABSENCE = 1.minutes

        /** How long the first answer after an [ABSENCE] may take before the app says that what shows is old. */
        val ABSENCE_GRACE = 1.seconds

        /** How long the phone is without a network before the app says so, while what shows is old anyway. */
        val OFFLINE_GRACE = 500.milliseconds

        /** Changes of the state come in bursts, such as the settings of a channel. */
        val SAVE_DELAY = 5.seconds

        /** How far apart the state is saved while the app is on screen, at least. */
        val SAVE_PACE = 2.minutes

        /** How long the server keeps an event queue the app isn't asking. */
        val LASTING_QUEUE = 24.hours

        /** Since when servers take idle_queue_timeout. */
        const val LASTING_QUEUE_FEATURE_LEVEL = 481

        /** What servers grant without idle_queue_timeout. */
        const val DEFAULT_QUEUE_TIMEOUT_SECONDS = 600

        /** For the last request's own length and the server's once-a-minute cleanup. */
        val DRAIN_MARGIN = 10.minutes

        /** The least time between two fetches of what failed writes missed. */
        val RECOVERY_PAUSE = 1.minutes

        /** How long the connection may be down before the app says so. */
        val TROUBLE_GRACE = 3.seconds

        /**
         * After [TROUBLE_GRACE], how long a try under way or about to start may still take before
         * the app says so, and how long a new network gets before "Reconnecting".
         */
        val ATTEMPT_PATIENCE = 1.seconds

        /**
         * How long [run] waits after [failures] failures in a row: at once, 250 ms, 1 s, then
         * [backoff] from 2 s. Most troubles pass within a second, like a connection the server
         * or the network dropped while the app was away.
         */
        fun retryDelay(failures: Int): Duration = when {
            failures <= 1 -> Duration.ZERO
            failures == 2 -> 250.milliseconds
            failures == 3 -> 1.seconds
            else -> backoff(failures - 3)
        }

        /** How often a catch-up that fails is tried before it waits for the next answer on the event queue. */
        const val CATCH_UP_TRIES = 5

        /** 1s, 2s, 4s and so on, up to 30s. */
        fun backoff(failures: Int): Duration = (1 shl failures.coerceAtMost(5)).seconds.coerceAtMost(30.seconds)
    }
}

/** How long each phase of a register took, for the log. */
private class RegisterTimes(timeSource: TimeSource) {
    private val sent = timeSource.markNow()
    private var answered: Duration? = null
    private var downloaded: Duration? = null
    private var decoded: Duration? = null
    private var bytes = 0L

    fun on(progress: Progress) {
        val at = sent.elapsedNow()
        when (progress) {
            is Progress.Receiving -> {
                if (answered == null) answered = at
                bytes = progress.received
            }

            is Progress.Reading -> {
                downloaded = at
                bytes = progress.size
            }
        }
    }

    fun decoded() {
        decoded = sent.elapsedNow()
    }

    /** For example "server 2.8 s, download 0.9 s (3.1 MB), decode 0.4 s, state 0.1 s". */
    fun done(): String = phases(sent.elapsedNow()).joinToString()

    /** Which phase it failed in, after how long, and the ones before. */
    fun failed(): String {
        val phases = phases(sent.elapsedNow())
        return "while ${listOf("waiting for the server", "downloading", "decoding")[phases.size - 1]}, " +
            phases.joinToString() + " so far"
    }

    private fun phases(now: Duration): List<String> {
        val answered = answered ?: return listOf("server ${seconds(now)}")
        val downloaded = downloaded
        val download = "download ${seconds((downloaded ?: now) - answered)} (${formatBytes(bytes)})"
        if (downloaded == null) return listOf("server ${seconds(answered)}", download)
        val decoded = decoded ?: return listOf("server ${seconds(answered)}", download, "decode ${seconds(now - downloaded)}")
        return listOf("server ${seconds(answered)}", download, "decode ${seconds(decoded - downloaded)}", "state ${seconds(now - decoded)}")
    }

    private fun seconds(duration: Duration) = String.format(Locale.ROOT, "%.2f s", duration.toDouble(DurationUnit.SECONDS))

    private fun formatBytes(bytes: Long) = when {
        bytes >= 1_000_000 -> String.format(Locale.ROOT, "%.1f MB", bytes / 1e6)
        bytes >= 1_000 -> String.format(Locale.ROOT, "%.0f kB", bytes / 1e3)
        else -> "$bytes B"
    }
}
