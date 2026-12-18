package dev.ondt.zulix.core

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.session.ZulipSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/** What the recent conversations view needs from a session: senders from the saved history and live events, topic visibility. */
@OptIn(ExperimentalCoroutinesApi::class)
class RecentSessionTest {
    private val lunch = Conversation.Topic(7, "lunch")
    private val other = Conversation.Topic(7, "other")

    private fun test(prepare: FakeServer.() -> Unit = {}, body: suspend TestScope.(FakeServer, ZulipSession) -> Unit) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val server = FakeServer(dispatcher).apply(prepare)
        val session = ZulipSession(server.api, backgroundScope, dispatcher)
        backgroundScope.launch { session.run() }
        runCurrent()
        body(server, session)
    }

    @Test fun sendersComeFromTheHistoryAndNewMessages() = test({
        history += topicMessage(100, sender = 8)
        history += topicMessage(101, sender = 9)
        history += topicMessage(102, sender = 8)
        history += topicMessage(103, topic = "other", sender = 5)
    }) { server, session ->
        assertEquals(listOf(8, 9), session.history.senders.value[lunch])
        assertEquals(listOf(5), session.history.senders.value[other])
        server.push("""{"type":"message","message":${server.topicMessage(110, sender = 9)},"flags":[]}""")
        runCurrent()
        assertEquals(listOf(9, 8), session.history.senders.value[lunch])
    }

    @Test fun topicVisibilityShowsAtOnceAndGoesToTheServer() = test { server, session ->
        session.setTopicVisibility(lunch, TopicVisibility.FOLLOWED)
        assertEquals(TopicVisibility.FOLLOWED, session.state.value!!.visibility(lunch))
        val request = server.requests.last { it.first == "POST users/me/user_topics" }.second
        assertEquals(mapOf("stream_id" to "7", "topic" to "lunch", "visibility_policy" to "3"), request)
    }

    @Test fun topicVisibilityComesBackWhenTheServerRefuses() = test({
        failures += "POST users/me/user_topics" to FakeServer.HttpResponseSpec(400, """{"result":"error","msg":"no","code":"BAD_REQUEST"}""")
    }) { _, session ->
        val result = runCatching { session.setTopicVisibility(lunch, TopicVisibility.MUTED) }
        assertTrue(result.isFailure)
        assertEquals(TopicVisibility.INHERIT, session.state.value!!.visibility(lunch))
    }

    @Test fun theCountMarksATopicReadAtOnceAndOnTheServerAsANarrow() = test({
        unread = """{"streams":[{"stream_id":7,"topic":"lunch","unread_message_ids":[1,2,3]},
            {"stream_id":7,"topic":"other","unread_message_ids":[4]}]}"""
    }) { server, session ->
        session.markConversationRead(lunch)
        runCurrent()
        assertEquals(0, session.state.value!!.unreads.count(lunch))
        assertEquals(1, session.state.value!!.unreads.count(other))
        val narrow = server.requests.single { it.first == "POST messages/flags/narrow" }.second
        assertEquals("""[{"operator":"channel","operand":7},{"operator":"topic","operand":"lunch"}]""", narrow["narrow"])
        assertEquals(listOf("add", "read"), listOf(narrow["op"], narrow["flag"]))
        advanceTimeBy(5.seconds)
        assertTrue(server.requests.none { it.first == "POST messages/flags" })
    }

    @Test fun whenTheNarrowFailsTheKnownMessagesAreMarkedOneByOne() = test({
        unread = """{"streams":[{"stream_id":7,"topic":"lunch","unread_message_ids":[1,2]}]}"""
        failures += "POST messages/flags/narrow" to FakeServer.HttpResponseSpec(502, "<html>")
    }) { server, session ->
        session.markConversationRead(lunch)
        runCurrent()
        assertEquals(0, session.state.value!!.unreads.count(lunch))
        advanceTimeBy(5.seconds)
        assertEquals("[1,2]", server.requests.single { it.first == "POST messages/flags" }.second["messages"])
    }

    @Test fun theCountMarksADirectConversationsKnownMessagesRead() = test({
        unread = """{"pms":[{"other_user_id":8,"unread_message_ids":[4,5]}],"streams":[{"stream_id":7,"topic":"lunch","unread_message_ids":[1]}]}"""
    }) { server, session ->
        session.markConversationRead(Conversation.Direct.of(listOf(8), 5))
        runCurrent()
        assertEquals(0, session.state.value!!.unreads.count(Conversation.Direct.of(listOf(8), 5)))
        assertEquals(1, session.state.value!!.unreads.count(lunch))
        advanceTimeBy(5.seconds)
        assertEquals("[4,5]", server.requests.single { it.first == "POST messages/flags" }.second["messages"])
        assertTrue(server.requests.none { it.first == "POST messages/flags/narrow" })
    }
}
