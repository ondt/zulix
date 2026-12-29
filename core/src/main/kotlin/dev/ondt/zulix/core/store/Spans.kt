package dev.ondt.zulix.core.store

import dev.ondt.zulix.core.api.MessagesResult
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow

/** The end of a span that events keep current: every message up to now. */
const val LIVE = Long.MAX_VALUE

/**
 * Message IDs from [first] to [last], both included, where the store holds every message of a
 * narrow. [last] is [LIVE] while events keep it current. A span that isn't [checked] was
 * complete once, but events may have been missed since, so its rows may be stale or missing.
 */
data class Span(val first: Long, val last: Long, val checked: Boolean = true) {
    init {
        require(first in 0..last) { "Not a span: $first..$last" }
    }

    val isLive get() = last == LIVE

    operator fun contains(id: Long) = id in first..last

    override fun toString() = "[$first, ${if (isLive) "LIVE" else last}]${if (checked) "" else "?"}"
}

/**
 * The spans of one narrow: sorted, without overlaps, and with neighbours that are equally
 * [Span.checked] joined, so that two sets of the same IDs are equal. Immutable.
 */
class Spans private constructor(val list: List<Span>) {
    fun isEmpty() = list.isEmpty()

    /** The span that holds [id], if any. */
    fun find(id: Long): Span? {
        var low = 0
        var high = list.size - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            val span = list[middle]
            when {
                id < span.first -> high = middle - 1
                id > span.last -> low = middle + 1
                else -> return span
            }
        }
        return null
    }

    operator fun contains(id: Long) = find(id) != null

    /** What a fetch or a write proved. Where it overlaps what's there, [span] wins, [Span.checked] included. */
    fun add(span: Span): Spans = Spans(normalize(remove(span.first, span.last).list + span))

    fun add(spans: Spans): Spans = spans.list.fold(this) { all, span -> all.add(span) }

    /** Cuts [first] to [last] out: the store no longer knows it holds every message there. */
    fun remove(first: Long, last: Long): Spans {
        if (first > last || list.none { it.first <= last && it.last >= first }) return this
        val kept = ArrayList<Span>(list.size + 1)
        for (span in list) {
            if (span.last < first || span.first > last) {
                kept += span
                continue
            }
            if (span.first < first) kept += span.copy(last = first - 1)
            if (span.last > last) kept += span.copy(first = last + 1)
        }
        return Spans(kept)
    }

    /** Cuts single IDs out, such as messages that may have moved into the narrow unseen. */
    fun removeIds(ids: Collection<Long>): Spans = ids.fold(this) { spans, id -> spans.remove(id, id) }

    /** Keeps only what's at or above [cut], as pruning does. */
    fun clipBelow(cut: Long): Spans = if (cut <= 0) this else remove(0, cut - 1)

    /** Marks [first] to [last] as possibly stale, keeping the IDs. */
    fun markUnchecked(first: Long, last: Long): Spans {
        if (first > last) return this
        var result = this
        for (span in list) {
            val from = maxOf(span.first, first)
            val to = minOf(span.last, last)
            if (from <= to && span.checked) result = result.add(Span(from, to, checked = false))
        }
        return result
    }

    /**
     * Ends the spans that events kept current at [at], because events may be missed from
     * now on. A live span that starts above [at] holds nothing yet, so it goes.
     */
    fun close(at: Long): Spans {
        if (list.none { it.isLive }) return this
        return Spans(
            normalize(
                list.mapNotNull { span ->
                    when {
                        !span.isLive -> span
                        span.first > at -> null
                        else -> span.copy(last = at)
                    }
                },
            ),
        )
    }

    /** The IDs in both. Checked only where both are. */
    fun intersect(other: Spans): Spans {
        val result = ArrayList<Span>()
        var i = 0
        var j = 0
        while (i < list.size && j < other.list.size) {
            val a = list[i]
            val b = other.list[j]
            val first = maxOf(a.first, b.first)
            val last = minOf(a.last, b.last)
            if (first <= last) result += Span(first, last, a.checked && b.checked)
            if (a.last < b.last) i++ else j++
        }
        return Spans(normalize(result))
    }

    /** The IDs in either. Checked where either is. */
    fun union(other: Spans): Spans = EMPTY.add(unchecked()).add(other.unchecked()).add(checked()).add(other.checked())

    fun checked(): Spans = Spans(normalize(list.filter { it.checked }))

    private fun unchecked(): Spans = Spans(normalize(list.filter { !it.checked }))

    override fun equals(other: Any?) = other is Spans && other.list == list
    override fun hashCode() = list.hashCode()
    override fun toString() = list.joinToString(" ", "Spans(", ")")

    companion object {
        val EMPTY = Spans(emptyList())

        fun of(vararg spans: Span): Spans = spans.fold(EMPTY) { all, span -> all.add(span) }

        /** From rows read back as they were written. */
        fun fromSorted(spans: List<Span>): Spans = Spans(normalize(spans.sortedBy { it.first }))

        private fun normalize(spans: List<Span>): List<Span> {
            if (spans.size < 2) return spans
            val sorted = spans.sortedBy { it.first }
            val result = ArrayList<Span>(sorted.size)
            var current = sorted[0]
            for (next in sorted.subList(1, sorted.size)) {
                val touches = current.last != LIVE && next.first <= current.last + 1
                current = if (touches && next.checked == current.checked) {
                    current.copy(last = maxOf(current.last, next.last))
                } else {
                    result += current
                    next
                }
            }
            result += current
            return result
        }
    }
}

