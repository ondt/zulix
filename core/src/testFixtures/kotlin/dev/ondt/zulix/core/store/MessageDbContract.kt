package dev.ondt.zulix.core.store

import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Reaction
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * What every [MessageDb] must do. Core runs it on [InMemoryMessageDb]; the app runs it on the
 * phone's SQLite one as an instrumented test. You are user 5; channel 7 is "design".
 */
abstract class MessageDbContract {
    /** A new, empty database. */
    protected abstract fun create(): MessageDb

    /** Closes and deletes it, if it needs that. */
    protected open fun destroy(db: MessageDb) {}

    protected lateinit var db: MessageDb

    @Before fun open() {
        db = create()
    }

    @After fun close() = destroy(db)

    protected val lunch = Conversation.Topic(7, "lunch")
    protected val dinner = Conversation.Topic(7, "dinner")
    protected val aaron = Conversation.Direct.of(listOf(8), 5)
    private val party = Emoji(Emoji.CUSTOM, "3", "party")

    protected fun full(
        id: Long,
        conversation: Conversation = lunch,
        sender: Int = 8,
        flags: Int = 0,
        reactions: List<Reaction> = emptyList(),
    ) = StoredMessage(
        id = id, conversation = conversation, senderId = sender, senderName = "Aaron", timestamp = 1_700_000_000 + id,
        preview = listOf(Inline.Text("m$id")), reactions = reactions, content = "<p>m$id</p>", flags = flags,
    )

    private fun ids() = db.get((0L..1000).toList()).map { it.id }

    @Test fun keepsEverythingAboutAMessage() {
        val message = full(10, flags = MessageFlags.READ or MessageFlags.MENTIONED, reactions = listOf(Reaction(party, 8))).copy(
            isMeMessage = true,
            editedAt = 1_700_000_100,
            movedAt = 1_700_000_200,
            avatarUrl = "https://example.com/a.png",
            submessages = """[{"msg_type":"widget"}]""",
            topicLinks = """[{"text":"#1","url":"https://example.com/1"}]""",
            preview = listOf(Inline.Text("Hi "), Inline.Emoji("🙂", "smile", "1f642"), Inline.CustomEmoji("/e/3.png", "party")),
        )
        db.upsert(listOf(message, full(11, aaron)))
        assertEquals(listOf(message, full(11, aaron)), db.get(listOf(11, 10, 12)))
    }

    @Test fun upsertTakesOverEverythingInPlace() {
        db.upsert(listOf(full(10), full(11)))
        db.upsert(listOf(full(10, dinner, flags = MessageFlags.STARRED), full(11).copy(content = "<p>new</p>")))
        assertEquals(listOf(full(10, dinner, flags = MessageFlags.STARRED), full(11).copy(content = "<p>new</p>")), db.get(listOf(10, 11)))
        assertEquals(2, db.count(0))
    }

    @Test fun aFetchOfAllMessagesReplacesItsRangeButKeepsHistoricalOnes() {
        db.upsert(listOf(full(1), full(5), full(6, flags = MessageFlags.HISTORICAL or MessageFlags.READ), full(7), full(9), full(20)))
        db.replace(5L..10, listOf(full(5, dinner), full(8)))
        assertEquals(listOf(1L, 5, 6, 8, 20), ids())
        assertEquals(dinner, db.get(listOf(5)).single().conversation)
        db.deleteRange(5L..10)
        assertEquals(listOf(1L, 20), ids())
        db.replace(LongRange.EMPTY, listOf(full(3)))
        assertEquals(listOf(1L, 3, 20), ids())
    }

    @Test fun deletes() {
        db.upsert((1L..5).map(::full))
        db.delete(listOf(2, 4, 99))
        assertEquals(listOf(1L, 3, 5), ids())
    }

    @Test fun movesKeepWhenTheyWereMovedAndTheTopicsLinks() {
        db.upsert(listOf(full(1), full(2).copy(movedAt = 100, topicLinks = "[1]"), full(3)))
        db.move(listOf(1, 2, 99), Move(dinner, movedAt = 200))
        assertEquals(listOf(dinner, dinner, lunch), db.get(listOf(1, 2, 3)).map { it.conversation })
        assertEquals(listOf(200L, 200L, null), db.get(listOf(1, 2, 3)).map { it.movedAt })
        assertEquals("[1]", db.get(listOf(2)).single().topicLinks)
        // Resolving isn't a move, and can bring links of its own.
        val resolved = Conversation.Topic(7, "✔ dinner")
        db.move(listOf(1, 2), Move(resolved, movedAt = null, topicLinks = null, replacesTopicLinks = true))
        assertEquals(listOf(200L, 200L), db.get(listOf(1, 2)).map { it.movedAt })
        assertEquals(listOf(null, null), db.get(listOf(1, 2)).map { it.topicLinks })
        assertEquals(resolved, db.get(listOf(1)).single().conversation)
    }

