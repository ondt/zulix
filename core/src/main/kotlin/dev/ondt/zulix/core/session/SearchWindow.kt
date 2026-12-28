package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.api.ApiMessage
import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.api.MessagesResult
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.content.parseMatchedContent
import dev.ondt.zulix.core.content.parseMatchedTopic
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.HasKind
import dev.ondt.zulix.core.model.IsKind
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.MessageFlag
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.Search
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.store.Change
import dev.ondt.zulix.core.store.StoredMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.time.ZoneId
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * What the server finds for a search, a page at a time: the newest first unless the search says
 * where to open. The store has no part in it, as the results have holes between them that it
 * couldn't tell from messages it lacks: they live only in the session's [MessageCache], for as
 * long as a window shows them.
 *
 * Events change the messages shown at once. Whether a new, edited or moved message is found, the
 * phone tells where it can ([dev.ondt.zulix.core.model.Search.isLocal]), and asks the server about
 * that message otherwise, as the web app does. Like the other feeds, it keeps showing a message
 * that you read or unstarred, until the search runs again.
 */
class SearchWindow internal constructor(
    private val session: ZulipSession,
    override val narrow: Narrow.Search,
    /** Null to open where the search says. */
    private val openAt: Anchor.Opening?,
    private val scope: CoroutineScope,
) : FeedWindow {
    private val search = narrow.search
    private val _state = MutableStateFlow(FeedState())
    override val state: StateFlow<FeedState> = _state.asStateFlow()

    // Everything below is only touched on session.confined.

    /** What's shown, by ID. */
    private var ids: List<Long> = emptyList()
    private val pinned = HashSet<Long>()

    /** The oldest and the newest message that came, shown or left out: where the next pages start. */
    private var low = Long.MAX_VALUE
    private var high = 0L
    private var hasOldest = false

    /** As of [FeedState.isHistoryLimited]. */
    private var isLimited = false
    private var hasNewest = false
    private var opened = false
    private var fetch: Job? = null

    /** A found message as the server marked it, for as long as its content is still that. */
    private class Match(val html: String, val content: MessageContent?, val topic: String, val inTopic: List<IntRange>) {
        /** The message last shown with it, and what it was made of. */
        var from: Message? = null
        var shown: Message? = null
    }

    private val matches = HashMap<Long, Match>()

    /** For each request under way, the events since it was made, which its answer may lack. */
    private val missed = ArrayList<ArrayList<Event>>()

    /** Messages that may be found now, or not any more, to ask the server about. */
    private val unsure = LinkedHashSet<Long>()
    private var asking: Job? = null

    init {
        scope.launch(session.confined) {
            session.windows += this@SearchWindow
            try {
                fetch(Page.FIRST)
                awaitCancellation()
            } finally {
                session.windows -= this@SearchWindow
                fetch?.cancel()
                asking?.cancel()
                reconnecting?.cancel()
                session.cache.unpin(pinned)
                pinned.clear()
            }
        }
    }

    override fun retry() {
        scope.launch(session.confined) {
            if (fetch?.isActive == true) return@launch
            when {
                !opened -> fetch(Page.FIRST)
                _state.value.isErrorNewer -> fetch(Page.NEWER)
                else -> fetch(Page.OLDER)
            }
        }
    }

    override fun loadOlder(): Job = scope.launch(session.confined) {
        if (opened && !hasOldest && fetch?.isActive != true) fetch(Page.OLDER)
    }

    override fun loadUpdates(): Job = loadNewer()

    override fun loadNewer(): Job = scope.launch(session.confined) {
        if (opened && !hasNewest && fetch?.isActive != true) fetch(Page.NEWER)
    }

    private enum class Page { FIRST, OLDER, NEWER }

    /** Where the search opens, and how many messages it asks for on either side. */
    private fun opening(): Triple<Anchor, Int, Int> {
        val near = search.near
        val day = search.day
        return when {
            openAt is Anchor.At -> Triple(openAt, AROUND, AROUND)

            openAt != null -> Triple(openAt, FIRST, 0)

            // As in the web app, the day wins.
            day != null -> Triple(Anchor.Since(day.atStartOfDay(ZoneId.systemDefault()).toInstant()), AROUND, AROUND)

            near != null -> Triple(Anchor.At(near), AROUND, AROUND)

            search.opensAtUnread -> Triple(Anchor.FirstUnread, AROUND, AROUND)

            else -> Triple(Anchor.Newest, FIRST, 0)
        }
    }

    private fun fetch(page: Page) {
        _state.update {
            it.copy(isLoadingOlder = opened && page == Page.OLDER, isLoadingNewer = opened && page == Page.NEWER, error = null)
        }
        fetch = scope.launch(session.confined) {
            try {
                var at = page
                // What you muted may be all that came.
                while (true) {
                    val shown = ids.size
                    fetchPage(at)
                    if (ids.size > shown || (if (at == Page.NEWER) hasNewest else hasOldest)) break
                    if (at == Page.FIRST) at = Page.OLDER
                }
                opened = true
                retriedInShortTrouble = false
                publish { it.copy(isLoaded = true, isLoadingOlder = false, isLoadingNewer = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(error = e, isErrorNewer = page == Page.NEWER, isLoadingOlder = false, isLoadingNewer = false)
                }
                goOnWhenBack(page, e)
            }
        }
    }

    private suspend fun fetchPage(page: Page) {
        val self = session.state.filterNotNull().first().selfUserId
        val (anchor, before, after) = when (page) {
            Page.FIRST -> opening()
            Page.OLDER -> Triple(Anchor.At(low), PAGE, 0)
            Page.NEWER -> Triple(Anchor.At(high), 0, PAGE)
        }
        val result = ask { session.api.messages(narrow, self, anchor, before, after, includeAnchor = page == Page.FIRST) }
        result.messages.minOfOrNull { it.id }?.let { low = minOf(low, it) }
        result.messages.maxOfOrNull { it.id }?.let { high = maxOf(high, it) }
        if (page != Page.NEWER) hasOldest = result.foundOldest || low == Long.MAX_VALUE
        if (page != Page.NEWER) isLimited = result.historyLimited
        if (page != Page.OLDER) hasNewest = result.foundNewest
        show(result.messages.map { it.id })
        if (page == Page.FIRST) {
            // The one it opens at may be left out, and the anchor of a search without any results is none.
            val target = result.anchor?.takeIf { anchor != Anchor.Newest && result.messages.isNotEmpty() }
            _state.update { it.copy(initialAnchor = target?.let { id -> ids.find { it >= id } }) }
        }
    }

    /**
     * Makes a request and puts what it found into the session's cache, as you left it and with
     * what the events that came meanwhile did.
     */
    private suspend fun ask(request: suspend () -> MessagesResult): MessagesResult {
        val self = session.state.filterNotNull().first().selfUserId
        val events = ArrayList<Event>()
        missed += events
        val changes = session.waiting.watch()
        try {
            val result = request()
            val read = withContext(session.dispatcher) { result.messages.map { Found.of(it, self) } }
            val rows = changes.over(read.map { it.row })
            val messages = read.zip(rows) { found, row ->
                matches[row.id] = found.match
                events.fold(MessageCache.Parsed(row, found.content).toMessage(null) as Message?) { message, event -> message?.after(event) }
            }
            session.cache.putFetched(messages.filterNotNull())
            return result
        } finally {
            changes.end()
            missed.removeAll { it === events }
        }
    }

    /** A message as it came, read off the session's dispatcher. */
    private class Found(val row: StoredMessage, val content: MessageContent, val match: Match) {
        companion object {
            fun of(message: ApiMessage, selfUserId: Int) = Found(
                StoredMessage.from(message, selfUserId),
                parseMessageContent(message.content),
                Match(
                    message.content,
                    message.matchContent?.let(::parseMatchedContent),
                    message.subject,
                    message.matchTopic?.let(::parseMatchedTopic).orEmpty(),
                ),
            )
        }
    }

    /**
     * Shows these too, those that are held and that you didn't mute. Nothing else is looked at:
     * the server may know better than the phone what it found.
     */
    private fun show(found: Collection<Long>) {
        val realm = session.state.value ?: return
        val shown = found.filter { id -> session.cache[id]?.let { !realm.leavesOut(it, search) } == true }
        ids = (ids + shown).distinct().sorted()
        hold(ids)
    }

    /** Has the cache keep the messages shown, and no others for this window. */
    private fun hold(shown: List<Long>) {
        val now = shown.toHashSet()
        session.cache.pin(now - pinned)
        session.cache.unpin(pinned - now)
        pinned.clear()
        pinned += now
        matches.keys.retainAll(now)
    }

    // region Keeping current

    override fun onEvent(event: Event, seq: Long) {
        missed.forEach { it += event }
        if (!opened) return
        when (event) {
            is Event.NewMessage -> if (hasNewest) check(listOf(event.message.id))

            is Event.UpdateMessage -> check((event.messageIds + event.messageId).distinct())

            is Event.DeleteMessages -> publish()

            is Event.Reaction -> {
                publish()
                if (event.op == "add" && asksFor(SearchTerm.Has(HasKind.REACTION))) check(listOf(event.messageId) - ids.toSet())
            }

            is Event.UpdateFlags -> {
                publish()
                val joins = when (event.flag) {
                    MessageFlag.STARRED -> event.op == "add" && asksFor(SearchTerm.Is(IsKind.STARRED))
                    MessageFlag.READ -> event.op == "remove" && asksFor(SearchTerm.Is(IsKind.UNREAD))
                    else -> false
                }
                if (joins) check(event.messages - ids.toSet())
            }

            is Event.Submessage -> publish()

            is Event.UserTopic -> if (goesByVisibility) {
                checkAll(
                    listOf(SearchTerm.InChannel(event.channelId), SearchTerm.Topic(event.topic)),
                )
            }

            is Event.ChannelChanged ->
                if (event.property == "is_muted" && goesByVisibility) checkAll(listOf(SearchTerm.InChannel(event.channelId)))

            else -> Unit
        }
    }

    /** Whether muting or following a topic changes what's found. */
    private val goesByVisibility
        get() = search.terms.any { it is SearchTerm.Is && (it.kind == IsKind.FOLLOWED || it.kind == IsKind.MUTED) }

    /**
     * What's found in one topic or channel [place] changed: takes out what doesn't belong here any more, and asks the server for
     * what does now, as the phone may not have it. The web app loads all of the results again (message_events.ts
     * update_current_view_for_topic_visibility), which would move what you're reading.
     */
    private fun checkAll(place: List<SearchTerm>) {
        val there = Search(place)
        scope.launch(session.confined) {
            val realm = session.state.value ?: return@launch
            check(ids.filter { id -> session.cache[id]?.let { realm.shows(it, Narrow.Search(there)) } == true })
            val both = Narrow.Search(Search(search.terms.filterNot { it is SearchTerm.Near || it is SearchTerm.Date } + place))
            var anchor: Anchor = if (hasNewest) Anchor.Newest else Anchor.At(high)
            try {
                repeat(MOST_PAGES) {
                    val result = ask { session.api.messages(both, realm.selfUserId, anchor, PAGE, 0) }
                    val found = result.messages.map { it.id }.filter { (it >= low || hasOldest) && (it <= high || hasNewest) }
                    if (found.isNotEmpty()) {
                        high = maxOf(high, found.max())
                        low = minOf(low, found.min())
                        show(found)
                        publish()
                    }
                    val oldest = result.messages.minOfOrNull { it.id }
                    if (result.foundOldest || oldest == null || (oldest <= low && !hasOldest)) return@launch
                    anchor = Anchor.At(oldest)
                }
            } catch (_: ZulipException) {
                // What's shown stays as it is. Searching again finds the rest.
            } catch (_: IOException) {
                // The same.
            }
        }
    }

    private fun asksFor(term: SearchTerm) = term in search.terms

    /** Finds out whether these belong here now, where the window shows every message there is. */
    private fun check(changed: Collection<Long>) {
        val realm = session.state.value ?: return
        val shown = ids.toHashSet()
        val gone = HashSet<Long>()
        val came = ArrayList<Long>()
        for (id in changed) {
            val isCovered = (id >= low || hasOldest) && (id <= high || hasNewest)
            if (id !in shown && !isCovered) continue
            val message = session.cache[id]
            when {
                message == null -> if (id !in shown) unsure += id
                !realm.shows(message, narrow) -> gone += id
                search.isLocal -> came += id
                else -> unsure += id
            }
        }
        if (gone.isNotEmpty()) {
            ids = ids.filter { it !in gone }
            unsure -= gone
        }
        if (came.isNotEmpty()) {
            high = maxOf(high, came.max())
            low = minOf(low, came.min())
            show(came)
        }
        publish()
        if (unsure.isNotEmpty()) askAboutUnsure()
    }

    /**
     * Asks the server which of [unsure] it finds, a moment later to gather what comes in a burst.
     * Where it can't be reached, it tries a few more times (message_events.ts
     * maybe_add_narrowed_messages); after that, what's shown stays.
     */
    private fun askAboutUnsure() {
        if (asking?.isActive == true) return
        asking = scope.launch(session.confined) {
            var failures = 0
            delay(GATHERING)
            while (unsure.isNotEmpty()) {
                val batch = unsure.take(BATCH)
                unsure -= batch.toSet()
                try {
                    val self = session.state.filterNotNull().first().selfUserId
                    val found = ask { MessagesResult(session.api.messages(batch, narrow, self)) }.messages.mapTo(HashSet()) { it.id }
                    // One that changed again meanwhile is asked about again.
                    ids = ids.filter { it !in batch || it in found || it in unsure }
                    if (found.isNotEmpty()) {
                        high = maxOf(high, found.max())
                        low = minOf(low, found.min())
                    }
                    show(found)
                    publish()
                    failures = 0
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ZulipException) {
                    if (e.httpStatus in 400..499 && e.httpStatus != 429) return@launch
                    if (++failures > MOST_FAILURES) return@launch
                    unsure += batch
                    delay(e.retryAfter ?: pause(failures))
                } catch (_: IOException) {
                    if (++failures > MOST_FAILURES) return@launch
                    unsure += batch
                    delay(pause(failures))
                }
            }
        }
    }

    private fun pause(failures: Int): Duration = (1 shl failures).seconds * Random.nextDouble(0.5, 1.0)

    override fun followMove(moved: Map<Long, Conversation>) = Unit

    override fun onChange(change: Change) {
        if (!opened) return
        val changed = change.moved.keys.filter { it in pinned }
        if (changed.isNotEmpty()) check(changed)
        if (change.deleted.any { it in pinned }) {
            ids = ids.filter { it !in change.deleted }
            publish()
        }
    }

    /**
     * What happened to the messages shown between the queues, nobody said: the server is asked
     * about them again, and for what came since.
     */
    override fun restart() {
        if (!opened) {
            fetch?.cancel()
            fetch(Page.FIRST)
            return
        }
        unsure += ids
        if (unsure.isNotEmpty()) askAboutUnsure()
        if (hasNewest) {
            fetch?.cancel()
            fetch(if (high == 0L) Page.FIRST else Page.NEWER)
        }
    }

    override fun hold(): List<Long> = ids

    override fun republish() {
        if (opened) publish()
    }

    private var reconnecting: Job? = null
    private var retriedInShortTrouble = false

    /** Goes on with what failed once the connection is back, as [MessageWindow] does. */
    private fun goOnWhenBack(page: Page, error: Exception) {
        if (error !is IOException) return
        reconnecting?.cancel()
        reconnecting = scope.launch(session.confined) {
            val away = withTimeoutOrNull(if (retriedInShortTrouble) Duration.INFINITE else SHORT_TROUBLE) {
                session.status.first { it != ConnectionStatus.LIVE }
            }
            if (away == null) retriedInShortTrouble = true
            session.status.first { it == ConnectionStatus.LIVE }
            if (_state.value.error === error) fetch(page)
        }
    }

    // endregion

    private fun publish(change: (FeedState) -> FeedState = { it }) {
        val messages = ids.mapNotNull { session.cache[it] }
        ids = messages.map { it.id }
        hold(ids)
        val inTopics = HashMap<Long, List<IntRange>>()
        for (message in messages) {
            val match = matches[message.id]?.takeIf { it.inTopic.isNotEmpty() } ?: continue
            if ((message.conversation as? Conversation.Topic)?.topic == match.topic) inTopics[message.id] = match.inTopic
        }
        _state.update {
            change(it).copy(
                messages = messages.map(::marked),
                newestTopic = (messages.lastOrNull()?.conversation as? Conversation.Topic)?.topic,
                hasOldest = hasOldest,
                isHistoryLimited = hasOldest && isLimited,
                hasNewest = hasNewest,
                topicMatches = inTopics,
            )
        }
    }

    /** [message] with the words found marked. Its [Message.html] stays without them, as for any other. */
    private fun marked(message: Message): Message {
        val match = matches[message.id] ?: return message
        if (match.content == null || match.html != message.html) return message
        match.shown?.takeIf { match.from === message }?.let { return it }
        return message.copy(content = match.content).also {
            match.from = message
            match.shown = it
        }
    }

    private companion object {
        const val FIRST = 50
        const val AROUND = 50
        const val PAGE = 100
        const val BATCH = 200
        const val MOST_PAGES = 10
        val GATHERING = 500.milliseconds
        const val MOST_FAILURES = 5
        val SHORT_TROUBLE = 5.seconds
    }
}

/** With what [event] does to it if it's about this message, or null if it deletes it. */
private fun Message.after(event: Event): Message? {
    val isAbout = when (event) {
        is Event.UpdateMessage -> id == event.messageId || id in event.messageIds
        is Event.UpdateFlags -> event.all || id in event.messages
        is Event.Reaction -> id == event.messageId
        is Event.Submessage -> id == event.messageId
        is Event.DeleteMessages -> id == event.messageId || id in event.messageIds
        else -> false
    }
    return if (isAbout) reduce(event) else this
}
