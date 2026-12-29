package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.Reaction
import dev.ondt.zulix.core.session.Connectivity
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.store.HistoryLimits
import dev.ondt.zulix.core.store.InMemoryMessageDb
import dev.ondt.zulix.core.store.LIVE
import dev.ondt.zulix.core.store.MessageFlags
import dev.ondt.zulix.core.store.Span
import dev.ondt.zulix.core.store.Spans
import dev.ondt.zulix.core.store.StoredMessage
import dev.ondt.zulix.core.store.Unchecked
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

/** The lasting event queue, and catching up from it after a restart. You are user 5; channel 7 is "design". */
@OptIn(ExperimentalCoroutinesApi::class)
class QueueTest {
    private val small = HistoryLimits(firstBatch = 10, batch = 20, minimum = 50, maximum = 100, refresh = 4, catchUp = 10)
    private val party = Emoji(Emoji.CUSTOM, "3", "party")

    private inner class Fixture(val scope: TestScope) {
        val dispatcher = StandardTestDispatcher(scope.testScheduler)
        val server = FakeServer(dispatcher).apply { for (id in 1L..20) all[id] = sentAt(id, 1_700_000_000 + id) }
        val store = InMemoryMessageDb()
        val unmetered = MutableStateFlow(false)
        var now = NOW
        private var running: CoroutineScope? = null
        lateinit var session: ZulipSession

        /** Starts the app, as after a kill: only what the store kept carries over. */
        fun start() {
            val scope = CoroutineScope(this.scope.backgroundScope.coroutineContext + Job(this.scope.backgroundScope.coroutineContext[Job]))
            running = scope
            session = ZulipSession(
                server.api,
                scope,
                dispatcher,
                now = { now },
                messageDb = store,
                historyLimits = small,
                connectivity = object : Connectivity {
                    override val isUnmetered = unmetered
                },
            )
            scope.launch { session.run() }
            settle()
        }

        fun stop() {
            running?.cancel()
            settle()
        }

        fun settle(time: Duration = 5.seconds) {
            scope.advanceTimeBy(time)
            scope.runCurrent()
        }

        fun row(id: Long) = store.get(listOf(id)).singleOrNull()
        fun requests(path: String) = server.requests.filter { it.first == path }.map { it.second }
    }

    private fun test(body: suspend Fixture.() -> Unit) = runTest { Fixture(this).body() }

    private fun reaction(op: String, messageId: Long, userId: Int) = """{"type":"reaction","op":"$op","message_id":$messageId,
        "emoji_name":"party","emoji_code":"3","reaction_type":"realm_emoji","user_id":$userId}"""

    private fun edit(id: Long, text: String) = """{"type":"update_message","message_id":$id,"message_ids":[$id],"rendered_content":"<p>$text</p>","flags":[]}"""

    private fun move(id: Long, topic: String) = """{"type":"update_message","message_id":$id,"message_ids":[$id],"stream_id":7,"orig_subject":"lunch","subject":"$topic","flags":[]}"""

    private fun delete(id: Long) = """{"type":"delete_message","message_ids":[$id],"message_type":"stream","stream_id":7,"topic":"lunch"}"""

    @Test fun asksForADayWhereTheServerTakesIt() = test {
        start()
        assertEquals("86400", requests("POST register").single()["idle_queue_timeout"])
        assertEquals(1, requests("GET server_settings").size)
        assertEquals(86_400, store.queues()!!.live!!.timeoutSeconds)
        stop()
        start()
        // The feature level was saved, so it isn't asked again.
        assertEquals(1, requests("GET server_settings").size)
        assertEquals("86400", requests("POST register").last()["idle_queue_timeout"])
    }

    @Test fun olderServersGetTheirDefault() = test {
        server.featureLevel = 480
        start()
        assertFalse("idle_queue_timeout" in requests("POST register").single())
        assertEquals(600, store.queues()!!.live!!.timeoutSeconds)
    }

