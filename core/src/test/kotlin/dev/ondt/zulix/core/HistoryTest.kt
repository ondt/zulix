package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.ApiMessage
import dev.ondt.zulix.core.api.ZulipJson
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Reaction
import dev.ondt.zulix.core.session.Connectivity
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.store.Change
import dev.ondt.zulix.core.store.HistoryLimits
import dev.ondt.zulix.core.store.HistoryMeta
import dev.ondt.zulix.core.store.InMemoryMessageDb
import dev.ondt.zulix.core.store.LIVE
import dev.ondt.zulix.core.store.MessageCodec
import dev.ondt.zulix.core.store.MessageDb
import dev.ondt.zulix.core.store.MessageFlags
import dev.ondt.zulix.core.store.NarrowKey
import dev.ondt.zulix.core.store.SavedQueue
import dev.ondt.zulix.core.store.SavedQueues
import dev.ondt.zulix.core.store.Span
import dev.ondt.zulix.core.store.Spans
import dev.ondt.zulix.core.store.StoredMessage
import dev.ondt.zulix.core.store.Stretch
import dev.ondt.zulix.core.store.Unchecked
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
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
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The message history saved on the phone. You are user 5; channel 7 is "design". */
@OptIn(ExperimentalCoroutinesApi::class)
class HistoryTest {
    /** Small, so tests stay quick. Proportions as in the web app. */
    private val small = HistoryLimits(firstBatch = 10, batch = 20, minimum = 50, maximum = 100, refresh = 4, catchUp = 10)
    private val lunch = Conversation.Topic(7, "lunch")

    private class Fixture(
        val server: FakeServer,
        val session: ZulipSession,
        val store: MessageDb,
        val scope: TestScope,
        val unmetered: MutableStateFlow<Boolean>,
        val logs: List<String>,
    ) {
        fun settle(time: Duration = 5.seconds) {
            scope.advanceTimeBy(time)
            scope.runCurrent()
        }

        /** What the history asked for, as (anchor, num_before, num_after). */
        val asked get() = server.requests.filter { (path, params) -> path == "GET messages" && "narrow" !in params && "message_ids" !in params }
            .map { Triple(it.second["anchor"], it.second["num_before"]?.toInt(), it.second["num_after"]?.toInt()) }
        val saved get() = ((store as? CountingDb)?.db ?: (store as? VanishingDb)?.db ?: store as InMemoryMessageDb).ids()
        fun row(id: Long) = store.get(listOf(id)).singleOrNull()
    }

