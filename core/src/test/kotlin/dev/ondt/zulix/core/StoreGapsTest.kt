package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.Connectivity
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.store.HistoryLimits
import dev.ondt.zulix.core.store.InMemoryMessageDb
import dev.ondt.zulix.core.store.MessageFlags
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * What changed on the server without an event for it must not show as complete and current. You are
 * user 5; channel 7 is "design", with the messages 1 to 20 but 10 in its topic "lunch".
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StoreGapsTest {
    private val small = HistoryLimits(firstBatch = 10, batch = 20, minimum = 50, maximum = 100, refresh = 4, catchUp = 10)
    private val lunch = Conversation.Topic(7, "lunch")
    private val design = """{"stream_id":7,"name":"design","color":"#76ce90"}"""
    private val website = """{"stream_id":9,"name":"website","color":"#76ce90"}"""
    private val privateDesign =
        """{"stream_id":7,"name":"design","color":"#76ce90","invite_only":true,"history_public_to_subscribers":false}"""

    private inner class Fixture(val scope: TestScope) {
        private val dispatcher = StandardTestDispatcher(scope.testScheduler)
        val server = FakeServer(dispatcher).apply { for (id in (1L..20) - 10L) has(id, topicMessage(id)) }
        val store = InMemoryMessageDb()
        val unmetered = MutableStateFlow(false)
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
                now = { 1_800_000_000_000L },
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

        /** The IDs that a window on [narrow] shows. */
        fun shown(narrow: Narrow, at: Anchor.Opening = Anchor.Newest, scope: CoroutineScope = this.scope.backgroundScope): List<Long> {
            val window = session.openFeed(narrow, at, scope)
            settle()
            return window.state.value.messages.map { it.id }
        }

        fun row(id: Long) = store.get(listOf(id)).singleOrNull()
    }

    private fun test(body: suspend Fixture.() -> Unit) = runTest { Fixture(this).body() }

    /** The server gives [message] in the history of all messages and in every narrow. */
    private fun FakeServer.has(id: Long, message: String) {
        all[id] = message
        pages[id] = message
    }

    /** A message in channel 9, "website". */
    private fun FakeServer.inWebsite(id: Long) = topicMessage(id).replace("\"stream_id\":7", "\"stream_id\":9")

    private fun FakeServer.lost(id: Long) {
        all.remove(id)
        pages.remove(id)
    }

    @Test fun afterALostQueueAMessageMovedIntoAChannelShows() = test {
        unmetered.value = true
        start()
        shown(Narrow.InChannel(7))
        assertEquals(mapOf(7 to 0L), session.store.receivedFrom.value)
        stop()
        server.dropQueue("q1")
        server.pages[10] = server.topicMessage(10, flags = "\"read\",\"historical\"")
        start()
        settle()
        assertNull("the history was fetched again", session.store.meta()!!.unchecked)
        assertEquals((1L..20).toList(), shown(Narrow.InConversation(lunch)))
    }

    @Test fun aFetchCutOffBeforeItsCheckVouchesForNothing() = test {
        start()
        stop()
        server.dropQueue("q1")
        server.lost(15)
        server.holdIds = CompletableDeferred()
        start()
        shown(Narrow.InConversation(lunch))
        assertNotNull("not checked yet", row(15))
        stop()
        server.holdIds = null
        start()
        assertEquals((1L..20) - listOf(10L, 15L), shown(Narrow.InConversation(lunch)))
    }

    @Test fun aNewestMessageThatNeverReachedYouGoesOnceDeleted() = test {
        server.pages[25] = server.topicMessage(25, flags = "\"read\",\"historical\"")
        start()
        assertEquals(25L, shown(Narrow.InConversation(lunch)).last())
        stop()
        server.dropQueue("q1")
        server.pages.remove(25)
        start()
        assertEquals(20L, shown(Narrow.InConversation(lunch)).last())
        assertNull(row(25))
    }

    @Test fun aMentionMovedAwayWhileTheAppWasntRunningIsNoneAnyMore() = test {
        start()
        server.newMessage(21, flags = "\"mentioned\"")
        settle()
        assertEquals(MessageFlags.MENTIONED, row(21)!!.flags)
        stop()
        server.push(
            """{"type":"update_message","message_id":21,"message_ids":[21],"stream_id":7,"new_stream_id":9,"orig_subject":"lunch",
            "subject":"lunch","propagate_mode":"change_one","edit_timestamp":1700000500,"flags":[]}""",
        )
        start()
        assertEquals(Conversation.Topic(9, "lunch"), row(21)!!.conversation)
        assertEquals(0, row(21)!!.flags and MessageFlags.MENTIONS)
    }

    @Test fun backInAPrivateChannelWhatChangedMeanwhileIsAskedFor() = test {
        server.moreState = ""","subscriptions":[$privateDesign]"""
        start()
        server.push("""{"type":"subscription","op":"remove","subscriptions":[{"stream_id":7,"name":"design"}]}""")
        settle()
        server.lost(15)
        server.push("""{"type":"subscription","op":"add","subscriptions":[$privateDesign]}""")
        settle()
        assertEquals((1L..20) - listOf(10L, 15L), shown(Narrow.InConversation(lunch)))
    }

    @Test fun messagesOlderThanTheHistoryGoOnceTheServerListsOlderOnes() = test {
        val aaron = Conversation.Direct.of(listOf(8), 5)
        val dinner = Conversation.Topic(7, "dinner")
        fun recentDirect(id: Long) = ""","recent_private_conversations":[{"max_message_id":$id,"user_ids":[8]}]"""
        for (id in 21L..200) server.has(id, server.topicMessage(id))
        for (id in listOf(5L, 10L)) server.direct[id] = server.directMessage(id)
        server.lost(5)
        server.lost(12)
        server.direct[12] = server.topicMessage(12, topic = "dinner")
        server.moreState = recentDirect(10)
        start()
        session.fetchTopicPreviews(mapOf(dinner to 12L))
        assertEquals(listOf(10L, 12L), listOf(aaron, dinner).map { session.store.newest.value!!.getValue(it).id })
        stop()
        server.dropQueue("q1")
        server.direct -= listOf(10L, 12L)
        server.moreState = recentDirect(5)
        start()
        session.refreshTopicList(7)
        settle()
        assertEquals(5L, session.store.newest.value!![aaron]?.id)
        assertNull(session.store.newest.value!![dinner])
    }

    @Test fun aMessageMovedInDuringACheckStaysMissingUntilItsFetched() = test {
        server.moreState = ""","subscriptions":[$privateDesign]"""
        start()
        stop()
        server.dropQueue("q1")
        server.lost(15)
        val check = CompletableDeferred<Unit>()
        server.holdIds = check
        start()
        shown(Narrow.InConversation(lunch))
        assertNotNull("being checked", row(15))
        server.holdIds = CompletableDeferred() // what the move asks for
        server.pages[10] = server.topicMessage(10, flags = "\"read\"")
        server.push(
            """{"type":"update_message","message_id":10,"message_ids":[10],"stream_id":9,"new_stream_id":7,"orig_subject":"lunch",
            "subject":"lunch","propagate_mode":"change_one","edit_timestamp":1700000500,"flags":[]}""",
        )
        settle()
        check.complete(Unit)
        settle()
        stop()
        server.holdIds = null
        start()
        assertEquals((1L..20) - 15L, shown(Narrow.InConversation(lunch)))
    }

    @Test fun aCheckKeepsWhatWasSavedInAnotherChannelMeanwhile() = test {
        server.moreState = ""","subscriptions":[$design,$website]"""
        start()
        stop()
        server.dropQueue("q1")
        server.pages.remove(15)
        server.all[15] = server.inWebsite(15)
        server.direct[15] = server.inWebsite(15)
        val check = CompletableDeferred<Unit>()
        server.holdIds = check
        start()
        shown(Narrow.InConversation(lunch))
        unmetered.value = true
        settle(30.seconds)
        assertNull("the history was fetched again", session.store.meta()!!.unchecked)
        check.complete(Unit)
        settle()
        assertEquals(Conversation.Topic(9, "lunch"), row(15)?.conversation)
    }

    @Test fun inAPrivateChannelLeftBeforeTheFirstDownloadTheOldMessagesAreAskedFor() = test {
        val old = server.all.toMap()
        server.all.clear() // the server leaves them out while you aren't there
        server.all[21] = server.inWebsite(21)
        server.moreState = ""","subscriptions":[$website]"""
        start()
        server.all += old
        server.push("""{"type":"subscription","op":"add","subscriptions":[$privateDesign]}""")
        settle()
        server.has(22, server.topicMessage(22))
        server.newMessage(22)
        settle()
        assertNotNull("the history lacks them", session.store.meta()!!.unchecked)
        assertEquals((1L..20) - 10L + 22L, shown(Narrow.InConversation(lunch)))
    }

    @Test fun aPageFromAnUnfinishedCatchUpIsUncheckedByTheNextGap() = test {
        start()
        stop()
        server.dropQueue("q1")
        for (id in 21L..600) server.has(id, server.topicMessage(id))
        server.holdHistory = CompletableDeferred()
        start()
        val job = Job(scope.backgroundScope.coroutineContext[Job])
        shown(Narrow.InConversation(lunch), Anchor.At(300), CoroutineScope(scope.backgroundScope.coroutineContext + job))
        job.cancel()
        server.lost(300)
        server.queues.getValue("q2").wake.close(java.io.IOException("Connection reset"))
        server.dropQueue("q2")
        settle(60.seconds)
        assertEquals(listOf(299L, 301L), shown(Narrow.InConversation(lunch), Anchor.At(301)).filter { it in 299L..301L })
    }

    @Test fun aMentionMovedToAChannelJoinedSinceTheStartStaysOne() = test {
        server.moreState = ""","subscriptions":[$design]"""
        start()
        stop()
        start()
        server.push("""{"type":"subscription","op":"add","subscriptions":[$website]}""")
        server.newMessage(21, flags = "\"mentioned\"")
        settle()
        server.moreState = ""","subscriptions":[$design,$website]"""
        server.onRegister = {
            server.onRegister = {}
            server.push(
                """{"type":"update_message","message_id":21,"message_ids":[21],"stream_id":7,"new_stream_id":9,"orig_subject":"lunch",
                "subject":"lunch","propagate_mode":"change_one","edit_timestamp":1700000500,"flags":["mentioned"]}""",
            )
        }
        // Makes the app download the account again, and take what this queue still gets from there.
        server.push("""{"type":"realm_user","op":"update","person":{"user_id":5,"role":300}}""")
        settle()
        assertEquals(Conversation.Topic(9, "lunch"), row(21)!!.conversation)
        assertEquals(MessageFlags.MENTIONED, row(21)!!.flags and MessageFlags.MENTIONS)
    }

    @Test fun aLongTopicRenamedUnseenIsCheckedInSteps() = test {
        for (id in 21L..1500) server.has(id, server.topicMessage(id))
        start()
        val window = session.openFeed(Narrow.InConversation(lunch), Anchor.Newest, scope.backgroundScope)
        repeat(30) {
            settle(1.seconds)
            window.loadOlder()
        }
        stop()
        server.dropQueue("q1")
        for (id in server.pages.keys.toList() - 1L) {
            server.pages.remove(id)
            server.direct[id] = server.topicMessage(id, topic = "dinner")
            server.all[id] = server.direct.getValue(id)
        }
        val before = server.requests.size
        start()
        assertEquals(listOf(1L), shown(Narrow.InConversation(lunch)))
        val fetches = server.requests.drop(before).filter { it.first == "GET messages" }.map { "message_ids" in it.second }
        assertEquals("each step asks for no more by ID than one request", 0, fetches.zipWithNext().count { (one, next) -> one && next })
        assertEquals(Conversation.Topic(7, "dinner"), row(700)!!.conversation)
    }
}