    @Test fun savesTheQueueAsEventsArrive() = test {
        start()
        assertEquals("q1" to -1L, store.queues()!!.live!!.let { it.id to it.lastEventId })
        server.newMessage(21)
        server.push(reaction("add", 21, 8))
        settle()
        assertEquals(1L, store.queues()!!.live!!.lastEventId)
        assertNotNull(row(21))
    }

    @Test fun drainsWhatChangedWhileAway() = test {
        start()
        assertEquals((1L..20).toList(), store.ids())
        stop()
        // While the app isn't running, only the old queue hears of these.
        now += 3.hours.inWholeMilliseconds
        server.push(edit(5, "edited"))
        server.push(move(6, "dinner"))
        server.push(delete(7))
        server.push(reaction("add", 8, 8))
        server.all[30] = server.sentAt(30, 1_700_000_030)
        server.push("""{"type":"message","message":${server.all[30]},"flags":[]}""")
        start()
        assertEquals(listOf(Inline.Text("edited")), StoredMessage.previewOf(row(5)!!.content))
        assertEquals(Conversation.Topic(7, "dinner"), row(6)!!.conversation)
        assertNull(row(7))
        assertEquals(listOf(Reaction(party, 8)), row(8)!!.reactions)
        assertNotNull(row(30))
        // The old queue is deleted, and nothing needs checking again.
        assertEquals(mapOf("queue_id" to "q1"), requests("DELETE events").single())
        assertEquals(listOf("q2"), server.queues.keys.toList())
        assertEquals("q2", store.queues()!!.live!!.id)
        assertTrue(store.queues()!!.draining.isEmpty())
        assertNull(session.store.meta()!!.unchecked)
        // From the last event applied, without waiting.
        val drain = requests("GET events").last { it["queue_id"] == "q1" }
        assertEquals(listOf("-1", "true"), listOf(drain["last_event_id"], drain["dont_block"]))
    }

    @Test fun eventsOnBothQueuesAreHarmless() = test {
        start()
        stop()
        server.push(edit(5, "first"))
        server.push(reaction("add", 8, 8))
        // These come after the new queue is made, so it gets them too.
        server.onRegister = {
            server.onRegister = {}
            server.all[30] = server.sentAt(30, 1_700_000_030)
            server.push("""{"type":"message","message":${server.all[30]},"flags":[]}""")
            server.push(reaction("add", 30, 8))
            server.push(edit(5, "second"))
            server.push(reaction("remove", 8, 8))
            server.push(reaction("add", 8, 5))
            server.push(move(6, "dinner"))
            server.push(delete(7))
        }
        start()
        assertEquals(listOf(Inline.Text("second")), StoredMessage.previewOf(row(5)!!.content))
        assertEquals(listOf(Reaction(party, 5)), row(8)!!.reactions)
        assertEquals(listOf(Reaction(party, 8)), row(30)!!.reactions)
        assertEquals(Conversation.Topic(7, "dinner"), row(6)!!.conversation)
        assertNull(row(7))
        assertNull(session.store.meta()!!.unchecked)
    }

    @Test fun aKillDuringTheDrainDrainsAgain() = test {
        start()
        stop()
        server.push(edit(5, "edited"))
        repeat(20) { server.failures += "GET events" to FakeServer.HttpResponseSpec(502, "bad gateway") }
        start()
        // Both the old and the new queue are kept to drain.
        assertEquals(listOf("q1"), store.queues()!!.draining.map { it.id })
        stop()
        server.failures.clear()
        start()
        assertEquals(listOf(Inline.Text("edited")), StoredMessage.previewOf(row(5)!!.content))
        assertTrue(store.queues()!!.draining.isEmpty())
        assertEquals(setOf("q1", "q2"), requests("DELETE events").map { it["queue_id"] }.toSet())
        assertEquals(listOf("q3"), server.queues.keys.toList())
        assertNull(session.store.meta()!!.unchecked)
    }

