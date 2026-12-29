package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.FeedWindow
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.store.InMemoryMessageDb
import dev.ondt.zulix.core.store.LIVE
import dev.ondt.zulix.core.store.Span
import dev.ondt.zulix.core.store.Spans
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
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

/** The views kept ready to open at once: the tabs, the conversations opened last, the newest direct ones. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadySetTest {
    private val lunch = Conversation.Topic(7, "lunch")

    private inner class Fixture(val scope: TestScope, prepare: FakeServer.() -> Unit) {
        val dispatcher = StandardTestDispatcher(scope.testScheduler)
        val server = FakeServer(dispatcher).apply(prepare)
        val db = InMemoryMessageDb()
        private var running: CoroutineScope? = null
        lateinit var session: ZulipSession

        fun start() {
            val running = CoroutineScope(scope.backgroundScope.coroutineContext + Job(scope.backgroundScope.coroutineContext[Job]))
            this.running = running
            session = ZulipSession(server.api, running, dispatcher, messageDb = db)
            running.launch { session.run() }
            scope.runCurrent()
        }

        fun stop() {
            running?.cancel()
            scope.runCurrent()
        }

        fun settle(time: Duration = Duration.ZERO) {
            if (time > Duration.ZERO) scope.advanceTimeBy(time)
            scope.runCurrent()
        }

        /**
         * The narrows of feed fetches so far, by a word that names them, but for asking a channel
         * which of its messages reached you, which [probes] has.
         */
        fun feedFetches(): List<String> = server.requests
            .filter { it.first == "GET messages" && "anchor" in it.second && "narrow" in it.second && !isProbe(it.second) }
            .map { (_, params) -> words.firstOrNull { "\"$it\"" in params.getValue("narrow") } ?: params.getValue("narrow") }

        private fun isProbe(params: Map<String, String>) = params["anchor"] == "newest" && params["num_before"] == "100" &&
            params.getValue("narrow").startsWith("""[{"operator":"channel"""") && "topic" !in params.getValue("narrow")

        /** The channels asked which of their messages reached you. */
        fun probes(): List<String> = server.requests.filter { it.first == "GET messages" && "narrow" in it.second && isProbe(it.second) }
            .map { Regex("\"operand\":(\\d+)").find(it.second.getValue("narrow"))!!.groupValues[1] }

        /** As a screen does: for as long as the returned job lives. */
        fun open(narrow: Narrow): Pair<FeedWindow, Job> {
            val job = Job(scope.backgroundScope.coroutineContext[Job])
            return session.openFeed(narrow, Anchor.FirstUnread, scope.backgroundScope + job) to job
        }
    }

    private fun test(prepare: FakeServer.() -> Unit = {}, body: suspend Fixture.() -> Unit) = runTest {
        Fixture(this, prepare).apply { start() }.body()
    }

    @Test fun waitsForTheCatchUpAndAFewSeconds() = test({ holdHistory = CompletableDeferred() }) {
        session.ensureReady(listOf(Narrow.InChannel(7)))
        settle(10.seconds)
        assertEquals("the catch-up is still out", emptyList<String>(), feedFetches())
        server.holdHistory!!.complete(Unit)
        settle(2.seconds)
        assertEquals(emptyList<String>(), feedFetches())
        settle(2.seconds)
        assertEquals(listOf("channel"), feedFetches())
    }

    @Test fun whatTheStoreCoversNeedsNoRequestAndOpensAtOnce() = test({
        history += topicMessage(3, flags = "\"mentioned\",\"read\"")
        history += topicMessage(4, flags = "\"mentioned\"")
        unread = """{"streams":[{"stream_id":7,"topic":"lunch","unread_message_ids":[4]}],"mentions":[4]}"""
    }) {
        session.ensureReady(listOf(Narrow.Mentions, Narrow.Reactions, Narrow.CombinedFeed))
        settle(10.seconds)
        assertEquals(emptyList<String>(), feedFetches())
        val (window, job) = open(Narrow.Mentions)
        // From the first frame, before it read the store.
        assertTrue(window.state.value.isLoaded)
        assertEquals(listOf(3L, 4L), window.state.value.messages.map { it.id })
        assertEquals("opens at the first unread", 4L, window.state.value.initialAnchor)
        settle(1.seconds)
        assertEquals(listOf(3L, 4L), window.state.value.messages.map { it.id })
        job.cancel()
        assertEquals(emptyList<String>(), feedFetches())
    }

    @Test fun aChannelIsAskedOnceAndThenOpensFromTheStore() = test({
        feeds["channel"] = listOf(topicMessage(3))
        direct[3] = topicMessage(3)
    }) {
        session.ensureReady(listOf(Narrow.InChannel(7)))
        settle(10.seconds)
        assertEquals(listOf("channel"), feedFetches())
        val (window, _) = open(Narrow.InChannel(7))
        assertTrue(window.state.value.isLoaded)
        settle(1.seconds)
        assertEquals(listOf(3L), window.state.value.messages.map { it.id })
        assertTrue(window.state.value.hasNewest)
        assertEquals(listOf("channel"), feedFetches())
    }

    @Test fun conversationsOpenedLastAreReadyAfterARestart() = test({
        history += topicMessage(3)
        feeds["lunch"] = listOf(topicMessage(3))
    }) {
        settle(10.seconds)
        val (_, job) = open(Narrow.InConversation(lunch))
        settle(1.seconds)
        job.cancel()
        stop()
        start()
        session.ensureReady(emptyList())
        settle(10.seconds)
        val (window, _) = open(Narrow.InConversation(lunch))
        assertTrue(window.state.value.isLoaded)
        assertEquals(listOf(3L), window.state.value.messages.map { it.id })
    }

    @Test fun theNewestDirectConversationsAreReady() = test({
        history += directMessage(5)
        moreState = ""","recent_private_conversations":[{"user_ids":[8],"max_message_id":5}]"""
    }) {
        session.ensureReady(emptyList())
        settle(10.seconds)
        val (window, _) = open(Narrow.InConversation(Conversation.Direct.of(listOf(8), 5)))
        assertTrue(window.state.value.isLoaded)
        assertEquals(listOf(5L), window.state.value.messages.map { it.id })
        assertEquals(emptyList<String>(), feedFetches())
    }

    @Test fun starredMessagesOlderThanTheHistoryAreFetchedById() = test({
        direct[2] = topicMessage(2, flags = "\"starred\",\"read\"")
        history += topicMessage(9)
        // Protected history: all your messages hold all of the channel's, so it isn't asked about.
        moreState = ""","starred_messages":[2],"subscriptions":[{"stream_id":7,"name":"design","color":"#76ce90",""" +
            """"history_public_to_subscribers":false}]"""
    }) {
        session.ensureReady(listOf(Narrow.Starred))
        settle(10.seconds)
        assertEquals(listOf("[2]"), server.requests.filter { "message_ids" in it.second }.map { it.second["message_ids"] })
        assertEquals(Spans.of(Span(0, LIVE)), session.store.spans.value["starred"])
        val (window, _) = open(Narrow.Starred)
        settle(1.seconds)
        assertEquals(listOf(2L), window.state.value.messages.map { it.id })
        assertEquals(emptyList<String>(), feedFetches())
    }

    @Test fun conversationsWithUnreadMessagesAndTheNewestOfRecentAreReadyToo() = test({
        // Protected history: all your messages hold all of the channel's.
        moreState = ""","subscriptions":[{"stream_id":7,"name":"design","color":"#76ce90","history_public_to_subscribers":false}]"""
        history += topicMessage(1, topic = "old", flags = "\"read\"")
        history += topicMessage(2, topic = "unread")
        for (i in 0L until 25) history += topicMessage(10 + i, topic = "t$i", flags = "\"read\"")
        unread = """{"streams":[{"stream_id":7,"topic":"unread","unread_message_ids":[2]}],"mentions":[]}"""
    }) {
        session.ensureReady(emptyList())
        settle(20.seconds)
        assertTrue("making ready marks nothing read", server.requests.none { it.first.startsWith("POST messages/flags") })
        fun isReady(topic: String) = open(Narrow.InConversation(Conversation.Topic(7, topic))).first.state.value.isLoaded
        // From the first frame, as what made them ready showed them.
        assertTrue("unread", isReady("unread"))
        assertTrue("the newest of Recent", isReady("t24"))
        assertTrue("the 20th newest of Recent", isReady("t5"))
        assertFalse("not among the 20 newest", isReady("t4"))
        assertFalse(isReady("old"))
        assertEquals(emptyList<String>(), feedFetches())
        assertEquals(emptyList<String>(), probes())
    }

    @Test fun aChannelWhoseHistoryIsPublicIsAskedOnceWhatReachedYou() = test({
        history += topicMessage(3)
        feeds["channel"] = listOf(topicMessage(3))
    }) {
        session.ensureReady(emptyList())
        settle(20.seconds)
        assertEquals(listOf("7"), probes())
        assertEquals(mapOf(7 to 0L), session.store.receivedFrom.value)
        // So that its topics open from the store.
        assertEquals(emptyList<String>(), feedFetches())
        val (window, _) = open(Narrow.InConversation(lunch))
        settle()
        assertEquals(listOf(3L), window.state.value.messages.map { it.id })
        assertEquals(emptyList<String>(), feedFetches())
    }

    private companion object {
        val words = listOf("mentioned", "reaction", "starred", "home", "lunch", "channel")
    }
}
