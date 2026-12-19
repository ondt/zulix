package dev.ondt.zulix.core

import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.store.InMemoryMessageDb
import dev.ondt.zulix.core.store.ListedTopic
import dev.ondt.zulix.core.store.ShownTopics
import dev.ondt.zulix.core.store.TopicList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** A channel's list of topics: saved, shown at once, fetched quietly, kept current by events. You are user 5; channel 7 is "design". */
@OptIn(ExperimentalCoroutinesApi::class)
class TopicListTest {
    private inner class Fixture(val scope: TestScope, prepare: FakeServer.() -> Unit) {
        val dispatcher = StandardTestDispatcher(scope.testScheduler)
        val server = FakeServer(dispatcher).apply(prepare)
        val db = InMemoryMessageDb()
        private var running: CoroutineScope? = null
        lateinit var session: ZulipSession

        /** What the screen of channel 7's topics is shown. */
        var shown: TopicList? = null

        /** What it shows as its topics, the saved history's included. */
        var onScreen: ShownTopics? = null

        fun start() {
            val running = CoroutineScope(scope.backgroundScope.coroutineContext + Job(scope.backgroundScope.coroutineContext[Job]))
            this.running = running
            session = ZulipSession(server.api, running, dispatcher, messageDb = db)
            running.launch { session.run() }
            running.launch { session.topicList(7).collect { shown = it } }
            running.launch { session.shownTopics(7).collect { onScreen = it } }
            scope.runCurrent()
        }

        fun stop() {
            running?.cancel()
            shown = null
            onScreen = null
            scope.runCurrent()
        }

        fun settle(time: Duration = 5.seconds) {
            scope.advanceTimeBy(time)
            scope.runCurrent()
        }

        fun refresh() {
            scope.backgroundScope.launch { session.refreshTopicList(7, learn = false) }
            settle()
        }

        /** How the refresh went: the failure, or null. */
        fun tryRefresh(): Throwable? {
            var failure: Throwable? = null
            scope.backgroundScope.launch {
                try {
                    session.refreshTopicList(7, learn = false)
                } catch (e: Exception) {
                    failure = e
                }
            }
            settle()
            return failure
        }

        fun listFetches() = server.requests.count { it.first == "GET users/me/7/topics" }

        val names get() = shown?.topics?.map { it.name to it.maxId }
        val onScreenNames get() = onScreen?.topics?.map { it.name to it.maxId }
    }

    private fun test(prepare: FakeServer.() -> Unit = {}, body: suspend Fixture.() -> Unit) = runTest {
        Fixture(this, prepare).apply { start() }.body()
    }

    private fun move(ids: List<Long>, from: String, to: String, mode: String) = """{"type":"update_message","message_id":${ids.first()},"message_ids":$ids,"stream_id":7,"orig_subject":"$from",""" +
        """"subject":"$to","propagate_mode":"$mode","flags":[]}"""

    private fun delete(id: Long) = """{"type":"delete_message","message_ids":[$id],"message_type":"stream","stream_id":7,"topic":"x"}"""

    @Test fun aSavedListShowsAtOnceAndIsFetchedAgainOnlyWhenItMayBeOutOfDate() = test({
        history += topicMessage(1)
        history += topicMessage(2)
        history += topicMessage(3, topic = "dinner")
    }) {
        settle()
        assertNull("nothing saved yet: the loading screen", shown)
        refresh()
        assertEquals(listOf("dinner" to 3L, "lunch" to 2L), names)
        refresh()
        assertEquals("events kept it current since", 1, listFetches())
        stop()
        start()
        // Before the server is asked.
        assertEquals(listOf("dinner" to 3L, "lunch" to 2L), names)
        refresh()
        assertEquals("a new connection may have missed something", 2, listFetches())
    }