/**
 * The keys spans are kept under, one per narrow: `all`, `t7:lunch`, `d8,9`, `c7`, `mentions`,
 * `starred`, `reactions`. The combined feed has none of its own: it is `all`, less what's muted.
 *
 * Each may have two more, one for each [FileSearch], such as `images/t7:lunch`: where the store has every message of the narrow
 * that this finds, but maybe not the others.
 */
object NarrowKey {
    const val ALL = "all"
    const val MENTIONS = "mentions"
    const val STARRED = "starred"
    const val REACTIONS = "reactions"
    const val DIRECT = "direct"

    /** Followed by the user's ID. */
    const val SENT_BY = "from"

    fun of(narrow: Narrow): String = when (narrow) {
        is Narrow.InConversation -> MessageCodec.key(narrow.conversation)
        is Narrow.InChannel -> channel(narrow.channelId)
        Narrow.CombinedFeed -> ALL
        Narrow.Mentions -> MENTIONS
        Narrow.Starred -> STARRED
        Narrow.Reactions -> REACTIONS
        Narrow.AllDirect -> DIRECT
        is Narrow.SentBy -> "$SENT_BY${narrow.userId}"
        is Narrow.Search -> throw IllegalArgumentException("The store can't search")
    }

    fun channel(channelId: Int) = "c$channelId"

    /** The channel whose narrow has this [key], or null if it's another narrow's. */
    fun channelId(key: String): Int? = key.takeIf { it.startsWith("c") }?.drop(1)?.toIntOrNull()
}

/**
 * What the media viewer asks the server for, together everything it may show. The server's has:image counts images and the previews
 * of sites' videos, but not a message with only an uploaded video, which is one of the others with files. A message whose only media is
 * a link to a video file elsewhere (.mp4, .webm, .mov) is neither for the server, although it embeds the video: the viewer has it only
 * where the message is saved, and the spans don't say that it's missing.
 */
enum class FileSearch(val has: String, val hasNo: String?) {
    IMAGES(has = "image", hasNo = null),
    OTHER_FILES(has = "attachment", hasNo = "image"),
    ;

    private val prefix = "${name.lowercase()}/"

    /** Whether a message with this HTML looks like one for this. Pictures from a link's preview may too, which the server never finds. */
    fun mayFind(html: String): Boolean {
        val hasImage = Picture.containsMatchIn(html)
        return if (this == IMAGES) hasImage else !hasImage && "<video" in html
    }

    /** The key of the spans of what this finds in the narrow with [key]. */
    fun key(key: String) = prefix + key

    companion object {
        /** An image that isn't an emoji. */
        private val Picture = Regex("<img(?![^>]*\\bclass=\"[^\"]*\\bemoji\\b)")

        /** The key of the narrow whose [FileSearch] spans are under [key], or null if it's a narrow's own. */
        fun narrowKey(key: String): String? = entries.find { key.startsWith(it.prefix) }?.let { key.removePrefix(it.prefix) }
    }
}

/** What a channel's settings say about its history, as far as the narrow rules need them. */
data class ChannelHistory(
    /** Whether subscribers can read what was sent before they joined. */
    val isPublicToSubscribers: Boolean,
    /**
     * Every message sent to the channel from this ID on reached you, or null if that isn't known.
     * [LIVE] for a private channel you just joined, until the server said whether some reached you there before.
     */
    val receivedFrom: Long?,
)

/**
 * Which messages of a narrow the server's stream of all your messages holds, so that what the
 * store has of that stream counts for the narrow too. As the server's ok_to_include_history
 * (zerver/lib/narrow.py) and the web app's filter.ts: a narrow without a channel term, or with
 * an `is:` term, only ever gives messages you received. So does a channel whose history is
 * protected. A channel whose history subscribers can read also has messages from before you
 * joined, which never reached you; only from a known [ChannelHistory.receivedFrom] on did they all.
 */