    @Test fun aDroppedQueueIsAGapThatIsRepairedOnWiFi() = test {
        start()
        stop()
        server.dropQueue("q1")
        server.all.remove(3)
        start()
        assertEquals(Unchecked(0, 16), session.store.meta()!!.unchecked)
        assertTrue(requests("DELETE events").isEmpty())
        assertEquals(3L, row(3)?.id) // not yet, on mobile data
        unmetered.value = true
        settle()
        assertNull(row(3))
        assertNull(session.store.meta()!!.unchecked)
    }

    @Test fun aQueuePastItsTimeoutIsntAsked() = test {
        start()
        stop()
        now += 25.hours.inWholeMilliseconds
        server.dropQueue("q1")
        val before = requests("GET events").size
        start()
        assertEquals(setOf("q2"), requests("GET events").drop(before).map { it["queue_id"] }.toSet())
        assertNotNull(session.store.meta()!!.unchecked)
    }

    @Test fun losingTheQueueWhileRunningIsAGap() = test {
        start()
        server.failures += "GET events" to FakeServer.HttpResponseSpec(400, """{"result":"error","msg":"x","code":"BAD_EVENT_QUEUE_ID"}""")
        server.newMessage(21)
        settle()
        assertEquals("q2", store.queues()!!.live!!.id)
        assertNotNull(session.store.meta()!!.unchecked)
    }

    @Test fun loggingOutDeletesTheQueues() = test {
        start()
        session.deleteQueues(session.closeQueues())
        settle()
        assertEquals(mapOf("queue_id" to "q1"), requests("DELETE events").single())
        assertNull(store.queues())
        assertTrue(server.queues.isEmpty())
        settle(1.hours)
        assertEquals(1, requests("POST register").size)
    }

    // region Flags

    private fun unread(vararg ids: Long, missing: Boolean = false) = """{"streams":[{"stream_id":7,"topic":"lunch","unread_message_ids":[${ids.joinToString()}]}],"old_unreads_missing":$missing}"""

    private fun Fixture.flags(id: Long) = row(id)!!.flags

    @Test fun registerSetsTheReadAndStarredFlags() = test {
        start()
        // As fetched: the fake server sends every message unread.
        assertEquals(0, flags(5))
        stop()
        server.unread = unread(10, 11)
        server.moreState = ""","starred_messages":[5,99]"""
        start()
        assertEquals(listOf(MessageFlags.READ or MessageFlags.STARRED, 0, 0, MessageFlags.READ), listOf(flags(5), flags(10), flags(11), flags(12)))
        stop()
        server.unread = unread(5)
        server.moreState = ""","starred_messages":[]"""
        start()
        assertEquals(listOf(0, MessageFlags.READ, MessageFlags.READ), listOf(flags(5), flags(10), flags(11)))
    }

    @Test fun withMoreUnreadsThanListedOlderOnesStayAsTheyAre() = test {
        start()
        stop()
        server.unread = unread(8, 12, missing = true)
        start()
        // 8 is the oldest listed: 7 may be unread too, and stays as it was.
        assertEquals(listOf(0, 0, MessageFlags.READ, MessageFlags.READ, MessageFlags.READ, 0), (7L..12).map { flags(it) })
    }

    @Test fun unreadMentionsTheFlagsMissAreMarked() = test {
        start()
        stop()
        server.unread = """{"streams":[{"stream_id":7,"topic":"lunch","unread_message_ids":[6]}],"mentions":[6]}"""
        start()
        assertEquals(MessageFlags.MENTIONED, flags(6))
    }