    @Test fun eventsKeepItCurrent() = test({
        history += topicMessage(1)
        history += topicMessage(2)
        history += topicMessage(3, topic = "dinner")
        history += topicMessage(4, topic = "tea")
    }) {
        settle()
        refresh()
        server.newMessage(5, topic = "lunch")
        server.newMessage(6, topic = "breakfast")
        settle()
        assertEquals(listOf("breakfast" to 6L, "lunch" to 5L, "tea" to 4L, "dinner" to 3L), names)
        // Resolving the whole topic.
        server.push(move(listOf(1, 2, 5), "lunch", "✔ lunch", "change_all"))
        settle()
        assertEquals(listOf("breakfast" to 6L, "✔ lunch" to 5L, "tea" to 4L, "dinner" to 3L), names)
        assertEquals(false, shown!!.isStale)
        // Tea's only saved message goes: the server may have older ones, so it's asked again.
        server.topics[7] = listOf("breakfast" to 6L, "✔ lunch" to 5L, "dinner" to 3L)
        server.push(delete(4))
        settle()
        assertTrue(shown!!.isStale)
        assertEquals("shown meanwhile", listOf("breakfast" to 6L, "✔ lunch" to 5L, "tea" to 4L, "dinner" to 3L), names)
        refresh()
        assertEquals(2, listFetches())
        assertEquals(listOf("breakfast" to 6L, "✔ lunch" to 5L, "dinner" to 3L), names)
        assertEquals(false, shown!!.isStale)
    }

    @Test fun aTopicWhoseNewestMovedFallsBackToTheNewestSaved() = test({
        history += topicMessage(1)
        history += topicMessage(2)
        history += topicMessage(3, topic = "dinner")
    }) {
        settle()
        refresh()
        server.push(move(listOf(2), "lunch", "dinner", "change_one"))
        settle()
        assertEquals(listOf("dinner" to 3L, "lunch" to 1L), names)
        assertTrue("and it's checked", shown!!.isStale)
    }

    @Test fun listsOfChannelsYouAreInAreFetchedAhead() = test({
        history += topicMessage(1)
    }) {
        session.ensureReady(emptyList())
        settle(20.seconds)
        assertEquals(1, listFetches())
        assertEquals(listOf(ListedTopic("lunch", 1)), shown!!.topics)
        refresh()
        assertEquals(1, listFetches())
    }

    @Test fun withoutASavedListTheSavedHistorysTopicsShowUntilTheServersListComes() = test({
        history += topicMessage(1)
        history += topicMessage(2, topic = "dinner")
        history += topicMessage(3)
        topics[7] = listOf("lunch" to 3L, "dinner" to 2L, "older" to 0L)
        failures += "GET users/me/7/topics" to FakeServer.HttpResponseSpec(502, """{"result":"error","msg":"Bad gateway","code":"BAD"}""")
    }) {
        settle()
        assertEquals(ShownTopics(listOf(ListedTopic("lunch", 3), ListedTopic("dinner", 2)), isFromHistory = true), onScreen)
        assertTrue("the fetch failed", tryRefresh() != null)
        assertEquals("still shown", listOf("lunch" to 3L, "dinner" to 2L), onScreenNames)
        assertNull("never saved as the channel's list", db.topicList(7))
        assertNull(shown)
        // A new message's topic shows too.
        server.newMessage(4, topic = "tea")
        settle()
        assertEquals(listOf("tea" to 4L, "lunch" to 3L, "dinner" to 2L), onScreenNames)
        assertNull(db.topicList(7))
        server.topics[7] = listOf("tea" to 4L) + server.topics[7]!!
        assertNull(tryRefresh())
        assertEquals(ShownTopics(listOf(ListedTopic("tea", 4), ListedTopic("lunch", 3), ListedTopic("dinner", 2), ListedTopic("older", 0)), isFromHistory = false), onScreen)
    }

    @Test fun aSavedListWinsOverTheSavedHistory() = test({
        history += topicMessage(1)
        topics[7] = listOf("lunch" to 1L, "older" to 0L)
    }) {
        settle()
        refresh()
        stop()
        start()
        assertEquals(ShownTopics(listOf(ListedTopic("lunch", 1), ListedTopic("older", 0)), isFromHistory = false), onScreen)
    }

    @Test fun nothingSavedShowsNoTopics() = test {
        settle()
        assertEquals(ShownTopics(emptyList(), isFromHistory = true), onScreen)
    }
}
