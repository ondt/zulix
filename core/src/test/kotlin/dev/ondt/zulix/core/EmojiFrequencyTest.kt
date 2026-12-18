package dev.ondt.zulix.core

import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.EmojiCategory
import dev.ondt.zulix.core.model.EmojiPick
import dev.ondt.zulix.core.model.Reaction
import dev.ondt.zulix.core.model.frequentEmoji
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

/** "Frequently used", counted the web app's way. You are user 5. */
@OptIn(ExperimentalCoroutinesApi::class)
class EmojiFrequencyTest {
    private val snail = Emoji(Emoji.UNICODE, "1f40c", "snail")
    private val party = Emoji(Emoji.CUSTOM, "3", "party")
    private fun numbered(n: Int) = Emoji(Emoji.UNICODE, "1f3${n.toString().padStart(2, '0')}", "e$n")

    /** [count] messages, each with these reactions. Message IDs start at [from]. */
    private fun messages(count: Int, vararg reactions: Reaction, from: Long = 1) =
        (from until from + count).associateWith { reactions.toList() }

    @Test fun startsWithThePopularOnes() = assertEquals(Emoji.popular, frequentEmoji(emptyMap(), 5))

    @Test fun yourOwnReactionsCountMost() {
        val messages = messages(4, Reaction(snail, 5), Reaction(party, 8))
        val frequent = frequentEmoji(messages, 5)
        assertEquals(snail, frequent.first())
        assertEquals(Emoji.popular, frequent.drop(1).take(6))
        assertEquals(listOf(party), frequent.drop(7)) // joins the row the snail started
        assertEquals(Emoji.popular, frequentEmoji(messages(1, Reaction(snail, 5)), 5)) // once isn't a habit
    }

    @Test fun aMessageCountsOncePerEmojiAndAsYoursIfYouReacted() {
        // Three people on each of two messages: still only your two, worth 1.5, less than a popular one's 2.4.
        val frequent = frequentEmoji(messages(2, Reaction(snail, 5), Reaction(snail, 8), Reaction(snail, 9)), 5)
        assertEquals(Emoji.popular + snail, frequent)
    }

    @Test fun othersAloneCanJoinARowButNotStartOne() {
        // Worth 0.2 × 3.5 = 0.7: enough to join a row, and the popular ones fill the first.
        assertEquals(Emoji.popular, frequentEmoji(messages(4, Reaction(party, 8)), 5))
    }

    @Test fun othersNeverOutweighFortyOfYours() {
        val others = messages(10_000, Reaction(party, 8))
        val yours = messages(41, Reaction(snail, 5), from = 100_000)
        assertEquals(listOf(snail, party), frequentEmoji(others + yours, 5).take(2))
        val fewer = messages(40, Reaction(snail, 5), from = 100_000)
        assertEquals(listOf(party, snail), frequentEmoji(others + fewer, 5).take(2))
    }

    @Test fun holdsFiveRowsOfSixLikeTheWebApp() {
        val lots = (0 until 40).flatMap { n -> messages(2, Reaction(numbered(n), 5), from = n * 10L + 1).entries }
            .associate { it.key to it.value }
        val frequent = frequentEmoji(lots, 5)
        assertEquals(30, frequent.size)
        assertTrue(frequent.containsAll(Emoji.popular))
    }

    @Test fun picksCountWhereNoLoadedMessageSaysOtherwise() {
        val picks = (100L..102).map { EmojiPick(it, snail.type, snail.code) }
        assertEquals(snail, frequentEmoji(emptyMap(), 5, picks).first())
        // These messages are loaded and you took the reaction back since.
        assertEquals(Emoji.popular, frequentEmoji((100L..102).associateWith { emptyList() }, 5, picks))
        // A pick and a loaded reaction on the same message count once.
        val loaded = (100L..101).associateWith { listOf(Reaction(snail, 5)) }
        assertEquals(Emoji.popular + snail, frequentEmoji(loaded, 5, picks.take(2)))
    }

    private class Fixture(val server: FakeServer, val session: ZulipSession, val scope: TestScope) {
        fun settle() = scope.runCurrent()
        suspend fun frequent() = session.emojiSections().first { it.category == EmojiCategory.FREQUENT }.choices.map { it.emoji.name }
    }

