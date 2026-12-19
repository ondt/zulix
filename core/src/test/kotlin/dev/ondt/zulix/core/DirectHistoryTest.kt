package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.MessageWindow
import dev.ondt.zulix.core.session.ZulipSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The newest message of every direct conversation, however old. */
@OptIn(ExperimentalCoroutinesApi::class)
class DirectHistoryTest {
    private val aaron = Conversation.Direct.of(listOf(8), 5)
    private val zoe = Conversation.Direct.of(listOf(9), 5)

    private class Fixture(val server: FakeServer, val session: ZulipSession, val scope: TestScope) {
        val state get() = session.state.value!!
        val byId get() = server.requests.filter { "message_ids" in it.second }.map { it.second.getValue("message_ids") }
        fun preview(conversation: Conversation.Direct) = state.recentDirect[conversation]?.let { id ->
            session.store.newest.value?.get(conversation)?.takeIf { it.id >= id }
        }?.content?.plainText
    }

    private fun recent(vararg newest: Pair<Int, Long>) = newest.joinToString(",", ""","recent_private_conversations":[""", "]") { (user, id) ->
        """{"user_ids":[$user],"max_message_id":$id}"""
    }

    private fun test(prepare: FakeServer.() -> Unit, body: suspend Fixture.() -> Unit) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val server = FakeServer(dispatcher).apply(prepare)
        val session = ZulipSession(server.api, backgroundScope, dispatcher)
        backgroundScope.launch { session.run() }
        runCurrent()
        Fixture(server, session, this).body()
    }

    private fun FakeServer.twoOldConversations() {
        moreState = recent(8 to 20, 9 to 10)
        direct[20] = directMessage(20)
        direct[10] = directMessage(10, from = 9)
        history += topicMessage(100)
    }

    @Test fun fetchesOnlyWhatRecentHistoryLacks() = test({
        twoOldConversations()
        history += directMessage(120)
        moreState = recent(8 to 120, 9 to 10)
    }) {
        assertEquals(listOf("[10]"), byId)
        assertEquals(listOf("m120", "m10"), listOf(preview(aaron), preview(zoe)))
        server.newMessage(130)
        scope.runCurrent()
        assertEquals(1, byId.size) // and never again
    }

    @Test fun oldMessagesDontLeakIntoOpenFeeds() = test({
        twoOldConversations()
        // More than the first batch of the history, which then starts at 101.
        history.clear()
        for (id in 100L..1100) all[id] = topicMessage(id)
    }) {
        val feed = MessageWindow(session, Narrow.CombinedFeed, Anchor.Newest, scope.backgroundScope)
        scope.runCurrent()
        assertEquals("m20", preview(aaron))
        val shown = feed.state.value.messages.map { it.id }
        assertEquals(1100L, shown.last())
        assertTrue(10L !in shown && 20L !in shown)
        assertEquals(emptySet<Conversation>(), state.unreads.byConversation.keys)
        assertEquals(mapOf(aaron to 20L, zoe to 10L), state.recentDirect.toMap())
    }

    @Test fun asksInBatchesThatFitInAUrl() = test({
        moreState = recent(*(1..450).map { 1000 + it to it.toLong() }.toTypedArray())
        (1..450).forEach { direct[it.toLong()] = directMessage(it.toLong(), from = 1000 + it) }
    }) {
        assertEquals(listOf(200, 200, 50), byId.map { it.split(',').size })
        assertEquals(450, state.recentDirect.count { session.store.newest.value?.get(it.key)?.id == it.value })
    }

    @Test fun aFailureIsRetriedWhileConnected() = test({
        twoOldConversations()
        repeat(2) { failures += "GET messages" to FakeServer.HttpResponseSpec(500, "<html>") }
    }) {
        // The first try, and the one after the first answer on the event queue.
        while (preview(aaron) == null && server.requests.size < 50) {
            server.newMessage(200L + server.requests.size)
            scope.runCurrent()
        }
        assertEquals(listOf("m20", "m10"), listOf(preview(aaron), preview(zoe)))
    }

    @Test fun startsOverAfterAFullReconnect() = test({ twoOldConversations() }) {
        server.failures += "GET events" to FakeServer.HttpResponseSpec(400, """{"result":"error","msg":"x","code":"BAD_EVENT_QUEUE_ID"}""")
        server.newMessage(130)
        scope.runCurrent()
        assertEquals(2, server.queueNumber)
        assertEquals("m20", preview(aaron))
        assertEquals(2, byId.size)
    }

    @Test fun deletingTheNewestMessageShowsTheOneBefore() = test({
        twoOldConversations()
        direct[19] = directMessage(19)
    }) {
        server.direct.remove(20)
        server.push("""{"type":"delete_message","message_type":"private","message_ids":[20]}""")
        scope.runCurrent()
        assertEquals("m19", preview(aaron))
        assertEquals("m10", preview(zoe))
    }

    @Test fun deletingTheOnlyMessageRemovesTheConversation() = test({ twoOldConversations() }) {
        server.direct.remove(20)
        server.push("""{"type":"delete_message","message_type":"private","message_ids":[20]}""")
        scope.runCurrent()
        assertNull(state.recentDirect[aaron])
        assertEquals("m10", preview(zoe))
    }

    @Test fun aMessageTheServerWontGiveIsReplaced() = test({
        twoOldConversations()
        direct.remove(20)
        direct[18] = directMessage(18)
    }) {
        assertEquals("m18", preview(aaron))
        assertEquals(1, byId.size)
    }
}
