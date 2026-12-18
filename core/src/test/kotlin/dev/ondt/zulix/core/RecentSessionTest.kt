package dev.ondt.zulix.core

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.session.ZulipSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