    private fun test(
        limits: HistoryLimits = small,
        store: MessageDb = InMemoryMessageDb(),
        now: Long = NOW,
        unmetered: Boolean = false,
        prepare: FakeServer.() -> Unit = {},
        body: suspend Fixture.() -> Unit,
    ) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val server = FakeServer(dispatcher).apply(prepare)
        val network = MutableStateFlow(unmetered)
        val logs = mutableListOf<String>()
        val session = ZulipSession(
            server.api,
            backgroundScope,
            dispatcher,
            now = { now },
            messageDb = store,
            historyLimits = limits,
            connectivity = object : Connectivity {
                override val isUnmetered = network
            },
            debugLog = { logs += it },
        )
        backgroundScope.launch { session.run() }
        runCurrent()
        Fixture(server, session, store, this, network, logs).body()
    }

    /** Messages [ids] on the server, sent [hoursApart] apart, the last one just now. */
    private fun FakeServer.messages(ids: LongRange, hoursApart: Double = 1.0, topic: (Long) -> String = { "lunch" }) {
        for (id in ids) all[id] = sentAt(id, NOW / 1000 - ((ids.last - id) * hoursApart * 3600).toLong(), topic(id))
    }

    /** A history saved by an earlier run. */
    private fun saved(server: FakeServer.() -> Unit, ids: Iterable<Long>, meta: HistoryMeta) = InMemoryMessageDb().apply {
        val all = FakeServer(StandardTestDispatcher()).apply(server).all
        upsert(ids.map { StoredMessage.from(ZulipJson.decodeFromString<ApiMessage>(all.getValue(it)), 5) })
        setMeta(meta)
    }

    // region Downloading

    @Test fun stopsAtTheMinimumWhenThatReachesHalfAYearBack() = test(HistoryLimits(), prepare = {
        messages(1L..30_000) // an hour apart: 9000 messages go back a year
    }) {
        settle()
        assertEquals(listOf(Triple("newest", 1000, 0)) + (0..3).map { Triple("${29_001 - 2000 * it}", 2000, 0) }, asked)
        assertEquals(9000, saved.size)
        assertTrue(session.store.meta()!!.isComplete)
    }

    @Test fun stopsAtTheMaximumWhenEvenThatIsRecent() = test(HistoryLimits(), prepare = {
        messages(1L..30_000, hoursApart = 0.1) // 25000 messages go back 104 days
    }) {
        settle()
        assertEquals(13, asked.size)
        assertEquals(25_000, saved.size)
        assertEquals((5001L..30_000).toList(), saved)
    }

    @Test fun goesOnPastTheMinimumUntilHalfAYearBack() = test(prepare = { messages(1L..200, hoursApart = 48.0) }) {
        settle()
        // Two days apart, the maximum comes before 180 days back.
        assertEquals(listOf("newest", "191", "171", "151", "131", "111"), asked.map { it.first })
        assertTrue(session.store.meta()!!.isComplete)
    }

    @Test fun waitsBetweenBatchesAndStartsAfterTheLists() = test(prepare = { messages(1L..200) }) {
        assertEquals(1, asked.size) // the lists' first batch
        assertTrue(session.store.newest.value!!.isNotEmpty())
        settle(149.milliseconds)
        assertEquals(1, asked.size)
        settle(1.milliseconds)
        assertEquals(2, asked.size)
        settle(150.milliseconds)
        assertEquals(3, asked.size)
    }

    @Test fun resumesWhereItStopped() = test(store = saved({ messages(1L..100) }, 81L..100, HistoryMeta(from = 81)), prepare = {
        messages(1L..105) // five new since
    }) {
        settle(1.minutes)
        assertEquals(listOf(Triple("100", 4, 10), Triple("81", 20, 0), Triple("61", 20, 0), Triple("41", 20, 0), Triple("21", 20, 0)), asked)
        // Then pruned to the maximum.
        assertEquals((6L..105).toList(), saved)
        assertEquals(6L, session.store.meta()!!.from)
    }

    // endregion

    // region Later starts

    private val complete = HistoryMeta(from = 0, isComplete = true)

    @Test fun fetchesOnlyWhatIsNew() = test(store = saved({ messages(1L..90) }, 1L..90, complete), prepare = {
        messages(1L..93)
    }) {
        settle()
        assertEquals(listOf(Triple("90", 4, 10)), asked)
        assertEquals((1L..93).toList(), saved)
        assertEquals("true", server.requests.last { "anchor" in it.second }.second["include_anchor"])
    }

    @Test fun replacesWhatChangedWhileAway() = test(
        store = saved({
            messages(1L..20)
            all[18] = sentAt(18, NOW / 1000, reactions = """{"emoji_name":"party","emoji_code":"3","reaction_type":"realm_emoji","user_id":8}""")
        }, 1L..20, complete),
        prepare = {
            messages(1L..21)
            all.remove(17) // deleted
            all[19] = sentAt(19, NOW / 1000, topic = "dinner") // moved
        },
    ) {
        settle()
        assertEquals(listOf(Triple("20", 4, 10)), asked)
        assertEquals((1L..21).toList() - 17, saved)
        assertEquals(emptyList<Reaction>(), row(18)!!.reactions)
        assertEquals(Conversation.Topic(7, "dinner"), row(19)!!.conversation)
    }

    @Test fun bridgesAGapGoingBack() = test(store = saved({ messages(1L..30) }, 1L..30, complete), prepare = {
        messages(1L..80) // 50 new, more than one request brings
    }) {
        settle()
        assertEquals(listOf(Triple("30", 4, 10), Triple("newest", 10, 0), Triple("71", 20, 0), Triple("51", 20, 0)), asked)
        assertEquals((1L..80).toList(), saved)
        val meta = session.store.meta()!!
        assertEquals(listOf(0L, true, null), listOf(meta.from, meta.isComplete, meta.older))
    }

    @Test fun dropsAGapTooLongToFill() = test(store = saved({ messages(1L..30) }, 1L..30, complete), prepare = {
        messages(1L..300)
    }) {
        settle(1.minutes)
        assertEquals(listOf("30", "newest", "291", "271", "251", "231", "211"), asked.map { it.first })
        assertEquals((201L..300).toList(), saved) // the old ones were beyond the limits anyway
        assertNull(session.store.meta()!!.older)
    }

    @Test fun aGapResumesAfterARestart() = test(
        store = saved({ messages(1L..80) }, (1L..40) + (71L..80), HistoryMeta(from = 71, older = Stretch(0, 40, true))),
        prepare = { messages(1L..80) },
    ) {
        settle()
        assertEquals(listOf(Triple("80", 4, 10), Triple("71", 20, 0), Triple("51", 20, 0)), asked)
        assertEquals((1L..80).toList(), saved)
    }

    @Test fun startsOverWhenTheServerDropsTheQueue() = test(prepare = { messages(1L..30) }) {
        settle()
        server.messages(1L..33)
        server.all[500] = server.topicMessage(500)
        server.failures += "GET events" to FakeServer.HttpResponseSpec(400, """{"result":"error","msg":"x","code":"BAD_EVENT_QUEUE_ID"}""")
        server.newMessage(500)
        settle()
        // 500 came on the old queue, so it's the newest saved.
        assertEquals(Triple("500", 4, 10), asked.last())
        assertEquals((1L..33).toList() + 500, saved)
    }

    // endregion

    // region Keeping it current

    private fun reaction(op: String, messageId: Long, userId: Int) = """{"type":"reaction","op":"$op","message_id":$messageId,
        "emoji_name":"party","emoji_code":"3","reaction_type":"realm_emoji","user_id":$userId}"""
    private val party = Emoji(Emoji.CUSTOM, "3", "party")

    @Test fun eventsKeepItCurrent() = test(prepare = { messages(1L..20) }) {
        settle()
        server.newMessage(30)
        server.push("""{"type":"update_message","message_id":30,"message_ids":[30],"rendered_content":"<p>edited <strong>now</strong></p>","flags":[]}""")
        server.push("""{"type":"update_message","message_id":20,"message_ids":[19,20],"stream_id":7,"orig_subject":"lunch","subject":"dinner","flags":[]}""")
        server.push("""{"type":"update_message","message_id":18,"message_ids":[18],"stream_id":7,"new_stream_id":9,"orig_subject":"lunch","flags":[]}""")
        server.push(reaction("add", 30, 8))
        server.push(reaction("add", 30, 5))
        server.push(reaction("remove", 30, 8))
        server.push("""{"type":"delete_message","message_ids":[10,11],"message_type":"stream","stream_id":7,"topic":"lunch"}""")
        settle()
        assertEquals(listOf(Inline.Text("edited now")), StoredMessage.previewOf(row(30)!!.content))
        assertEquals(listOf(Reaction(party, 5)), row(30)!!.reactions)
        assertEquals(Conversation.Topic(7, "dinner"), row(19)!!.conversation)
        assertEquals(Conversation.Topic(9, "lunch"), row(18)!!.conversation)
        assertFalse(10L in saved || 11L in saved)
        val newest = session.store.newest.value!!
        assertEquals(listOf(30L, 20L, 18L), listOf(newest[lunch]?.id, newest[Conversation.Topic(7, "DINNER")]?.id, newest[Conversation.Topic(9, "lunch")]?.id))
    }

    @Test fun eventsDuringAFetchAreNotLost() = test(prepare = {
        messages(1L..20)
        holdHistory = CompletableDeferred()
    }) {
        server.push(reaction("add", 15, 8))
        server.newMessage(21)
        settle()
        assertTrue(saved.isEmpty() || 21L in saved)
        server.holdHistory!!.complete(Unit)
        settle()
        // The answer predates both, so they're applied again on top of it.
        assertEquals(listOf(Reaction(party, 8)), row(15)!!.reactions)
        assertTrue(21L in saved)
    }

    // endregion

    // region Whole messages

    @Test fun savesWholeMessages() = test(prepare = {
        messages(1L..20)
        all[20] = sentAt(20, NOW / 1000).replace(
            "\"flags\":[]",
            "\"flags\":[\"read\",\"mentioned\"],\"is_me_message\":true," +
                "\"last_edit_timestamp\":5,\"last_moved_timestamp\":6,\"avatar_url\":\"/a.png\"," +
                "\"submessages\":[{\"msg_type\":\"widget\",\"content\":\"{}\",\"sender_id\":8,\"id\":1,\"message_id\":20}]," +
                "\"topic_links\":[{\"text\":\"#1\",\"url\":\"https://example.com/1\"}]",
        )
    }) {
        settle()
        val row = row(20)!!
        assertEquals("<p>m20</p>", row.content)
        assertEquals(MessageFlags.READ or MessageFlags.MENTIONED, row.flags)
        assertEquals(listOf(true, 5L, 6L, "/a.png"), listOf(row.isMeMessage, row.editedAt, row.movedAt, row.avatarUrl))
        assertTrue(row.submessages!!.contains("widget") && row.topicLinks!!.contains("example.com/1"))
        assertEquals(listOf(null, null, 0), row(19)!!.let { listOf(it.submessages, it.topicLinks, it.flags) })
    }

    @Test fun eventsKeepFlagsEditsAndMovesCurrent() = test(prepare = { messages(1L..20) }) {
        settle()
        server.newMessage(30, flags = "\"mentioned\"")
        server.push("""{"type":"update_message_flags","op":"add","flag":"starred","messages":[19,30],"all":false}""")
        server.push("""{"type":"update_message_flags","op":"add","flag":"read","messages":[],"all":true}""")
        server.push(
            """{"type":"update_message_flags","op":"remove","flag":"read","messages":[18],"all":false,
            "message_details":{"18":{"type":"stream","stream_id":7,"topic":"lunch"}}}""",
        )
        server.push("""{"type":"update_message_flags","op":"add","flag":"collapsed","messages":[17],"all":false}""")
        // An edit that drops the mention, and one that only renders again.
        server.push("""{"type":"update_message","message_id":30,"message_ids":[30],"rendered_content":"<p>no one</p>","flags":["read"],"edit_timestamp":40}""")
        server.push("""{"type":"update_message","message_id":20,"message_ids":[20],"rendered_content":"<p>m20!</p>","rendering_only":true,"flags":["mentioned"]}""")
        server.push("""{"type":"update_message","message_id":16,"message_ids":[16],"stream_id":7,"orig_subject":"lunch","subject":"dinner","flags":[],"edit_timestamp":41}""")
        server.push("""{"type":"update_message","message_id":15,"message_ids":[15],"stream_id":7,"orig_subject":"lunch","subject":"✔ lunch","flags":[],"edit_timestamp":42}""")
        settle()
        assertEquals(MessageFlags.READ or MessageFlags.STARRED, row(30)!!.flags)
        assertEquals(listOf("<p>no one</p>", 40L), row(30)!!.let { listOf(it.content, it.editedAt) })
        assertEquals(
            listOf(MessageFlags.READ or MessageFlags.STARRED, 0, MessageFlags.READ or MessageFlags.COLLAPSED),
            listOf(row(19)!!.flags, row(18)!!.flags, row(17)!!.flags),
        )
        assertEquals(listOf("<p>m20!</p>", null, MessageFlags.READ), row(20)!!.let { listOf(it.content, it.editedAt, it.flags) })
        assertEquals(listOf(Conversation.Topic(7, "dinner"), 41L), row(16)!!.let { listOf(it.conversation, it.movedAt) })
        // Resolving a topic isn't moving it.
        assertEquals(listOf(Conversation.Topic(7, "✔ lunch"), null), row(15)!!.let { listOf(it.conversation, it.movedAt) })
    }

    @Test fun fetchesOfAllMessagesKeepThoseYouNeverReceived() = test(store = saved({ messages(1L..20) }, 1L..20, complete), prepare = {
        messages(1L..20)
        // Sent to the channel before you joined, fetched for a topic's preview.
        unreceived[15] = topicMessage(15, topic = "old 15", flags = "\"read\",\"historical\"")
        all.remove(15)
        all.remove(16)
    }) {
        settle()
        session.fetchTopicPreviews(mapOf(Conversation.Topic(7, "old 15") to 15L))
        settle()
        assertEquals(MessageFlags.READ or MessageFlags.HISTORICAL, row(15)!!.flags)
        // Nothing was saved of a queue, so that range is fetched again on Wi-Fi: what's gone
        // goes, but the stream of all your messages never has what you didn't receive.
        unmetered.value = true
        settle()
        assertNull(row(16))
        assertEquals(15L, row(15)?.id)
    }

    // endregion

    // region Spans and changes

    private val Fixture.allSpan get() = session.store.spans.value[NarrowKey.ALL]

    @Test fun theSpanOfAllMessagesGrowsWithEachFetch() = test(prepare = { messages(1L..30) }) {
        assertEquals(Spans.of(Span(21, LIVE)), allSpan) // the lists' first batch
        settle()
        assertEquals(Spans.of(Span(0, LIVE)), allSpan)
        assertEquals(Spans.of(Span(0, LIVE)), Spans.fromSorted(store.spans().getValue(NarrowKey.ALL).list))
    }

    @Test fun pruningCutsTheSpan() = test(prepare = { messages(1L..200, hoursApart = 48.0) }) {
        settle(1.minutes)
        val from = session.store.meta()!!.from
        assertTrue(from > 100)
        assertEquals(Spans.of(Span(from, LIVE)), allSpan)
    }

    @Test fun moreNewMessagesThanACatchUpLeaveAHoleUntilFilled() = test(
        store = saved({ messages(1L..30) }, 1L..30, complete).apply { setSpans(NarrowKey.ALL, Spans.of(Span(0, LIVE))) },
        prepare = { messages(1L..80) },
        unmetered = true,
    ) {
        // Caught up to 40, then the newest: what came in between isn't here yet.
        assertEquals(listOf(Span(0, 26, checked = false), Span(27, 40), Span(71, LIVE)), allSpan!!.list)
        settle()
        assertEquals((1L..80).toList(), saved)
        assertEquals(Spans.of(Span(0, LIVE)), allSpan)
    }

    @Test fun aGapLeavesWhatWasntFetchedAgainUnchecked() = test(
        store = saved({ messages(1L..30) }, 1L..30, complete).apply {
            setSpans(NarrowKey.ALL, Spans.of(Span(0, LIVE)))
        },
        prepare = { messages(1L..33) },
    ) {
        settle()
        // No queue was saved: only what the catch-up fetched again is known current.
        assertEquals(listOf(Span(0, 26, checked = false), Span(27, LIVE)), allSpan!!.list)
        unmetered.value = true
        settle()
        assertEquals(Spans.of(Span(0, LIVE)), allSpan)
    }

    @Test fun eachCommitSaysWhatChanged() = test(prepare = { messages(1L..20) }) {
        settle()
        val changes = ArrayList<Change>()
        scope.backgroundScope.launch { session.store.changes.collect { changes += it } }
        settle()
        server.newMessage(30)
        settle()
        server.push(reaction("add", 20, 8))
        server.push("""{"type":"update_message","message_id":19,"message_ids":[19],"stream_id":7,"orig_subject":"lunch","subject":"dinner","flags":[]}""")
        server.push("""{"type":"delete_message","message_ids":[18],"message_type":"stream","stream_id":7,"topic":"lunch"}""")
        settle()
        assertEquals(2, changes.size)
        assertEquals(listOf(30L), changes[0].inserted.keys.toList())
        assertEquals(lunch, changes[0].inserted.getValue(30).conversation)
        assertEquals(setOf(19L, 20L), changes[1].updated)
        assertEquals(mapOf(19L to Conversation.Topic(7, "dinner")), changes[1].moved)
        assertEquals(setOf(18L), changes[1].deleted)
        assertEquals(listOf(changes[0].version + 1), listOf(changes[1].version))
    }

    @Test fun whatQueuesUpIsWrittenInOneTransaction() {
        val counting = CountingDb()
        test(store = counting, prepare = { messages(1L..20) }) {
            settle()
            val before = counting.transactions
            repeat(5) { server.push(reaction("add", 20L - it, 8)) }
            server.newMessage(30)
            settle()
            assertEquals(2, counting.transactions - before) // the messages, then the queue with its journal
            assertEquals(1, row(16)!!.reactions.size)
        }
    }

    /** A database whose file can go, as "Clear cache" does. */
    private class VanishingDb(val db: InMemoryMessageDb = InMemoryMessageDb()) : MessageDb by db {
        override var generation = 0
        fun vanish() {
            db.clear()
            generation++
        }
    }

    @Test fun aDatabaseThatWentIsFilledAgain() {
        val vanishing = VanishingDb()
        test(store = vanishing, prepare = { messages(1L..30) }) {
            settle()
            assertEquals((1L..30).toList(), vanishing.db.ids())
            vanishing.vanish()
            server.messages(1L..31)
            server.newMessage(31)
            settle()
            assertEquals((1L..31).toList(), vanishing.db.ids())
            assertEquals(Spans.of(Span(0, LIVE)), allSpan)
            assertEquals(31L, session.store.newest.value!!.getValue(lunch).id)
        }
    }

    /** Counts the transactions the store opens, not those its methods open inside them. */
    private class CountingDb(val db: InMemoryMessageDb = InMemoryMessageDb()) : MessageDb by db {
        var transactions = 0
        override fun <T> transaction(block: () -> T): T {
            transactions++
            return db.transaction(block)
        }
    }

    @Test fun listsFollowEditsDeletionsAndNewPeople() = test(prepare = { messages(1L..20) }) {
        settle()
        server.push("""{"type":"update_message","message_id":20,"message_ids":[20],"rendered_content":"<p>edited</p>","flags":[]}""")
        settle()
        assertEquals("edited", (session.store.newest.value!!.getValue(lunch).content.blocks.single() as Block.Paragraph).text())
        server.push("""{"type":"delete_message","message_ids":[20],"message_type":"stream","stream_id":7,"topic":"lunch"}""")
        settle()
        assertEquals(19L, session.store.newest.value!!.getValue(lunch).id)
        assertEquals(listOf(8), session.store.senders.value[lunch])
        server.push("""{"type":"message","message":${server.topicMessage(21, sender = 5)},"flags":[]}""")
        settle()
        assertEquals(listOf(5, 8), session.store.senders.value[lunch])
        assertEquals(21L, session.store.newest.value!!.getValue(lunch).id)
    }

    private fun Block.Paragraph.text() = inlines.joinToString("") { (it as? Inline.Text)?.text.orEmpty() }

    // endregion

    // region Size

    @Test fun prunesToTheNewestBeyondTheMinimumOnlyWithinHalfAYear() = test(
        store = saved({ messages(1L..80, hoursApart = 24.0 * 5) }, 1L..80, complete),
        prepare = { messages(1L..80, hoursApart = 24.0 * 5) },
    ) {
        settle(1.minutes)
        // 37 messages five days apart are within 180 days, fewer than the minimum of 50.
        assertEquals((31L..80).toList(), saved)
        assertEquals(31L, session.store.meta()!!.from)
    }

    /** Five days apart, 5 to 8 in a topic you opened lately and 10 starred, saved with spans of their own. */
    private fun keptByPruning(meta: HistoryMeta) = savedWithQueue({ fiveDaysApart() }, 1L..80, meta).apply {
        touch("t7:old", 1, 20)
        setFlags(listOf(10), MessageFlags.STARRED, on = true)
        setSpans("t7:old", Spans.of(Span(0, LIVE)))
        setSpans("c7", Spans.of(Span(0, LIVE)))
    }

    private fun FakeServer.fiveDaysApart() = messages(1L..80, hoursApart = 24.0 * 5) { if (it in 5L..8) "old" else "lunch" }

    private fun FakeServer.keptStarred() {
        fiveDaysApart()
        keepsOldQueue()
        moreState = ""","starred_messages":[10]"""
    }

    @Test fun pruningKeepsConversationsOpenedLatelyAndStarredMessages() = test(
        small.copy(openedKept = 3),
        store = keptByPruning(complete),
        prepare = { keptStarred() },
    ) {
        settle(1.minutes)
        assertEquals(listOf(6L, 7, 8, 10) + (31L..80), saved)
        assertEquals(31L, session.store.meta()!!.from)
        assertEquals(Spans.of(Span(6, LIVE)), session.store.spans.value["t7:old"])
        assertEquals(Spans.of(Span(31, LIVE)), session.store.spans.value["c7"])
    }

    @Test fun messagesOutsideTheHistoryAreCapped() = test(
        small.copy(openedKept = 3, extra = 5),
        store = keptByPruning(HistoryMeta(from = 31, isComplete = true)),
        prepare = { keptStarred() },
    ) {
        settle(1.minutes)
        assertEquals(listOf(6L, 7, 8, 10) + (26L..80), saved)
    }

    @Test fun neverMoreThanTheCap() = test(
        small.copy(openedKept = 3, cap = 45),
        store = keptByPruning(complete),
        prepare = { keptStarred() },
    ) {
        settle(1.minutes)
        assertEquals(listOf(6L, 7, 8, 10) + (40L..80), saved)
        assertEquals(40L, session.store.meta()!!.from)
    }

    // endregion

    // region After a gap

    /** A history saved by an earlier run, with that run's queue still on the server. */
    private fun savedWithQueue(server: FakeServer.() -> Unit, ids: Iterable<Long>, meta: HistoryMeta) = saved(server, ids, meta).apply {
        setQueues(SavedQueues(517, SavedQueue("old", -1, 86_400, NOW)))
    }

    private fun FakeServer.keepsOldQueue() {
        queues["old"] = FakeServer.Queue("old")
    }

    @Test fun repairsAfterAGapOnlyOnUnmeteredNetworks() = test(
        store = saved({ messages(1L..100) }, 1L..100, complete), // no queue saved: everything may have changed
        prepare = {
            messages(1L..100)
            all.remove(90)
            all[80] = sentAt(80, NOW / 1000, reactions = """{"emoji_name":"party","emoji_code":"3","reaction_type":"realm_emoji","user_id":8}""")
        },
    ) {
        settle()
        // Only the cheap refresh on mobile data. The rest is marked to check.
        assertEquals(listOf(Triple("100", 4, 10)), asked)
        assertEquals(Unchecked(0, 96), session.store.meta()!!.unchecked)
        unmetered.value = true
        settle()
        assertEquals(listOf("100", "96", "75", "55", "35", "15"), asked.map { it.first })
        assertFalse(90L in saved)
        assertEquals(listOf(Reaction(party, 8)), row(80)!!.reactions)
        assertNull(session.store.meta()!!.unchecked)
        // Done: nothing more, however long it runs.
        server.newMessage(101)
        settle(24.hours)
        assertEquals(6, asked.size)
    }

    @Test fun repairWaitsWhenTheNetworkTurnsMetered() = test(
        store = saved({ messages(1L..100) }, 1L..100, complete),
        prepare = { messages(1L..100) },
        unmetered = true,
    ) {
        unmetered.value = false // before the first batch
        settle()
        assertEquals(1, asked.size)
        unmetered.value = true
        settle()
        assertEquals(6, asked.size)
    }

    @Test fun repairResumesAfterARestart() = test(
        store = savedWithQueue({ messages(1L..100) }, 1L..100, complete.copy(unchecked = Unchecked(0, 50))),
        prepare = {
            messages(1L..100)
            keepsOldQueue()
        },
        unmetered = true,
    ) {
        settle()
        assertEquals(listOf("100", "50", "30", "10"), asked.map { it.first })
        assertNull(session.store.meta()!!.unchecked)
    }

    @Test fun noRecheckWithoutAGap() = test(
        store = savedWithQueue({ messages(1L..100) }, 1L..100, complete),
        prepare = {
            messages(1L..100)
            keepsOldQueue()
        },
        unmetered = true,
    ) {
        settle()
        repeat(3) {
            server.newMessage(101L + it)
            settle(5.hours)
        }
        assertEquals(listOf(Triple("100", 4, 10)), asked)
        assertNull(session.store.meta()!!.unchecked)
    }

    @Test fun aGapWhileFillingAGapChecksOnlyWhatWasSavedBefore() = test(
        store = saved({ messages(1L..30) }, 1L..30, complete),
        prepare = { messages(1L..80) },
        unmetered = true,
    ) {
        settle()
        // 50 new: the newest are fetched, then going back joins the saved part, of which
        // only what the fetches going back didn't reach is fetched again.
        assertEquals(listOf(Triple("30", 4, 10), Triple("newest", 10, 0), Triple("71", 20, 0), Triple("51", 20, 0), Triple("26", 20, 0), Triple("6", 20, 0)), asked)
        assertEquals((1L..80).toList(), saved)
        assertNull(session.store.meta()!!.unchecked)
    }

    // endregion

    // region Topics older than the history

    private fun old(id: Long) = Conversation.Topic(7, "old $id")
    private fun Fixture.byId() = server.requests.filter { "message_ids" in it.second }
    private fun Fixture.byTopic() = server.requests.filter { (path, params) -> path == "GET messages" && "\"topic\"" in params["narrow"].orEmpty() }

    @Test fun fetchesMissingTopicPreviewsByIdInBatches() = test(prepare = {
        history += topicMessage(1000)
        (1L..250).forEach { direct[it] = topicMessage(it, topic = "old $it") }
    }) {
        settle()
        // 1000 is saved already.
        session.fetchTopicPreviews((1L..250).associateBy(::old) + (lunch to 1000L))
        settle()
        assertEquals(listOf(200, 50), byId().map { it.second.getValue("message_ids").split(',').size })
        assertFalse(byId().any { "1000" in it.second.getValue("message_ids") })
        assertTrue((1L..250).all { it in saved })
        // Saved for the next start, as the newest of their topics.
        assertEquals(250L, session.store.newest.value!![old(250)]?.id)
        session.fetchTopicPreviews(mapOf(old(1) to 1L))
        settle()
        assertEquals(2, byId().size) // each is asked for once
        assertEquals(emptyList<Any>(), byTopic())
    }

    @Test fun topicPreviewsComeFromBeforeYouJoinedTheChannel() = test(prepare = {
        // Sent before you joined: no message of yours, so the server gives them only to a channel narrow.
        (1L..3).forEach { unreceived[it] = topicMessage(it, topic = "old $it") }
    }) {
        settle()
        session.fetchTopicPreviews((1L..3).associateBy(::old))
        settle()
        assertTrue((1L..3).all { it in saved })
        assertEquals(1, byId().size)
        assertTrue("\"channel\",\"operand\":7" in byId().single().second.getValue("narrow"))
        assertEquals(emptyList<Any>(), byTopic())
    }

    @Test fun topicPreviewFallsBackToTheNewestMessageThatIsThere() = test(prepare = {
        // 50 was deleted since the topic list came, and 60 moved to another topic.
        direct[40] = topicMessage(40, topic = "old 50")
        direct[55] = topicMessage(55, topic = "old 60")
        direct[60] = topicMessage(60, topic = "elsewhere")
        direct[70] = topicMessage(70, topic = "old 70")
    }) {
        settle()
        session.fetchTopicPreviews(listOf(50L, 60, 70).associateBy(::old))
        settle()
        assertEquals(1, byId().size)
        assertEquals(listOf(old(50), old(60)).map { it.topic }, byTopic().map { Regex("old \\d+").find(it.second.getValue("narrow"))!!.value })
        assertEquals(mapOf(50L to 40L, 60L to 55L), session.topicPreviews.value)
        assertTrue(listOf(40L, 55, 70).all { it in saved })
        assertEquals(55L, session.store.newest.value!![old(60)]?.id)
        assertTrue(logs.any { "isn't there for you" in it })
    }

    @Test fun topicWithoutAMessageYouCanReadIsAskedOnce() = test(prepare = {
        // Protected history from before you joined: nothing in it is yours to read.
    }) {
        settle()
        session.fetchTopicPreviews(mapOf(old(80) to 80L))
        settle()
        session.fetchTopicPreviews(mapOf(old(80) to 80L))
        settle()
        assertEquals(1, byId().size)
        assertEquals(1, byTopic().size)
        assertEquals(emptyMap<Long, Long>(), session.topicPreviews.value)
        assertTrue(logs.any { "no message you can read" in it })
    }

    @Test fun failedTopicPreviewsAreAskedAgain() = test(prepare = {
        direct[90] = topicMessage(90, topic = "old 90")
    }) {
        settle()
        server.failures += "GET messages" to FakeServer.HttpResponseSpec(502, "Bad gateway")
        session.fetchTopicPreviews(mapOf(old(90) to 90L))
        settle()
        assertFalse(90L in saved)
        assertTrue(logs.any { "failed" in it })
        session.fetchTopicPreviews(mapOf(old(90) to 90L))
        settle()
        assertTrue(90L in saved)
        assertEquals(2, byId().size)
    }

    @Test fun refusedBatchAsksEachTopicOnItsOwn() = test(prepare = {
        direct[91] = topicMessage(91, topic = "old 91")
        direct[92] = topicMessage(92, topic = "old 92")
    }) {
        settle()
        server.failures += "GET messages" to FakeServer.HttpResponseSpec(400, """{"result":"error","msg":"Invalid narrow","code":"BAD_REQUEST"}""")
        session.fetchTopicPreviews(listOf(91L, 92).associateBy(::old))
        settle()
        assertEquals(2, byTopic().size)
        assertTrue(91L in saved && 92L in saved)
    }

    @Test fun topicPreviewsBeyondTheHistoryDontCountAsHistory() = test(prepare = {
        messages(1000L..1300)
        direct[5] = topicMessage(5, topic = "old 5").dropLast(1) + ""","reactions":[{"emoji_name":"party","emoji_code":"3","reaction_type":"realm_emoji","user_id":5}]}"""
    }) {
        settle()
        session.fetchTopicPreviews(mapOf(old(5) to 5L))
        settle()
        assertTrue(5L in saved)
        assertEquals(emptyList<Any>(), session.store.reactions(listOf(5L)).first)
        assertTrue(session.store.meta()!!.from > 1000)
    }

    // endregion

    @Test fun storesPreviewsAndReactionsCompactly() {
        val html = """<p>Hi <span aria-label="smile" class="emoji emoji-1f642" role="img" title="smile">:smile:</span> """ +
            """<img alt=":party:" class="emoji" src="/user_avatars/2/emoji/images/3.gif" title="party"> ${"long ".repeat(100)}</p>"""
        val preview = StoredMessage.previewOf(html)
        assertEquals(preview, MessageCodec.decodePreview(MessageCodec.encodePreview(preview)))
        assertTrue(preview.any { it is Inline.Emoji } && preview.any { it is Inline.CustomEmoji })
        assertTrue(preview.sumOf { (it as? Inline.Text)?.text?.length ?: 1 } <= 200)
        val reactions = listOf(Reaction(party, 8), Reaction(Emoji(Emoji.UNICODE, "1f44d", "+1"), 5))
        assertEquals(reactions, MessageCodec.decodeReactions(MessageCodec.encodeReactions(reactions)))
        assertNull(MessageCodec.encodeReactions(emptyList()))
        assertEquals(MessageCodec.key(lunch), MessageCodec.key(Conversation.Topic(7, "LUNCH")))
        val direct = Conversation.Direct.of(listOf(9, 8), 5)
        assertEquals(direct, MessageCodec.conversation(null, null, MessageCodec.directUsers(direct), 5))
        assertEquals(Conversation.Direct.of(emptyList(), 5), MessageCodec.conversation(null, null, "", 5))
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
