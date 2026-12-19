package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.MessageWindow
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.store.InMemoryMessageDb
import dev.ondt.zulix.core.widget.Poll
import dev.ondt.zulix.core.widget.TodoList
import dev.ondt.zulix.core.widget.Widgets
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Polls and to-do lists through the session: from the server's messages and events, and yours to it. */
@OptIn(ExperimentalCoroutinesApi::class)
class WidgetSessionTest {
    private val lunch = Conversation.Topic(7, "lunch")

    private class Fixture(val server: FakeServer, val session: ZulipSession, val db: InMemoryMessageDb, val scope: TestScope) {
        fun feed() = MessageWindow(
            session,
            Narrow.InConversation(Conversation.Topic(7, "lunch")),
            Anchor.FirstUnread,
            scope.backgroundScope,
        ).also { scope.runCurrent() }
        fun settle() = scope.runCurrent()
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

    /** A poll by Aaron, as GET /messages gives it. */
    private val pollMessage = """{"id":10,"type":"stream","stream_id":7,"subject":"lunch","display_recipient":"design","sender_id":8,
        "sender_full_name":"Aaron","content":"<p>/poll Where to?<br>\nPizza<br>\nSushi</p>","timestamp":1700000010,"flags":["read"],
        "submessages":[{"msg_type":"widget","content":"{\"widget_type\": \"poll\", \"extra_data\": {\"question\": \"Where to?\", \"options\": [\"Pizza\", \"Sushi\"]}}",
        "message_id":10,"sender_id":8,"id":31},{"msg_type":"widget","content":"{\"type\":\"vote\",\"key\":\"canned,1\",\"vote\":1}",
        "message_id":10,"sender_id":8,"id":32}]}"""

    /** A to-do list of yours. */
    private val todoMessage = """{"id":11,"type":"stream","stream_id":7,"subject":"lunch","display_recipient":"design","sender_id":5,
        "sender_full_name":"Me","content":"<p>/todo Chores</p>","timestamp":1700000011,"flags":["read"],
        "submessages":[{"msg_type":"widget","content":"{\"widget_type\": \"todo\", \"extra_data\": {\"task_list_title\": \"Chores\", \"tasks\": []}}",
        "message_id":11,"sender_id":5,"id":40}]}"""

    private fun submessageEvent(messageId: Long, id: Long, sender: Int, content: String) = """{"type":"submessage","msg_type":"widget","message_id":$messageId,"submessage_id":$id,"sender_id":$sender,
            "content":"${content.replace("\"", "\\\"")}"}"""

    private fun Fixture.widget(id: Long) = feed().state.value.messages.first { it.id == id }.let { message ->
        Widgets.of(message.senderId, message.submessages, 5, session.localSubmessages.value[id].orEmpty())
    }

    @Test fun aPollFromHistoryShowsItsVotes() = test({ history += pollMessage }) {
        val poll = widget(10) as Poll
        assertEquals("Where to?", poll.question)
        assertEquals(listOf(emptyList(), listOf(8)), poll.options.map { it.voterIds })
        assertTrue("submessage" in server.requests.first { it.first == "POST register" }.second.getValue("event_types"))
    }

    @Test fun eventsChangeTheFeedAndTheStore() = test({ history += pollMessage }) {
        val feed = feed()
        server.push(submessageEvent(10, 33, 9, """{"type":"new_option","idx":1,"option":"Tacos"}"""))
        server.push(submessageEvent(10, 34, 9, """{"type":"vote","key":"9,1","vote":1}"""))
        server.push(submessageEvent(10, 34, 9, """{"type":"vote","key":"9,1","vote":1}""")) // the same one again
        server.push(submessageEvent(99, 35, 9, """{"type":"vote","key":"9,1","vote":1}""")) // a message never fetched
        settle()
        val message = feed.state.value.messages.single()
        assertEquals(listOf(31L, 32, 33, 34), message.submessages.map { it.id })
        assertTrue(message.showsEdited) // a new option
        val poll = Widgets.of(8, message.submessages, 5) as Poll
        assertEquals(listOf("Pizza" to 0, "Sushi" to 1, "Tacos" to 1), poll.options.map { it.text to it.voterIds.size })
        // The store has them too, for the next time.
        val saved = db.get(listOf(10)).single().submessages.orEmpty()
        assertEquals(4, Regex("\"id\":").findAll(saved).count())
    }

    @Test fun yourVoteShowsAtOnceAndCountsOnce() = test({ history += pollMessage }) {
        val event = (widget(10) as Poll).voteEvent("canned,0")
        session.sendWidgetEvent(10, event)
        settle()
        assertEquals(
            mapOf("message_id" to "10", "msg_type" to "widget", "content" to """{"type":"vote","key":"canned,0","vote":1}"""),
            server.requests.last { it.first == "POST submessage" }.second,
        )
        assertEquals(listOf(5), (widget(10) as Poll).options[0].voterIds)
        // The server sends it back.
        server.push(submessageEvent(10, 50, 5, """{"type":"vote","key":"canned,0","vote":1}"""))
        settle()
        assertTrue(session.localSubmessages.value.isEmpty())
        assertEquals(listOf(5), (widget(10) as Poll).options[0].voterIds)
        // Again takes it back.
        assertEquals("""{"type":"vote","key":"canned,0","vote":-1}""", (widget(10) as Poll).voteEvent("canned,0").toString())
    }

    @Test fun aRefusedTaskIsTakenBack() = test({ history += todoMessage }) {
        val list = widget(11) as TodoList
        server.failures += "POST submessage" to FakeServer.HttpResponseSpec(400, """{"result":"error","msg":"No","code":"BAD_REQUEST"}""")
        assertTrue(runCatching { session.sendWidgetEvent(11, list.newTaskEvent("Dishes", "")!!) }.isFailure)
        settle()
        assertTrue(session.localSubmessages.value.isEmpty())
        assertEquals(emptyList<Any>(), (widget(11) as TodoList).tasks)
    }

    @Test fun yourTasksAndChecksShowWhileOnTheirWay() = test({ history += todoMessage }) {
        val list = widget(11) as TodoList
        session.sendWidgetEvent(11, list.newTaskEvent("Dishes", "after lunch")!!)
        session.sendWidgetEvent(11, (widget(11) as TodoList).strikeEvent("2,5"))
        settle()
        val shown = widget(11) as TodoList
        assertEquals(listOf("2,5" to true), shown.tasks.map { it.key to it.isDone })
        // Only one has come back: the other still shows.
        server.push(submessageEvent(11, 41, 5, """{"type":"new_task","key":2,"task":"Dishes","desc":"after lunch","completed":false}"""))
        settle()
        assertEquals(1, session.localSubmessages.value.getValue(11).size)
        assertTrue((widget(11) as TodoList).tasks.single().isDone)
        assertFalse((widget(11) as TodoList).tasks.isEmpty())
    }
}