fun received(narrow: Narrow, channel: (Int) -> ChannelHistory?): Spans {
    val channelId = when (narrow) {
        is Narrow.InChannel -> narrow.channelId
        is Narrow.InConversation -> (narrow.conversation as? Conversation.Topic)?.channelId
        else -> null
    } ?: return Spans.of(Span(0, LIVE))
    val history = channel(channelId) ?: return Spans.EMPTY
    history.receivedFrom?.let { return Spans.of(Span(it, LIVE)) }
    return if (history.isPublicToSubscribers) Spans.EMPTY else Spans.of(Span(0, LIVE))
}

/**
 * The IDs where the store has every message of a narrow, so that it can show them without
 * asking the server: the narrow's [own] spans, and the [all]-messages spans where those hold
 * the narrow's messages too. Only checked spans count; the others are shown only once verified.
 */
fun trusted(own: Spans, all: Spans, received: Spans): Spans = own.checked().union(all.checked().intersect(received))

/**
 * The IDs a fetch's answer proves the store has every message of its narrow in, or null if it
 * proves nothing. The low end is 0 if it reached the oldest, else the lowest ID returned, or the
 * anchor when nothing before it was asked for. The high end is [LIVE] if it reached the newest
 * and events keep the narrow current from here on ([live]); else the highest ID returned, or the
 * anchor when nothing after it was asked for.
 *
 * [anchor] is the ID asked for, or null for "newest" or "first unread", where the answer's own
 * anchor counts.
 */
fun proven(anchor: Long?, includeAnchor: Boolean, before: Int, after: Int, result: MessagesResult, live: Boolean): Span? {
    val ids = result.messages.map { it.id }
    val anchorId = (anchor ?: result.anchor)?.takeIf { it < NO_ANCHOR }
    val low = when {
        result.foundOldest -> 0
        before == 0 && anchorId != null -> if (includeAnchor) anchorId else anchorId + 1
        else -> ids.minOrNull() ?: return null
    }
    val high = when {
        result.foundNewest && live -> LIVE
        result.foundNewest -> listOfNotNull(ids.maxOrNull(), anchorId).maxOrNull() ?: return null
        after == 0 && anchorId != null -> if (includeAnchor) anchorId else anchorId - 1
        else -> ids.maxOrNull() ?: return null
    }
    return if (low <= high) Span(low, high) else null
}

/**
 * Whether events bring every new message of [narrow], so that a span reaching the newest
 * stays complete: true for narrows of messages you receive, and channels you're in.
 */
fun isEventFed(narrow: Narrow, isSubscribed: (Int) -> Boolean): Boolean = when (narrow) {
    is Narrow.InChannel -> isSubscribed(narrow.channelId)

    is Narrow.InConversation -> when (val conversation = narrow.conversation) {
        is Conversation.Topic -> isSubscribed(conversation.channelId)
        is Conversation.Direct -> true
    }

    else -> true
}

/** What the server answers as the anchor for "newest" when there's nothing to find (LARGER_THAN_MAX_MESSAGE_ID). */
private const val NO_ANCHOR = 10_000_000_000_000_000L

/**
 * Where a window opening at [position] shows the store's messages at once, without waiting for
 * the server: from [from] up, where [trusted] is the span the store vouches for at [position].
 * Below [trusted], what shows is only what the store has, which a fetch then checks; older
 * messages come above it, and nothing shown is taken away for another set.
 */
data class Opening(val trusted: Span, val from: Long)

/**
 * How a window opens at [position], an ID or [LIVE] for the newest: from the store, or, if
 * null, from the server, with the loading screen meanwhile.
 *
 * Where a [trusted] span holds [position] the store shows it. A span that reaches the newest
 * message only does as long as events keep it so, which they do once [isCurrent]: this run
 * heard from the event queue, with what the queues of earlier runs held, or caught up. Before
 * that, and where events don't keep the newest end current (a channel you aren't in, or a span
 * a gap marked unchecked, which is never trusted), the server says. With the newest end
 * trusted, the store's messages below it show at once as far as they're [plausible], while
 * the server checks them; a span that doesn't reach the newest shows only what it vouches for.
 */
fun opening(position: Long, trusted: Spans, plausible: Spans, isCurrent: Boolean): Opening? {
    val span = trusted.find(position) ?: return null
    if (!span.isLive) return Opening(span, span.first)
    if (!isCurrent) return null
    val from = plausible.find(span.first)?.first ?: span.first
    return Opening(span, minOf(from, span.first))
}
