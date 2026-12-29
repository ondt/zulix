package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.MessageFlag
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.store.Change
import dev.ondt.zulix.core.store.LIVE
import dev.ondt.zulix.core.store.MessageFlags
import dev.ondt.zulix.core.store.MessageStore.NarrowFetch
import dev.ondt.zulix.core.store.NarrowKey
import dev.ondt.zulix.core.store.RowFilter
import dev.ondt.zulix.core.store.Span
import dev.ondt.zulix.core.store.Spans
import dev.ondt.zulix.core.store.StoreException
import dev.ondt.zulix.core.store.isEventFed
import dev.ondt.zulix.core.store.opening
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

data class FeedState(
    /** Oldest first. */
    val messages: List<Message> = emptyList(),
    /**
     * The topic of the newest of [messages], as its name is written now. Conversations
     * compare without case, so only this tells that a topic's name changed in case.
     */
    val newestTopic: String? = null,
    val isLoaded: Boolean = false,
    val hasOldest: Boolean = false,
    val hasNewest: Boolean = false,
    /**
     * Whether [messages] reached the newest one when the server was last asked. Unlike with [hasNewest], more may have
     * come since: no events tell of a channel you aren't subscribed to.
     */
    val foundNewest: Boolean = false,
    val isLoadingOlder: Boolean = false,
    val isLoadingNewer: Boolean = false,
    /**
     * Whether the server is asked, quietly, about what's older than what shows: the saved
     * messages shown at the top may lack some, and older ones come above them. A line says so,
     * not a spinner.
     */
    val isCheckingOlder: Boolean = false,
    /** The message to open at, or null for the newest. */
    val initialAnchor: Long? = null,
    /**
     * Set when the whole conversation was renamed or moved, for example by resolving its topic. [messages] stay as they
     * were then, with new ones after them, to show until the screen has the new place.
     */
    val movedTo: Conversation? = null,
    val error: Throwable? = null,
    /** Whether [error] is about messages newer than what shows, not older ones. */
    val isErrorNewer: Boolean = false,
    /** Whether there are older ones than the oldest that the organization's plan doesn't show. Only with [hasOldest]. */
    val isHistoryLimited: Boolean = false,
    /** Whether there are messages, but all of those found so far are left out because you muted them. Only without [messages]. */
    val hidesMuted: Boolean = false,
    /** Where the words searched for are in the topics of [messages], by message. */
    val topicMatches: Map<Long, List<IntRange>> = emptyMap(),
) {
    /** Whether there surely are no messages. */
    val isKnownEmpty get() = messages.isEmpty() && isLoaded && hasOldest && hasNewest && !isCheckingOlder
}

/**
 * A scrollable window onto the messages matching [narrow], read from the store and kept
 * current by it. It opens at [anchor] without asking the server where the store has every
 * message of the narrow around there (see [dev.ondt.zulix.core.store.MessageStore.trusted]),
 * and pages through the store the same way; only beyond that does it fetch, which the store
 * saves. Where the store vouches for the newest end, what it has below shows too while the
 * server checks it quietly ([FeedState.isCheckingOlder]); elsewhere the server says first,
 * with a spinner, so that what shows is never replaced by another set: once shown, messages
 * only come above and below (see [dev.ondt.zulix.core.store.opening]). Near the edge of what
 * the store has, it fetches the next page ahead, so that paging there rarely waits.
 *
 * It covers a range of IDs, [lo] to [hi], and shows every message of the narrow there. After
 * each commit of the store that touches that range it reads it again. Events show at once,
 * through the session's [MessageCache]. Like the web app, it keeps showing a message you
 * unstarred, or that no longer mentions you or has reactions, until it's opened again.
 * Lives as long as [scope].
 */
