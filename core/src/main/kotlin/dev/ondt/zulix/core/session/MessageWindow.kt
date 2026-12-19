package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.MessageFlag
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.store.Change
import dev.ondt.zulix.core.store.LIVE
import dev.ondt.zulix.core.store.NarrowKey
import dev.ondt.zulix.core.store.RowFilter
import dev.ondt.zulix.core.store.Span
import dev.ondt.zulix.core.store.Spans
import dev.ondt.zulix.core.store.isEventFed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

data class FeedState(
    /** Oldest first. */
    val messages: List<Message> = emptyList(),
    val isLoaded: Boolean = false,
    val hasOldest: Boolean = false,
    val hasNewest: Boolean = false,
    val isLoadingOlder: Boolean = false,
    val isLoadingNewer: Boolean = false,
    /** The message to open at, or null for the newest. */
    val initialAnchor: Long? = null,
    /** Set when the whole conversation was renamed or moved, for example by resolving its topic. */
    val movedTo: Conversation? = null,
    val error: Throwable? = null,
)

/**
 * A scrollable window onto the messages matching [narrow], read from the store and kept
 * current by it. It opens at [anchor] without asking the server where the store has every
 * message of the narrow around there (see [dev.ondt.zulix.core.store.MessageStore.trusted]),
 * and pages through the store the same way; only beyond that does it fetch, which the store
 * saves, and only then is there a spinner. Where the store has some messages there but
 * can't vouch for them, it shows those while it fetches. Near the edge of what the store
 * has, it fetches the next page ahead, so that paging there rarely waits.
 *
 * It covers a range of IDs, [lo] to [hi], and shows every message of the narrow there. After
 * each commit of the store that touches that range it reads it again. Events show at once,
 * through the session's [MessageCache]. Like the web app, it keeps showing a message you
 * unstarred, or that no longer mentions you or has reactions, until it's opened again.
 * Lives as long as [scope].
 */