    @Test fun editsTakeTheContentAndItsMentionsButNotOtherFlags() {
        db.upsert(listOf(full(1, flags = MessageFlags.READ or MessageFlags.STARRED or MessageFlags.MENTIONED)))
        db.edit(
            1,
            ContentEdit(
                "<p>new</p>",
                listOf(Inline.Text("new")),
                isMeMessage = null,
                editedAt = 300,
                contentFlags = MessageFlags.STREAM_WILDCARD_MENTIONED or MessageFlags.READ,
            ),
        )
        val edited = db.get(listOf(1)).single()
        assertEquals("<p>new</p>", edited.content)
        assertEquals(listOf(Inline.Text("new")), edited.preview)
        assertEquals(300L, edited.editedAt)
        assertEquals(MessageFlags.READ or MessageFlags.STARRED or MessageFlags.STREAM_WILDCARD_MENTIONED, edited.flags)
        // A change of rendering only isn't an edit.
        db.edit(1, ContentEdit("<p>new!</p>", listOf(Inline.Text("new!")), isMeMessage = true, editedAt = null, contentFlags = null))
        assertEquals(listOf(300L, true), db.get(listOf(1)).single().let { listOf(it.editedAt, it.isMeMessage) })
    }

    @Test fun reactions() {
        db.upsert(listOf(full(1), full(2), full(3)))
        db.setReactions(2, listOf(Reaction(party, 8)))
        db.setReactions(3, listOf(Reaction(party, 5)))
        db.setReactions(3, emptyList())
        assertEquals(listOf(ReactedMessage(2, lunch, listOf(Reaction(party, 8)))), db.reacted(0))
        assertEquals(emptyList<ReactedMessage>(), db.reacted(3))
    }

    @Test fun submessages() {
        db.upsert(listOf(full(1), full(2)))
        db.takeChanges()
        db.setSubmessages(2, """[{"id":3,"message_id":2,"sender_id":8,"msg_type":"widget","content":"{}"}]""")
        db.setSubmessages(99, "[]")
        assertEquals(
            listOf(null, """[{"id":3,"message_id":2,"sender_id":8,"msg_type":"widget","content":"{}"}]"""),
            db.get(listOf(1, 2)).map { it.submessages },
        )
        assertTrue(2L in db.takeChanges().updated)
    }

    @Test fun flags() {
        db.upsert(listOf(full(1), full(2, flags = MessageFlags.READ), full(3, flags = MessageFlags.STARRED), full(4)))
        db.setFlags(listOf(1, 99), MessageFlags.READ, on = true)
        db.setFlags(listOf(3), MessageFlags.STARRED, on = false)
        assertEquals(listOf(1, 1, 0, 0), db.get(listOf(1, 2, 3, 4)).map { it.flags })
        assertEquals(listOf(3L, 4), db.idsWithFlags(MessageFlags.READ, set = false))
        assertEquals(listOf(1L, 2), db.idsWithFlags(MessageFlags.READ, set = true))
        // Every message, as "mark all as read" does.
        db.setFlags(null, MessageFlags.READ, on = true)
        assertEquals(listOf(1, 1, 1, 1), db.get(listOf(1, 2, 3, 4)).map { it.flags })
    }

    @Test fun keepsTheNewestOfEachConversation() {
        db.upsert(listOf(full(1), full(2, Conversation.Topic(7, "LUNCH")), full(3, aaron), full(4, dinner)))
        assertEquals(listOf(4L, 3, 2), db.newestByConversation().map { it.id })
        // Without the HTML, which lists don't need.
        assertEquals("", db.newestByConversation().first().content)
        db.delete(listOf(2))
        db.move(listOf(4), Move(lunch, movedAt = 1))
        assertEquals(listOf(4L, 3), db.newestByConversation().map { it.id })
        db.replace(3L..10, emptyList())
        assertEquals(listOf(1L), db.newestByConversation().map { it.id })
        db.upsert(listOf(full(9, aaron), full(8, dinner)))
        assertEquals(
            listOf(9L, 8),
            db.newestByConversation(listOf(MessageCodec.key(aaron), MessageCodec.key(dinner), "t9:x")).map { it.id },
        )
    }

    @Test fun sendersOfEachConversation() {
        db.upsert(
            listOf(
                full(1, sender = 2),
                full(2, sender = 3),
                full(3, Conversation.Topic(7, "LUNCH"), sender = 2),
                full(4, aaron, sender = 5),
                full(5, aaron, sender = 8),
            ),
        )
        assertEquals(
            setOf(
                ConversationSender(lunch, 2, 3),
                ConversationSender(lunch, 3, 2),
                ConversationSender(aaron, 5, 4),
                ConversationSender(aaron, 8, 5),
            ),
            db.senders().toSet(),
        )
        assertEquals(
            setOf(ConversationSender(aaron, 5, 4), ConversationSender(aaron, 8, 5)),
            db.senders(listOf(MessageCodec.key(aaron))).toSet(),
        )
    }