class MessageWindow internal constructor(
    private val session: ZulipSession,
    override val narrow: Narrow,
    private val anchor: Anchor.Opening,
    private val scope: CoroutineScope,
    /** What to show until the store is read: what the last window of the narrow showed. */
    initial: FeedState? = null,
    /**
     * Whether to fetch the next page from the server ahead, near the edge of what the store has.
     * Windows that only make a narrow ready don't: they stop at their opening page.
     */
    private val prefetches: Boolean = true,
    /** For a window opened ahead of its screen: returns once the screen shows, and the server isn't asked anything before. */
    private val awaitShown: (suspend () -> Unit)? = null,
) : FeedWindow {
    private val _state = MutableStateFlow(initial ?: FeedState())
    override val state: StateFlow<FeedState> = _state.asStateFlow()

    // Everything below is only touched on session.confined.
    private var lo = 0L
    private var hi = -1L

    /** As of [FeedState.hidesMuted]. */
    private var hidesMuted = false

    /** What's shown, by ID. */
    private var ids: List<Long> = emptyList()
    private val pinned = HashSet<Long>()

    /** Ranges this window's own fetches showed complete since the event queue was made. */
    private var proven = Spans.EMPTY

    /** Whether one of them reached the newest message, so events keep this window current. */
    private var liveProven = false

    /** As of [FeedState.foundNewest]. */
    private var foundNewest = false

    /** Messages events brought before the store had them, with the op that saves them. */
    private val arrived = HashMap<Long, Long>()
    private var fetch: Job? = null

    /** The next page fetched ahead, at most one at a time. */
    private var prefetch: Job? = null
    private var query: Job? = null
    private var queryAgain = false

    /** The quiet check of what's older, at most one at a time. */
    private var check: Job? = null

    /**
     * While messages show below what the store vouches for: where that starts. What's below
     * it is checked, and only then known complete.
     */
    private var uncheckedBelow: Long? = null

    /** Whether this window asked the server anything, for pacing what makes windows ready. */
    internal var asked = false
        private set

    /** Whether [lo] to [hi] and [ids] are set, which a page shown from before doesn't do. */
    private var opened = false
    private var openJob: Job? = null

    /**
     * Whether it opened on what an earlier run saved, before this one heard from the server, and
     * hasn't gone on from there yet: [settle] does that. Until then it asks the server only for
     * older messages the store has none of.
     */
    private var isSaved = false

    /** With [isSaved], the newest message shown when the new event queue was made: what came after it is to be fetched. */
    private var savedNewest: Long? = null

    /**
     * Whether what shows ends with the newest message as of the last time the app was connected.
     * Until the server says what came since, that counts as the newest.
     */
    private var isAtSavedEnd = false

    init {
        scope.launch(session.confined) {
            session.windows += this@MessageWindow
            try {
                launch {
                    session.storeCurrent.drop(1).collect {
                        if (it) settle()
                        publish()
                    }
                }
                launch { followMuting() }
                startOpening()
                awaitCancellation()
            } finally {
                if (anchor == Anchor.FirstUnread) session.remember(narrow, _state.value)
                session.windows -= this@MessageWindow
                openJob?.cancel()
                fetch?.cancel()
                prefetch?.cancel()
                check?.cancel()
                reconnecting?.cancel()
                session.cache.unpin(pinned)
                pinned.clear()
            }
        }
    }

    /** Reads again once you mute or unmute something, as that changes what [RealmState.leavesOut] says. */
    private suspend fun followMuting() =
        session.state.filterNotNull().distinctUntilChanged { old, new -> new.mutesAs(old) }.drop(1).collect {
            if (opened) requeryLater()
        }

    private val isSticky get() = narrow == Narrow.Starred || narrow == Narrow.Mentions || narrow == Narrow.Reactions

    override fun retry() {
        scope.launch(session.confined) {
            if (hasMoved) return@launch
            if (opened) _state.update { it.copy(error = null) } else startOpening()
        }
    }

    // region Opening

    /** Opens, once: an opening still under way starts over. */
    private fun startOpening() {
        openJob?.cancel()
        openJob = scope.launch(session.confined) { open() }
    }

    /**
     * Opens at once from the store where it vouches for the messages around where to open,
     * which for the newest means that events keep the newest end current (see
     * [dev.ondt.zulix.core.store.opening]). Elsewhere the server says first, with the loading
     * screen meanwhile, so that what shows is never replaced by another set of messages: from
     * then on, messages only come above and below. Only if the server can't be reached do saved
     * messages show that the store can't vouch for.
     *
     * While the whole app shows what an earlier run saved ([ZulipSession.showsSaved]), whatever
     * is saved of the narrow shows at once. Once the server answered, what's new comes below it
     * and what was missing comes in among it ([settle]).
     */
    private suspend fun open() {
        isSaved = false
        session.state.filterNotNull().first()
        // Spans that reach the newest message are only as current as the events, and those an
        // earlier run's queue held come with this run's first answer, which is usually a moment
        // away. Offline, the server is asked after that, and what's saved shows if it can't be.
        if (!session.isStoreCurrent && !session.showsSaved) withTimeoutOrNull(CURRENT_WAIT) { session.storeCurrent.first { it } }
        val realm = session.state.filterNotNull().first()
        session.store.awaitLoaded()
        _state.update { it.copy(error = null) }
        val position = position(realm)
        if (session.showsSaved) {
            val at = position ?: LIVE
            isSaved = true
            if (showAround(at, realm) || showUnproven(at, realm)) {
                isAtSavedEnd = hi == LIVE
                savedNewest = ids.lastOrNull()
                publish()
                // The store may have become current while this read it.
                if (session.isStoreCurrent) settle()
                return
            }
            isSaved = false
        }
        if (position != null && showAround(position, realm)) return
        fallback = position
        val at = when (position) {
            null -> anchor
            LIVE -> if (opensAtNewest) Anchor.Newest else anchor
            else -> Anchor.At(position)
        }
        fetchServer(Fetch.INITIAL, at, BEFORE, AFTER, includeAnchor = true)
    }

    /** The web app opens these at the newest message, read or not (filter.ts allow_use_first_unread_when_narrowing). */
    private val opensAtNewest get() = narrow == Narrow.Starred || narrow == Narrow.Reactions || narrow is Narrow.SentBy

    /** Where the window opens, while the server is asked about it, for showing what's saved if it can't be reached. */
    private var fallback: Long? = null

    /** Where to open: an ID, [LIVE] for the newest, or null if only the server can tell. */
    private suspend fun position(realm: RealmState): Long? = when (anchor) {
        is Anchor.At -> anchor.messageId
        Anchor.Newest -> LIVE
        Anchor.FirstUnread -> firstUnread(realm)
    }

    /**
     * The first unread message of the narrow, from the unread list register gave and events
     * keep current, as the server's first_unread would: in the narrows that list covers.
     * Where the list left out older unread messages and
     * nothing is found, only the server knows.
     */
    private fun firstUnread(realm: RealmState): Long? {
        if (opensAtNewest) return LIVE
        val unreads = realm.unreads
        val found = when (val narrow = narrow) {
            is Narrow.InConversation -> unreads.ids(narrow.conversation).minOrNull()

            is Narrow.InChannel -> realm.firstUnreadIn(narrow)

            Narrow.Mentions -> unreads.mentions.minOrNull()

            Narrow.CombinedFeed -> unreads.byConversation.filterKeys { !realm.isMuted(it) }.values.flatten().minOrNull()

            Narrow.AllDirect ->
                unreads.byConversation.filterKeys { it is Conversation.Direct && !realm.isMuted(it) }.values.flatten().minOrNull()

            Narrow.Starred, Narrow.Reactions, is Narrow.SentBy, is Narrow.Search -> null
        }
        return found ?: if (realm.oldUnreadsMissing) null else LIVE
    }

    /** Where the store has every message of the narrow, or this window's fetches showed so. */
    private fun known(realm: RealmState): Spans = session.store.trusted(narrow, realm).union(proven)

    /**
     * Opens on the store's messages around [position], where [dev.ondt.zulix.core.store.opening]
     * says it may. Where the page below [position] reaches below what the store vouches for, or
     * is short and older messages may be there, the server is asked quietly, as paging up would.
     *
     * Returns false, having shown nothing, where it may not, or where the store has no message
     * to show there and can't tell that there's none: older messages may be there, as for a
     * conversation older than the saved history, whose messages are all below the span of all
     * messages. A conversation, which a list showed has messages, is only shown empty once the
     * server said so, whatever the store vouches for.
     */
    private suspend fun showAround(position: Long, realm: RealmState): Boolean {
        // While the app shows what's saved, a span that reached the newest message last time will do.
        val isCurrent = session.isStoreCurrent || isSaved
        val plan = opening(position, known(realm), session.store.plausible(narrow).union(proven), isCurrent) ?: return false
        val span = plan.trusted
        val below = page(realm, plan.from, if (position == LIVE) LIVE else position - 1, descending = true, BEFORE)
        lo = below.bound ?: plan.from
        hi = if (position == LIVE) LIVE else page(realm, position, span.last, descending = false, AFTER).bound ?: span.last
        requery()
        if (ids.isEmpty() && (plan.from > 0 || narrow is Narrow.InConversation)) {
            lo = 0
            hi = -1
            return false
        }
        opened = true
        // A window that only makes the narrow ready checks only what it shows.
        val checks = lo < span.first || (below.bound == null && lo > 0 && prefetches)
        if (checks) uncheckedBelow = span.first
        publish { it.copy(isLoaded = true, initialAnchor = openingAt(position), isCheckingOlder = checks && !isSaved) }
        if (checks) checkOlder() else prefetchNearEdge()
        if (prefetches && !isSaved && session.isRecheckDue(narrow)) recheck(position)
        return true
    }

    /** Asks the server quietly about the opening page, for what no event told. The store has it come in among the rest. */
    private fun recheck(position: Long) {
        scope.launch(session.confined) {
            awaitShown?.invoke()
            val realm = session.state.value ?: return@launch
            val at = if (position == LIVE) Anchor.Newest else Anchor.At(position)
            try {
                session.store.fetchNarrow(session.api, narrow, at, BEFORE, AFTER, includeAnchor = true, realm)
            } catch (_: IOException) {
                // After the next daily download again.
            } catch (_: ZulipException) {
                // The same.
            }
        }
    }

    /**
     * Shows whatever the store has around [position], for as long as the app shows what's saved:
     * some of it may be missing, so all of it is checked once the server answers. Returns false
     * if the store has nothing, or not the message to open at: opening at another one would leave
     * the window there for good, so the server is asked first.
     */
    private suspend fun showUnproven(position: Long, realm: RealmState): Boolean {
        val above = if (position == LIVE) Page.NONE else page(realm, position, LIVE, descending = false, AFTER)
        if (position != LIVE && above.ids.firstOrNull() != position) return false
        val below = page(realm, 0, if (position == LIVE) LIVE else position - 1, descending = true, BEFORE)
        lo = below.ids.lastOrNull() ?: above.ids.firstOrNull() ?: return false
        hi = above.bound ?: LIVE
        requery()
        if (ids.isEmpty()) {
            lo = 0
            hi = -1
            return false
        }
        opened = true
        uncheckedBelow = ids.last() + 1
        publish { it.copy(isLoaded = true, initialAnchor = openingAt(position)) }
        return true
    }

    /**
     * The store became current, so a window that opened on what's saved goes on from there: it
     * asks for what came after, unless the store has that from the events of the last run's
     * queue, and has the server check what the store can't vouch for.
     */
    private fun settle() {
        if (!isSaved || !opened) return
        isSaved = false
        val realm = session.state.value ?: return
        val known = known(realm)
        val newest = savedNewest
        if (newest != null) {
            val span = known.find(newest)
            val unchecked = uncheckedBelow
            when {
                span == null -> uncheckedBelow = newest + 1
                span.first > lo -> uncheckedBelow = span.first
                unchecked != null && unchecked > span.first -> uncheckedBelow = null
            }
        }
        if (hi == LIVE) {
            when {
                reachesNewest(known, newest ?: 0) -> {
                    isAtSavedEnd = false
                    savedNewest = null
                }

                newest == null -> fetchServer(Fetch.INITIAL, Anchor.Newest, BEFORE, 0, includeAnchor = true)

                else -> fetchServer(Fetch.NEWER, Anchor.At(newest), 0, PAGE, includeAnchor = false)
            }
        }
        checkOlder()
        requeryLater()
        prefetchNearEdge()
    }

    /** Whether the store has everything after [id], with events keeping it so. */
    private fun reachesNewest(known: Spans, id: Long) = session.isStoreCurrent && known.find(LIVE)?.let { it.first <= id + 1 } == true

    /** Shows what the store has around [position], when the server can't be reached. */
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

    override fun loadOlder(): Job = scope.launch(session.confined) {
        val state = _state.value
        val wasSaved = isSaved
        if (!opened || fetch?.isActive == true || check?.isActive == true) return@launch
        if (uncheckedBelow != null && !isSaved) return@launch checkOlder()
        if (state.hasOldest || lo <= 0) return@launch
        val realm = session.state.value ?: return@launch
        var span = known(realm).find(lo - 1)
        // The page may be on its way already.
        while (span == null && prefetch?.isActive == true) {
            _state.update { it.copy(isLoadingOlder = true, error = null) }
            prefetch?.join()
            val now = session.state.value
            if (!opened || fetch?.isActive == true || lo <= 0 || now == null) {
                _state.update { it.copy(isLoadingOlder = fetch?.isActive == true && it.isLoadingOlder) }
                return@launch
            }
            // The line about it goes only as the messages come, or the feed would move twice.
            span = known(now).find(lo - 1)
        }
        if (span != null) {
            val found = page(realm, span.first, lo - 1, descending = true, PAGE)
            // It settled meanwhile, so what's known may be less than it was.
            if (wasSaved && !isSaved) {
                _state.update { it.copy(isLoadingOlder = false) }
                return@launch loadOlder().join()
            }
            lo = found.bound ?: span.first
            requery()
            // Without a new message, nothing in the feed changes that would make it ask again.
            val goesOn = goesOnWhileEmpty() || (wasCut && found.ids.isEmpty() && lo > 0)
            publish { it.copy(isLoadingOlder = goesOn, error = null) }
            if (goesOn) loadOlder() else prefetchNearEdge()
            return@launch
        }
        if (isSaved) {
            val found = page(realm, 0, lo - 1, descending = true, PAGE)
            if (!isSaved) {
                _state.update { it.copy(isLoadingOlder = false) }
                return@launch loadOlder().join()
            }
            if (found.ids.isNotEmpty()) {
                if (uncheckedBelow == null) uncheckedBelow = lo
                lo = found.ids.last()
                requery()
                publish { it.copy(isLoadingOlder = false, error = null) }
                return@launch
            }
        }
        _state.update { it.copy(isLoadingOlder = true, error = null) }
        fetchServer(Fetch.OLDER, Anchor.At(lo), if (ids.isEmpty() && !wasCut) EMPTY_PAGE else PAGE, 0, includeAnchor = false)
    }

    /** Whether nothing would show with nothing to go on from: going on to older ones needs a page that ends with the newest. */
    private fun NarrowFetch.showsNothing(): Boolean {
        val span = proven ?: return result.messages.isEmpty()
        return !span.isLive && result.messages.none { it.id in span }
    }

    /**
     * Whether older messages load without being asked for, as everything found so far is muted or was moved away: a feed with
     * nothing in it can't be scrolled to its edge.
     */
    private fun goesOnWhileEmpty() = ids.isEmpty() && lo > 0 && hi >= lo && (wasCut || session.state.value?.leavesAnyOut(narrow) == true)

    /** As of the last fetch: [dev.ondt.zulix.core.store.MessageStore.NarrowFetch.isCut]. */
    private var wasCut = false

    override fun loadNewer(): Job = scope.launch(session.confined) {
        val state = _state.value
        if (!opened || state.hasNewest || fetch?.isActive == true) return@launch
        // Screens call this whenever they're near the newest message, and would never stop asking.
        if (foundNewest && !isEventFed() && !(state.error != null && state.isErrorNewer)) return@launch
        val wasSaved = isSaved
        val realm = session.state.value ?: return@launch
        var span = if (hi == LIVE) null else known(realm).find(hi + 1)
        while (span == null && hi != LIVE && prefetch?.isActive == true) {
            _state.update { it.copy(isLoadingNewer = true, error = null) }
            prefetch?.join()
            val now = session.state.value
            if (!opened || fetch?.isActive == true || hi == LIVE || now == null) {
                _state.update { it.copy(isLoadingNewer = fetch?.isActive == true && it.isLoadingNewer) }
                return@launch
            }
            span = known(now).find(hi + 1)
        }
        if (span == null && isSaved && hi != LIVE) {
            // Only what's saved: what lies between is checked once the server answers.
            val found = page(realm, hi + 1, LIVE, descending = false, PAGE)
            if (!isSaved) { // it settled meanwhile
                _state.update { it.copy(isLoadingNewer = false) }
                return@launch loadNewer().join()
            }
            savedNewest = found.ids.lastOrNull() ?: ids.lastOrNull()
            uncheckedBelow = (savedNewest ?: lo) + 1
            hi = found.bound ?: LIVE
            isAtSavedEnd = hi == LIVE
            requery()
            publish { it.copy(isLoadingNewer = false, error = null) }
            return@launch
        }
        if (span != null) {
            val found = page(realm, hi + 1, span.last, descending = false, PAGE)
            if (wasSaved && !isSaved) {
                _state.update { it.copy(isLoadingNewer = false) }
                return@launch loadNewer().join()
            }
            hi = found.bound ?: span.last
            if (isSaved) {
                isAtSavedEnd = hi == LIVE
                savedNewest = found.ids.lastOrNull() ?: ids.lastOrNull()
            }
            requery()
            publish { it.copy(isLoadingNewer = false, error = null) }
            prefetchNearEdge()
            return@launch
        }
        _state.update { it.copy(isLoadingNewer = true, error = null) }
        val from = if (hi == LIVE) savedNewest ?: ids.lastOrNull() ?: lo else hi
        fetchServer(Fetch.NEWER, Anchor.At(from), 0, PAGE, includeAnchor = false)
    }

    override fun loadUpdates(): Job = scope.launch(session.confined) {
        if (!opened || isSaved || fetch?.isActive == true) return@launch
        _state.update { it.copy(isLoadingNewer = true, error = null) }
        val newest = ids.lastOrNull() ?: return@launch fetchServer(Fetch.INITIAL, Anchor.Newest, BEFORE, 0, includeAnchor = true)
        fetchServer(Fetch.NEWER, Anchor.At(newest), PAGE, PAGE, includeAnchor = true)
    }

    /** Whether events tell of new messages here, which they don't in a channel you aren't subscribed to. */
    private fun isEventFed(): Boolean = session.state.value?.let { isEventFed(narrow, it.channels::containsKey) } != false

    /**
     * Asks the server quietly about what's below [uncheckedBelow], a page at a time, until what
     * it said reaches the oldest message shown: the messages shown there were only the store's,
     * and it may lack some, which then come in among them. Then it shows the page below too.
     * Where it fails, it stops, and paging up tries again.
     */
    private fun checkOlder() {
        if (isSaved || check?.isActive == true) return
        val from = uncheckedBelow ?: return
        _state.update { it.copy(isCheckingOlder = true, error = null) }
        asked = true
        check = scope.launch(session.confined) {
            val self = coroutineContext.job
            try {
                awaitShown?.invoke()
                var at = from
                while (true) {
                    val realm = session.state.filterNotNull().first()
                    val shown = ids.count { it < at }
                    val fetched = session.store.fetchNarrow(
                        session.api,
                        narrow,
                        Anchor.At(at),
                        shown + PAGE,
                        0,
                        includeAnchor = false,
                        realm,
                    )
                    wasCut = fetched.isCut
                    val span = fetched.proven ?: if (fetched.result.foundOldest) Span(0, at - 1) else break
                    proven = proven.add(span)
                    // An answer that gets no further: what's shown stays, and paging up asks again.
                    if (span.first >= at) break
                    if (span.first <= lo || fetched.result.foundOldest) {
                        lo = minOf(lo, span.first)
                        break
                    }
                    at = span.first
                }
                uncheckedBelow = null
                retriedInShortTrouble = false
                requery()
                val goesOn = goesOnWhileEmpty()
                publish { it.copy(isCheckingOlder = false, isLoadingOlder = goesOn) }
                if (check == self) check = null
                if (goesOn) loadOlder() else prefetchNearEdge()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(isCheckingOlder = false, error = e, isErrorNewer = false) }
                goOnWhenBack(Fetch.OLDER, e)
            }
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
     * newest first if [descending]. A feed that leaves out what's muted reads on,
     * a batch at a time, until it has enough or there's no more.
     */
    private suspend fun page(realm: RealmState, from: Long, to: Long, descending: Boolean, wanted: Int): Page {
        if (from > to) return Page.NONE
        val filter = RowFilter.of(narrow, realm.selfUserId)
        if (!realm.leavesAnyOut(narrow)) {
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
                batch to get(batch).filter {
                    realm.leavesOut(it.conversation, narrow, it.flags and MessageFlags.MENTIONS != 0)
                }.mapTo(HashSet()) { it.id }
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
        if (!prefetches || !opened || isSaved || prefetch?.isActive == true || fetch?.isActive == true || check?.isActive == true) return
        prefetch = scope.launch(session.confined) {
            val self = coroutineContext.job
            try {
                awaitShown?.invoke()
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
        asked = true
        val fetched = session.store.fetchNarrow(session.api, narrow, at, before, after, includeAnchor = false, realm)
        val span = fetched.proven ?: throw IllegalStateException("Nothing proven")
        proven = proven.add(span)
        if (span.isLive) liveProven = true
    }

    private enum class Fetch { INITIAL, OLDER, NEWER }

    private fun fetchServer(kind: Fetch, at: Anchor, before: Int, after: Int, includeAnchor: Boolean) {
        asked = true
        fetch = scope.launch(session.confined) {
            val self = coroutineContext.job
            awaitShown?.invoke()
            // A screen waits for it only with nothing to show meanwhile. A ready window has no screen.
            val task = Task.LoadingFeed(narrow).takeIf { kind == Fetch.INITIAL && !opened && prefetches }
            task?.let(session.tasks::show)
            try {
                var fetched: NarrowFetch
                var tries = 0
                var realm: RealmState
                do {
                    realm = session.state.filterNotNull().first()
                    fetched = session.store.fetchNarrow(session.api, narrow, at, before, after, includeAnchor, realm)
                    session.onAnswer()
                    // The messages in the way were just checked, so the next answer proves more.
                } while (kind == Fetch.INITIAL && fetched.isCut && fetched.showsNothing() && ++tries < OPENING_TRIES)
                wasCut = fetched.isCut
                val result = fetched.result
                val returned = result.messages.map { it.id }
                val span = fetched.proven
                    ?: if (returned.isNotEmpty()) Span(returned.min(), returned.max()) else null
                fetched.proven?.let {
                    proven = proven.add(it)
                    if (it.isLive) liveProven = true
                }
                if (kind != Fetch.OLDER) foundNewest = result.foundNewest
                when (kind) {
                    Fetch.INITIAL -> {
                        isAtSavedEnd = false
                        if (span != null) {
                            lo = span.first
                            hi = span.last
                        }
                    }

                    Fetch.OLDER -> lo = span?.first ?: if (result.foundOldest) 0 else lo

                    Fetch.NEWER -> {
                        isAtSavedEnd = false
                        savedNewest = null
                        // More came than fits a page. But where the store has it all by now, it all shows.
                        val from = (at as? Anchor.At)?.messageId
                        if (hi != LIVE || from == null || !reachesNewest(known(realm), from)) hi = span?.last ?: hi
                    }
                }
                requery()
                opened = true
                retriedInShortTrouble = false
                val goesOn = goesOnWhileEmpty()
                publish {
                    it.copy(
                        isLoaded = true,
                        isLoadingOlder = goesOn,
                        isLoadingNewer = false,
                        initialAnchor = if (kind == Fetch.INITIAL) openingAfterFetch(returned) else it.initialAnchor,
                    )
                }
                if (fetch == self) fetch = null
                if (goesOn) loadOlder() else prefetchNearEdge()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Better than nothing: what's saved, with the error to try again.
                val position = fallback
                val realm = session.state.value
                if (kind == Fetch.INITIAL && !opened && position != null && realm != null) showSaved(position, realm)
                if (kind == Fetch.NEWER && isAtSavedEnd) {
                    // What came since is still to be fetched: paging down tries again.
                    isAtSavedEnd = false
                    publish()
                }
                _state.update {
                    it.copy(error = e, isErrorNewer = kind == Fetch.NEWER, isLoadingOlder = false, isLoadingNewer = false)
                }
                goOnWhenBack(kind, e)
            } finally {
                task?.let(session.tasks::end)
            }
        }
    }

    /** Waits to go on after [error], at most one at a time. */
    private var reconnecting: Job? = null

    /** Whether it went on from trouble too short to be told, and nothing came since. */
    private var retriedInShortTrouble = false

    /**
     * Goes on with what failed once the connection is back, so that you needn't. Trouble of a few
     * seconds isn't told ([ZulipSession.status]), so then it asks again once after that time.
     */
    private fun goOnWhenBack(kind: Fetch, error: Exception) {
        if (!prefetches || error !is IOException || error is StoreException) return
        reconnecting?.cancel()
        reconnecting = scope.launch(session.confined) {
            val away = withTimeoutOrNull(if (retriedInShortTrouble) Duration.INFINITE else SHORT_TROUBLE) {
                session.status.first { it != ConnectionStatus.LIVE }
            }
            if (away == null) retriedInShortTrouble = true
            session.status.first { it == ConnectionStatus.LIVE }
            // It went on already, because you scrolled or tried again.
            if (_state.value.error !== error) return@launch
            if (!opened) return@launch startOpening()
            // Paging clears the error, together with saying that it loads.
            if (kind != Fetch.NEWER) loadOlder().join()
            fetch?.join()
            if (kind != Fetch.OLDER) loadNewer()
        }
    }

    private fun openingAfterFetch(returned: List<Long>): Long? = when (anchor) {
        is Anchor.At -> anchor.messageId
        Anchor.FirstUnread -> if (opensAtNewest) null else returned.firstOrNull { session.cache[it]?.isRead == false }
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
        // Held already as they're read: a feed longer than the cache would lose them again at once.
        session.cache.pin(found)
        try {
            session.loadIntoCache(found)
            arrived.values.removeAll { it <= seq }
            val shown = found.filter { id -> session.cache[id]?.let { realm.shows(it, narrow) } == true }.toHashSet()
            if (isSticky) {
                ids.filterTo(shown) { id ->
                    id in lo..hi && session.cache[id]?.let { !realm.leavesOut(it.conversation, narrow, it.isMentioned) } == true
                }
            }
            shown += arrived.keys
            hidesMuted = shown.isEmpty() && found.isNotEmpty()
            ids = shown.sorted()
            holdShown()
        } finally {
            session.cache.unpin(found)
        }
    }

    /** Has the cache keep the messages shown, and no others for this window. */
    private fun holdShown() {
        val now = ids.toHashSet()
        session.cache.pin(now - pinned)
        session.cache.unpin(pinned - now)
        pinned.clear()
        pinned += now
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

    override fun onEvent(event: Event, seq: Long) {
        if (event is Event.NewMessage && hasMoved) return addInNewPlace(event)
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

            is Event.SubscriptionsRemoved -> endAtNewest()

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
                for (id in joining) {
                    if (id in session.cache) continue
                    if (id in lo..hi) session.lookUp(narrow, id) else proven = proven.removeIds(listOf(id))
                }
            }

            else -> Unit
        }
    }

    /** From when you leave the channel, no event tells of new messages, so what shows only ends with the newest as of now. */
    private fun endAtNewest() {
        if (hi != LIVE || isAtSavedEnd || isEventFed()) return
        hi = ids.lastOrNull() ?: lo
        liveProven = false
        proven = proven.intersect(Spans.of(Span(lo, hi)))
        foundNewest = true
        publish()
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
        if (ids.isNotEmpty() && ids.all { it in moved }) leaveFor(destination)
    }

    /**
     * The store moved these messages, by an event of an earlier run's queue or because a fetch
     * said so. A conversation whose messages all went to the same place tells where to, as in [movedAway].
     */
    override fun followMove(moved: Map<Long, Conversation>) {
        val conversation = (narrow as? Narrow.InConversation)?.conversation ?: return
        if (!opened || ids.isEmpty() || !ids.all { it in moved }) return
        val destination = ids.mapTo(HashSet()) { moved.getValue(it) }.singleOrNull() ?: return
        if (destination != conversation) leaveFor(destination)
    }

    private val hasMoved get() = _state.value.movedTo != null

    /** Tells where the conversation went. Nothing changes here after that: what comes to the old name is another one. */
    private fun leaveFor(destination: Conversation) {
        opened = false
        for (job in listOf(openJob, fetch, prefetch, query, check, reconnecting)) job?.cancel()
        _state.update {
            it.copy(movedTo = destination, isLoadingOlder = false, isLoadingNewer = false, isCheckingOlder = false, error = null)
        }
    }

    /** What's written in the new place shows here too until the screen has it. */
    private fun addInNewPlace(event: Event.NewMessage) {
        val message = session.cache[event.message.id] ?: return
        _state.update { state ->
            val isNext = state.hasNewest && message.conversation == state.movedTo && state.messages.none { it.id >= message.id }
            if (isNext) state.copy(messages = state.messages + message) else state
        }
    }

    override fun onChange(change: Change) {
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
    override fun restart() {
        if (hasMoved) return
        prefetch?.cancel()
        prefetched.clear()
        proven = Spans.EMPTY
        liveProven = false
        arrived.clear()
        if (!opened) {
            fetch?.cancel()
            startOpening()
            return
        }
        if (isSaved) {
            // Goes on once the store is current, which the first answer on the new queue makes it.
            savedNewest = ids.lastOrNull()
            _state.update { it.copy(error = null) }
            return
        }
        // One that asked the server before there was a queue still ends with the newest it knows of.
        if (!session.isStoreCurrent && _state.value.hasNewest) isAtSavedEnd = true
        // What it showed so far is only known up to now: it goes on from where it started.
        if (check?.isActive == true) {
            check?.cancel()
            checkOlder()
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

    /**
     * The messages shown, which the store keeps while it prunes others. What this window's
     * fetches showed past them no longer counts, as those may go.
     */
    override fun hold(): List<Long> {
        proven = if (hi < lo) Spans.EMPTY else proven.intersect(Spans.of(Span(lo, hi)))
        if (hi != LIVE) liveProven = false
        prefetched.clear()
        return ids
    }

    override fun republish() {
        if (opened) publish()
    }

    // endregion

    private fun publish(change: (FeedState) -> FeedState = { it }) {
        if (hasMoved) return
        val realm = session.state.value
        val messages = ids.mapNotNull { session.cache[it] }.filter { isSticky || narrow.contains(it) }
        ids = messages.map { it.id }
        holdShown()
        val hasNewest = hi == LIVE && (
            liveProven || isAtSavedEnd ||
                (session.isStoreCurrent && realm != null && session.store.trusted(narrow, realm).find(LIVE) != null)
            )
        // What's only saved wasn't asked about yet.
        foundNewest = foundNewest || (hasNewest && !isAtSavedEnd)
        val newestTopic = (messages.lastOrNull()?.conversation as? Conversation.Topic)?.topic
        _state.update {
            change(it).copy(
                messages = messages,
                hidesMuted = hidesMuted && messages.isEmpty(),
                newestTopic = newestTopic,
                hasOldest = lo <= 0 && hi >= lo,
                isHistoryLimited = lo <= 0 && hi >= lo && session.store.isHistoryLimited(narrow) == true,
                hasNewest = hasNewest,
                foundNewest = foundNewest || hasNewest,
            )
        }
        if (_state.value.hasOldest) checkLimit()
    }

    private var limitCheck: Job? = null

    /**
     * With an organization whose plan limits the history, asks once whether that's why this narrow ends here, where the store
     * reached its oldest message without a fetch of the narrow itself.
     */
    private fun checkLimit() {
        if (limitCheck != null || isSaved || !prefetches || session.store.isHistoryLimited(narrow) != null) return
        limitCheck = scope.launch(session.confined) {
            awaitShown?.invoke()
            try {
                val realm = session.state.filterNotNull().first()
                val oldest = ids.firstOrNull()?.let(Anchor::At) ?: Anchor.Newest
                session.store.fetchNarrow(session.api, narrow, oldest, 1, 0, includeAnchor = false, realm)
                publish()
            } catch (_: IOException) {
                // The next window of the narrow asks again.
            } catch (_: ZulipException) {
                // The same.
            }
        }
    }

    internal companion object {
        /** Longer than the session waits before it tells of trouble. */
        private val SHORT_TROUBLE = 5.seconds

        const val BEFORE = 50
        const val AFTER = 100
        const val PAGE = 100

        /** Where all that came so far is muted, so that a long run of such messages takes few requests. */
        const val EMPTY_PAGE = 1000

        /** How often opening asks again while saved messages that are gone from the narrow are in the way. */
        const val OPENING_TRIES = 10

        /** How near the edge of what's known the next page is fetched ahead. */
        const val PREFETCH_MARGIN = 50

        /** How long opening waits for the first events of a run before going by what's saved. */
        val CURRENT_WAIT = 2.seconds

        /** How many rows a feed that leaves out what's muted reads at a time, those included. */
        const val COMBINED_BATCH = 200
    }
}
