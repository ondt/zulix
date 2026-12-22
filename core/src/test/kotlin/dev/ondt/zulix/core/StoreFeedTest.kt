package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.store.InMemoryMessageDb
import dev.ondt.zulix.core.store.LIVE
import dev.ondt.zulix.core.store.Span
import dev.ondt.zulix.core.store.Spans
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** What feeds fetch goes into the store. You are user 5; channel 7 is "design". */
@OptIn(ExperimentalCoroutinesApi::class)
class StoreFeedTest {
    private val lunch = Conversation.Topic(7, "lunch")

    private class Fixture(val server: FakeServer, val session: ZulipSession, val db: InMemoryMessageDb, val scope: TestScope) {
        fun settle(time: Duration = 5.seconds) {
            scope.advanceTimeBy(time)
            scope.runCurrent()
        }
        fun row(id: Long) = db.get(listOf(id)).singleOrNull()
        val spans get() = session.store.spans.value
        fun open(narrow: Narrow, anchor: Anchor.Opening = Anchor.Newest) = session.openFeed(narrow, anchor, scope.backgroundScope)
    }

    private fun test(prepare: FakeServer.() -> Unit = {}, body: suspend Fixture.() -> Unit) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val server = FakeServer(dispatcher).apply(prepare)
        val db = InMemoryMessageDb()
        val session = ZulipSession(server.api, backgroundScope, dispatcher, messageDb = db)
        backgroundScope.launch { session.run() }
        runCurrent()
        Fixture(server, session, db, this).body()
    }

    @Test fun aFeedsFetchIsSavedWithTheRangeItProves() = test({
        feeds["lunch"] = listOf(topicMessage(10), topicMessage(11))
    }) {
        open(Narrow.InConversation(lunch))
        settle()
        assertEquals("<p>m11</p>", row(11)!!.content)
        assertEquals(Spans.of(Span(0, LIVE)), spans["t7:lunch"])
    }

    @Test fun aWholeChannelReachingTheNewestShowsFromWhereYouReceivedEverything() = test({
        feeds["channel"] = listOf(topicMessage(10))
    }) {
        open(Narrow.InChannel(7))
        settle()
        assertEquals(mapOf(7 to 0L), session.store.receivedFrom.value)
    }

    @Test fun whatReachedYouStartsAfterTheNewestFromBeforeYouJoined() = test({
        feeds["channel"] = listOf(topicMessage(8), topicMessage(9, flags = "\"read\",\"historical\""), topicMessage(10))
    }) {
        open(Narrow.InChannel(7))
        settle()
        assertEquals(mapOf(7 to 10L), session.store.receivedFrom.value)
    }

    @Test fun savedMessagesTheFetchLacksAreCheckedById() = test({
        history += topicMessage(15)
        history += topicMessage(16)
        feeds["lunch"] = listOf(topicMessage(17))
        direct[16] = topicMessage(16, topic = "dinner")
    }) {
        settle()
        open(Narrow.InConversation(lunch))
        settle()
        assertNull("gone", row(15))
        assertEquals(Conversation.Topic(7, "dinner"), row(16)!!.conversation)
        val byId = server.requests.single { "message_ids" in it.second }.second
        assertEquals("[15,16]", byId["message_ids"])
        assertEquals("""[{"operator":"channel","operand":7}]""", byId["narrow"])
    }

    @Test fun leavingAChannelEndsWhatEventsKeptCurrent() = test({
        feeds["channel"] = listOf(topicMessage(10))
    }) {
        open(Narrow.InChannel(7))
        settle()
        assertEquals(Spans.of(Span(0, LIVE)), spans["c7"])
        server.push("""{"type":"subscription","op":"remove","subscriptions":[{"stream_id":7,"name":"design"}]}""")
        settle()
        assertEquals(Spans.of(Span(0, 10)), spans["c7"])
        assertEquals(emptyMap<Int, Long>(), session.store.receivedFrom.value)
    }

    @Test fun aDeletedChannelTakesItsMessages() = test({
        history += topicMessage(10)
        feeds["channel"] = listOf(topicMessage(10))
    }) {
        open(Narrow.InChannel(7))
        settle()
        server.push("""{"type":"stream","op":"delete","streams":[{"stream_id":7}],"stream_ids":[7]}""")
        settle()
        assertNull(row(10))
        assertNull(spans["c7"])
    }
}
