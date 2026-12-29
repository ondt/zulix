package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.store.InMemoryMessageDb
import dev.ondt.zulix.core.store.LIVE
import dev.ondt.zulix.core.store.Span
import dev.ondt.zulix.core.store.Spans
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Messages moved into a topic or channel that the store lacks: it fetches them, and until it
 * has them, it doesn't vouch for where they went. You are user 5; channel 7 is "design", and
 * channel 9 one you aren't in, whose history the store doesn't have.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MoveIntoNarrowTest {
    private val lunch = Conversation.Topic(7, "lunch")

    private class Fixture(val server: FakeServer, val session: ZulipSession, val db: InMemoryMessageDb, val scope: TestScope) {
        fun settle(time: Duration = 5.seconds) {
            scope.advanceTimeBy(time)
            scope.runCurrent()
        }
        fun row(id: Long) = db.get(listOf(id)).singleOrNull()
        val spans get() = session.store.spans.value
        val realm get() = session.state.value!!
        fun open(narrow: Narrow, anchor: Anchor.Opening = Anchor.Newest) = session.openFeed(narrow, anchor, scope.backgroundScope)
        fun byId() = server.requests.filter { "message_ids" in it.second }.map { it.second }
        fun feedFetches() = server.requests.filter { it.first == "GET messages" && "anchor" in it.second && "narrow" in it.second }

        /** Messages [ids] of channel 9's topic "old" moved to #design > lunch. */
        fun moveIn(ids: List<Long>, mode: String) = server.push(
            """{"type":"update_message","message_id":${ids.first()},"message_ids":${ids.joinToString(",", "[", "]")},
               "stream_id":9,"new_stream_id":7,"orig_subject":"old","subject":"lunch","propagate_mode":"$mode",
               "edit_timestamp":1700000500,"flags":[]}""",
        )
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

    /** What the server has after the move: a message of channel 9 that never reached you, now in lunch. */
    private fun FakeServer.movedToLunch(id: Long) {
        unreceived[id] = topicMessage(id, flags = "\"read\",\"historical\"")
    }

    @Test fun aWholeTopicFromAChannelTheStoreKnowsNothingOfIsFetchedAndTheTopicAskedAgain() = test({
        history += topicMessage(10)
        history += topicMessage(30)
        feeds["lunch"] = listOf(topicMessage(10), topicMessage(30))
        movedToLunch(20)
        movedToLunch(21)
    }) {
        val window = open(Narrow.InConversation(lunch))
        settle()
        assertEquals(Spans.of(Span(0, LIVE)), spans["t7:lunch"])
        moveIn(listOf(20, 21), "change_all")
        settle()
        assertEquals("[20,21]", byId().single()["message_ids"])
        assertEquals("""[{"operator":"channel","operand":7}]""", byId().single()["narrow"])
        assertEquals(lunch, row(20)!!.conversation)
        assertEquals(listOf(10L, 20L, 21L, 30L), window.state.value.messages.map { it.id })
        // Nothing was known of the topic they came from, so nothing is of lunch now.
        assertNull(spans["t7:lunch"])
        val fetches = feedFetches().size
        val again = open(Narrow.InConversation(lunch))
        settle()
        assertEquals("asks the server", fetches + 1, feedFetches().size)
        assertEquals(listOf(10L, 20L, 21L, 30L), again.state.value.messages.map { it.id })
    }

    @Test fun aWholeTopicKeepsWhereBothTopicsWereComplete() = test({
        history += topicMessage(10)
        history += topicMessage(16, topic = "old")
        history += topicMessage(17, topic = "old")
        feeds["lunch"] = listOf(topicMessage(10))
        feeds["old"] = listOf(topicMessage(16, topic = "old"), topicMessage(17, topic = "old"))
    }) {
        open(Narrow.InConversation(lunch))
        settle()
        // The topic it comes from is known from 15 on only.
        server.feedsReachOldest = false
        session.store.fetchNarrow(
            server.api,
            Narrow.InConversation(Conversation.Topic(7, "old")),
            Anchor.At(15),
            0,
            10,
            includeAnchor = true,
            session.state.value!!,
        )
        settle()
        assertEquals(Spans.of(Span(15, LIVE)), spans["t7:old"])
        server.push(
            """{"type":"update_message","message_id":16,"message_ids":[16,17],"stream_id":7,"orig_subject":"old",
            "subject":"lunch","propagate_mode":"change_all","edit_timestamp":1700000500,"flags":[]}""",
        )
        settle()
        assertEquals(Spans.of(Span(15, LIVE)), spans["t7:lunch"])
        assertEquals(lunch, row(17)!!.conversation)
        assertTrue("nothing was missing", byId().isEmpty())
    }

    @Test fun singleMessagesTheStoreLacksAreFetchedAndTheSpansGetThemBack() = test({
        history += topicMessage(10)
        history += topicMessage(30)
        feeds["lunch"] = listOf(topicMessage(10), topicMessage(30))
        movedToLunch(20)
        holdIds = CompletableDeferred()
    }) {
        val window = open(Narrow.InConversation(lunch))
        settle()
        moveIn(listOf(20), "change_one")
        settle()
        // While it's being fetched, lunch isn't known complete at 20.
        assertEquals(Spans.of(Span(0, 19), Span(21, LIVE)), spans["t7:lunch"])
        server.holdIds!!.complete(Unit)
        settle()
        assertEquals(Spans.of(Span(0, LIVE)), spans["t7:lunch"])
        assertEquals(listOf(10L, 20L, 30L), window.state.value.messages.map { it.id })
    }

    @Test fun whenTheFetchFailsAWindowAsksTheServerThereAndTheNextConnectionTriesAgain() = test({
        history += topicMessage(10)
        history += topicMessage(30)
        feeds["lunch"] = listOf(topicMessage(10), topicMessage(30))
        movedToLunch(20)
    }) {
        open(Narrow.InConversation(lunch))
        settle()
        server.failures += "GET messages" to FakeServer.HttpResponseSpec(502, """{"result":"error","msg":"Bad gateway","code":"BAD"}""")
        moveIn(listOf(20), "change_one")
        settle()
        assertEquals(1, byId().size)
        assertNull(row(20))
        assertEquals(Spans.of(Span(0, 19), Span(21, LIVE)), spans["t7:lunch"])

        // A window opening below the hole shows what's known, and asks the server past it,
        // ahead of paging there, as it's near.
        val fetches = feedFetches().size
        val window = open(Narrow.InConversation(lunch), Anchor.At(10))
        settle()
        assertEquals(listOf(10L), window.state.value.messages.map { it.id })
        assertEquals(fetches + 1, feedFetches().size)
        assertEquals("19", feedFetches().last().second["anchor"])
        window.loadNewer()
        settle()
        assertEquals(fetches + 1, feedFetches().size)
        assertEquals(listOf(10L, 30L), window.state.value.messages.map { it.id })

        // The next answer on the event queue tries the move again.
        server.push("""{"type":"heartbeat"}""")
        settle()
        assertEquals(2, byId().size)
        assertNotNull(row(20))
        assertEquals(Spans.of(Span(0, LIVE)), spans["t7:lunch"])
    }

    @Test fun anImageTheSearchOfItsOldTopicNoLongerFoundIsMissingWhereItWentOneMessage() = movedBeforeTheSearch("change_one")

    @Test fun anImageTheSearchOfItsOldTopicNoLongerFoundIsMissingWhereItWentWholeTopic() = movedBeforeTheSearch("change_all")

    /** The search of the old topic is answered after the move, but before its event comes. */
    private fun movedBeforeTheSearch(mode: String) = test({
        history += topicMessage(10)
        history += topicMessage(30)
        feeds["lunch"] = emptyList()
        feeds["old"] = emptyList()
        movedToLunch(20)
    }) {
        settle()
        val old = Narrow.InConversation(Conversation.Topic(7, "old"))
        for (narrow in listOf(Narrow.InConversation(lunch), old)) {
            session.store.fetchMedia(server.api, narrow, 20, 10, 10, listOf(20), realm)
        }
        settle()
        assertEquals(Spans.of(Span(0, LIVE)), spans["images/t7:lunch"])
        assertEquals(Spans.of(Span(0, LIVE)), spans["images/t7:old"])
        server.failures += "GET messages" to FakeServer.HttpResponseSpec(502, """{"result":"error","msg":"Bad gateway","code":"BAD"}""")
        server.push(
            """{"type":"update_message","message_id":20,"message_ids":[20],"stream_id":7,"orig_subject":"old",
            "subject":"lunch","propagate_mode":"$mode","edit_timestamp":1700000500,"flags":[]}""",
        )
        settle()
        assertNull(row(20))
        assertNull(spans["images/t7:lunch"]?.find(20))
        assertNull(spans["other_files/t7:lunch"]?.find(20))
        assertNull(session.store.trustedMedia(Narrow.InConversation(lunch), realm).find(20))
    }

    @Test fun theMarkFromWhichEverythingReachedYouStepsPastWhatsMissingUntilItsFetched() = test({
        history += topicMessage(10)
        history += topicMessage(30)
        feeds["channel"] = listOf(topicMessage(10), topicMessage(30))
        movedToLunch(20)
        holdIds = CompletableDeferred()
    }) {
        open(Narrow.InChannel(7))
        settle()
        assertEquals(mapOf(7 to 0L), session.store.receivedFrom.value)
        moveIn(listOf(20), "change_one")
        settle()
        assertEquals(mapOf(7 to 21L), session.store.receivedFrom.value)
        assertNull(session.store.trusted(Narrow.InConversation(lunch), realm).find(20))
        assertNull(session.store.trusted(Narrow.InChannel(7), realm).find(20))
        server.holdIds!!.complete(Unit)
        settle()
        assertEquals(mapOf(7 to 0L), session.store.receivedFrom.value)
        assertNotNull(row(20))
        assertNotNull(session.store.trusted(Narrow.InConversation(lunch), realm).find(20))
    }

    @Test fun intoAChannelWithProtectedHistoryTheyBecomeYoursSoTheHistoryOfAllLacksThemUntilFetched() = test({
        moreState = ""","subscriptions":[{"stream_id":7,"name":"design","color":"#76ce90","invite_only":true,
            "history_public_to_subscribers":false}]"""
        history += topicMessage(10)
        history += topicMessage(30)
        unreceived[20] = topicMessage(20, flags = "\"read\"")
        holdIds = CompletableDeferred()
    }) {
        settle()
        assertEquals(Spans.of(Span(0, LIVE)), spans["all"])
        moveIn(listOf(20), "change_one")
        settle()
        assertEquals(Spans.of(Span(0, 19), Span(21, LIVE)), spans["all"])
        assertNull(session.store.trusted(Narrow.CombinedFeed, realm).find(20))
        server.holdIds!!.complete(Unit)
        settle()
        assertEquals(Spans.of(Span(0, LIVE)), spans["all"])
        assertEquals(lunch, row(20)!!.conversation)
    }
}
