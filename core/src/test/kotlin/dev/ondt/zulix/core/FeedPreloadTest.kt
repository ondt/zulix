package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.MessageFeed
import dev.ondt.zulix.core.session.ZulipSession
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Feeds you have as tabs or top bar buttons, loaded in the background so that they open at once. */
@OptIn(ExperimentalCoroutinesApi::class)
class FeedPreloadTest {
    private class Fixture(val server: FakeServer, val session: ZulipSession, val scope: TestScope) {
        fun settle(time: Duration = Duration.ZERO) {
            if (time > Duration.ZERO) scope.advanceTimeBy(time)
            scope.runCurrent()
        }

        /** The narrows of feed fetches so far, by the word that names them. */
        fun feedFetches(): List<String> = server.requests
            .filter { it.first == "GET messages" && "anchor" in it.second && "narrow" in it.second }
            .map { (_, params) -> words.first { "\"$it\"" in params.getValue("narrow") } }

        /** As a screen does: for as long as the returned scope lives. */
        fun open(narrow: Narrow): Pair<MessageFeed, Job> {
            val job = Job(scope.backgroundScope.coroutineContext[Job])
            return session.openFeed(narrow, Anchor.FirstUnread, scope.backgroundScope + job) to job
        }
    }

    private fun test(prepare: FakeServer.() -> Unit = {}, body: suspend Fixture.() -> Unit) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val server = FakeServer(dispatcher).apply(prepare)
        val session = ZulipSession(server.api, backgroundScope, dispatcher)
        backgroundScope.launch { session.run() }
        runCurrent()
        Fixture(server, session, this).body()
    }

    private val thumbsUp = """{"emoji_name":"+1","emoji_code":"1f44d","reaction_type":"unicode_emoji","user_id":8}"""

    /** A message in channel 7, yours or Aaron's, with a reaction or without. */
    private fun FakeServer.message(id: Long, sender: Int = 5, reacted: Boolean = false) =
        sentAt(id, 1_700_000_000 + id, sender = sender, reactions = if (reacted) thumbsUp else "")

    private fun reaction(op: String, messageId: Long, userId: Int = 8) = """{"type":"reaction","op":"$op",
        "message_id":$messageId,"emoji_name":"+1","emoji_code":"1f44d","reaction_type":"unicode_emoji","user_id":$userId}"""

    @Test fun preloadsOnlyTheFeedsOfTheLayoutAfterStartupOneAtATime() = test({ holdHistory = CompletableDeferred() }) {
        session.keepFeeds(listOf(Narrow.Mentions, Narrow.Reactions))
        settle(10.seconds)
        // The catch-up of the history, which the lists of conversations need, is still out.
        assertEquals(emptyList<String>(), feedFetches())

        val first = CompletableDeferred<Unit>()
        server.holdFeeds = first
        server.holdHistory!!.complete(Unit)
        settle()
        assertEquals(listOf("mentioned"), feedFetches())

        val second = CompletableDeferred<Unit>()
        server.holdFeeds = second
        settle(10.seconds)
        assertEquals("the next waits for the first", listOf("mentioned"), feedFetches())
        first.complete(Unit)
        settle()
        assertEquals(listOf("mentioned", "reaction"), feedFetches())
        second.complete(Unit)
        settle(10.seconds)
        assertEquals(listOf("mentioned", "reaction"), feedFetches())
        assertEquals(1, server.mostFeedsInFlight)
    }

    @Test fun waitsAFewSecondsAfterConnecting() = test {
        session.keepFeeds(listOf(Narrow.Starred))
        settle(2.seconds)
        assertEquals(emptyList<String>(), feedFetches())
        settle(2.seconds)
        assertEquals(listOf("starred"), feedFetches())
    }

    @Test fun openingAPreloadedFeedShowsItWithoutFetching() = test({
        feeds["mentioned"] = listOf(topicMessage(3, flags = "\"mentioned\",\"read\""), topicMessage(4, flags = "\"mentioned\""))
    }) {
        session.keepFeeds(listOf(Narrow.Mentions))
        settle(5.seconds)
        val (feed, job) = open(Narrow.Mentions)
        val state = feed.state.value
        assertTrue(state.isLoaded)
        assertEquals(listOf(3L, 4L), state.messages.map { it.id })
        assertEquals("opens at the first unread", 4L, state.initialAnchor)
        settle(5.seconds)
        assertEquals(listOf("mentioned"), feedFetches())

        // Leaving it and coming back doesn't fetch it again either.
        job.cancel()
        settle(5.seconds)
        val (again, _) = open(Narrow.Mentions)
        assertEquals(listOf(3L, 4L), again.state.value.messages.map { it.id })
        settle(5.seconds)
        assertEquals(listOf("mentioned"), feedFetches())
    }

    @Test fun aFeedNotInTheLayoutIsntKept() = test {
        session.keepFeeds(listOf(Narrow.Mentions))
        settle(5.seconds)
        val (feed, _) = open(Narrow.Starred)
        assertTrue(!feed.state.value.isLoaded)
        settle()
        assertEquals(listOf("mentioned", "starred"), feedFetches())
    }

    @Test fun liveEventsUpdateAPreloadedFeedThatNobodyShows() = test({
        feeds["mentioned"] = listOf(topicMessage(3, flags = "\"mentioned\""))
    }) {
        session.keepFeeds(listOf(Narrow.Mentions))
        settle(5.seconds)
        server.newMessage(10, flags = "\"mentioned\"")
        server.newMessage(11)
        server.push("""{"type":"update_message","message_id":3,"message_ids":[3],"flags":["mentioned"],"rendering_only":false,
            "edit_timestamp":5,"stream_id":7,"rendered_content":"<p>edited</p>"}""")
        server.push(reaction("add", 10))
        settle()
        server.push("""{"type":"delete_message","message_ids":[3],"message_type":"stream"}""")
        val (feed, _) = open(Narrow.Mentions)
        val beforeDelete = feed.state.value.messages
        assertEquals(listOf(3L, 10L), beforeDelete.map { it.id })
        assertEquals("edited", beforeDelete.first().content.plainText)
        assertEquals(listOf(8), beforeDelete.last().reactions.map { it.userId })
        settle()
        assertEquals(listOf(10L), feed.state.value.messages.map { it.id })
        assertEquals(listOf("mentioned"), feedFetches())
    }

    @Test fun reactionsPicksUpAMessageThatGotItsFirstReaction() = test({
        feeds["reaction"] = listOf(message(5, reacted = true))
        direct[20] = message(20, reacted = true)
        direct[21] = message(21, sender = 8, reacted = true)
    }) {
        session.keepFeeds(listOf(Narrow.Reactions))
        settle(5.seconds)
        server.push(reaction("add", 20))
        server.push(reaction("add", 21))
        settle(2.seconds)
        val lookUps = server.requests.filter { it.first == "GET messages" && "message_ids" in it.second }
        assertEquals("one request for the burst", listOf("[20,21]"), lookUps.map { it.second["message_ids"] })
        val (feed, _) = open(Narrow.Reactions)
        // Aaron's message isn't one of yours, so the server leaves it out.
        assertEquals(listOf(5L, 20L), feed.state.value.messages.map { it.id })
        assertEquals(listOf("reaction"), feedFetches())
    }

    @Test fun reactionsPicksUpAKnownMessageAtOnce() = test({
        feeds["reaction"] = listOf(message(5, reacted = true))
    }) {
        session.keepFeeds(listOf(Narrow.Reactions))
        settle(5.seconds)
        server.push("""{"type":"message","message":${server.message(30)},"flags":["read"]}""")
        settle()
        server.push(reaction("add", 30))
        settle()
        val (feed, _) = open(Narrow.Reactions)
        assertEquals(listOf(5L, 30L), feed.state.value.messages.map { it.id })
        assertTrue(server.requests.none { "message_ids" in it.second })
    }

    @Test fun aFeedAddedToTheLayoutLoadsThen() = test {
        session.keepFeeds(listOf(Narrow.Mentions))
        settle(5.seconds)
        session.keepFeeds(listOf(Narrow.Mentions, Narrow.Starred))
        settle()
        assertEquals(listOf("mentioned", "starred"), feedFetches())
        val (feed, _) = open(Narrow.Starred)
        assertTrue(feed.state.value.isLoaded)
    }

    @Test fun aFeedTakenOutOfTheLayoutStopsBeingKept() = test {
        session.keepFeeds(listOf(Narrow.Mentions))
        settle(5.seconds)
        session.keepFeeds(emptyList())
        settle()
        session.keepFeeds(listOf(Narrow.Mentions))
        settle()
        assertEquals("loaded again", listOf("mentioned", "mentioned"), feedFetches())
    }

    @Test fun afterANewQueueAShownFeedLoadsAtOnceAndTheRestLater() = test {
        session.keepFeeds(listOf(Narrow.Mentions, Narrow.Starred))
        settle(5.seconds)
        val (shown, _) = open(Narrow.Starred)
        server.failures += "GET events" to FakeServer.HttpResponseSpec(400, """{"result":"error","msg":"x","code":"BAD_EVENT_QUEUE_ID"}""")
        server.newMessage(21)
        settle()
        assertEquals(listOf("mentioned", "starred", "starred"), feedFetches())
        assertTrue(shown.state.value.isLoaded)
        settle(5.seconds)
        assertEquals(listOf("mentioned", "starred", "starred", "mentioned"), feedFetches())
    }

    private companion object {
        val words = listOf("mentioned", "reaction", "starred", "home")
    }
}