    /** It's 200 days after message 1 was sent. */
    private fun test(prepare: FakeServer.() -> Unit = {}, body: suspend Fixture.() -> Unit) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val server = FakeServer(dispatcher).apply(prepare)
        val session = ZulipSession(server.api, backgroundScope, dispatcher, now = { (1_700_000_001L + 200 * DAY) * 1000 })
        backgroundScope.launch { session.run() }
        runCurrent()
        Fixture(server, session, this).body()
    }

    private val greenHeart = """{"emoji_name":"green_heart","emoji_code":"1f49a","reaction_type":"unicode_emoji","user_id":5}"""
    private val othersParty = """{"emoji_name":"party","emoji_code":"3","reaction_type":"realm_emoji","user_id":8}"""

    private fun FakeServer.reactedMessage(id: Long, daysAgo: Int, topic: String = "lunch", vararg reactions: String) {
        val sent = 1_700_000_001L + (200 - daysAgo) * DAY
        reacted += id to topicMessage(id, topic).replace(Regex("\"timestamp\":\\d+"), "\"timestamp\":$sent")
            .dropLast(1) + ""","reactions":[${reactions.joinToString()}]}"""
    }

    @Test fun countsReactionsFromHalfAYearOfHistory() = test({
        reactedMessage(1, daysAgo = 190, reactions = arrayOf(greenHeart)) // too old
        (2L..4).forEach { reactedMessage(it, daysAgo = 100, reactions = arrayOf(greenHeart)) }
        reactedMessage(5, daysAgo = 100, topic = "muted", reactions = arrayOf(greenHeart, greenHeart.replace("1f49a", "2764")))
    }) {
        server.push("""{"type":"user_topic","stream_id":7,"topic_name":"muted","last_updated":1,"visibility_policy":1}""")
        settle()
        assertEquals(listOf("green_heart", "+1", "heart"), frequent())
        val asked = server.requests.filter { (path, params) -> path == "GET messages" && "reaction" in params["narrow"].orEmpty() }
        assertEquals("false", asked.first().second["apply_markdown"])
    }

    @Test fun fetchesBatchesUntilHalfAYearBack() = test({
        (1L..2500).forEach { reactedMessage(it, daysAgo = if (it <= 100) 190 else 10, reactions = arrayOf(othersParty)) }
    }) {
        settle()
        val asked = server.requests.filter { (path, params) -> path == "GET messages" && "reaction" in params["narrow"].orEmpty() }
        assertEquals(listOf("newest", "1501", "501"), asked.map { it.second["anchor"] })
    }

    @Test fun keepsCountingAsPeopleReact() = test({
        (2L..3).forEach { reactedMessage(it, daysAgo = 10, reactions = arrayOf(othersParty)) }
    }) {
        settle()
        assertEquals(listOf("+1", "heart"), frequent())
        // Reacting where the app hasn't loaded the message, as from another device.
        (2L..3).forEach { id ->
            server.push("""{"type":"reaction","op":"add","message_id":$id,"emoji_name":"party","emoji_code":"3","reaction_type":"realm_emoji","user_id":5}""")
        }
        settle()
        assertEquals(listOf("+1", "heart", "party"), frequent())
        server.push("""{"type":"delete_message","message_ids":[3],"message_type":"stream","stream_id":7,"topic":"lunch"}""")
        settle()
        assertEquals(listOf("+1", "heart"), frequent()) // once isn't a habit
    }

    @Test fun remembersWhatYouPickedFromHere() = test({ history += topicMessage(10) }) {
        settle()
        session.toggleReaction(10, party)
        settle()
        assertEquals(listOf(EmojiPick(10, Emoji.CUSTOM, "3")), session.emojiPicks.value)
        session.restoreEmojiPicks((1L..3).map { EmojiPick(it, Emoji.CUSTOM, "3") } + EmojiPick(10, Emoji.CUSTOM, "3"))
        assertEquals(listOf(1L, 2, 3, 10), session.emojiPicks.value.map { it.messageId })
        assertEquals("party", frequent().first())
        session.toggleReaction(10, party)
        settle()
        assertEquals(listOf(1L, 2, 3), session.emojiPicks.value.map { it.messageId })
    }

    @Test fun olderServersAreNotAsked() = test({ moreState = ""","zulip_feature_level":248""" }) {
        settle()
        assertTrue(server.requests.none { (path, params) -> path == "GET messages" && "reaction" in params["narrow"].orEmpty() })
    }

    private companion object {
        const val DAY = 24 * 60 * 60L
    }
}