    @Test fun drainedEventsLeaveReadAndStarredToRegister() = test {
        start()
        stop()
        // While away: 30 came and was read and starred elsewhere; 4 was marked unread, then read again.
        server.all[30] = server.sentAt(30, 1_700_000_030)
        server.push("""{"type":"message","message":${server.all[30]},"flags":[]}""")
        server.push("""{"type":"update_message_flags","op":"add","flag":"read","messages":[30],"all":false}""")
        server.push("""{"type":"update_message_flags","op":"add","flag":"starred","messages":[30],"all":false}""")
        server.push(
            """{"type":"update_message_flags","op":"remove","flag":"read","messages":[4],"all":false,
            "message_details":{"4":{"type":"stream","stream_id":7,"topic":"lunch"}}}""",
        )
        server.push(edit(3, "edited"))
        server.unread = unread()
        server.moreState = ""","starred_messages":[30]"""
        // The catch-up's answer doesn't reach 30 or 4, so only register and the old queue tell.
        server.all.remove(30)
        start()
        assertEquals(MessageFlags.READ or MessageFlags.STARRED, flags(30))
        assertEquals(MessageFlags.READ, flags(4))
        assertEquals(listOf(Inline.Text("edited")), StoredMessage.previewOf(row(3)!!.content))
    }

    @Test fun aFetchDoesntUndoWhatYouJustRead() = test {
        server.unread = unread(20)
        start()
        assertEquals(0, flags(20))
        repeat(10) { server.failures += "POST messages/flags" to FakeServer.HttpResponseSpec(502, "bad gateway") }
        session.markRead(listOf(20))
        settle()
        assertEquals(MessageFlags.READ, flags(20))
        // The server dropped the queue: register still lists 20 as unread, and the catch-up
        // fetches it unread, but the request to mark it read is still to go.
        server.failures += "GET events" to FakeServer.HttpResponseSpec(400, """{"result":"error","msg":"x","code":"BAD_EVENT_QUEUE_ID"}""")
        server.newMessage(21)
        settle()
        assertEquals(2, requests("POST register").size)
        assertEquals(MessageFlags.READ, flags(20))
    }

    // endregion

    // region Long absence

    private fun Fixture.open(narrow: Narrow) = session.openFeed(narrow, Anchor.Newest, scope.backgroundScope)

    private fun Fixture.feedFetches() = requests("GET messages").count { "narrow" in it && "anchor" in it }

    @Test fun afterAGapAFeedWaitsForTheServerAndShowsNothingThatCouldBeReplaced() = test {
        server.feeds["lunch"] = (1L..20).map { server.all.getValue(it) }
        start()
        open(Narrow.InConversation(Conversation.Topic(7, "lunch")))
        settle()
        assertEquals(Spans.of(Span(0, LIVE)), session.store.spans.value["t7:lunch"])
        stop()
        server.dropQueue("q1")
        // Also what makes it ready, as it was opened last.
        server.holdFeeds = CompletableDeferred()
        start()
        // Whatever events were missed could have changed it.
        assertEquals(listOf(Span(0, 20, checked = false)), session.store.spans.value["t7:lunch"]!!.list)
        val before = feedFetches()
        val window = open(Narrow.InConversation(Conversation.Topic(7, "lunch")))
        settle(1.seconds)
        assertFalse("the loading screen while it's asked", window.state.value.isLoaded)
        assertEquals(emptyList<Long>(), window.state.value.messages.map { it.id })
        assertEquals(before + 1, feedFetches())
        server.holdFeeds!!.complete(Unit)
        settle()
        assertEquals((1L..20).toList(), window.state.value.messages.map { it.id })
        assertEquals(Spans.of(Span(0, LIVE)), session.store.spans.value["t7:lunch"])
        assertTrue(window.state.value.hasNewest)
    }

    @Test fun whatReachedYouIsNotKnownAnyMoreAfterAGap() = test {
        server.feeds["channel"] = (1L..20).map { server.all.getValue(it) }
        start()
        open(Narrow.InChannel(7))
        settle()
        assertEquals(mapOf(7 to 0L), session.store.receivedFrom.value)
        stop()
        server.dropQueue("q1")
        start()
        assertEquals("still in it", emptyMap<Int, Long>(), session.store.receivedFrom.value)
        open(Narrow.InChannel(7))
        settle()
        assertEquals("asked again", mapOf(7 to 0L), session.store.receivedFrom.value)
        stop()
        server.dropQueue("q2")
        server.moreState = ""","subscriptions":[]"""
        start()
        assertEquals(emptyMap<Int, Long>(), session.store.receivedFrom.value)
    }

    // endregion

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
