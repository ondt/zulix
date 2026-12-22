package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.MessageWindow
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.store.HistoryLimits
import dev.ondt.zulix.core.store.InMemoryMessageDb
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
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
 * Opening a conversation whose messages are all older than the saved history, as from a list
 * of topics, Recent or a notification. The history holds 41 to 60; lunch is 1 to 30.
 * You are user 5; channel 7 is "design", Aaron is 8.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OldConversationTest {
    private val lunch = Conversation.Topic(7, "lunch")
    private val aaron = Conversation.Direct.of(listOf(8), 5)

    /** Keeps the newest 20 messages: 41 to 60. */
    private val limits = HistoryLimits(firstBatch = 10, batch = 10, minimum = 10, maximum = 20, refresh = 4, catchUp = 10)

    private class Fixture(val server: FakeServer, val session: ZulipSession, val scope: TestScope) {
        fun settle(time: Duration = 5.seconds) {
            scope.advanceTimeBy(time)
            scope.runCurrent()
        }

        /** As a screen does: for as long as the returned job lives. */
        fun open(narrow: Narrow, anchor: Anchor.Opening = Anchor.FirstUnread): Pair<MessageWindow, Job> {
            val job = Job(scope.backgroundScope.coroutineContext[Job])
            return session.openFeed(narrow, anchor, scope.backgroundScope + job) to job
        }

        fun feedFetches() = server.requests.filter { it.first == "GET messages" && "anchor" in it.second && "narrow" in it.second }

        fun MessageWindow.shown() = state.value.messages.map { it.id }
    }

    private fun test(prepare: FakeServer.() -> Unit = {}, body: suspend Fixture.() -> Unit) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val server = FakeServer(dispatcher).apply(prepare)
        val session = ZulipSession(
            server.api,
            backgroundScope,
            dispatcher,
            messageDb = InMemoryMessageDb(),
            historyLimits = limits,
            now = { (1_700_000_000L + 100) * 1000 },
        )
        backgroundScope.launch { session.run() }
        runCurrent()
        Fixture(server, session, this).body()
    }

    /** Lunch has [lunch] on the server, and the rest of 1 to 60 is in topic chat. */
    private fun FakeServer.messages(lunch: Collection<Long> = (1L..30).toList()) {
        for (id in 1L..60) {
            val message = topicMessage(id, topic = if (id in lunch) "lunch" else "chat")
            all[id] = message
            if (id in lunch) pages[id] = message
        }
    }

    /** Channel 7's history is only for those who were in it, so all your messages hold all of its. */
    private fun FakeServer.protectedChannel() {
        moreState = ""","subscriptions":[{"stream_id":7,"name":"design","color":"#76ce90","folder_id":null,""" +
            """"history_public_to_subscribers":false}]"""
    }

    private suspend fun Fixture.historyIsFrom41() {
        settle()
        assertEquals(41L, session.store.meta()!!.from)
    }

    @Test fun aTopicOlderThanTheHistoryIsFetchedAndShown() = test({
        messages()
        protectedChannel()
    }) {
        historyIsFrom41()
        val (window, _) = open(Narrow.InConversation(lunch))
        settle()
        assertEquals((1L..30).toList(), window.shown())
        assertTrue(window.state.value.isLoaded)
        assertTrue(window.state.value.hasOldest)
        assertTrue(window.state.value.hasNewest)
    }

    @Test fun itShowsNoEmptyPageWhileItAsks() = test({
        messages()
        protectedChannel()
    }) {
        historyIsFrom41()
        val (window, _) = open(Narrow.InConversation(lunch))
        var emptyAndLoaded = false
        val watch = scope.backgroundScope.launch {
            window.state.collect { if (it.isLoaded && it.messages.isEmpty()) emptyAndLoaded = true }
        }
        settle()
        watch.cancel()
        assertFalse(emptyAndLoaded)
        assertEquals((1L..30).toList(), window.shown())
    }

    @Test fun anOldTopicInAPublicChannelWhoseMessagesAllReachedYou() = test({ messages() }) {
        historyIsFrom41()
        // The whole channel once, which tells that every message of it reached you.
        val channel = open(Narrow.InChannel(7)).second
        settle()
        channel.cancel()
        assertEquals(mapOf(7 to 0L), session.store.receivedFrom.value)
        val (window, _) = open(Narrow.InConversation(lunch))
        settle()
        assertEquals((1L..30).toList(), window.shown())
    }

    @Test fun anOldDirectConversationIsFetchedAndShown() = test({
        for (id in 31L..60) all[id] = topicMessage(id, topic = "chat")
        all[20] = directMessage(20)
        direct[20] = directMessage(20)
    }) {
        historyIsFrom41()
        val (window, _) = open(Narrow.InConversation(aaron))
        settle()
        assertEquals(listOf(20L), window.shown())
    }

    @Test fun aShortOpeningPageGoesOnToOlderMessages() = test({
        messages(lunch = (1L..30) + 45 + 50)
        protectedChannel()
    }) {
        historyIsFrom41()
        val (window, _) = open(Narrow.InConversation(lunch))
        settle()
        assertEquals((1L..30) + 45 + 50, window.shown())
        assertTrue(window.state.value.hasOldest)
    }

    @Test fun reopeningShowsTheSameWithoutAskingAgain() = test({
        messages()
        protectedChannel()
    }) {
        historyIsFrom41()
        val first = open(Narrow.InConversation(lunch)).second
        settle()
        first.cancel()
        val asked = feedFetches().size
        val (window, _) = open(Narrow.InConversation(lunch))
        settle()
        assertEquals((1L..30).toList(), window.shown())
        assertEquals(asked, feedFetches().size)
    }

    @Test fun makingAnOldTopicReadyFetchesIt() = test({
        messages()
        protectedChannel()
    }) {
        historyIsFrom41()
        session.ensureReady(listOf(Narrow.InConversation(lunch)))
        settle(10.seconds)
        assertEquals(1, feedFetches().size)
        // What it remembered shows at once.
        val (window, _) = open(Narrow.InConversation(lunch))
        assertEquals((1L..30).toList(), window.shown())
        settle()
        assertEquals((1L..30).toList(), window.shown())
    }

    @Test fun anEmptyConversationTheStoreVouchesForIsAskedAboutOnce() = test({
        for (id in 1L..60) all[id] = topicMessage(id, topic = "chat")
        protectedChannel()
    }) {
        historyIsFrom41()
        val (window, _) = open(Narrow.InConversation(Conversation.Topic(7, "nothing here")))
        settle()
        assertTrue(window.state.value.isLoaded)
        assertEquals(emptyList<Long>(), window.shown())
        assertEquals(1, feedFetches().size)
    }
}
