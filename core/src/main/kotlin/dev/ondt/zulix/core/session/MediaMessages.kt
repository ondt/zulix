package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.api.ApiMessage
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.store.FileSearch
import dev.ondt.zulix.core.store.LIVE
import dev.ondt.zulix.core.store.RowFilter
import dev.ondt.zulix.core.store.Spans
import dev.ondt.zulix.core.store.StoreException
import dev.ondt.zulix.core.store.isEventFed
import dev.ondt.zulix.core.store.proven
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.TreeMap

/**
 * The messages of a feed that have images or videos, further and further to each side, for the media viewer. None of the messages
 * between them are fetched.
 *
 * They come from the store as far as it vouches for all of them there ([dev.ondt.zulix.core.store.MessageStore.trustedMedia]). Past
 * that, the server is asked for a page of them, which the store saves, so that nothing is asked for twice. Searches and channels you
 * aren't in have no part in the store, as no events tell what changes there: what's found is known only here, and only until the
 * viewer opens the next time.
 *
 * Used from one thread.
 */
class MediaMessages internal constructor(
    private val session: ZulipSession,
    private val scope: CoroutineScope,
    private val hasMedia: (Message) -> Boolean,
) {
    /**
     * All [messages] with media from where it was asked for up to [reach], both ends' messages known by then, or up to the end of the
     * feed if [isEnd].
     */
    class Page(val messages: List<Message>, val reach: Long, val isEnd: Boolean, val isFromServer: Boolean)

    private class Early(val narrow: Narrow, val messageId: Long, val job: Job) {
        /** Whether the viewer has opened there. */
        var isTaken = false
    }

    private var early: Early? = null

    /** The viewer opens at the message [messageId] of [narrow], maybe after [prepare]. */
    fun open(narrow: Narrow, messageId: Long) {
        if (early?.let { it.narrow == narrow && it.messageId == messageId && !it.isTaken } != true) prepare(narrow, messageId)
        early?.isTaken = true
    }

    /**
     * Has those around the message [messageId] of [narrow] fetched, to both sides at once, unless the store has enough already. For
     * the viewer that may be about to open there: there's only one of these at a time.
     */
    fun prepare(narrow: Narrow, messageId: Long) {
        early?.job?.cancel()
        asked = null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                askAround(narrow, messageId)
            } catch (_: IOException) {
                forget(narrow, messageId)
            } catch (_: ZulipException) {
                forget(narrow, messageId)
            }
        }
        early = Early(narrow, messageId, job)
        job.start()
    }

    /** The viewer doesn't open after all. */
    fun cancelPrepare() {
        early?.takeIf { it.job.isActive }?.let {
            it.job.cancel()
            early = null
        }
    }

    /** So that it's tried again. */
    private fun forget(narrow: Narrow, messageId: Long) {
        if (early?.narrow == narrow && early?.messageId == messageId) early = null
    }

    private suspend fun askAround(narrow: Narrow, messageId: Long) {
        val realm = session.state.filterNotNull().first()
        if (!isKept(narrow, realm)) {
            val lacking = answersFor(narrow).filter { messageId !in it.spans }
            coroutineScope { lacking.forEach { launch { ask(it, narrow, messageId, PAGE, PAGE, realm) } } }
            return
        }
        val older = saved(narrow, true, messageId, realm, ENOUGH)
        val newer = saved(narrow, false, messageId, realm, ENOUGH)
        val lacksOlder = older == null || (!older.isEnd && older.messages.size < ENOUGH)
        val lacksNewer = newer == null || (!newer.isEnd && newer.messages.size < ENOUGH)
        if (!lacksOlder && !lacksNewer) return
        val before = older?.reach ?: messageId
        val after = newer?.reach ?: messageId
        val at = when {
            !lacksNewer -> before
            !lacksOlder -> after
            else -> messageId
        }
        val lacking = listOfNotNull(if (lacksOlder) before - 1 else null, if (lacksNewer) after + 1 else null)
        withContext(session.confined) {
            session.store.fetchMedia(session.api, narrow, at, if (lacksOlder) PAGE else 0, if (lacksNewer) PAGE else 0, lacking, realm)
        }
    }

    /**
     * The next ones past [from], older or newer, which may be none before the page's reach. Null if only the server knows them and it
     * [may not be asked][mayAsk].
     */
    suspend fun next(narrow: Narrow, older: Boolean, from: Long, mayAsk: Boolean): Page? {
        val realm = session.state.filterNotNull().first()
        if (!isKept(narrow, realm)) return known(narrow, older, from, realm) ?: if (mayAsk) fetched(narrow, older, from, realm) else null
        var saved = saved(narrow, older, from, realm, PAGE)
        if (saved != null && (saved.isEnd || saved.messages.isNotEmpty())) return saved
        if (!mayAsk) return null
        early?.takeIf { it.narrow == narrow && it.job.isActive }?.let {
            it.job.join()
            saved = saved(narrow, older, from, realm, PAGE)
            saved?.let { page -> if (page.isEnd || page.messages.isNotEmpty()) return page }
        }
        val at = saved?.reach ?: from
        val next = if (older) at - 1 else at + 1
        withContext(session.confined) {
            session.store.fetchMedia(session.api, narrow, at, if (older) PAGE else 0, if (older) 0 else PAGE, listOf(next), realm)
        }
        val found = saved(narrow, older, at, realm, PAGE)?.takeIf { it.isEnd || it.reach.isPast(at, older) }
        // Where the store can't vouch for the next one whatever came, such as next to a message it misses.
        return if (found == null) {
            known(narrow, older, at, realm) ?: fetched(narrow, older, at, realm)
        } else {
            Page(found.messages, found.reach, found.isEnd, isFromServer = true)
        }
    }

    /** Whether the store has a part in it, as events keep that current. */
    private fun isKept(narrow: Narrow, realm: RealmState) = narrow !is Narrow.Search && isEventFed(narrow, realm.channels::containsKey)

    // region From the store

    /** Those the store has from [from] on, at least [wanted] of them unless there are fewer, or null if it can't vouch for the next message. */
    private suspend fun saved(narrow: Narrow, older: Boolean, from: Long, realm: RealmState, wanted: Int): Page? {
        while (true) {
            val page = readSaved(narrow, older, from, realm, wanted) ?: return null
            // Messages may have gone between its reads, and the span with them.
            val range = if (older) page.reach..<from else from + 1..page.reach
            val now = session.store.trustedMedia(narrow, realm)
            if (range.isEmpty() || now.find(range.first)?.contains(range.last) == true) return page
        }
    }

    private suspend fun readSaved(narrow: Narrow, older: Boolean, from: Long, realm: RealmState, wanted: Int): Page? {
        val span = session.store.trustedMedia(narrow, realm).find(if (older) from - 1 else from + 1) ?: return null
        val filter = RowFilter.of(narrow, realm.selfUserId)
        val found = ArrayList<Message>()
        var at = from
        try {
            while (true) {
                // One read for each batch, so that writes go on in between.
                val rows = session.store.readAt {
                    val ids = if (older) {
                        ids(filter, span.first, at - 1, descending = true, limit = BATCH)
                    } else {
                        ids(filter, at + 1, span.last, descending = false, limit = BATCH)
                    }
                    get(ids)
                }.first
                found += withContext(Dispatchers.Default) {
                    rows.filter { row -> MediaTags.any { it in row.content } }
                        .map { MessageCache.Parsed.of(it, null).toMessage(null) }
                        .filter { hasMedia(it) && realm.shows(it, narrow) }
                }
                if (rows.isNotEmpty()) at = if (older) rows.minOf { it.id } else rows.maxOf { it.id }
                if (rows.size < BATCH) break
                if (found.size >= wanted) return Page(found, at, isEnd = false, isFromServer = false)
            }
        } catch (_: StoreException) {
            return null
        }
        // Up to the newest message, the store is only as current as the events.
        val isEnd = if (older) span.first == 0L else span.isLive && session.isStoreCurrent
        val reach = when {
            older -> span.first
            span.isLive && !isEnd -> at
            else -> span.last
        }
        return Page(found, reach, isEnd, isFromServer = false)
    }

    // endregion

    // region Without the store

    /** What one kind of request brought: every message it's about in [spans]. */
    private class Answers(val search: FileSearch) {
        val messages = TreeMap<Long, ApiMessage>()
        var spans = Spans.EMPTY
    }

    private var asked: Narrow? = null
    private var answers = emptyList<Answers>()

    private fun answersFor(narrow: Narrow): List<Answers> {
        if (narrow != asked) {
            asked = narrow
            answers = FileSearch.entries.map(::Answers)
        }
        return answers
    }

    private suspend fun known(narrow: Narrow, older: Boolean, from: Long, realm: RealmState): Page? {
        val answers = answersFor(narrow)
        val span = answers.map { it.spans }.reduce(Spans::intersect).find(if (older) from - 1 else from + 1) ?: return null
        val range = if (older) span.first..<from else from + 1..span.last
        val messages = answers.flatMap { it.messages.subMap(range.first, true, range.last, true).values }
        val now = session.state.value ?: realm
        val found = withContext(Dispatchers.Default) {
            messages.map { it.toMessage(realm.selfUserId) }.filter { hasMedia(it) && now.finds(it, narrow) }
        }
        return Page(found, if (older) span.first else span.last, isEnd = if (older) span.first == 0L else span.isLive, isFromServer = true)
    }

    private suspend fun fetched(narrow: Narrow, older: Boolean, from: Long, realm: RealmState): Page {
        early?.takeIf { it.narrow == narrow }?.job?.join()
        known(narrow, older, from, realm)?.let { return it }
        val next = if (older) from - 1 else from + 1
        coroutineScope {
            for (answer in answersFor(narrow)) {
                if (next !in answer.spans) launch { ask(answer, narrow, from, if (older) PAGE else 0, if (older) 0 else PAGE, realm) }
            }
        }
        // Nothing came, and nothing says that there's more.
        return known(narrow, older, from, realm) ?: Page(emptyList(), if (older) 0 else LIVE, isEnd = true, isFromServer = true)
    }

    private suspend fun ask(answer: Answers, narrow: Narrow, at: Long, before: Int, after: Int, realm: RealmState) {
        val includesAnchor = before > 0 && after > 0
        val search = answer.search
        val result =
            session.api.messages(narrow, realm.selfUserId, Anchor.At(at), before, after, includesAnchor, search.has, search.hasNo)
        for (message in result.messages) answer.messages[message.id] = message
        proven(at, includesAnchor, before, after, result, live = true)?.let { answer.spans = answer.spans.add(it) }
    }

    /** The server knows better than the phone what a search finds, but not all that's muted. */
    private fun RealmState.finds(message: Message, narrow: Narrow) =
        if (narrow is Narrow.Search) !leavesOut(message, narrow.search) else shows(message, narrow)

    // endregion

    private fun Long.isPast(id: Long, older: Boolean) = if (older) this < id else this > id

    private companion object {
        const val PAGE = 100
        const val BATCH = 500

        /** As many known on a side as the filmstrip has in reach at first. */
        const val ENOUGH = 16

        /** In the HTML of any message with an image or video, so that the others needn't be parsed. */
        val MediaTags = listOf("<img", "<video", "message_inline")
    }
}
