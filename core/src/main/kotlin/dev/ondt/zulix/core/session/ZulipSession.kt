package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.api.ZulipJson
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.EmojiPick
import dev.ondt.zulix.core.model.EmojiSection
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.MessageFlag
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.Reaction
import dev.ondt.zulix.core.model.emojiSections
import dev.ondt.zulix.core.model.frequentEmoji
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentHashMapOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

enum class ConnectionStatus { CONNECTING, LIVE, RECONNECTING }

/** A message you sent that the server hasn't echoed back yet. */
data class OutgoingMessage(
    val localId: String,
    val conversation: Conversation,
    val content: String,
    /** Set once the server accepted the message. */
    val sentId: Long? = null,
    val error: Throwable? = null,
)

/**
 * One logged-in account, kept live.
 *
 * [run] fetches the server's state, then holds a request open until something
 * changes and folds each event into [state] and [messages]. The server pushes
 * changes down that open request; nothing here asks on a timer.
 *
 * All changes happen on [confined], one at a time, so feeds and state never
 * see an event twice or out of order.
 */
class ZulipSession(
    val api: ZulipApi,
    internal val scope: CoroutineScope,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    /** The phone's clock, in milliseconds. */
    private val now: () -> Long = System::currentTimeMillis,
    private val onUnparseableEvent: (Event.Ignored) -> Unit = {},
) {
    internal val confined = dispatcher.limitedParallelism(1)

    private val _state = MutableStateFlow<RealmState?>(null)
    val state: StateFlow<RealmState?> = _state.asStateFlow()

    private val _messages = MutableStateFlow<PersistentMap<Long, Message>>(persistentHashMapOf())
    val messages: StateFlow<PersistentMap<Long, Message>> = _messages.asStateFlow()

    private val _outgoing = MutableStateFlow<List<OutgoingMessage>>(emptyList())
    val outgoing: StateFlow<List<OutgoingMessage>> = _outgoing.asStateFlow()

    private val _status = MutableStateFlow(ConnectionStatus.CONNECTING)
    val status: StateFlow<ConnectionStatus> = _status.asStateFlow()

    /** Why the connection is down, or null while it's fine. */
    private val _connectionError = MutableStateFlow<Throwable?>(null)
    val connectionError: StateFlow<Throwable?> = _connectionError.asStateFlow()

    private val _typing = MutableStateFlow<Map<Conversation, Set<Int>>>(emptyMap())
    val typing: StateFlow<Map<Conversation, Set<Int>>> = _typing.asStateFlow()

    /** Who is around. Collecting this is what asks the server, so stop when nobody can see it. */
    val presence: Flow<Presence?> = PresenceWatcher(this, now).presence

    internal val feeds = LinkedHashSet<MessageFeed>()

    private class Queue(val id: String, val lastEventId: Long, val longPoll: Duration)

    private var queue: Queue? = null

    /**
     * Runs until cancelled. Calling it again resumes from the last event seen.
     * Throws [ZulipException] with status 401 if the login was revoked.
     */
    suspend fun run(): Nothing = withContext(confined) {
        var failures = 0
        var resuming = true
        while (true) {
            try {
                val current = queue ?: register().also { queue = it }
                // Right after (re)connecting, ask for an immediate answer to learn that we're live.
                val events = api.events(current.id, current.lastEventId, dontBlock = resuming, current.longPoll)
                for (json in events) apply(Event.parse(ZulipJson, json))
                queue = Queue(current.id, events.maxOfOrNull(Event::id) ?: current.lastEventId, current.longPoll)
                _status.value = ConnectionStatus.LIVE
                _connectionError.value = null
                resuming = false
                failures = 0
                fillInHistory()
                fetchReacted()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is ZulipException && e.httpStatus == 401) throw e
                resuming = true
                if (e is ZulipException && e.code == "BAD_EVENT_QUEUE_ID") {
                    queue = null // the server dropped us, for example after a long time away: start over
                    continue
                }
                val retryAfter = (e as? ZulipException)?.retryAfter
                failures++
                // One dropped request is normal, for example when the phone changes networks
                // or the app was away for a while. Only a failed retry means there's a problem.
                if (failures == 1 && _status.value == ConnectionStatus.LIVE && retryAfter == null) continue
                _status.value =
                    if (_state.value == null) ConnectionStatus.CONNECTING else ConnectionStatus.RECONNECTING
                _connectionError.value = e
                delay(retryAfter ?: backoff(failures - 1))
            }
        }
        @Suppress("UNREACHABLE_CODE")
        error("unreachable")
    }

    private suspend fun register(): Queue {
        val snapshot = api.register()
        _state.value = RealmState.from(snapshot)
        _messages.value = persistentHashMapOf()
        _typing.value = emptyMap()
        _outgoing.update { outgoing -> outgoing.filter { it.sentId == null } }
        feeds.toList().forEach { it.restart() }
        filling?.cancel()
        _recentSince.value = null
        uncertainDirect.clear()
        reactedFetch?.cancel()
        reacted.clear()
        reactedFrom = Anchor.Newest
        fillInHistory()
        fetchReacted()
        return Queue(snapshot.queueId, snapshot.lastEventId, snapshot.longPollTimeoutSeconds.seconds)
    }

    // region History for the lists of conversations

    private val _recentSince = MutableStateFlow<Long?>(null)

    /** Every message from this ID on is known. Null until the first fetch. */
    val recentSince: StateFlow<Long?> = _recentSince.asStateFlow()

    private var filling: Job? = null

    /** Direct conversations whose newest message turned out to be gone. */
    private val uncertainDirect = LinkedHashSet<Conversation.Direct>()

    /**
     * Fetches whatever the lists of conversations still lack: recent history first,
     * like the web app, then the newest message of each older direct conversation.
     * Runs again after every answer on the event queue, so a failure is retried
     * while connected, without a timer of its own.
     */
    private fun fillInHistory() {
        if (filling?.isActive == true) return
        if (_recentSince.value != null && uncertainDirect.isEmpty() && unknownNewestDirect().isEmpty()) return
        filling = scope.launch(confined) {
            val self = _state.value?.selfUserId ?: return@launch
            try {
                if (_recentSince.value == null) {
                    val recent = api.messages(narrow = null, self, Anchor.Newest, RECENT_MESSAGES, 0).messages
                    addFetched(recent.map { it.toMessage(self) })
                    _recentSince.value = recent.minOfOrNull { it.id } ?: 0
                }
                for (batch in unknownNewestDirect().entries.sortedByDescending { it.value }.chunked(ID_BATCH_SIZE)) {
                    val found = api.messages(batch.map { it.value })
                    addFetched(found.map { it.toMessage(self) })
                    val foundIds = found.mapTo(HashSet()) { it.id }
                    batch.filterNot { it.value in foundIds }.forEach { uncertainDirect += it.key }
                }
                for (conversation in uncertainDirect.toList()) findNewest(conversation, self)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The lists work without, only with less in them, until the next try.
            }
        }
    }

    private fun unknownNewestDirect(): Map<Conversation.Direct, Long> {
        val known = _messages.value
        return _state.value?.recentDirect.orEmpty().filter { (conversation, id) -> id !in known && conversation !in uncertainDirect }
    }

    private suspend fun findNewest(conversation: Conversation.Direct, self: Int) {
        val newest = api.messages(Narrow.InConversation(conversation), self, Anchor.Newest, 1, 0).messages.maxByOrNull { it.id }
        if (newest != null) addFetched(listOf(newest.toMessage(self)))
        uncertainDirect -= conversation
        _state.update { state ->
            // A known ID is either an older message or one that arrived just now.
            val known = state?.recentDirect?.get(conversation)?.takeIf { it in _messages.value }
            val id = listOfNotNull(known, newest?.id).maxOrNull()
            state?.copy(recentDirect = if (id == null) state.recentDirect.remove(conversation) else state.recentDirect.put(conversation, id))
        }
    }

    /** Falls back to the newest message still known, and has the server say whether there's a newer one. */
    private fun replaceDeletedNewest(deleted: Set<Long>) {
        val affected = _state.value?.recentDirect.orEmpty().filterValues { it in deleted }.keys
        if (affected.isEmpty()) return
        val known = _messages.value.values.filter { it.conversation in affected }.groupBy { it.conversation }
        _state.update { state ->
            state?.copy(recentDirect = affected.fold(state.recentDirect) { recent, conversation ->
                known[conversation]?.let { messages -> recent.put(conversation, messages.maxOf { it.id }) } ?: recent
            })
        }
        uncertainDirect += affected
    }

    // endregion

    private fun apply(event: Event) {
        val before = _state.value ?: return
        val after = before.reduce(event)
        _state.value = after
        _messages.value = _messages.value.reduce(event, after.selfUserId)
        reduceReacted(event)
        when (event) {
            is Event.Typing -> applyTyping(event, after)
            is Event.NewMessage -> {
                val message = _messages.value.getValue(event.message.id)
                stopTyping(message.conversation, message.senderId)
                if (event.localId != null) {
                    _outgoing.update { outgoing -> outgoing.filterNot { it.localId == event.localId } }
                }
            }
            is Event.DeleteMessages -> replaceDeletedNewest((event.messageIds + listOfNotNull(event.messageId)).toSet())
            is Event.Ignored -> if (event.error != null) onUnparseableEvent(event)
            else -> Unit
        }
        feeds.toList().forEach { it.onEvent(event) }
    }

    /** Adds fetched messages. Ones already here win, because events may have updated them since. */
    internal fun addFetched(fetched: List<Message>) = _messages.update { known ->
        val builder = known.builder()
        for (message in fetched) {
            if (message.id in known) continue
            builder[message.id] =
                if (message.id in pendingRead) message.copy(flags = message.flags + MessageFlag.READ) else message
        }
        builder.build()
    }

    // region Typing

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
            delay(TYPING_EXPIRY) // in case the "stop" event never comes
            stopTyping(conversation, event.sender.id)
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

    /** Sends in the background, surviving navigation. Watch [outgoing] for failures. */
    fun send(content: String, to: Conversation) {
        val message = OutgoingMessage(UUID.randomUUID().toString(), to, content)
        _outgoing.update { it + message }
        deliver(message)
    }

    fun retrySend(localId: String) {
        val message = _outgoing.value.find { it.localId == localId && it.error != null } ?: return
        updateOutgoing(localId) { it.copy(error = null) }
        deliver(message)
    }

    fun discardOutgoing(localId: String) =
        _outgoing.update { outgoing -> outgoing.filterNot { it.localId == localId } }

    private fun deliver(message: OutgoingMessage) = scope.launch(confined) {
        val self = _state.value?.selfUserId ?: return@launch
        try {
            val id = api.sendMessage(message.conversation, message.content, self, queue?.id, message.localId)
            // The event that replaces this entry usually arrives before this answer does.
            updateOutgoing(message.localId) { it.copy(sentId = id) }
            if (id in _messages.value) discardOutgoing(message.localId)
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

    private val pendingRead = LinkedHashSet<Long>()
    private var readFlusher: Job? = null

    /** Marks messages read here at once, and on the server in batches. */
    fun markRead(messageIds: Collection<Long>) {
        scope.launch(confined) {
            val unreads = _state.value?.unreads ?: return@launch
            val unread = messageIds.filter { it in unreads }
            if (unread.isEmpty()) return@launch
            apply(Event.UpdateFlags(op = "add", flag = MessageFlag.READ, messages = unread))
            pendingRead += unread
            if (readFlusher?.isActive != true) readFlusher = scope.launch(confined) { flushRead() }
        }
    }

    private suspend fun flushRead() {
        var failures = 0
        while (pendingRead.isNotEmpty()) {
            delay(READ_BATCH_DELAY)
            val batch = pendingRead.take(READ_BATCH_SIZE).toSet()
            try {
                api.updateFlag(batch, MessageFlag.READ, add = true)
                pendingRead -= batch
                failures = 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val isPermanent = e is ZulipException && e.httpStatus in 400..499 && e.retryAfter == null
                if (isPermanent) pendingRead -= batch else delay(backoff(failures++))
            }
        }
    }

    suspend fun markAllRead(narrow: Narrow) {
        val self = _state.value?.selfUserId ?: return
        var anchor: Long? = null
        do { anchor = api.markNarrowRead(narrow, self, anchor) } while (anchor != null)
    }

    suspend fun markUnread(messageIds: Collection<Long>) = api.updateFlag(messageIds, MessageFlag.READ, add = false)

    suspend fun setStarred(messageId: Long, starred: Boolean) =
        api.updateFlag(listOf(messageId), MessageFlag.STARRED, starred)

    // endregion

    // region Reactions

    private val pendingReactions = HashSet<Pair<Long, Emoji>>()

    /**
     * Adds your reaction, or takes it back. Shows at once, and undoes that if the server refuses.
     * Finishes even if the caller goes away, for example when you leave the screen right after tapping.
     */
    suspend fun toggleReaction(messageId: Long, emoji: Emoji) = withContext(confined + NonCancellable) {
        val self = _state.value?.selfUserId ?: return@withContext
        val message = _messages.value[messageId] ?: return@withContext
        if (!pendingReactions.add(messageId to emoji)) return@withContext // a double tap
        val isAdding = Reaction(emoji, self) !in message.reactions
        fun show(isAdded: Boolean) = apply(
            Event.Reaction(if (isAdded) "add" else "remove", messageId, emoji.name, emoji.code, emoji.type, self))
        show(isAdding)
        try {
            api.setReaction(messageId, emoji, isAdding)
        } catch (e: Exception) {
            // Then another of your devices got there first, and this is already how it should be.
            val isAlreadyDone = e is ZulipException && e.code in setOf("REACTION_ALREADY_EXISTS", "REACTION_DOES_NOT_EXIST")
            if (!isAlreadyDone) {
                show(!isAdding)
                throw e
            }
        } finally {
            pendingReactions -= messageId to emoji
        }
        val pick = EmojiPick(messageId, emoji.type, emoji.code)
        _emojiPicks.update { picks -> if (isAdding) (picks - pick + pick).takeLast(MAX_PICKS) else picks - pick }
    }

    /**
     * Draws standard emoji with another [dev.ondt.zulix.core.model.Emojiset], on every device of yours.
     * Shows at once, and undoes that if the server refuses.
     */
    suspend fun setEmojiset(key: String) = withContext(confined + NonCancellable) {
        val previous = _state.value?.settings?.emojiset ?: return@withContext
        if (previous == key) return@withContext
        fun show(key: String) = apply(Event.UserSettingUpdated("emojiset", JsonPrimitive(key)))
        show(key)
        try {
            api.updateSettings("emojiset" to key)
        } catch (e: Exception) {
            // Unless it changed again meanwhile, for example from another device.
            if (_state.value?.settings?.emojiset == key) show(previous)
            throw e
        }
    }

    private var emojiNames: Map<String, List<String>>? = null

    /** The emoji the picker lists as frequently used, without waiting for the names of the rest. */
    suspend fun frequentlyUsedEmoji(): List<Emoji> = withContext(confined) {
        val realm = _state.filterNotNull().first()
        frequentEmoji(reactionsToCount(realm), realm.selfUserId, _emojiPicks.value)
    }

    /** Everything you can react with. */
    suspend fun emojiSections(): List<EmojiSection> = withContext(confined) {
        val realm = _state.filterNotNull().first()
        val names = emojiNames ?: api.emojiNames(realm.emojiDataUrl).also { emojiNames = it }
        val custom = realm.customEmoji.values.filter { it.isActive }.sortedBy { it.id.toIntOrNull() ?: Int.MAX_VALUE }
            .map { Emoji(Emoji.CUSTOM, it.id, it.name) } + Emoji.zulip
        emojiSections(names, custom, frequentEmoji(reactionsToCount(realm), realm.selfUserId, _emojiPicks.value))
    }

    // endregion

    // region Emoji you use

    /** What is known about a message fetched only for its reactions. */
    private class Reacted(val conversation: Conversation, val reactions: List<Reaction>)

    /**
     * Messages with reactions from about as far back as the web app counts them,
     * which is much further than the app otherwise loads. Kept current by events.
     */
    private val reacted = HashMap<Long, Reacted>()
    private var reactedFetch: Job? = null

    /** Where the next fetch for [reacted] starts, or null once it reached far enough back. */
    private var reactedFrom: Anchor? = Anchor.Newest

    private val _emojiPicks = MutableStateFlow<List<EmojiPick>>(emptyList())

    /** Your reactions from this app, oldest first, for the app to keep between runs. */
    val emojiPicks: StateFlow<List<EmojiPick>> = _emojiPicks.asStateFlow()

    /** Brings back [emojiPicks] kept from an earlier run. Ones made since stay the newest. */
    fun restoreEmojiPicks(saved: List<EmojiPick>) =
        _emojiPicks.update { picks -> (saved - picks.toSet() + picks).takeLast(MAX_PICKS) }

    /**
     * The web app counts reactions over all the history it loads at startup: at least 9000
     * messages, then up to 25000 or 180 days back. Here only the messages with reactions
     * are fetched, in the background once the recent history is in, and only by servers
     * that can find them (Zulip 9.0 and later). Failures are retried after the next event.
     */
    private fun fetchReacted() {
        if (reactedFetch?.isActive == true || reactedFrom == null) return
        val state = _state.value ?: return
        if (state.featureLevel < HAS_REACTION_FEATURE_LEVEL) {
            reactedFrom = null
            return
        }
        reactedFetch = scope.launch(confined) {
            _recentSince.filterNotNull().first() // the lists of conversations come first
            val oldest = now() / 1000 - REACTED_HISTORY.inWholeSeconds
            try {
                while (reacted.size < MAX_REACTED) {
                    val anchor = reactedFrom ?: break
                    val result = api.reactedMessages(anchor, REACTED_BATCH_SIZE)
                    for (message in result.messages) if (message.timestamp >= oldest) {
                        // Events may have changed it since the server answered.
                        reacted.putIfAbsent(message.id,
                            Reacted(message.conversation(state.selfUserId), message.reactions.map { it.toReaction() }))
                    }
                    val first = result.messages.minByOrNull { it.id }
                    reactedFrom = if (result.foundOldest || first == null || first.timestamp < oldest) null else Anchor.At(first.id)
                }
                reactedFrom = null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Counting works with fewer, until the next try.
            }
        }
    }

    private fun reduceReacted(event: Event) {
        when (event) {
            is Event.Reaction -> {
                val known = reacted[event.messageId] ?: return
                val reaction = Reaction(Emoji(event.type, event.code, event.name), event.userId)
                val reactions = if (event.op == "remove") known.reactions - reaction
                    else if (reaction in known.reactions) known.reactions else known.reactions + reaction
                reacted[event.messageId] = Reacted(known.conversation, reactions)
            }
            is Event.UpdateMessage -> {
                val destination = event.movedTo() ?: return
                for (id in event.messageIds) reacted[id]?.let { reacted[id] = Reacted(destination, it.reactions) }
            }
            is Event.DeleteMessages -> (event.messageIds + listOfNotNull(event.messageId)).forEach(reacted::remove)
            else -> Unit
        }
    }

    /**
     * The reactions to count, by message, like the web app: none in muted channels,
     * topics or conversations, and none by people you muted. Loaded messages win,
     * because they're the most complete.
     */
    private fun reactionsToCount(realm: RealmState): Map<Long, List<Reaction>> {
        val counted = HashMap<Long, List<Reaction>>()
        for ((id, message) in reacted) if (!realm.isMuted(message.conversation)) counted[id] = message.reactions
        for (message in _messages.value.values) {
            if (realm.isMuted(message.conversation)) counted.remove(message.id) else counted[message.id] = message.reactions
        }
        return if (realm.mutedUserIds.isEmpty()) counted
        else counted.mapValues { (_, reactions) -> reactions.filterNot { it.userId in realm.mutedUserIds } }
    }

    // endregion

    private companion object {
        const val RECENT_MESSAGES = 400

        const val HAS_REACTION_FEATURE_LEVEL = 249
        const val REACTED_BATCH_SIZE = 1000
        const val MAX_REACTED = 5000
        val REACTED_HISTORY = 180.days

        /** About a year of reacting for most people. */
        const val MAX_PICKS = 1000

        /** The server takes more, but the IDs have to fit in a URL. */
        const val ID_BATCH_SIZE = 200
        const val READ_BATCH_SIZE = 500
        val READ_BATCH_DELAY = 500.milliseconds
        val TYPING_EXPIRY = 15.seconds

        /** 1s, 2s, 4s and so on, up to 30s. */
        fun backoff(failures: Int): Duration = (1 shl failures.coerceAtMost(5)).seconds.coerceAtMost(30.seconds)
    }
}
