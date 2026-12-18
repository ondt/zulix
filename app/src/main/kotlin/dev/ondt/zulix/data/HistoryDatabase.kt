package dev.ondt.zulix.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.history.ConversationSender
import dev.ondt.zulix.core.history.HistoryCodec
import dev.ondt.zulix.core.history.HistoryMeta
import dev.ondt.zulix.core.history.HistoryStore
import dev.ondt.zulix.core.history.ReactedMessage
import dev.ondt.zulix.core.history.SavedQueues
import dev.ondt.zulix.core.history.SavedMessage
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Reaction
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where each account's saved history lives: one SQLite file per account in the app's
 * private databases folder, which the manifest keeps out of backups and device transfers.
 */
@Singleton
class HistoryDatabases @Inject constructor(@ApplicationContext private val context: Context) {
    fun open(account: Account) = SqliteHistoryStore(context, fileName(account), account.userId)

    /** Deletes the history of every account but [keep], for example after logging out. */
    fun deleteAllExcept(keep: Account?) {
        val kept = keep?.let(::fileName)
        for (name in context.databaseList()) {
            if (name.startsWith(PREFIX) && name.endsWith(".db") && name != kept) context.deleteDatabase(name)
        }
    }

    /** Doesn't show the address or the user in the file name. */
    private fun fileName(account: Account): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("${account.realmUrl} ${account.userId}".encodeToByteArray())
        return PREFIX + digest.take(12).joinToString("") { "%02x".format(it) } + ".db"
    }

    private companion object {
        const val PREFIX = "history-"
    }
}

/**
 * The saved history in SQLite, with the framework's own database classes: the schema is
 * three tables, so a library would add more than it saves. Being a cache, a database from
 * another schema version simply starts over, but for versions 1 and 2, which only lack the
 * table of event queues or an index.
 */
class SqliteHistoryStore(context: Context, name: String, private val selfUserId: Int) : HistoryStore, Closeable {
    private val helper = object : SQLiteOpenHelper(context, name, null, VERSION) {
        override fun onConfigure(db: SQLiteDatabase) {
            db.enableWriteAheadLogging()
        }

        override fun onCreate(db: SQLiteDatabase) {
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
            createQueue(db)
            createSenderIndex(db)
        }

        /** Since version 3, for who wrote in each conversation. */
        private fun createSenderIndex(db: SQLiteDatabase) =
            db.execSQL("CREATE INDEX IF NOT EXISTS message_sender ON message (conversation, sender_id, id)")

        /** Since version 2. */
        private fun createQueue(db: SQLiteDatabase) =
            db.execSQL("CREATE TABLE queue (id INTEGER PRIMARY KEY CHECK (id = 0), json TEXT NOT NULL)")

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // Keeps the history: only the event queues and an index are new.
            if (oldVersion > 2 || oldVersion < 1) return startOver(db)
            if (oldVersion == 1) createQueue(db)
            createSenderIndex(db)
        }
        override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = startOver(db)