class MessageWindow internal constructor(
    private val session: ZulipSession,
    val narrow: Narrow,
    private val anchor: Anchor,
    private val scope: CoroutineScope,
    /** What to show until the store is read: what the last window of the narrow showed. */
    initial: FeedState? = null,
    /**
     * Whether to fetch the next page from the server ahead, near the edge of what the store has.
     * Windows that only make a narrow ready don't: they stop at their opening page.
     */
    private val prefetches: Boolean = true,
) {
    private val _state = MutableStateFlow(initial ?: FeedState())
    val state: StateFlow<FeedState> = _state.asStateFlow()

    // Everything below is only touched on session.confined.
    private var lo = 0L
    private var hi = -1L

    /** What's shown, by ID. */
    private var ids: List<Long> = emptyList()
    private val pinned = HashSet<Long>()

    /** Ranges this window's own fetches showed complete since the event queue was made. */
    private var proven = Spans.EMPTY

    /** Whether one of them reached the newest message, so events keep this window current. */
    private var liveProven = false

    /** Messages events brought before the store had them, with the op that saves them. */
    private val arrived = HashMap<Long, Long>()
    private var fetch: Job? = null

    /** The next page fetched ahead, at most one at a time. */
    private var prefetch: Job? = null
    private var query: Job? = null
    private var queryAgain = false

    /** Whether [lo] to [hi] and [ids] are set, which a page shown from before doesn't do. */
    private var opened = false

    init {
        scope.launch(session.confined) {
            session.windows += this@MessageWindow
            try {
                launch { session.store.caughtUpFlow.drop(1).collect { publish() } }
                open()
                awaitCancellation()
            } finally {
                if (anchor == Anchor.FirstUnread) session.remember(narrow, _state.value)
                session.windows -= this@MessageWindow
                fetch?.cancel()
                prefetch?.cancel()
                session.cache.unpin(pinned)
                pinned.clear()
            }
        }
    }

    private val isSticky get() = narrow == Narrow.Starred || narrow == Narrow.Mentions || narrow == Narrow.Reactions

    fun retry() {
        scope.launch(session.confined) {
            if (opened) _state.update { it.copy(error = null) } else open()
        }
    }

    // region Opening

    private suspend fun open() {
        val realm = session.state.filterNotNull().first()
        session.store.awaitLoaded()
        _state.update { it.copy(error = null) }
        val position = position(realm)
        val span = position?.let { known(realm).find(it) }
        if (position != null && span != null && showAround(position, span, realm)) return
        // Not known complete there: what's saved shows meanwhile, and the server says.
        if (position != null) showSaved(position, realm)
        fetchServer(Fetch.INITIAL, position?.takeIf { it != LIVE }?.let(Anchor::At) ?: anchor, BEFORE, AFTER, includeAnchor = true)
    }

    /** Where to open: an ID, [LIVE] for the newest, or null if only the server can tell. */
    private suspend fun position(realm: RealmState): Long? = when (anchor) {
        is Anchor.At -> anchor.messageId
        Anchor.Newest -> LIVE
        Anchor.FirstUnread -> firstUnread(realm)
    }

    /**
     * The first unread message of the narrow, from the unread list register gave and events
     * keep current, as the server's first_unread would: in the narrows that list covers.
     * Starred and reactions ask the store. Where the list left out older unread messages and
     * nothing is found, only the server knows.
     */
    private suspend fun firstUnread(realm: RealmState): Long? {
        val unreads = realm.unreads
        val found = when (val narrow = narrow) {
            is Narrow.InConversation -> unreads.ids(narrow.conversation).minOrNull()

            is Narrow.InChannel ->
                unreads.byConversation
                    .filterKeys { (it as? Conversation.Topic)?.channelId == narrow.channelId }.values.flatten().minOrNull()

            Narrow.Mentions -> unreads.mentions.minOrNull()

            Narrow.CombinedFeed -> unreads.byConversation.filterKeys { !realm.isMuted(it) }.values.flatten().minOrNull()

            Narrow.Starred, Narrow.Reactions -> {
                val filter = RowFilter.of(narrow, realm.selfUserId)
                val spans = known(realm).list
                session.store.readAt {
                    spans.firstNotNullOfOrNull { ids(filter, it.first, it.last, false, 1, unreadOnly = true).firstOrNull() }
                }.first
            }
        }
        return found ?: if (realm.oldUnreadsMissing) null else LIVE
    }

    /** Where the store has every message of the narrow, or this window's fetches showed so. */
    private fun known(realm: RealmState): Spans = session.store.trusted(narrow, realm).union(proven)

    /**
     * Opens on the store's messages around [position], all of them there for [span]. Where the
     * page below [position] is short and older messages may be there, it goes on to them, as
     * paging up would: [span] ends there, so it asks the server.
     *
     * Returns false, having shown nothing, where the store has no message to show there and
     * can't tell that there's none: older messages may be there, as for a conversation older
     * than the saved history, whose messages are all below the span of all messages. A
     * conversation, which a list showed has messages, is only shown empty once the server
     * said so, whatever the store vouches for.
     */
    private suspend fun showAround(position: Long, span: Span, realm: RealmState): Boolean {
        val below = page(realm, span.first, if (position == LIVE) LIVE else position - 1, descending = true, BEFORE)
        lo = below.bound ?: span.first
        hi = if (position == LIVE) LIVE else page(realm, position, span.last, descending = false, AFTER).bound ?: span.last
        requery()
        if (ids.isEmpty() && (span.first > 0 || narrow is Narrow.InConversation)) {
            lo = 0
            hi = -1
            return false
        }
        opened = true
        publish { it.copy(isLoaded = true, initialAnchor = openingAt(position)) }
        if (below.bound == null && lo > 0 && prefetches) loadOlder() else prefetchNearEdge()
        return true
    }

    /** Shows what the store has around [position] while the server is asked. */
    private suspend fun showSaved(position: Long, realm: RealmState) {
        val below = page(realm, 0, if (position == LIVE) LIVE else position - 1, descending = true, BEFORE)
        val above = if (position == LIVE) Page.NONE else page(realm, position, LIVE, descending = false, AFTER)
        val saved = (below.ids + above.ids).sorted()
        if (saved.isEmpty()) return
        lo = saved.first()
        hi = saved.last()
        requery()
        if (ids.isNotEmpty()) {
            opened = true
            publish { it.copy(isLoaded = true, initialAnchor = openingAt(position)) }
        }
    }

    private fun openingAt(position: Long): Long? = when (anchor) {
        is Anchor.At -> anchor.messageId
        Anchor.FirstUnread -> position.takeIf { it != LIVE }
        Anchor.Newest -> null
    }

    // endregion

    // region Paging

    fun loadOlder() {
        scope.launch(session.confined) {
            val state = _state.value
            if (!opened || state.hasOldest || fetch?.isActive == true || lo <= 0) return@launch
            val realm = session.state.value ?: return@launch
            var span = known(realm).find(lo - 1)
            // The page may be on its way already.
            while (span == null && prefetch?.isActive == true) {
                _state.update { it.copy(isLoadingOlder = true, error = null) }
                prefetch?.join()
                _state.update { it.copy(isLoadingOlder = false) }
                if (!opened || fetch?.isActive == true || lo <= 0) return@launch
                span = known(session.state.value ?: return@launch).find(lo - 1)
            }
            if (span != null) {
                lo = page(realm, span.first, lo - 1, descending = true, PAGE).bound ?: span.first
                requery()
                publish()
                prefetchNearEdge()
                return@launch
            }
            _state.update { it.copy(isLoadingOlder = true, error = null) }
            fetchServer(Fetch.OLDER, Anchor.At(lo), PAGE, 0, includeAnchor = false)
        }
    }

    fun loadNewer() {
        scope.launch(session.confined) {
            val state = _state.value
            if (!opened || state.hasNewest || fetch?.isActive == true) return@launch
            val realm = session.state.value ?: return@launch
            var span = if (hi == LIVE) null else known(realm).find(hi + 1)
            while (span == null && hi != LIVE && prefetch?.isActive == true) {
                _state.update { it.copy(isLoadingNewer = true, error = null) }
                prefetch?.join()
                _state.update { it.copy(isLoadingNewer = false) }
                if (!opened || fetch?.isActive == true || hi == LIVE) return@launch
                span = known(session.state.value ?: return@launch).find(hi + 1)
            }
            if (span != null) {
                hi = page(realm, hi + 1, span.last, descending = false, PAGE).bound ?: span.last
                requery()
                publish()
                prefetchNearEdge()
                return@launch
            }
            _state.update { it.copy(isLoadingNewer = true, error = null) }
            val from = if (hi == LIVE) ids.lastOrNull() ?: lo else hi
            fetchServer(Fetch.NEWER, Anchor.At(from), 0, PAGE, includeAnchor = false)
        }
    }

    /** What [page] read: the IDs the window shows, and how far it read. */
    private class Page(
        val ids: List<Long>,
        /** The last ID read, or null if it read all there was. */
        val bound: Long?,
    ) {
        companion object {
            val NONE = Page(emptyList(), null)
        }
    }

    /**
     * Reads from the store up to [wanted] IDs the window shows, from [from] to [to], the
     * newest first if [descending]. The combined feed leaves out what's muted, so it reads on,
     * a batch at a time, until it has enough or there's no more.
     */
    private suspend fun page(realm: RealmState, from: Long, to: Long, descending: Boolean, wanted: Int): Page {
        if (from > to) return Page.NONE
        val filter = RowFilter.of(narrow, realm.selfUserId)
        if (narrow != Narrow.CombinedFeed) {
            val found = session.store.readAt { ids(filter, from, to, descending, wanted) }.first
            return Page(found, found.lastOrNull()?.takeIf { found.size >= wanted })
        }
        val shown = ArrayList<Long>()
        var first = from
        var last = to
        while (first <= last) {
            // One op per batch, so that writes go on in between.
            val (batch, muted) = session.store.readAt {
                val batch = ids(filter, first, last, descending, COMBINED_BATCH)
                batch to get(batch).filter { realm.isMuted(it.conversation) }.mapTo(HashSet()) { it.id }
            }.first
            for (id in batch) {
                if (id in muted) continue
                shown += id
                if (shown.size >= wanted) return Page(shown, id)
            }
            if (batch.size < COMBINED_BATCH) break
            if (descending) last = batch.last() - 1 else first = batch.last() + 1
        }
        return Page(shown, null)
    }

    /**
     * Fetches the next page from the server ahead, where the window is within [PREFETCH_MARGIN]
     * messages of the edge of what's known, so that paging there rarely waits: older first,
     * then newer. What comes is saved and known, but shows only once the window pages there.
     */
    private fun prefetchNearEdge() {
        if (!prefetches || !opened || prefetch?.isActive == true || fetch?.isActive == true) return
        prefetch = scope.launch(session.confined) {
            val self = coroutineContext.job
            try {
                val realm = session.state.value ?: return@launch
                val known = known(realm)
                val oldest = (known.find(lo) ?: known.find(lo - 1))?.first ?: lo
                val newest = if (hi == LIVE) LIVE else (known.find(hi) ?: known.find(hi + 1))?.last ?: hi
                val at = when {
                    oldest > 0 && page(realm, oldest, lo - 1, descending = true, PREFETCH_MARGIN).bound == null -> oldest
                    newest != LIVE && page(realm, hi + 1, newest, descending = false, PREFETCH_MARGIN).bound == null -> newest
                    else -> return@launch
                }
                // Once from each place: whatever came, paging there goes on from the store or asks.
                if (!prefetched.add(at)) return@launch
                if (at == oldest) prefetchFrom(Anchor.At(at), PAGE, 0, realm) else prefetchFrom(Anchor.At(at), 0, PAGE, realm)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Paging there asks again, and shows what went wrong.
                return@launch
            }
            // The window may still be near the other edge.
            if (prefetch == self) prefetch = null
            prefetchNearEdge()
        }
    }

    /** Where pages were fetched ahead from, so none is fetched twice. */
    private val prefetched = HashSet<Long>()

    private suspend fun prefetchFrom(at: Anchor, before: Int, after: Int, realm: RealmState) {
        val live = isEventFed(narrow) { realm.channels.containsKey(it) }
        val fetched = session.store.fetchNarrow(session.api, narrow, at, before, after, includeAnchor = false, realm.selfUserId, live)
        val span = fetched.proven ?: throw IllegalStateException("Nothing proven")
        proven = proven.add(span)
        if (span.isLive) liveProven = true
    }

    private enum class Fetch { INITIAL, OLDER, NEWER }

    private fun fetchServer(kind: Fetch, at: Anchor, before: Int, after: Int, includeAnchor: Boolean) {
        fetch = scope.launch(session.confined) {
            val self = coroutineContext.job
            // A screen waits for it only with nothing to show meanwhile. A ready window has no screen.
            val task = Task.LoadingFeed(narrow).takeIf { kind == Fetch.INITIAL && !opened && prefetches }
            task?.let(session.tasks::show)
            try {
                val realm = session.state.filterNotNull().first()
                val live = isEventFed(narrow) { realm.channels.containsKey(it) }
                val fetched = session.store.fetchNarrow(session.api, narrow, at, before, after, includeAnchor, realm.selfUserId, live)
                val result = fetched.result
                val returned = result.messages.map { it.id }
                val span = fetched.proven
                    ?: if (returned.isNotEmpty()) Span(returned.min(), returned.max()) else null
                if (fetched.proven != null) {
                    proven = proven.add(fetched.proven)
                    if (fetched.proven.isLive) liveProven = true
                }
                when (kind) {
                    Fetch.INITIAL -> if (span != null) {
                        lo = span.first
                        hi = span.last
                    }

                    Fetch.OLDER -> lo = span?.first ?: if (result.foundOldest) 0 else lo

                    Fetch.NEWER -> hi = span?.last ?: hi
                }
                requery()
                opened = true
                publish {
                    it.copy(
                        isLoaded = true,
                        isLoadingOlder = false,
                        isLoadingNewer = false,
                        initialAnchor = if (kind == Fetch.INITIAL) openingAfterFetch(returned) else it.initialAnchor,
                    )
                }
                if (fetch == self) fetch = null
                prefetchNearEdge()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(error = e, isLoadingOlder = false, isLoadingNewer = false) }
            } finally {
                task?.let(session.tasks::end)
            }
        }
    }

    private fun openingAfterFetch(returned: List<Long>): Long? = when (anchor) {
        is Anchor.At -> anchor.messageId
        Anchor.FirstUnread -> returned.firstOrNull { session.cache[it]?.isRead == false }
        Anchor.Newest -> null
    }

    // endregion

    // region Keeping current

    /**
     * Reads again what the store has in the range shown. A message that an event brought,
     * which the store doesn't have yet, stays.
     */
    private suspend fun requery() {
        val realm = session.state.value ?: return
        if (hi < lo) {
            ids = emptyList()
            return
        }
        val (found, seq) = session.store.readAt { ids(RowFilter.of(narrow, realm.selfUserId), lo, hi, false, Int.MAX_VALUE) }
        session.loadIntoCache(found)
        arrived.values.removeAll { it <= seq }
        val shown = found.filter { id -> session.cache[id]?.let { realm.shows(it, narrow) } == true }.toHashSet()
        if (isSticky) ids.filterTo(shown) { it in session.cache && it in lo..hi }
        shown += arrived.keys
        ids = shown.sorted()
    }

    /** Reads again soon, once for any number of calls meanwhile. */
    private fun requeryLater() {
        if (query?.isActive == true) {
            queryAgain = true
            return
        }
        query = scope.launch(session.confined) {
            do {
                queryAgain = false
                requery()
                publish()
            } while (queryAgain)
        }
    }

    /** After the session applied [event], which the store applies in op [seq]. */
    internal fun onEvent(event: Event, seq: Long) {
        if (!opened) return
        when (event) {
            is Event.NewMessage -> {
                val message = session.cache[event.message.id] ?: return
                if (hi != LIVE || session.state.value?.shows(message, narrow) != true) return
                arrived[message.id] = seq
                if (message.id !in ids) ids = (ids + message.id).sorted()
                publish()
            }

            is Event.UpdateMessage -> {
                movedIn(event)
                movedAway(event)
                publish()
            }

            is Event.Submessage -> publish()

            is Event.DeleteMessages, is Event.Reaction, is Event.UpdateFlags -> {
                publish()
                val joining = when (event) {
                    is Event.Reaction -> if (narrow == Narrow.Reactions && event.op == "add") listOf(event.messageId) else emptyList()

                    is Event.UpdateFlags ->
                        if (narrow == Narrow.Starred && event.flag == MessageFlag.STARRED &&
                            event.op == "add"
                        ) {
                            event.messages
                        } else {
                            emptyList()
                        }

                    else -> emptyList()
                }
                // One the store doesn't have is fetched; the store tells about the rest.
                for (id in joining) if (id in lo..hi && id !in session.cache) session.lookUp(narrow, id)
            }

            else -> Unit
        }
    }

    /**
     * Messages moved into the narrow may be ones the store lacks, so this window's fetches no
     * longer show it has every message there: only the store's spans do, which it keeps right.
     */
    private fun movedIn(event: Event.UpdateMessage) {
        val to = event.movedTo() ?: return
        val into = when (val narrow = narrow) {
            is Narrow.InConversation -> narrow.conversation == to
            is Narrow.InChannel -> narrow.channelId == to.channelId
            Narrow.CombinedFeed -> true
            else -> false
        }
        if (into) proven = proven.removeIds(event.messageIds)
    }

    /** A conversation whose messages all moved, for example by resolving its topic, tells where to. */
    private fun movedAway(event: Event.UpdateMessage) {
        val conversation = (narrow as? Narrow.InConversation)?.conversation ?: return
        val destination = event.movedTo() ?: return
        val source = event.channelId?.let { Conversation.Topic(it, event.origTopic.orEmpty()) }
        if (source != conversation || destination == conversation) return
        val moved = event.messageIds.toSet()
        if (ids.isNotEmpty() && ids.all { it in moved }) {
            ids = emptyList()
            _state.update { it.copy(movedTo = destination, messages = emptyList()) }
        }
    }

    /** After the store committed [change]. */
    internal fun onChange(change: Change) {
        if (!opened) return
        val touched = change.inserted.keys.any { it in lo..hi } || change.updated.any { it in lo..hi } ||
            change.deleted.any { it in lo..hi } || change.moved.isNotEmpty() ||
            change.spans.any { it == NarrowKey.ALL || it == NarrowKey.of(narrow) }
        if (touched) requeryLater()
    }

    /**
     * The session has a new event queue: what this window's fetches showed is only known up to
     * then. One that reaches the newest message asks the server what's new, as it can't tell
     * whether the store will have it until its catch-up is done.
     */
    internal fun restart() {
        prefetch?.cancel()
        prefetched.clear()
        proven = Spans.EMPTY
        liveProven = false
        arrived.clear()
        if (!opened) {
            fetch?.cancel()
            scope.launch(session.confined) { open() }
            return
        }
        if (hi == LIVE && fetch?.isActive != true) {
            val newest = ids.lastOrNull()
            if (newest == null) {
                fetchServer(Fetch.INITIAL, Anchor.Newest, BEFORE, 0, includeAnchor = true)
            } else {
                fetchServer(Fetch.NEWER, Anchor.At(newest), 0, PAGE, includeAnchor = false)
            }
        }
        publish()
    }

    /** The cache read messages shown again. */
    internal fun republish() {
        if (opened) publish()
    }

    // endregion

    private fun publish(change: (FeedState) -> FeedState = { it }) {
        val realm = session.state.value
        val messages = ids.mapNotNull { session.cache[it] }.filter { isSticky || narrow.contains(it) }
        ids = messages.map { it.id }
        val now = ids.toHashSet()
        session.cache.pin(now - pinned)
        session.cache.unpin(pinned - now)
        pinned.clear()
        pinned += now
        val hasNewest = hi == LIVE && (
            liveProven ||
                (session.store.isCaughtUp && realm != null && session.store.trusted(narrow, realm).find(LIVE) != null)
            )
        _state.update { change(it).copy(messages = messages, hasOldest = lo <= 0 && hi >= lo, hasNewest = hasNewest) }
    }

    private companion object {
        const val BEFORE = 50
        const val AFTER = 100
        const val PAGE = 100

        /** How near the edge of what's known the next page is fetched ahead. */
        const val PREFETCH_MARGIN = 50

        /** How many rows the combined feed reads at a time, muted ones included. */
        const val COMBINED_BATCH = 200
    }
}
