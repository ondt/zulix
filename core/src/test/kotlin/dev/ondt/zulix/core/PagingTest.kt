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
        fun open(narrow: Narrow, anchor: Anchor = Anchor.Newest): Pair<MessageWindow, Job> {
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
