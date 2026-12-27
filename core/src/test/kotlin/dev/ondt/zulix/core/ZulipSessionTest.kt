package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.ColorScheme
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.EmojiCategory
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.reactionGroups
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.MessageWindow
import dev.ondt.zulix.core.session.ZulipSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class ZulipSessionTest {
    private val lunch = Conversation.Topic(7, "lunch")

    private class Fixture(val server: FakeServer, val session: ZulipSession, val scope: TestScope) {
        val state get() = session.state.value!!
        fun feed(narrow: Narrow) = MessageWindow(session, narrow, Anchor.FirstUnread, scope.backgroundScope).also { scope.runCurrent() }
        fun settle() = scope.runCurrent()
    }

    private fun test(prepare: FakeServer.() -> Unit = {}, body: suspend Fixture.() -> Unit) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val server = FakeServer(dispatcher).apply(prepare)
        val session = ZulipSession(server.api, backgroundScope, dispatcher)
        backgroundScope.launch { session.run() }
        runCurrent()
        Fixture(server, session, this).body()
    }

    @Test fun loadsStateAndGoesLive() = test {
        assertEquals(ConnectionStatus.LIVE, session.status.value)
        assertEquals("design", state.channels[7]?.name)
        assertEquals(ColorScheme.DARK, state.settings.colorScheme)
    }

    @Test fun registerSaysWhatTheStoreNeedsToKnow() = test({
        unread = """{"pms":[],"streams":[],"huddles":[],"mentions":[],"old_unreads_missing":true}"""
        moreState = ""","starred_messages":[3,4],"subscriptions":[
            {"stream_id":7,"name":"design","color":"#76ce90","history_public_to_subscribers":true},
            {"stream_id":9,"name":"secret","color":"#76ce90","invite_only":true,"history_public_to_subscribers":false},
            {"stream_id":11,"name":"old","color":"#76ce90"}]"""
    }) {
        assertTrue(state.oldUnreadsMissing)
        assertEquals(setOf(3L, 4L), state.starred)
        assertEquals(listOf(true, false, true), listOf(7, 9, 11).map { state.channels.getValue(it).historyPublicToSubscribers })
        assertTrue("starred_messages" in server.requests.first { it.first == "POST register" }.second.getValue("fetch_event_types"))
        // Events keep them current.
        server.push("""{"type":"update_message_flags","op":"add","flag":"starred","messages":[5],"all":false}""")
        server.push("""{"type":"update_message_flags","op":"remove","flag":"starred","messages":[3],"all":false}""")
        server.push("""{"type":"delete_message","message_ids":[4],"message_type":"stream","stream_id":7,"topic":"lunch"}""")
        server.push("""{"type":"stream","op":"update","stream_id":9,"name":"secret","property":"invite_only","value":true,"history_public_to_subscribers":true}""")
        settle()
        assertEquals(setOf(5L), state.starred)
        assertTrue(state.channels.getValue(9).historyPublicToSubscribers)
    }

    @Test fun liveMessagesReachOnlyMatchingFeedsAndCountAsUnread() = test {
        val feed = feed(Narrow.InConversation(lunch))
        val other = feed(Narrow.InConversation(Conversation.Topic(7, "dinner")))
        server.newMessage(10, topic = "LUNCH", flags = "\"mentioned\"")
        settle()
        assertEquals(listOf(10L), feed.state.value.messages.map { it.id })
        assertEquals(emptyList<Long>(), other.state.value.messages.map { it.id })
        assertEquals(1, state.unreads.count(lunch))
        assertTrue(state.unreads.hasMention(lunch))
    }

    @Test fun mentionsOfEveryoneInMutedTopicsDontCountAsUnreadMentions() = test {
        server.push("""{"type":"user_topic","stream_id":7,"topic_name":"dinner","last_updated":1,"visibility_policy":1}""")
        server.newMessage(10, flags = "\"stream_wildcard_mentioned\",\"wildcard_mentioned\"")
        server.newMessage(11, topic = "dinner", flags = "\"stream_wildcard_mentioned\",\"wildcard_mentioned\"")
        server.newMessage(12, topic = "dinner", flags = "\"mentioned\"")
        server.newMessage(13, topic = "dinner", flags = "\"topic_wildcard_mentioned\"")
        settle()
        assertEquals(setOf(10L, 12L), state.unreads.mentions)
        // An edit that adds one in a muted topic doesn't either.
        server.push(
            """{"type":"update_message","message_id":11,"message_ids":[11],"rendered_content":"<p>x</p>",
            "flags":["stream_wildcard_mentioned"],"edit_timestamp":5}""",
        )
        server.push(
            """{"type":"update_message","message_id":13,"message_ids":[13],"rendered_content":"<p>x</p>",
            "flags":["mentioned"],"edit_timestamp":5}""",
        )
        settle()
        assertEquals(setOf(10L, 12L, 13L), state.unreads.mentions)
    }

    @Test fun mutedTopicsStayOutOfTheCombinedFeed() = test {
        val feed = feed(Narrow.CombinedFeed)
        server.push("""{"type":"user_topic","stream_id":7,"topic_name":"lunch","last_updated":1,"visibility_policy":1}""")
        server.newMessage(10)
        server.newMessage(11, topic = "dinner")
        settle()
        assertEquals(listOf(11L), feed.state.value.messages.map { it.id })
    }

    @Test fun markingReadUpdatesAtOnceAndBatchesRequests() = test({
        unread = """{"streams":[{"stream_id":7,"topic":"lunch","unread_message_ids":[1,2,3]}]}"""
    }) {
        session.markRead(listOf(1))
        session.markRead(listOf(2, 99))
        settle()
        assertEquals(setOf(3L), state.unreads.ids(lunch))
        scope.advanceTimeBy(1.seconds)
        val sent = server.requests.filter { it.first == "POST messages/flags" }
        assertEquals(listOf("[1,2]"), sent.map { it.second["messages"] })
    }

    @Test fun markReadRetriesAfterAServerError() = test({
        unread = """{"streams":[{"stream_id":7,"topic":"lunch","unread_message_ids":[1]}]}"""
        failures += "POST messages/flags" to FakeServer.HttpResponseSpec(502, "<html>")
    }) {
        session.markRead(listOf(1))
        scope.advanceTimeBy(5.seconds)
        assertEquals(2, server.requests.count { it.first == "POST messages/flags" })
    }

    @Test fun sentMessageIsReplacedByItsEcho() = test {
        val feed = feed(Narrow.InConversation(lunch))
        session.send("hello", lunch)
        settle()
        val outgoing = session.outgoing.value.single()
        assertEquals(500L, outgoing.sentId)
        val request = server.requests.last { it.first == "POST messages" }.second
        assertEquals(
            listOf("channel", "7", "lunch", "q1", outgoing.localId),
            listOf("type", "to", "topic", "queue_id", "local_id").map { request[it] },
        )

        server.newMessage(500, localId = outgoing.localId, flags = "\"read\"")
        settle()
        assertEquals(emptyList<Any>(), session.outgoing.value)
        assertEquals(listOf(500L), feed.state.value.messages.map { it.id })
        assertEquals(0, state.unreads.count(lunch))
    }

    @Test fun failedSendKeepsTheTextAndCanBeRetried() = test({
        failures += "POST messages" to FakeServer.HttpResponseSpec(400, """{"result":"error","msg":"Channel is archived","code":"BAD_REQUEST"}""")
    }) {
        session.send("hello", lunch)
        settle()
        val failed = session.outgoing.value.single()
        assertEquals("Channel is archived", failed.error?.message)
        session.retrySend(failed.localId)
        settle()
        assertEquals(500L, session.outgoing.value.single().sentId)
    }

    @Test fun editsDeletionsAndFlagsApply() = test({
        history += topicMessage(1, flags = "\"read\"")
        history += topicMessage(2, flags = "\"read\"")
    }) {
        val feed = feed(Narrow.InConversation(lunch))
        server.push(
            """{"type":"update_message","message_id":1,"message_ids":[1],"flags":["read"],"rendering_only":false,
            "edit_timestamp":5,"stream_id":7,"rendered_content":"<p>edited</p>"}""",
        )
        server.push("""{"type":"delete_message","message_ids":[2],"message_type":"stream"}""")
        server.push("""{"type":"update_message_flags","op":"add","operation":"add","flag":"starred","messages":[1],"all":false}""")
        settle()
        val message = feed.state.value.messages.single()
        assertEquals("edited", message.content.plainText)
        assertTrue(message.isEdited && message.isStarred && message.isRead)
    }

    @Test fun markingUnreadElsewhereCountsMessagesNeverFetched() = test {
        server.push(
            """{"type":"update_message_flags","op":"remove","operation":"remove","flag":"read","messages":[3],"all":false,
            "message_details":{"3":{"type":"private","user_ids":[8]}}}""",
        )
        settle()
        assertEquals(1, state.unreads.count(Conversation.Direct.of(listOf(8), 5)))
    }

    @Test fun resolvingATopicTellsTheOpenFeedWhereItWent() = test({
        unread = """{"streams":[{"stream_id":7,"topic":"lunch","unread_message_ids":[2]}]}"""
        history += topicMessage(1, flags = "\"read\"")
        history += topicMessage(2)
    }) {
        val feed = feed(Narrow.InConversation(lunch))
        server.push(
            """{"type":"update_message","message_id":1,"message_ids":[1,2],"flags":["read"],"rendering_only":false,
            "stream_id":7,"orig_subject":"lunch","subject":"✔ lunch","propagate_mode":"change_all"}""",
        )
        settle()
        val resolved = Conversation.Topic(7, "✔ lunch")
        assertEquals(resolved, feed.state.value.movedTo)
        assertEquals(setOf(2L), state.unreads.ids(resolved))
        assertEquals(0, state.unreads.count(lunch))
    }

    @Test fun messagesArrivingDuringTheFirstFetchAreKept() = test {
        val feed = MessageWindow(session, Narrow.InConversation(lunch), Anchor.Newest, scope.backgroundScope)
        server.newMessage(10)
        settle()
        assertEquals(listOf(10L), feed.state.value.messages.map { it.id })
    }

    @Test fun startsOverWhenTheServerDropsTheQueue() = test {
        val feed = feed(Narrow.InConversation(lunch))
        server.failures += "GET events" to FakeServer.HttpResponseSpec(400, """{"result":"error","msg":"x","code":"BAD_EVENT_QUEUE_ID"}""")
        server.newMessage(10)
        settle()
        server.history += server.topicMessage(11)
        scope.advanceTimeBy(2.seconds)
        assertEquals(2, server.queueNumber)
        assertEquals(ConnectionStatus.LIVE, session.status.value)
        assertTrue(feed.state.value.isLoaded)
    }

    @Test fun oneDroppedRequestIsRetriedQuietly() = test {
        server.failures += "GET events" to FakeServer.HttpResponseSpec(502, "<html>bad gateway</html>")
        server.newMessage(10) // answers the open request, so the next one fails
        val seen = mutableListOf<ConnectionStatus>()
        val watcher = scope.backgroundScope.launch(UnconfinedTestDispatcher(scope.testScheduler)) { session.status.collect(seen::add) }
        settle()
        server.newMessage(11)
        settle()
        watcher.cancel()
        assertEquals(listOf(ConnectionStatus.LIVE), seen)
        assertEquals(11L, session.store.newest.value?.get(lunch)?.id)
    }

    @Test fun reportsOutagesAndRecovers() = test {
        // Fail at 0, 0, 0.25, 1.25 and 3.25 s, and work at 7.25 s.
        repeat(5) { server.failures += "GET events" to FakeServer.HttpResponseSpec(502, "<html>bad gateway</html>") }
        server.newMessage(10)
        settle()
        assertEquals(ConnectionStatus.LIVE, session.status.value) // not worth telling yet
        assertNotNull(session.connectionError.value)
        scope.advanceTimeBy(3.5.seconds)
        assertEquals(ConnectionStatus.RECONNECTING, session.status.value)
        scope.advanceTimeBy(4.seconds)
        assertEquals(ConnectionStatus.LIVE, session.status.value)
        assertNull(session.connectionError.value)
    }

    @Test fun anOddEventDoesNotStopLaterOnes() = test {
        server.push("""{"type":"update_message_flags","op":"add","flag":"read"}""")
        server.push("""{"type":"brand_new_event","x":[]}""")
        server.newMessage(10)
        // What the odd ones changed isn't known, so the state is downloaded again.
        server.unread = """{"pms":[],"streams":[{"stream_id":7,"topic":"lunch","unread_message_ids":[10]}],"huddles":[],"mentions":[]}"""
        settle()
        assertEquals(2, server.queueNumber)
        assertEquals(1, state.unreads.count(lunch))
    }

    @Test fun typingExpiresOnItsOwn() = test {
        server.push("""{"type":"typing","op":"start","message_type":"stream","sender":{"user_id":8,"email":"a"},"stream_id":7,"topic":"lunch"}""")
        settle()
        assertEquals(setOf(8), session.typing.value[lunch])
        scope.advanceTimeBy(46.seconds)
        assertFalse(lunch in session.typing.value)
    }

    private val thumbsUp = Emoji.popular.first()
    private fun reaction(op: String, messageId: Long, userId: Int, emoji: Emoji = thumbsUp) = """{"type":"reaction","op":"$op",
        "message_id":$messageId,"emoji_name":"${emoji.name}","emoji_code":"${emoji.code}","reaction_type":"${emoji.type}","user_id":$userId}"""

    @Test fun reactionsFollowTheServer() = test({ history += topicMessage(10) }) {
        val feed = feed(Narrow.InConversation(lunch))
        server.push(reaction("add", 10, 8))
        server.push(reaction("add", 10, 9))
        server.push(reaction("add", 10, 9, Emoji(Emoji.CUSTOM, "3", "party")))
        server.push(reaction("remove", 10, 8))
        settle()
        val groups = feed.state.value.messages.single().reactionGroups
        assertEquals(listOf(thumbsUp to listOf(9), Emoji(Emoji.CUSTOM, "3", "x") to listOf(9)), groups.map { it.emoji to it.userIds })
    }

    @Test fun yourReactionShowsAtOnceAndCountsOnce() = test({ history += topicMessage(10) }) {
        val feed = feed(Narrow.InConversation(lunch))
        session.toggleReaction(10, thumbsUp)
        server.push(reaction("add", 10, 5)) // the server's echo
        settle()
        assertEquals(listOf(5), feed.state.value.messages.single().reactions.map { it.userId })
        val sent = server.requests.last { it.first == "POST messages/10/reactions" }.second
        assertEquals(mapOf("emoji_name" to "+1", "emoji_code" to "1f44d", "reaction_type" to "unicode_emoji"), sent)
        session.toggleReaction(10, thumbsUp)
        settle()
        assertEquals(emptyList<Any>(), feed.state.value.messages.single().reactions)
        assertEquals("DELETE messages/10/reactions", server.requests.last { "reactions" in it.first }.first)
    }

    private fun Fixture.pills(feed: MessageWindow) = feed.state.value.messages.single().reactionGroups.map { it.emoji.name to it.userIds }
    private suspend fun Fixture.savedPills() = session.store.reactions(listOf(10L)).first.single().reactions.reactionGroups().map { it.emoji.name to it.userIds }

    @Test fun yourReactionKeepsItsPlaceAmongOthers() = test({ history += topicMessage(10) }) {
        val feed = feed(Narrow.InConversation(lunch))
        // First, in the middle and last to react: you stay where you reacted, and the server's echo moves nothing.
        server.push(reaction("add", 10, 8))
        settle()
        session.toggleReaction(10, thumbsUp)
        server.push(reaction("add", 10, 9))
        server.push(reaction("add", 10, 5))
        settle()
        assertEquals(listOf("+1" to listOf(8, 5, 9)), pills(feed))
        assertEquals(listOf("+1" to listOf(8, 5, 9)), savedPills())
        // Taking yours back and adding it again puts you last, as in the web app.
        session.toggleReaction(10, thumbsUp)
        server.push(reaction("remove", 10, 5))
        settle()
        assertEquals(listOf("+1" to listOf(8, 9)), pills(feed))
        session.toggleReaction(10, thumbsUp)
        server.push(reaction("add", 10, 5))
        settle()
        assertEquals(listOf("+1" to listOf(8, 9, 5)), pills(feed))
        assertEquals(listOf("+1" to listOf(8, 9, 5)), savedPills())
    }

    @Test fun aPillStaysPutWhenItsFirstReactionGoes() = test({ history += topicMessage(10) }) {
        val feed = feed(Narrow.InConversation(lunch))
        val tada = Emoji(Emoji.UNICODE, "1f389", "tada")
        session.toggleReaction(10, thumbsUp)
        server.push(reaction("add", 10, 5))
        server.push(reaction("add", 10, 8, tada))
        server.push(reaction("add", 10, 9))
        settle()
        assertEquals(listOf("+1" to listOf(5, 9), "tada" to listOf(8)), pills(feed))
        session.toggleReaction(10, thumbsUp)
        server.push(reaction("remove", 10, 5))
        settle()
        assertEquals(listOf("+1" to listOf(9), "tada" to listOf(8)), pills(feed))
        assertEquals(listOf("+1" to listOf(9), "tada" to listOf(8)), savedPills())
        // A pill that empties and comes back goes last.
        server.push(reaction("remove", 10, 9))
        server.push(reaction("add", 10, 9))
        settle()
        assertEquals(listOf("tada" to listOf(8), "+1" to listOf(9)), pills(feed))
    }

    @Test fun historyKeepsTheServersOrder() = test({
        history += sentAt(
            10,
            1_700_000_000,
            reactions = listOf(8 to "1f389", 5 to "1f44d", 9 to "1f389", 9 to "1f44d").joinToString(",") { (user, code) ->
                """{"emoji_name":"x$code","emoji_code":"$code","reaction_type":"unicode_emoji","user_id":$user}"""
            },
        )
    }) {
        val feed = feed(Narrow.InConversation(lunch))
        assertEquals(listOf("x1f389" to listOf(8, 9), "x1f44d" to listOf(5, 9)), pills(feed))
    }

    @Test fun showingNamesFollowsTheSetting() = test {
        assertTrue(state.settings.showReactionNames)
        server.push("""{"type":"user_settings","op":"update","property":"display_emoji_reaction_users","value":false}""")
        settle()
        assertFalse(state.settings.showReactionNames)
    }

    @Test fun aRefusedReactionIsTakenBack() = test({ history += topicMessage(10) }) {
        val feed = feed(Narrow.InConversation(lunch))
        server.failures += "POST messages/10/reactions" to FakeServer.HttpResponseSpec(400, """{"result":"error","msg":"No","code":"BAD_REQUEST"}""")
        assertTrue(runCatching { session.toggleReaction(10, thumbsUp) }.isFailure)
        settle()
        assertEquals(emptyList<Any>(), feed.state.value.messages.single().reactions)
        server.failures += "POST messages/10/reactions" to FakeServer.HttpResponseSpec(400, """{"result":"error","msg":"x","code":"REACTION_ALREADY_EXISTS"}""")
        session.toggleReaction(10, thumbsUp)
        settle()
        assertEquals(1, feed.state.value.messages.single().reactions.size)
    }

    @Test fun theEmojisetComesFromTheServerAndFollowsChangesElsewhere() = test {
        assertEquals("twitter", state.settings.emojiset)
        assertEquals(
            listOf("google" to "Google", "twitter" to "Twitter", "text" to "Plain text"),
            state.emojisets.map { it.key to it.name },
        )
        assertEquals("Twitter", state.emojiset.name)
        server.push("""{"type":"user_settings","op":"update","property":"emojiset","value":"text"}""")
        settle()
        assertTrue(state.showsEmojiAsText)
    }

    @Test fun eachEmojisetHasItsOwnPictures() = test {
        val octopus = Emoji(Emoji.UNICODE, "1f419", "octopus")
        assertEquals(
            listOf("/static/generated/emoji/images-twitter-64/1f44d.png", "/static/generated/emoji/images-google-64/1f44d.png"),
            state.emojiUrls(thumbsUp),
        )
        assertEquals(listOf("/static/generated/emoji/images-google-64/1f419.png"), state.emojiUrls(octopus))
        assertEquals(listOf("/user_avatars/2/emoji/images/3.gif"), state.emojiUrls(Emoji(Emoji.CUSTOM, "3", "party")))
        assertEquals(emptyList<String>(), state.emojiUrls(Emoji(Emoji.CUSTOM, "99", "gone")))
        session.setEmojiset("google")
        assertEquals(listOf("/static/generated/emoji/images-google-64/1f44d.png"), state.emojiUrls(thumbsUp))
        // The picker still needs pictures when messages show names; the web app uses Google's then.
        session.setEmojiset("text")
        assertEquals(listOf("/static/generated/emoji/images-google-64/1f44d.png"), state.emojiUrls(thumbsUp))
    }

    @Test fun choosingAnEmojisetShowsAtOnceAndSavesIt() = test {
        session.setEmojiset("google")
        assertEquals("google", state.settings.emojiset)
        assertEquals("PATCH settings" to mapOf("emojiset" to "google"), server.requests.last())
        server.push("""{"type":"user_settings","op":"update","property":"emojiset","value":"google"}""") // the echo
        settle()
        assertEquals("google", state.settings.emojiset)
    }

    @Test fun aRefusedEmojisetIsTakenBack() = test {
        server.failures += "PATCH settings" to FakeServer.HttpResponseSpec(400, """{"result":"error","msg":"Invalid emojiset","code":"BAD_REQUEST"}""")
        val error = runCatching { session.setEmojiset("apple") }.exceptionOrNull()
        assertEquals("Invalid emojiset", (error as ZulipException).message)
        assertEquals("twitter", state.settings.emojiset)
    }

    @Test fun notificationsWhileOnlineComeFromTheServerAndFollowChangesElsewhere() = test({ moreState = ""","user_settings":{"enable_online_push_notifications":false}""" }) {
        assertFalse(state.settings.pushesWhileOnline)
        server.push("""{"type":"user_settings","op":"update","property":"enable_online_push_notifications","value":true}""")
        settle()
        assertTrue(state.settings.pushesWhileOnline)
    }

    @Test fun notificationsWhileOnlineAreOnUnlessTheServerSaysOtherwise() = test {
        assertTrue(state.settings.pushesWhileOnline)
    }

    @Test fun turningOffNotificationsWhileOnlineShowsAtOnceAndSavesIt() = test {
        session.setPushesWhileOnline(false)
        assertFalse(state.settings.pushesWhileOnline)
        assertEquals("PATCH settings" to mapOf("enable_online_push_notifications" to "false"), server.requests.last())
        session.setPushesWhileOnline(false) // already so: nothing to send
        assertEquals(1, server.requests.count { it.first == "PATCH settings" })
        session.setPushesWhileOnline(true)
        assertEquals("PATCH settings" to mapOf("enable_online_push_notifications" to "true"), server.requests.last())
    }

    @Test fun aRefusedNotificationsWhileOnlineChangeIsTakenBack() = test {
        server.failures += "PATCH settings" to FakeServer.HttpResponseSpec(400, """{"result":"error","msg":"Not allowed","code":"BAD_REQUEST"}""")
        val error = runCatching { session.setPushesWhileOnline(false) }.exceptionOrNull()
        assertEquals("Not allowed", (error as ZulipException).message)
        assertTrue(state.settings.pushesWhileOnline)
    }

    @Test fun aReactionBringsYourMessageIntoTheReactionsView() = test({ history += topicMessage(10, sender = 5) }) {
        val everything = feed(Narrow.InConversation(lunch))
        server.history.clear()
        val feed = feed(Narrow.Reactions)
        server.newMessage(11) // someone else's
        server.push(reaction("add", 11, 5))
        server.push(reaction("add", 10, 8))
        settle()
        assertEquals(listOf(10L, 11L), everything.state.value.messages.map { it.id })
        assertEquals(listOf(10L), feed.state.value.messages.map { it.id })
    }

    @Test fun offersEmojiInTheWebAppsSections() = test({ (10L..14).forEach { history += topicMessage(it) } }) {
        feed(Narrow.InConversation(lunch))
        (10L..14).forEach { server.push(reaction("add", it, 5, Emoji(Emoji.CUSTOM, "3", "party"))) }
        settle()
        val sections = session.emojiSections()
        assertEquals(listOf(EmojiCategory.FREQUENT, EmojiCategory.SMILEYS, EmojiCategory.PEOPLE, EmojiCategory.CUSTOM), sections.map { it.category })
        assertEquals(listOf("party", "+1", "heart"), sections.first().choices.map { it.emoji.name }) // only what the server has
        assertEquals(listOf("party", "zulip"), sections.last().choices.map { it.emoji.name }) // without the deactivated one
        assertEquals(listOf("/user_avatars/2/emoji/images/3.gif"), state.emojiUrls(sections.last().choices.first().emoji))
    }

    @Test fun errorsCarryTheServersExplanation() = runTest {
        val server = FakeServer(StandardTestDispatcher(testScheduler))
        server.failures += "POST messages" to FakeServer.HttpResponseSpec(429, """{"result":"error","msg":"Slow down","code":"RATE_LIMIT_HIT","retry-after":2.5}""")
        val error = runCatching { server.api.sendMessage(lunch, "x", 5) }.exceptionOrNull() as ZulipException
        assertEquals(listOf("RATE_LIMIT_HIT", "Slow down", 2.5.seconds), listOf(error.code, error.message, error.retryAfter))
    }
}
