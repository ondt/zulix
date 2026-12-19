package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.MarkReadOnScroll
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.ZulipSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Settings' "Automatically mark messages as read": which feeds mark what you see as read. */
@OptIn(ExperimentalCoroutinesApi::class)
class MarkReadPolicyTest {
    private val lunch = Conversation.Topic(7, "lunch")
    private val withAaron = Conversation.Direct.of(listOf(8), selfUserId = 5)
    private val group = Conversation.Direct.of(listOf(8, 9), selfUserId = 5)
    private val withMyself = Conversation.Direct.of(emptyList(), selfUserId = 5)

    private val conversationViews = listOf(
        Narrow.InConversation(lunch),
        Narrow.InConversation(withAaron),
        Narrow.InConversation(group),
        Narrow.InConversation(withMyself),
    )
    private val mixedFeeds = listOf(Narrow.InChannel(7), Narrow.CombinedFeed, Narrow.Mentions, Narrow.Reactions, Narrow.Starred)

    /** What the account's web_mark_read_on_scroll_policy can be, as Zulix reads it. */
    private val desktopValues = listOf(MarkReadOnScroll.ALWAYS, MarkReadOnScroll.CONVERSATIONS_ONLY, MarkReadOnScroll.NEVER)

    private class Fixture(val server: FakeServer, val session: ZulipSession, val scope: TestScope) {
        val unreads get() = session.state.value!!.unreads
        fun settle(time: Duration = Duration.ZERO) {
            if (time > Duration.ZERO) scope.advanceTimeBy(time)
            scope.runCurrent()
        }

        /** The message IDs of every "mark as read" request so far, each request's IDs as the server got them. */
        fun readRequests() = server.requests.filter { it.first == "POST messages/flags" && it.second["flag"] == "read" }
            .map { it.second.getValue("messages") }
    }