        private fun startOver(db: SQLiteDatabase) {
            db.execSQL("DROP TABLE IF EXISTS message")
            db.execSQL("DROP TABLE IF EXISTS meta")
            db.execSQL("DROP TABLE IF EXISTS queue")
            onCreate(db)
        }
    }

    private val db: SQLiteDatabase get() = helper.writableDatabase

    override fun close() = helper.close()

    override fun meta(): HistoryMeta? = db.rawQuery("SELECT json FROM meta WHERE id = 0", null).use { cursor ->
        if (!cursor.moveToFirst()) null
        else runCatching { json.decodeFromString<HistoryMeta>(cursor.getString(0)) }.getOrNull()
    }

    override fun queues(): SavedQueues? = db.rawQuery("SELECT json FROM queue WHERE id = 0", null).use { cursor ->
        if (!cursor.moveToFirst()) null
        else runCatching { json.decodeFromString<SavedQueues>(cursor.getString(0)) }.getOrNull()
    }

    override fun setQueues(queues: SavedQueues?) {
        if (queues == null) db.execSQL("DELETE FROM queue")
        else db.execSQL("INSERT OR REPLACE INTO queue (id, json) VALUES (0, ?)", arrayOf<Any>(json.encodeToString(queues)))
    }

    override fun replace(range: LongRange, messages: List<SavedMessage>, meta: HistoryMeta) = transaction {
        if (!range.isEmpty()) {
            db.execSQL("DELETE FROM message WHERE id BETWEEN ? AND ?", arrayOf<Any>(range.first, range.last))
        }
        messages.forEach(::insert)
        db.execSQL("INSERT OR REPLACE INTO meta (id, json) VALUES (0, ?)", arrayOf<Any>(json.encodeToString(meta)))
    }

    override fun save(message: SavedMessage) = insert(message)

    private fun insert(message: SavedMessage) {
        val values = ContentValues().apply {
            put("id", message.id)
            putConversation(message.conversation)
            put("sender_id", message.senderId)
            put("sender_name", message.senderName)
            put("timestamp", message.timestamp)
            put("preview", HistoryCodec.encodePreview(message.preview))
            put("reactions", HistoryCodec.encodeReactions(message.reactions))
        }
        db.insertWithOnConflict("message", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun ContentValues.putConversation(conversation: Conversation) {
        put("conversation", HistoryCodec.key(conversation))
        when (conversation) {
            is Conversation.Topic -> {
                put("channel_id", conversation.channelId)
                put("topic", conversation.topic)
                putNull("direct_users")
            }
            is Conversation.Direct -> {
                putNull("channel_id")
                putNull("topic")
                put("direct_users", HistoryCodec.directUsers(conversation))
            }
        }
    }

    override fun delete(ids: Collection<Long>) = transaction {
        for (chunk in ids.toList().chunked(CHUNK)) db.delete("message", "id IN (${marks(chunk.size)})", strings(chunk))
    }

    override fun move(ids: Collection<Long>, to: Conversation.Topic) = transaction {
        val values = ContentValues().apply { putConversation(to) }
        for (chunk in ids.toList().chunked(CHUNK)) db.update("message", values, "id IN (${marks(chunk.size)})", strings(chunk))
    }

    override fun setPreview(id: Long, preview: List<Inline>) {
        db.update("message", ContentValues().apply { put("preview", HistoryCodec.encodePreview(preview)) }, "id = ?", arrayOf("$id"))
    }

    override fun setReactions(id: Long, reactions: List<Reaction>) {
        db.update("message", ContentValues().apply { put("reactions", HistoryCodec.encodeReactions(reactions)) }, "id = ?", arrayOf("$id"))
    }

    override fun get(ids: Collection<Long>): List<SavedMessage> = ids.distinct().chunked(CHUNK).flatMap { chunk ->
        messages("WHERE id IN (${marks(chunk.size)})", strings(chunk))
    }.sortedBy { it.id }

    override fun count(from: Long): Int =
        DatabaseUtils.longForQuery(db, "SELECT COUNT(*) FROM message WHERE id >= ?", arrayOf("$from")).toInt()

    override fun newestId(): Long? = longOrNull("SELECT MAX(id) FROM message", emptyArray())

    override fun oldest(from: Long): SavedMessage? = messages("WHERE id >= ? ORDER BY id LIMIT 1", arrayOf("$from")).firstOrNull()

    override fun nthNewestId(n: Int): Long? = longOrNull("SELECT id FROM message ORDER BY id DESC LIMIT 1 OFFSET ?", arrayOf("$n"))

    override fun firstIdSince(from: Long, timestamp: Long): Long? =
        longOrNull("SELECT MIN(id) FROM message WHERE id >= ? AND timestamp >= ?", arrayOf("$from", "$timestamp"))

    override fun newestByConversation(): List<SavedMessage> =
        messages("WHERE id IN (SELECT MAX(id) FROM message GROUP BY conversation) ORDER BY id DESC", emptyArray())

    override fun reacted(from: Long): List<ReactedMessage> = db.rawQuery(
        "SELECT id, channel_id, topic, direct_users, reactions FROM message WHERE reactions IS NOT NULL AND id >= ?", arrayOf("$from"),
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(ReactedMessage(cursor.getLong(0), cursor.conversation(1),
                HistoryCodec.decodeReactions(cursor.getString(4))))
        }
    }

    override fun senders(): List<ConversationSender> = db.rawQuery(
        "SELECT channel_id, topic, direct_users, sender_id, MAX(id) FROM message GROUP BY conversation, sender_id", emptyArray(),
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(ConversationSender(cursor.conversation(0), cursor.getInt(3), cursor.getLong(4)))
        }
    }

    override fun clear() = transaction {
        db.execSQL("DELETE FROM message")
        db.execSQL("DELETE FROM meta")
        db.execSQL("DELETE FROM queue")
    }

    private fun messages(where: String, args: Array<String>): List<SavedMessage> = db.rawQuery(
        "SELECT id, channel_id, topic, direct_users, sender_id, sender_name, timestamp, preview, reactions FROM message $where", args,
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(SavedMessage(
                id = cursor.getLong(0),
                conversation = cursor.conversation(1),
                senderId = cursor.getInt(4),
                senderName = cursor.getString(5),
                timestamp = cursor.getLong(6),
                preview = HistoryCodec.decodePreview(cursor.getString(7)),
                reactions = HistoryCodec.decodeReactions(cursor.getString(8)),
            ))
        }
    }

    /** Reads channel_id, topic and direct_users, from column [first] on. */
    private fun Cursor.conversation(first: Int) = HistoryCodec.conversation(
        if (isNull(first)) null else getInt(first), getString(first + 1), getString(first + 2), selfUserId)

    private fun longOrNull(sql: String, args: Array<String>): Long? = db.rawQuery(sql, args).use { cursor ->
        if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
    }

    private inline fun transaction(block: () -> Unit) {
        val db = db
        db.beginTransaction()
        try {
            block()
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun marks(count: Int) = List(count) { "?" }.joinToString(",")
    private fun strings(ids: List<Long>) = Array(ids.size) { ids[it].toString() }

    private companion object {
        const val VERSION = 3

        /** Older phones take at most 999 values in one statement. */
        const val CHUNK = 500

        val json = Json { ignoreUnknownKeys = true }
    }
}