    @Test fun findsByPosition() {
        db.upsert((10L..20).map(::full))
        assertEquals(6, db.count(15))
        assertEquals(20L, db.newestId())
        assertEquals(15L, db.oldest(15)?.id)
        assertEquals(18L, db.nthNewestId(2))
        assertNull(db.nthNewestId(11))
        assertEquals(17L, db.firstIdSince(12, 1_700_000_017))
    }

    @Test fun keepsSpansMetaAndQueues() {
        val spans = Spans.of(Span(0, 100, checked = false), Span(200, LIVE))
        db.setSpans(NarrowKey.ALL, spans)
        db.setSpans("t7:lunch", Spans.of(Span(5, 10)))
        db.setSpans("t7:lunch", Spans.EMPTY)
        assertEquals(mapOf(NarrowKey.ALL to spans), db.spans())
        val meta = HistoryMeta(from = 50, isComplete = true, older = Stretch(1, 9, true), unchecked = Unchecked(3, 4))
        db.setMeta(meta)
        assertEquals(meta, db.meta())
        val queues = SavedQueues(517, SavedQueue("q1", 3, 86_400, 1000), listOf(SavedQueue("q0", 1, 600, 10)))
        db.setQueues(queues)
        assertEquals(queues, db.queues())
        db.setQueues(null)
        assertNull(db.queues())
    }

    @Test fun reportsWhatATransactionChanged() {
        db.upsert(listOf(full(1), full(2), full(3, aaron)))
        db.takeChanges()
        db.transaction {
            db.upsert(listOf(full(4, flags = 1), full(1).copy(content = "<p>edited</p>")))
            db.move(listOf(2), Move(dinner, movedAt = 1))
            db.delete(listOf(3, 99))
            db.upsert(listOf(full(5)))
            db.delete(listOf(5))
            db.setFlags(listOf(1), MessageFlags.STARRED, on = true)
        }
        val changes = db.takeChanges()
        assertEquals(mapOf(4L to InsertedRow(lunch, 1)), changes.inserted)
        assertEquals(setOf(1L, 2L), changes.updated)
        assertEquals(setOf(3L), changes.deleted)
        assertEquals(mapOf(2L to dinner), changes.moved)
        assertEquals(setOf("t7:lunch", "t7:dinner", "d8"), changes.conversations)
        assertEquals(setOf("t7:lunch", "t7:dinner", "d8"), changes.touched)
        assertTrue(db.takeChanges().isEmpty())
    }

    @Test fun keepsListsOfTopics() {
        assertNull(db.topicList(7))
        db.setTopicMax(7, "lunch", 5) // no list saved: nothing to keep current
        assertNull(db.topicList(7))
        db.setTopicList(7, TopicList(listOf(ListedTopic("Lunch", 5), ListedTopic("dinner", 9))))
        db.setTopicList(8, TopicList(emptyList()))
        assertEquals(TopicList(listOf(ListedTopic("dinner", 9), ListedTopic("Lunch", 5))), db.topicList(7))
        assertEquals(TopicList(emptyList()), db.topicList(8))
        // Without case, raising only, unless asked.
        db.setTopicMax(7, "lunch", 12)
        db.setTopicMax(7, "dinner", 3)
        db.setTopicMax(7, "breakfast", 1)
        assertEquals(listOf(ListedTopic("Lunch", 12), ListedTopic("dinner", 9), ListedTopic("breakfast", 1)), db.topicList(7)!!.topics)
        db.setTopicMax(7, "dinner", 3, raiseOnly = false)
        assertEquals(listOf(7 to ListedTopic("dinner", 3)), db.topicsWithMaxIn(listOf(3, 4)))
        db.removeTopic(7, "LUNCH")
        assertEquals(listOf(ListedTopic("dinner", 3), ListedTopic("breakfast", 1)), db.topicList(7)!!.topics)
        db.markTopicListsStale(listOf(7))
        assertEquals(listOf(true, false), listOf(db.topicList(7)!!.isStale, db.topicList(8)!!.isStale))
        db.markTopicListsStale(null)
        assertTrue(db.topicList(8)!!.isStale)
        db.setTopicList(7, null)
        assertNull(db.topicList(7))
    }

    @Test fun clearForgetsEverything() {
        db.setTopicList(7, TopicList(listOf(ListedTopic("lunch", 1))))
        db.upsert(listOf(full(1)))
        db.setMeta(HistoryMeta(from = 1))
        db.setQueues(SavedQueues(517))
        db.setSpans(NarrowKey.ALL, Spans.of(Span(1, LIVE)))
        db.clear()
        assertEquals(
            listOf(0, null, null, emptyMap<String, Spans>(), emptyList<StoredMessage>()),
            listOf(db.count(0), db.meta(), db.queues(), db.spans(), db.newestByConversation()),
        )
        assertNull(db.topicList(7))
    }
}