    /** Unread: 1 and 2 in #design > lunch, 3 from Aaron, 4 in the group with Aaron and 9, 5 to yourself. */
    private fun test(prepare: FakeServer.() -> Unit = {}, body: suspend Fixture.() -> Unit) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val server = FakeServer(dispatcher).apply {
            unread = """{"streams":[{"stream_id":7,"topic":"lunch","unread_message_ids":[1,2]}],
                "pms":[{"other_user_id":8,"unread_message_ids":[3]},{"other_user_id":5,"unread_message_ids":[5]}],
                "huddles":[{"user_ids_string":"5,8,9","unread_message_ids":[4]}],"mentions":[2]}"""
            prepare()
        }
        val session = ZulipSession(server.api, backgroundScope, dispatcher)
        backgroundScope.launch { session.run() }
        runCurrent()
        Fixture(server, session, this).body()
    }

    @Test fun theDefaultIsOnlyInConversationViews() {
        assertEquals(MarkReadOnScroll.CONVERSATIONS_ONLY, MarkReadOnScroll.DEFAULT)
    }

    @Test fun aNewSessionStartsWithTheDefault() = test {
        assertEquals(MarkReadOnScroll.CONVERSATIONS_ONLY, session.markReadOnScroll.value)
    }

    @Test fun onlyInConversationViewsMeansOneTopicOrOneDirectConversation() {
        for (desktop in desktopValues) {
            for (narrow in conversationViews) assertTrue("$narrow", MarkReadOnScroll.CONVERSATIONS_ONLY.marksSeen(narrow, desktop))
            for (narrow in mixedFeeds) assertFalse("$narrow", MarkReadOnScroll.CONVERSATIONS_ONLY.marksSeen(narrow, desktop))
        }
    }

    @Test fun alwaysMarksInEveryFeedAndNeverInNone() {
        for (narrow in conversationViews + mixedFeeds) {
            for (desktop in desktopValues) {
                assertTrue("$narrow", MarkReadOnScroll.ALWAYS.marksSeen(narrow, desktop))
                assertFalse("$narrow", MarkReadOnScroll.NEVER.marksSeen(narrow, desktop))
            }
        }
    }

    @Test fun byDefaultSeeingMessagesInATopicMarksThemRead() = test {
        session.markSeen(Narrow.InConversation(lunch), listOf(1, 2))
        settle(1.seconds)
        assertEquals(emptySet<Long>(), unreads.ids(lunch))
        assertEquals(listOf("[1,2]"), readRequests())
    }

    @Test fun byDefaultSeeingMessagesInADirectOrGroupConversationMarksThemRead() = test {
        session.markSeen(Narrow.InConversation(withAaron), listOf(3))
        session.markSeen(Narrow.InConversation(group), listOf(4))
        session.markSeen(Narrow.InConversation(withMyself), listOf(5))
        settle(1.seconds)
        assertEquals(0, unreads.count(withAaron) + unreads.count(group) + unreads.count(withMyself))
        assertEquals(listOf("[3,4,5]"), readRequests())
    }

    @Test fun byDefaultMixedFeedsLeaveMessagesUnread() = test {
        for (narrow in mixedFeeds) session.markSeen(narrow, listOf(1, 2, 3, 4, 5))
        settle(5.seconds)
        assertEquals(setOf(1L, 2L), unreads.ids(lunch))
        assertTrue(2L in unreads.mentions)
        assertEquals(1, unreads.count(withAaron))
        assertEquals(1, unreads.count(group))
        assertEquals(emptyList<String>(), readRequests())

        // Opening the topic itself then marks them.
        session.markSeen(Narrow.InConversation(lunch), listOf(1, 2))
        settle(1.seconds)
        assertEquals(emptySet<Long>(), unreads.ids(lunch))
        assertEquals(listOf("[1,2]"), readRequests())
    }

    @Test fun alwaysMarksWhatYouSeeInMixedFeedsToo() = test {
        session.setMarkReadOnScroll(MarkReadOnScroll.ALWAYS)
        session.markSeen(Narrow.Mentions, listOf(2))
        session.markSeen(Narrow.InChannel(7), listOf(1))
        session.markSeen(Narrow.CombinedFeed, listOf(3))
        session.markSeen(Narrow.Starred, listOf(4))
        session.markSeen(Narrow.Reactions, listOf(5))
        settle(1.seconds)
        assertEquals(0, unreads.count(lunch) + unreads.count(withAaron) + unreads.count(group) + unreads.count(withMyself))
        assertEquals(listOf("[2,1,3,4,5]"), readRequests())
    }

    @Test fun neverMarksAnythingJustForBeingSeen() = test {
        session.setMarkReadOnScroll(MarkReadOnScroll.NEVER)
        for (narrow in conversationViews + mixedFeeds) session.markSeen(narrow, listOf(1, 2, 3, 4, 5))
        settle(5.seconds)
        assertEquals(2, unreads.count(lunch))
        assertEquals(1, unreads.count(withAaron))
        assertEquals(emptyList<String>(), readRequests())
    }

    @Test fun markingReadOnPurposeWorksWhateverTheSetting() = test {
        session.setMarkReadOnScroll(MarkReadOnScroll.NEVER)
        session.markRead(listOf(1, 3))
        settle(1.seconds)
        assertEquals(setOf(2L), unreads.ids(lunch))
        assertEquals(0, unreads.count(withAaron))
        assertEquals(listOf("[1,3]"), readRequests())

        // "Mark all messages as read" in a mixed feed.
        session.markAllRead(Narrow.Mentions)
        settle()
        val request = server.requests.single { it.first == "POST messages/flags/narrow" }.second
        assertEquals("add" to "read", request["op"] to request["flag"])
        assertTrue(request.getValue("narrow").contains("\"mentioned\""))
    }

    @Test fun theRecentCountMarksAConversationReadWhateverTheSetting() = test {
        session.setMarkReadOnScroll(MarkReadOnScroll.NEVER)
        session.markConversationRead(lunch)
        session.markConversationRead(withAaron)
        settle(5.seconds)
        assertEquals(0, unreads.count(lunch) + unreads.count(withAaron))
        assertEquals(1, server.requests.count { it.first == "POST messages/flags/narrow" })
        assertEquals(listOf("[3]"), readRequests())
    }

    @Test fun aMixedFeedKeepsShowingWhatIsUnread() = test({
        history += topicMessage(2, flags = "\"mentioned\"")
        feeds["mentioned"] = listOf(topicMessage(2, flags = "\"mentioned\""))
    }) {
        val feed = session.openFeed(Narrow.Mentions, Anchor.FirstUnread, scope.backgroundScope)
        settle(1.seconds)
        assertEquals(listOf(2L), feed.state.value.messages.map { it.id })
        session.markSeen(Narrow.Mentions, listOf(2))
        settle(5.seconds)
        assertFalse(feed.state.value.messages.single().isRead)
        assertTrue(2L in unreads.ids(lunch))
    }

    @Test fun preloadedFeedsNeverMarkAnythingRead() = preloadedFeedsMarkNothing(MarkReadOnScroll.ALWAYS)

    @Test fun preloadedFeedsNeverMarkAnythingReadWhenDesktopAlwaysDoes() = preloadedFeedsMarkNothing(MarkReadOnScroll.SAME_AS_DESKTOP, desktopPolicy = 1)

    private fun preloadedFeedsMarkNothing(policy: MarkReadOnScroll, desktopPolicy: Int? = null) = test({
        val unreadMention = topicMessage(2, flags = "\"mentioned\"")
        feeds["mentioned"] = listOf(unreadMention)
        feeds["reaction"] = listOf(topicMessage(1))
        feeds["starred"] = listOf(topicMessage(1, flags = "\"starred\""))
        feeds["home"] = listOf(topicMessage(1), unreadMention, directMessage(3))
        history += listOf(topicMessage(1, flags = "\"starred\""), unreadMention, directMessage(3).replace("\"read\"", ""))
        if (desktopPolicy != null) moreState = desktop(desktopPolicy)
    }) {
        session.setMarkReadOnScroll(policy)
        val narrows = listOf(Narrow.Mentions, Narrow.Reactions, Narrow.Starred, Narrow.CombinedFeed)
        session.ensureReady(narrows)
        settle(30.seconds)
        // Ready in the background, from the store: they open loaded.
        for (narrow in narrows) {
            val job = Job(scope.backgroundScope.coroutineContext[Job])
            assertTrue("$narrow", session.openFeed(narrow, Anchor.FirstUnread, scope.backgroundScope + job).state.value.isLoaded)
            job.cancel()
        }
        server.newMessage(10, flags = "\"mentioned\"")
        settle(30.seconds)
        assertEquals(setOf(1L, 2L, 10L), unreads.ids(lunch))
        assertEquals(emptyList<String>(), readRequests())
        assertTrue(server.requests.none { it.first == "POST messages/flags/narrow" })
    }

    // region Same as desktop

    /** The account's web_mark_read_on_scroll_policy, as register's user_settings has it. */
    private fun desktop(policy: Int) = ""","user_settings":{"web_mark_read_on_scroll_policy":$policy}"""

    private fun desktopChanges(policy: Int) = """{"type":"user_settings","op":"update","property":"web_mark_read_on_scroll_policy","value":$policy}"""

    /** Sees 2 in Mentions, then 1 in its topic, and gives the read requests after each. */
    private suspend fun Fixture.seeInMentionsThenInTheTopic(): Pair<List<String>, List<String>> {
        session.markSeen(Narrow.Mentions, listOf(2))
        settle(1.seconds)
        val afterMentions = readRequests()
        session.markSeen(Narrow.InConversation(lunch), listOf(1))
        settle(1.seconds)
        return afterMentions to readRequests()
    }

    /** Zulix only ever reads the account's setting. */
    private fun Fixture.assertDesktopSettingUntouched() = assertTrue(server.requests.none { it.first.startsWith("PATCH settings") })

    @Test fun sameAsDesktopWhenDesktopSaysAlways() = test({ moreState = desktop(1) }) {
        session.setMarkReadOnScroll(MarkReadOnScroll.SAME_AS_DESKTOP)
        val (afterMentions, afterTopic) = seeInMentionsThenInTheTopic()
        assertEquals(listOf("[2]"), afterMentions)
        assertEquals(listOf("[2]", "[1]"), afterTopic)
        assertEquals(emptySet<Long>(), unreads.ids(lunch))
        assertDesktopSettingUntouched()
    }

    @Test fun sameAsDesktopWhenDesktopSaysOnlyInConversationViews() = test({ moreState = desktop(2) }) {
        session.setMarkReadOnScroll(MarkReadOnScroll.SAME_AS_DESKTOP)
        val (afterMentions, afterTopic) = seeInMentionsThenInTheTopic()
        assertEquals(emptyList<String>(), afterMentions)
        assertEquals(listOf("[1]"), afterTopic)
        assertEquals(setOf(2L), unreads.ids(lunch))
        assertDesktopSettingUntouched()
    }

    @Test fun sameAsDesktopWhenDesktopSaysNever() = test({ moreState = desktop(3) }) {
        session.setMarkReadOnScroll(MarkReadOnScroll.SAME_AS_DESKTOP)
        val (afterMentions, afterTopic) = seeInMentionsThenInTheTopic()
        assertEquals(emptyList<String>(), afterMentions)
        assertEquals(emptyList<String>(), afterTopic)
        assertEquals(setOf(1L, 2L), unreads.ids(lunch))
        assertDesktopSettingUntouched()
    }

    @Test fun sameAsDesktopTreatsAnUnknownOrMissingValueAsAlways() {
        assertEquals(MarkReadOnScroll.ALWAYS, MarkReadOnScroll.ofDesktop(null))
        assertEquals(MarkReadOnScroll.ALWAYS, MarkReadOnScroll.ofDesktop(4))
        assertEquals(MarkReadOnScroll.ALWAYS, MarkReadOnScroll.ofDesktop(0))
        assertEquals(MarkReadOnScroll.CONVERSATIONS_ONLY, MarkReadOnScroll.ofDesktop(2))
        assertEquals(MarkReadOnScroll.NEVER, MarkReadOnScroll.ofDesktop(3))
    }

    @Test fun sameAsDesktopWithAnUnknownValueMarksLikeAlways() = test({ moreState = desktop(4) }) {
        session.setMarkReadOnScroll(MarkReadOnScroll.SAME_AS_DESKTOP)
        assertEquals(MarkReadOnScroll.ALWAYS, session.state.value!!.settings.desktopMarkReadOnScroll)
        val (afterMentions, _) = seeInMentionsThenInTheTopic()
        assertEquals(listOf("[2]"), afterMentions)
    }

    @Test fun sameAsDesktopFollowsAChangeOnDesktopAtOnce() = test({ moreState = desktop(3) }) {
        session.setMarkReadOnScroll(MarkReadOnScroll.SAME_AS_DESKTOP)
        session.markSeen(Narrow.InConversation(lunch), listOf(1))
        settle(1.seconds)
        assertEquals(emptyList<String>(), readRequests())

        // Changed to Only in conversation views on desktop, while the topic stays open here.
        server.push(desktopChanges(2))
        settle(1.seconds)
        assertEquals(MarkReadOnScroll.CONVERSATIONS_ONLY, session.state.value!!.settings.desktopMarkReadOnScroll)
        session.markSeen(Narrow.Mentions, listOf(2))
        settle(1.seconds)
        assertEquals(emptyList<String>(), readRequests())
        session.markSeen(Narrow.InConversation(lunch), listOf(1))
        settle(1.seconds)
        assertEquals(listOf("[1]"), readRequests())

        // Then to Always: Mentions, still open, marks too.
        server.push(desktopChanges(1))
        settle(1.seconds)
        session.markSeen(Narrow.Mentions, listOf(2))
        settle(1.seconds)
        assertEquals(listOf("[1]", "[2]"), readRequests())

        // And to Never again.
        server.push(desktopChanges(3))
        settle(1.seconds)
        session.markSeen(Narrow.InConversation(withAaron), listOf(3))
        settle(1.seconds)
        assertEquals(listOf("[1]", "[2]"), readRequests())
        assertEquals(1, unreads.count(withAaron))

        assertEquals("your choice here stays", MarkReadOnScroll.SAME_AS_DESKTOP, session.markReadOnScroll.value)
        assertDesktopSettingUntouched()
    }

    @Test fun aChangeOnDesktopDoesNothingUnlessYouChoseSameAsDesktop() = test({ moreState = desktop(3) }) {
        server.push(desktopChanges(1))
        settle(1.seconds)
        session.markSeen(Narrow.Mentions, listOf(2))
        settle(1.seconds)
        assertEquals("the default, Only in conversation views", emptyList<String>(), readRequests())
        assertEquals(MarkReadOnScroll.CONVERSATIONS_ONLY, session.markReadOnScroll.value)
    }

    @Test fun markingReadOnPurposeWorksWhenDesktopSaysNever() = test({ moreState = desktop(3) }) {
        session.setMarkReadOnScroll(MarkReadOnScroll.SAME_AS_DESKTOP)
        session.markRead(listOf(3))
        session.markConversationRead(lunch)
        settle(5.seconds)
        assertEquals(0, unreads.count(lunch) + unreads.count(withAaron))
        assertEquals(listOf("[3]"), readRequests())
        assertEquals(1, server.requests.count { it.first == "POST messages/flags/narrow" })
    }

    @Test fun theChoiceIsKeptAsItsName() {
        assertEquals(listOf("ALWAYS", "CONVERSATIONS_ONLY", "NEVER", "SAME_AS_DESKTOP"), MarkReadOnScroll.entries.map { it.stored })
        for (policy in MarkReadOnScroll.entries) assertEquals(policy, MarkReadOnScroll.fromStored(policy.stored))
    }

    @Test fun nothingKeptOrSomethingUnknownMeansTheDefault() {
        assertNull(MarkReadOnScroll.fromStored(null))
        assertNull(MarkReadOnScroll.fromStored("SOMETIMES"))
        assertNull(MarkReadOnScroll.fromStored("same_as_desktop"))
    }

    @Test fun theListShowsSameAsDesktopLast() {
        assertEquals(
            listOf(MarkReadOnScroll.ALWAYS, MarkReadOnScroll.CONVERSATIONS_ONLY, MarkReadOnScroll.NEVER, MarkReadOnScroll.SAME_AS_DESKTOP),
            MarkReadOnScroll.entries,
        )
    }

    // endregion
}
