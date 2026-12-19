package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.ApiMessage
import dev.ondt.zulix.core.api.MessagesResult
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.store.ChannelHistory
import dev.ondt.zulix.core.store.LIVE
import dev.ondt.zulix.core.store.NarrowKey
import dev.ondt.zulix.core.store.Span
import dev.ondt.zulix.core.store.Spans
import dev.ondt.zulix.core.store.isEventFed
import dev.ondt.zulix.core.store.proven
import dev.ondt.zulix.core.store.received
import dev.ondt.zulix.core.store.trusted
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The ranges of message IDs where the store holds every message of a narrow. */
class SpansTest {
    private fun spans(vararg spans: Span) = Spans.of(*spans)
    private fun s(first: Long, last: Long, checked: Boolean = true) = Span(first, last, checked)

    // region Joining and cutting

    @Test fun joinsOverlappingAndAdjacentSpans() {
        assertEquals(spans(s(10, 40)), spans(s(10, 20)).add(s(21, 30)).add(s(25, 40)))
        assertEquals(listOf(s(10, 20), s(22, 30)), spans(s(10, 20)).add(s(22, 30)).list)
        assertEquals(spans(s(0, LIVE)), spans(s(10, 20)).add(s(0, 9)).add(s(15, LIVE)))
        assertEquals(spans(s(5, 50)), spans(s(10, 20), s(30, 40)).add(s(5, 50)))
    }

    @Test fun whatIsAddedDecidesWhetherItIsChecked() {
        val stale = spans(s(10, 40, checked = false))
        assertEquals(listOf(s(10, 19, false), s(20, 30), s(31, 40, false)), stale.add(s(20, 30)).list)
        // Unchecked and checked neighbours stay apart, so that equal sets are equal.
        assertEquals(listOf(s(10, 19), s(20, 30, false)), spans(s(10, 30)).add(s(20, 30, false)).list)
        assertEquals(spans(s(10, 30)), spans(s(10, 30)).add(s(20, 30, false)).add(s(20, 30)))
    }

    @Test fun cutsHolesAndClips() {
        val all = spans(s(10, 40), s(50, LIVE))
        assertEquals(listOf(s(10, 19), s(31, 40), s(50, LIVE)), all.remove(20, 30).list)
        assertEquals(listOf(s(10, 14), s(16, 40), s(50, LIVE)), all.removeIds(listOf(15, 45)).list)
        assertEquals(listOf(s(35, 40), s(50, LIVE)), all.clipBelow(35).list)
        assertEquals(all, all.clipBelow(0))
        assertEquals(Spans.EMPTY, all.remove(0, LIVE))
    }

    @Test fun findsTheSpanOfAnId() {
        val all = spans(s(10, 20), s(30, 40, false), s(50, LIVE))
        assertEquals(s(30, 40, false), all.find(35))
        assertNull(all.find(25))
        assertTrue(1_000_000L in all)
        assertFalse(9L in all)
    }

    @Test fun closingEndsWhatEventsKeptCurrent() {
        assertEquals(spans(s(10, 99)), spans(s(10, LIVE)).close(99))
        assertEquals(spans(s(10, 20)), spans(s(10, 20), s(150, LIVE)).close(99))
        assertEquals(spans(s(10, 20)), spans(s(10, 20)).close(5))
    }

    @Test fun markingUncheckedKeepsTheIds() {
        val all = spans(s(0, 100), s(200, LIVE))
        assertEquals(listOf(s(0, 49, false), s(50, 100), s(200, LIVE)), all.markUnchecked(0, 49).list)
        assertEquals(listOf(s(0, 100, false), s(200, 300, false), s(301, LIVE)), all.markUnchecked(0, 300).list)
        assertEquals(all.markUnchecked(0, 49), all.markUnchecked(0, 49).markUnchecked(10, 20))
    }

    @Test fun intersectsAndUnites() {
        val a = spans(s(0, 100), s(200, LIVE))
        val b = spans(s(50, 250, false))
        assertEquals(listOf(s(50, 100, false), s(200, 250, false)), a.intersect(b).list)
        assertEquals(listOf(s(0, 100), s(101, 199, false), s(200, LIVE)), a.union(b).list)
        assertEquals(a.union(b), b.union(a))
        assertEquals(spans(s(0, 100), s(200, LIVE)), a.checked())
        assertEquals(Spans.EMPTY, b.checked())
    }

    // endregion

    // region Which narrows the stream of all messages covers

    private val lunch = Narrow.InConversation(Conversation.Topic(7, "lunch"))
    private val channel = Narrow.InChannel(7)
    private val direct = Narrow.InConversation(Conversation.Direct.of(listOf(8), 5))

    @Test fun narrowsOfWhatYouReceivedGetEverything() {
        val none: (Int) -> ChannelHistory? = { null }
        for (narrow in listOf(direct, Narrow.Mentions, Narrow.Starred, Narrow.Reactions, Narrow.CombinedFeed)) {
            assertEquals(narrow.toString(), spans(s(0, LIVE)), received(narrow, none))
        }
    }

