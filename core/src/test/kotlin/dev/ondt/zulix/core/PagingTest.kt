package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.MessageWindow
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.store.InMemoryMessageDb
import dev.ondt.zulix.core.store.LIVE
import dev.ondt.zulix.core.store.Span
import dev.ondt.zulix.core.store.Spans
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Paging a window: the next server page is fetched ahead near the edge of what the store has,
 * and the combined feed reads past muted conversations. You are user 5; channel 7 is "design".
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PagingTest {
    private val lunch = Conversation.Topic(7, "lunch")

    private class Fixture(val server: FakeServer, val session: ZulipSession, val scope: TestScope) {
        fun settle(time: Duration = 5.seconds) {
            scope.advanceTimeBy(time)
            scope.runCurrent()
        }

        /** As a screen does: for as long as the returned job lives. */
        fun open(narrow: Narrow, anchor: Anchor.Opening = Anchor.Newest): Pair<MessageWindow, Job> {
            val job = Job(scope.backgroundScope.coroutineContext[Job])
            return session.openFeed(narrow, anchor, scope.backgroundScope + job) to job
        }

        fun feedFetches() = server.requests.filter { it.first == "GET messages" && "anchor" in it.second && "narrow" in it.second }
            .map { it.second }

        /** The anchors of feed fetches so far. */
        fun anchors() = feedFetches().map { it.getValue("anchor") }

        fun MessageWindow.shown() = state.value.messages.map { it.id }
    }

    private fun test(prepare: FakeServer.() -> Unit = {}, body: suspend Fixture.() -> Unit) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val server = FakeServer(dispatcher).apply(prepare)
        val session = ZulipSession(server.api, backgroundScope, dispatcher, messageDb = InMemoryMessageDb())
        backgroundScope.launch { session.run() }
        runCurrent()
        Fixture(server, session, this).body()
    }

    /** Topic lunch has messages 1 to [count] on the server, none of which the store has. */
    private fun FakeServer.lunchOf(count: Long) {
        for (id in 1..count) pages[id] = topicMessage(id)
    }

    // region Fetching ahead

    @Test fun nearTheOldestKnownTheNextOlderPageIsFetchedAheadAndPagingThereNeedsNoSpinner() = test({ lunchOf(300) }) {
        val (window, _) = open(Narrow.InConversation(lunch))
        var spinners = 0
        window.state.onEach { if (it.isLoadingOlder) spinners++ }.launchIn(scope.backgroundScope)
        settle()
        assertEquals((251L..300L).toList(), window.shown())
        assertEquals("opening, then the page ahead", listOf("newest", "251"), anchors())
        assertEquals("100", feedFetches().last()["num_before"])
        // The page ahead is saved and known, but shows only once the window pages there.
        assertTrue(session.store.trusted(Narrow.InConversation(lunch), session.state.value!!).find(151) != null)
        window.loadOlder()
        settle()
        assertEquals((151L..300L).toList(), window.shown())
        assertEquals(0, spinners)
        assertEquals("and the next one", listOf("newest", "251", "151"), anchors())
    }

    @Test fun aWindowOpeningInTheMiddleFetchesAheadOnBothSidesOneAtATime() = test({ lunchOf(300) }) {
        val (window, _) = open(Narrow.InConversation(lunch), Anchor.At(100))
        settle()
        assertEquals((51L..200L).toList(), window.shown())
        assertEquals("opening, older ahead, then newer ahead", listOf("100", "51", "200"), anchors())
        assertEquals(1, server.mostFeedsInFlight)
        window.loadNewer()
        settle()
        assertEquals((51L..300L).toList(), window.shown())
        window.loadOlder()
        settle()
        assertEquals((1L..300L).toList(), window.shown())
        assertTrue(window.state.value.hasOldest)
        assertEquals("nothing more to fetch", listOf("100", "51", "200"), anchors())
    }

    @Test fun pagingWhileThePageAheadIsOnItsWayWaitsForIt() = test({
        lunchOf(300)
        holdPages = CompletableDeferred()
    }) {
        val (window, _) = open(Narrow.InConversation(lunch))
        settle()
        assertEquals(listOf("newest", "251"), anchors())
        window.loadOlder()
        settle()
        assertTrue(window.state.value.isLoadingOlder)
        assertEquals("asked once", listOf("newest", "251"), anchors())
        server.holdPages!!.complete(Unit)
        settle()
        assertFalse(window.state.value.isLoadingOlder)
        assertEquals((151L..300L).toList(), window.shown())
        assertEquals(1, server.mostFeedsInFlight)
        assertEquals("then the next page ahead", listOf("newest", "251", "151"), anchors())
    }

    @Test fun closingTheWindowCancelsThePageAhead() = test({
        lunchOf(300)
        holdPages = CompletableDeferred()
    }) {
        val (_, job) = open(Narrow.InConversation(lunch))
        settle()
        assertEquals(listOf("newest", "251"), anchors())
        job.cancel()
        server.holdPages!!.complete(Unit)
        settle()
        assertEquals("nothing of it saved", Spans.of(Span(251, LIVE)), session.store.spans.value["t7:lunch"])
        assertEquals(listOf("newest", "251"), anchors())
    }

    @Test fun windowsThatOnlyMakeANarrowReadyStopAtTheirOpeningPage() = test({ lunchOf(300) }) {
        session.ensureReady(listOf(Narrow.InConversation(lunch)))
        settle(10.seconds)
        // Besides asking the channel which of its messages reached you.
        fun ofLunch() = feedFetches().filter { "lunch" in it.getValue("narrow") }.map { it.getValue("anchor") }
        assertEquals(listOf("first_unread"), ofLunch())
        settle(10.seconds)
        assertEquals(listOf("first_unread"), ofLunch())
    }

    // endregion

    // region The combined feed

    /** Lunch has [lunch] and 301 to 310; muted topic "noise" has everything between. */
    private fun FakeServer.mostlyMuted(lunch: LongRange) {
        moreState = ""","user_topics":[{"stream_id":7,"topic_name":"noise","last_updated":1,"visibility_policy":1}]"""
        for (id in 1L..310L) history += topicMessage(id, topic = if (id in lunch || id > 300) "lunch" else "noise")
    }

    @Test fun theCombinedFeedReadsPastMutedMessagesUntilItHasAPage() = test({ mostlyMuted(1L..60L) }) {
        val (window, _) = open(Narrow.CombinedFeed)
        settle()
        // 50 before the newest: 301 to 310, then 40 of lunch below 250 muted ones.
        assertEquals((21L..60L).toList() + (301L..310L).toList(), window.shown())
        assertFalse(window.state.value.hasOldest)
        window.loadOlder()
        settle()
        assertEquals((1L..60L).toList() + (301L..310L).toList(), window.shown())
        assertTrue(window.state.value.hasOldest)
        assertEquals("all from the store", emptyList<String>(), anchors())
    }

    @Test fun theCombinedFeedReadsNewerPastMutedMessagesToo() = test({ mostlyMuted(1L..10L) }) {
        val (window, _) = open(Narrow.CombinedFeed, Anchor.At(1))
        settle()
        assertEquals((1L..10L).toList() + (301L..310L).toList(), window.shown())
        assertTrue(window.state.value.hasNewest)
        assertEquals(emptyList<String>(), anchors())
    }

    // endregion
}
