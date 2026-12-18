package dev.ondt.zulix.data

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.store.HistoryMeta
import dev.ondt.zulix.core.store.MessageCodec
import dev.ondt.zulix.core.store.SavedQueue
import dev.ondt.zulix.core.store.SavedQueues
import dev.ondt.zulix.core.store.StoredMessage
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Upgrading the saved history of 0.12.0 (schema 3) to whole messages (schema 4): the slim rows,
 * the history's meta and the saved event queues stay, so the first start after the update
 * still has the lists filled and still drains the queue of the last run.
 */
class MessageDbMigrationTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before @After fun deleteDatabase() {
        context.deleteDatabase(NAME)
    }

    private val lunch = Conversation.Topic(7, "lunch")
    private val aaron = Conversation.Direct.of(listOf(8), 5)

    /** A database as 0.12.0 made it, with its own SQL. */
    private fun version3(fill: SQLiteDatabase.() -> Unit) {
        context.getDatabasePath(NAME).parentFile?.mkdirs()
        val db = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(NAME), null)
        db.execSQL("""CREATE TABLE message (
            id INTEGER PRIMARY KEY,
            conversation TEXT NOT NULL,
            channel_id INTEGER,
            topic TEXT,
            direct_users TEXT,
            sender_id INTEGER NOT NULL,
            sender_name TEXT NOT NULL,
            timestamp INTEGER NOT NULL,
            preview TEXT NOT NULL,
            reactions TEXT)""")
        db.execSQL("CREATE INDEX message_conversation ON message (conversation, id)")
        db.execSQL("CREATE INDEX message_reacted ON message (id) WHERE reactions IS NOT NULL")
        db.execSQL("CREATE TABLE meta (id INTEGER PRIMARY KEY CHECK (id = 0), json TEXT NOT NULL)")
        db.execSQL("CREATE TABLE queue (id INTEGER PRIMARY KEY CHECK (id = 0), json TEXT NOT NULL)")
        db.execSQL("CREATE INDEX IF NOT EXISTS message_sender ON message (conversation, sender_id, id)")
        db.fill()
        db.version = 3
        db.close()
    }

    private fun SQLiteDatabase.row(id: Long, conversation: Conversation, sender: Int, reactions: String? = null) {
        execSQL("INSERT INTO message VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", arrayOf<Any?>(id, MessageCodec.key(conversation),
            (conversation as? Conversation.Topic)?.channelId, (conversation as? Conversation.Topic)?.topic,
            MessageCodec.directUsers(conversation), sender, "Aaron", 1_700_000_000 + id, """["m$id"]""", reactions))
    }

    @Test fun keepsTheSlimRowsTheMetaAndTheQueues() {
        val meta = HistoryMeta(from = 10, isComplete = true)
        val queues = SavedQueues(517, SavedQueue("q1", 41, 86_400, 1_800_000_000_000))
        version3 {
            row(10, lunch, 8)
            row(11, Conversation.Topic(7, "LUNCH"), 5, reactions = """[["realm_emoji","3","party",8]]""")
            row(12, aaron, 8)
            execSQL("INSERT INTO meta VALUES (0, ?)", arrayOf(Json.encodeToString(meta)))
            execSQL("INSERT INTO queue VALUES (0, ?)", arrayOf(Json.encodeToString(queues)))
        }
        val db = SqliteMessageDb(context, NAME, selfUserId = 5)
        try {
            assertEquals(meta, db.meta())
            assertEquals(queues, db.queues())
            val rows = db.get(listOf(10, 11, 12))
            assertEquals(listOf(10L, 11, 12), rows.map { it.id })
            assertTrue(rows.all { it.isSlim && it.flags == null && it.editedAt == null })
            assertEquals(listOf(Inline.Text("m10")), rows[0].preview)
            assertEquals(1, rows[1].reactions.size)
            // The conversation table is filled from them, so the lists show what they showed.
            assertEquals(listOf(12L, 11), db.newestByConversation().map { it.id })
            assertEquals(listOf(10L, 11, 12), db.idsWithUnknownFlags())
            assertTrue(db.spans().isEmpty())
            // And they take whole messages from here on.
            val full = rows[0].copy(content = "<p>m10</p>", flags = 1)
            db.upsert(listOf(full))
            assertEquals(full, db.get(listOf(10)).single())
            db.delete(listOf(11))
            assertEquals(listOf(12L, 10), db.newestByConversation().map { it.id })
        } finally {
            db.close()
        }
    }

    @Test fun aNewerVersionStartsOver() {
        version3 { row(10, lunch, 8) }
        SQLiteDatabase.openDatabase(context.getDatabasePath(NAME).path, null, SQLiteDatabase.OPEN_READWRITE).apply {
            version = 99
            close()
        }
        val db = SqliteMessageDb(context, NAME, selfUserId = 5)
        try {
            assertEquals(0, db.count(0))
            assertNull(db.meta())
            db.upsert(listOf(StoredMessage(1, lunch, 8, "Aaron", 1, emptyList(), emptyList(), content = "<p>x</p>", flags = 0)))
            assertEquals(1, db.count(0))
        } finally {
            db.close()
        }
    }

    private companion object {
        const val NAME = "message-db-migration-test.db"
    }
}