    @Test fun protectedHistoryGetsEverythingSharedHistoryOnlyWhatIsKnown() {
        val protected = ChannelHistory(isPublicToSubscribers = false, receivedFrom = null)
        val shared = ChannelHistory(isPublicToSubscribers = true, receivedFrom = null)
        val joined = ChannelHistory(isPublicToSubscribers = true, receivedFrom = 500)
        for (narrow in listOf(lunch, channel)) {
            assertEquals(spans(s(0, LIVE)), received(narrow) { protected })
            assertEquals(Spans.EMPTY, received(narrow) { shared })
            assertEquals(spans(s(500, LIVE)), received(narrow) { joined })
            // A channel you're not in: its settings aren't known, so nothing is.
            assertEquals(Spans.EMPTY, received(narrow) { null })
        }
    }

    @Test fun trustedIsTheNarrowsOwnSpansAndWhatTheStreamCovers() {
        val all = spans(s(100, 199, checked = false), s(200, LIVE))
        val own = spans(s(10, 50), s(60, 70, checked = false))
        assertEquals(spans(s(10, 50), s(200, LIVE)), trusted(own, all, spans(s(0, LIVE))))
        assertEquals(spans(s(10, 50), s(300, LIVE)), trusted(own, all, spans(s(300, LIVE))))
        assertEquals(spans(s(10, 50)), trusted(own, all, Spans.EMPTY))
    }

    @Test fun keysAreStableAndIgnoreTopicCase() {
        assertEquals("t7:lunch", NarrowKey.of(Narrow.InConversation(Conversation.Topic(7, "Lunch"))))
        assertEquals("d8,9", NarrowKey.of(Narrow.InConversation(Conversation.Direct.of(listOf(9, 8, 5), 5))))
        assertEquals("c7", NarrowKey.of(channel))
        assertEquals(
            listOf("all", "mentions", "starred", "reactions"),
            listOf(Narrow.CombinedFeed, Narrow.Mentions, Narrow.Starred, Narrow.Reactions).map(NarrowKey::of),
        )
    }

    @Test fun eventsFeedChannelsOnlyWhileSubscribed() {
        assertTrue(isEventFed(direct) { false })
        assertTrue(isEventFed(Narrow.Starred) { false })
        assertTrue(isEventFed(lunch) { it == 7 })
        assertFalse(isEventFed(channel) { it == 8 })
    }

    // endregion

    // region What a fetch proves

    private fun result(vararg ids: Long, oldest: Boolean = false, newest: Boolean = false, anchor: Long? = null) = MessagesResult(ids.map(::message), anchor, oldest, newest)

    private fun message(id: Long) = ApiMessage(id, "stream", 7, "lunch", JsonPrimitive("design"), 8, "Aaron", null, "", 0)

    @Test fun aFetchProvesFromItsLowestToItsHighest() {
        assertEquals(s(10, 30), proven(20, true, 50, 50, result(10, 20, 30), live = true))
        assertEquals(s(0, 30), proven(20, true, 50, 50, result(10, 20, 30, oldest = true), live = true))
        assertEquals(s(10, LIVE), proven(20, true, 50, 50, result(10, 20, 30, newest = true), live = true))
        // Not kept current by events: only as far as it went.
        assertEquals(s(10, 30), proven(20, true, 50, 50, result(10, 20, 30, newest = true), live = false))
    }

    @Test fun anAnchorBoundsWhatWasntAskedFor() {
        // Older messages only: up to the anchor, which itself may not belong to the narrow.
        assertEquals(s(10, 25), proven(25, true, 50, 0, result(10, 20), live = true))
        assertEquals(s(10, 24), proven(25, false, 50, 0, result(10, 20), live = true))
        assertEquals(s(26, 40), proven(25, false, 0, 50, result(30, 40), live = true))
        assertEquals(s(25, 40), proven(25, true, 0, 50, result(30, 40), live = true))
    }

    @Test fun newestAndFirstUnreadUseTheAnswersAnchor() {
        assertEquals(s(10, LIVE), proven(null, true, 50, 0, result(10, 20, newest = true, anchor = 20), live = true))
        // Nothing found: the server answers with an anchor beyond every ID.
        assertEquals(
            s(0, LIVE),
            proven(
                null,
                true,
                50,
                0,
                result(oldest = true, newest = true, anchor = 10_000_000_000_000_000),
                live = true,
            ),
        )
        assertNull(proven(null, true, 50, 0, result(newest = true, anchor = 10_000_000_000_000_000), live = false))
    }

    @Test fun anEmptyAnswerInTheMiddleProvesNothing() {
        assertNull(proven(25, true, 50, 50, result(), live = true))
        assertEquals(s(0, 25), proven(25, true, 50, 0, result(oldest = true), live = true))
    }

    // endregion
}
