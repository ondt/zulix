package dev.ondt.zulix.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteStatement
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Reaction
import dev.ondt.zulix.core.store.ChangeCollector
import dev.ondt.zulix.core.store.ContentEdit
import dev.ondt.zulix.core.store.ConversationSender
import dev.ondt.zulix.core.store.DbChanges
import dev.ondt.zulix.core.store.HistoryMeta
import dev.ondt.zulix.core.store.LIVE
import dev.ondt.zulix.core.store.LinkingMessage
import dev.ondt.zulix.core.store.ListedConversation
import dev.ondt.zulix.core.store.ListedTopic
import dev.ondt.zulix.core.store.MessageCodec
import dev.ondt.zulix.core.store.MessageDb
import dev.ondt.zulix.core.store.MessageFlags
import dev.ondt.zulix.core.store.MessagePlace
import dev.ondt.zulix.core.store.Move
import dev.ondt.zulix.core.store.ReactedMessage
import dev.ondt.zulix.core.store.RowFilter
import dev.ondt.zulix.core.store.SavedQueues
import dev.ondt.zulix.core.store.Span
import dev.ondt.zulix.core.store.Spans
import dev.ondt.zulix.core.store.StoredMessage
import dev.ondt.zulix.core.store.TopicList
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where each account's messages live: one SQLite file per account in the app's cache folder,
 * which backups and device transfers leave out, "Clear cache" deletes, and Android may empty
 * when storage runs low. That's fine: they're a cache of what the server has, downloaded
 * again whenever they're gone. Nothing else goes in there.
 */
@Singleton
class MessageDatabases @Inject constructor(@ApplicationContext private val context: Context) {
    val folder get() = folder(context)

    fun open(account: Account) = SqliteMessageDb(context, File(folder, fileName(account.key)).path, account.userId)

    /**
     * Deletes the messages of every account but those to [keep], for example after logging out, and
     * those that versions before 0.13 kept with the app's data.
     */
    fun deleteAllExcept(keep: List<Account>) {
        for (name in context.databaseList()) {
            if (name.startsWith(PREFIX) && name.endsWith(".db")) context.deleteDatabase(name)
        }
        val kept = keep.map { fileName(it.key) }
        for (file in folder.listFiles().orEmpty()) {
            if (file.name.startsWith(PREFIX) && file.name.endsWith(".db") && file.name !in kept) SQLiteDatabase.deleteDatabase(file)
        }
    }

    /** Deletes the messages of [account]. Nothing may have them open. */
    fun delete(account: AccountKey) {
        SQLiteDatabase.deleteDatabase(File(folder, fileName(account)))
    }

    private fun fileName(account: AccountKey) = PREFIX + account.id + ".db"

    companion object {
        internal fun folder(context: Context) = File(context.cacheDir, "messages")

        const val PREFIX = "history-"
    }
}

/**
 * The messages in SQLite, with the framework's own database classes: the schema is a few
 * tables, so a library would add more than it saves. Android 8 has SQLite 3.18: no UPSERT,
 * no window functions, no DROP or RENAME COLUMN.
 *
 * It's a cache: a database of any other version starts over rather than being upgraded,
 * which costs one download of the history and counts as a gap, since the saved event queue
 * goes too. So does a file that's gone, because "Clear cache" or Android deleted it while
 * the app ran, or that's damaged: it's closed, deleted and made anew, and [generation] tells
 * the store to start over.
 *
 * [path] is where the file goes, or null for one in memory.
 */
class SqliteMessageDb(private val context: Context, path: String?, private val selfUserId: Int) :
    MessageDb,
    Closeable {
    /** Where the file is, or null while in memory: from the start, or since no file could be made. */
    private var file = path

    private var helper = helper(path)

    // An absolute path works as the name: the context puts the file there instead of in databases/.
    private fun helper(path: String?) = object : SQLiteOpenHelper(context, path, null, VERSION) {
        override fun onConfigure(db: SQLiteDatabase) {
            db.enableWriteAheadLogging()
        }

        override fun onCreate(db: SQLiteDatabase) {
            generation++
            db.execSQL(
                """CREATE TABLE message (
                id INTEGER PRIMARY KEY,
                conversation TEXT NOT NULL,
                channel_id INTEGER,
                topic TEXT,
                direct_users TEXT,
                sender_id INTEGER NOT NULL,
                sender_name TEXT NOT NULL,
                timestamp INTEGER NOT NULL,
                reactions TEXT,
                content TEXT NOT NULL,
                flags INTEGER NOT NULL,
                is_me INTEGER NOT NULL DEFAULT 0,
                edited_at INTEGER,
                moved_at INTEGER,
                avatar_url TEXT,
                submessages TEXT,
                topic_links TEXT)""",
            )
            db.execSQL("CREATE INDEX message_conversation ON message (conversation, id)")
            db.execSQL("CREATE INDEX message_sender ON message (conversation, sender_id, id)")
            // A query must repeat these WHERE clauses exactly, with the numbers written out, to use them.
            // Holds the reactions too, so that counting them reads nothing else.
            db.execSQL("CREATE INDEX message_reacted ON message (sender_id, id, conversation, reactions) WHERE reactions IS NOT NULL")
            db.execSQL("CREATE INDEX message_from ON message (sender_id, id)")
            db.execSQL("CREATE INDEX message_direct ON message (id) WHERE channel_id IS NULL")
            db.execSQL("CREATE INDEX message_channel ON message (channel_id, id) WHERE channel_id IS NOT NULL")
            db.execSQL("CREATE INDEX message_unread ON message (id) WHERE flags & 1 = 0")
            db.execSQL("CREATE INDEX message_starred ON message (id) WHERE flags & 2 != 0")
            db.execSQL("CREATE INDEX message_mentioned ON message (id) WHERE flags & ${MessageFlags.MENTIONS} != 0")
            db.execSQL("CREATE INDEX message_linking ON message (id) WHERE $IS_LINKING")
            db.execSQL("CREATE TABLE meta (id INTEGER PRIMARY KEY CHECK (id = 0), json TEXT NOT NULL)")
            db.execSQL("CREATE TABLE queue (id INTEGER PRIMARY KEY CHECK (id = 0), json TEXT NOT NULL)")
            // What happened since the account's state was last saved, by the event's ID in the queue in use.
            db.execSQL("CREATE TABLE journal (id INTEGER PRIMARY KEY, json TEXT NOT NULL)")
            // What the lists show of each conversation: its newest message, and who wrote in it, most
            // recent first. Kept in the same transactions as the messages.
            db.execSQL(
                """CREATE TABLE conversation (
                conversation TEXT PRIMARY KEY,
                channel_id INTEGER,
                topic TEXT,
                direct_users TEXT,
                newest_id INTEGER NOT NULL,
                newest_ts INTEGER NOT NULL,
                sender_id INTEGER NOT NULL,
                sender_name TEXT NOT NULL,
                preview TEXT NOT NULL,
                senders TEXT NOT NULL,
                topic_links TEXT)""",
            )
            // Ranges where every message of a narrow is here. A null last is "up to now".
            db.execSQL(
                """CREATE TABLE span (
                narrow TEXT NOT NULL,
                first INTEGER NOT NULL,
                last INTEGER,
                checked INTEGER NOT NULL DEFAULT 1,
                PRIMARY KEY (narrow, first))""",
            )
            // Every message of the channel from received_from on reached you.
            db.execSQL("CREATE TABLE channel_received (channel_id INTEGER PRIMARY KEY, received_from INTEGER NOT NULL)")
            // Conversations opened lately, which are kept ready.
            db.execSQL("CREATE TABLE opened (conversation TEXT PRIMARY KEY, opened_at INTEGER NOT NULL)")
            // Each channel's list of topics as last fetched, kept current by events. A channel
            // has a list if it has a row in topic_list, even without topics.
            db.execSQL("CREATE TABLE topic_list (channel_id INTEGER PRIMARY KEY, stale INTEGER NOT NULL)")
            db.execSQL(
                """CREATE TABLE topic (
                channel_id INTEGER NOT NULL,
                key TEXT NOT NULL,
                name TEXT NOT NULL,
                max_id INTEGER NOT NULL,
                PRIMARY KEY (channel_id, key))""",
            )
            db.execSQL("CREATE INDEX topic_max ON topic (max_id)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = startOver(db)
        override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = startOver(db)

        private fun startOver(db: SQLiteDatabase) {
            for (table in TABLES) db.execSQL("DROP TABLE IF EXISTS $table")
            onCreate(db)
        }
    }

    private val db: SQLiteDatabase get() = helper.writableDatabase

    override fun close() = helper.close()

    @Volatile override var generation = 0
        private set

    /** Whether the file was deleted under the open database, which then writes to nothing. */
    private fun isGone() = file?.let { !File(it).exists() } == true

    /** Closes and deletes the file, so that the next call makes it anew. */
    private fun startOver() {
        runCatching { helper.close() }
        file?.let { SQLiteDatabase.deleteDatabase(File(it)) }
    }

    /**
     * The database, made anew if it can't be opened. If that fails too, for example because the
     * phone's storage is full, it's kept in memory until the app ends.
     */
    private fun open(): SQLiteDatabase = try {
        db
    } catch (_: SQLiteException) {
        startOver()
        try {
            db
        } catch (_: SQLiteException) {
            startOver()
            file = null
            helper = helper(null)
            db
        }
    }

    // region Transactions

    /** How deep in [transaction] the writing thread is. Only one thread writes. */
    private var depth = 0

    /** Conversations, by key, whose messages this transaction changed. */
    private val touched = HashSet<String>()

    /** Messages this transaction wrote, whole or their content or place. */
    private val written = HashSet<Long>()

    private val changes = ChangeCollector()

    /**
     * Only the outermost call is a transaction of the database's own, so that an op that
     * fails inside a batch doesn't take the others with it, as in [dev.ondt.zulix.core.store.InMemoryMessageDb].
     */
    override fun <T> transaction(block: () -> T): T {
        if (depth > 0) {
            depth++
            try {
                return block()
            } finally {
                depth--
            }
        }
        if (isGone()) startOver()
        val db = open()
        db.beginTransactionNonExclusive()
        depth = 1
        try {
            val result = block()
            updateConversations()
            db.setTransactionSuccessful()
            return result
        } catch (e: Throwable) {
            touched.clear()
            written.clear()
            changes.clear()
            // Damaged, deleted, or replaced by an empty file: start over.
            if (e is SQLiteDatabaseCorruptException || (e is SQLiteException && (isGone() || "no such table" in e.message.orEmpty()))) {
                depth = 0
                runCatching { db.endTransaction() }
                startOver()
            }
            throw e
        } finally {
            if (depth != 0) {
                depth = 0
                db.endTransaction()
            }
        }
    }

    override fun takeChanges(): DbChanges = changes.take()

    /** Brings the conversation table up to date for the conversations this transaction touched. */
    private fun updateConversations() {
        for (key in touched) {
            changes.conversationChanged(key)
            val old = longOrNull("SELECT newest_id FROM conversation WHERE conversation = ?", arrayOf(key))
            val newest = longOrNull("SELECT MAX(id) FROM message WHERE conversation = ?", arrayOf(key))
            if (newest == null) {
                if (old != null) db.delete("conversation", "conversation = ?", arrayOf(key))
                continue
            }
            val values = ContentValues()
            if (newest != old || newest in written) values.putNewest(newest)
            values.put("senders", sendersOf(key))
            if (old != null) {
                db.update("conversation", values, "conversation = ?", arrayOf(key))
            } else {
                values.put("conversation", key)
                db.insertOrThrow("conversation", null, values)
            }
        }
        touched.clear()
        written.clear()
    }

    /** Parses the message's HTML here, on the store's thread: that takes less than reading it, and few messages need it. */
    private fun ContentValues.putNewest(id: Long) = db.rawQuery(
        "SELECT timestamp, channel_id, topic, direct_users, sender_id, sender_name, content, topic_links FROM message WHERE id = ?",
        arrayOf("$id"),
    ).use { cursor ->
        cursor.moveToFirst()
        put("newest_id", id)
        put("newest_ts", cursor.getLong(0))
        if (cursor.isNull(1)) putNull("channel_id") else put("channel_id", cursor.getInt(1))
        put("topic", cursor.getString(2))
        put("direct_users", cursor.getString(3))
        put("sender_id", cursor.getInt(4))
        put("sender_name", cursor.getString(5))
        put("preview", MessageCodec.encodePreview(StoredMessage.previewOf(cursor.getString(6))))
        put("topic_links", cursor.getString(7))
    }

    /** Who wrote in a conversation, most recent first, read from an index alone. */
    private fun sendersOf(key: String): String = db.rawQuery(
        "SELECT sender_id FROM message WHERE conversation = ? GROUP BY sender_id ORDER BY MAX(id) DESC",
        arrayOf(key),
    ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getInt(0)) } }.joinToString(",")

    // endregion

    override fun meta(): HistoryMeta? = db.rawQuery("SELECT json FROM meta WHERE id = 0", null).use { cursor ->
        if (!cursor.moveToFirst()) {
            null
        } else {
            runCatching { json.decodeFromString<HistoryMeta>(cursor.getString(0)) }.getOrNull()
        }
    }

    override fun setMeta(meta: HistoryMeta) =
        db.execSQL("INSERT OR REPLACE INTO meta (id, json) VALUES (0, ?)", arrayOf<Any>(json.encodeToString(meta)))

    override fun queues(): SavedQueues? = db.rawQuery("SELECT json FROM queue WHERE id = 0", null).use { cursor ->
        if (!cursor.moveToFirst()) {
            null
        } else {
            runCatching { json.decodeFromString<SavedQueues>(cursor.getString(0)) }.getOrNull()
        }
    }

    override fun setQueues(queues: SavedQueues?) {
        if (queues == null) {
            db.execSQL("DELETE FROM queue")
        } else {
            db.execSQL("INSERT OR REPLACE INTO queue (id, json) VALUES (0, ?)", arrayOf<Any>(json.encodeToString(queues)))
        }
    }

    override fun journal(after: Long): Map<Long, String> =
        db.rawQuery("SELECT id, json FROM journal WHERE id > ? ORDER BY id", arrayOf(after.toString())).use { cursor ->
            buildMap { while (cursor.moveToNext()) put(cursor.getLong(0), cursor.getString(1)) }
        }

    override fun journalSize(): Int = db.compileStatement("SELECT count(*) FROM journal").use { it.simpleQueryForLong().toInt() }

    override fun addToJournal(events: Map<Long, String>) = transaction {
        db.compileStatement("INSERT OR REPLACE INTO journal (id, json) VALUES (?, ?)").use { insert ->
            for ((id, event) in events) {
                insert.bindLong(1, id)
                insert.bindString(2, event)
                insert.executeInsert()
            }
        }
    }

    override fun trimJournal(upTo: Long?) {
        if (upTo == null) db.execSQL("DELETE FROM journal") else db.execSQL("DELETE FROM journal WHERE id <= ?", arrayOf<Any>(upTo))
    }

    // region Writing messages

    override fun upsert(messages: Collection<StoredMessage>) = transaction {
        if (messages.isEmpty()) return@transaction
        val existing = keysOf(messages.map { it.id })
        db.compileStatement("UPDATE message SET $UPDATE_COLUMNS WHERE id = ?").use { update ->
            db.compileStatement("INSERT INTO message ($COLUMNS) VALUES (${marks(COLUMN_COUNT)})").use { insert ->
                for (message in messages) {
                    val key = MessageCodec.key(message.conversation)
                    val oldKey = existing[message.id]
                    if (oldKey != null) {
                        update.clearBindings()
                        update.bindRow(message, key, first = 1)
                        update.bindLong(COLUMN_COUNT, message.id)
                        update.executeUpdateDelete()
                        if (oldKey != key) {
                            touched += oldKey
                            changes.foundMoved(message.id, oldKey, message.conversation)
                        } else {
                            changes.updated(message.id)
                        }
                    } else {
                        insert.clearBindings()
                        insert.bindLong(1, message.id)
                        insert.bindRow(message, key, first = 2)
                        insert.executeInsert()
                        changes.inserted(message.id, message.conversation, message.flags)
                    }
                    touched += key
                    written += message.id
                }
            }
        }
    }

    /** Binds every column but the ID, in the order of [COLUMNS], from index [first] on. */
    private fun SQLiteStatement.bindRow(message: StoredMessage, key: String, first: Int) {
        var index = first
        fun string(value: String?) = if (value == null) bindNull(index++) else bindString(index++, value)
        fun long(value: Long?) = if (value == null) bindNull(index++) else bindLong(index++, value)
        val conversation = message.conversation
        string(key)
        long((conversation as? Conversation.Topic)?.channelId?.toLong())
        string((conversation as? Conversation.Topic)?.topic)
        string(MessageCodec.directUsers(conversation))
        long(message.senderId.toLong())
        string(message.senderName)
        long(message.timestamp)
        string(MessageCodec.encodeReactions(message.reactions))
        string(message.content)
        long(message.flags.toLong())
        long(if (message.isMeMessage) 1 else 0)
        long(message.editedAt)
        long(message.movedAt)
        string(message.avatarUrl)
        string(message.submessages)
        string(message.topicLinks)
    }

    override fun replace(range: LongRange, messages: Collection<StoredMessage>) = transaction {
        if (!range.isEmpty()) {
            val returned = messages.mapTo(HashSet()) { it.id }
            val gone = rows(
                "SELECT id, conversation FROM message WHERE id BETWEEN ? AND ? " +
                    "AND flags & ${MessageFlags.HISTORICAL} = 0",
                arrayOf("${range.first}", "${range.last}"),
            )
                .filterKeys { it !in returned }
            deleteRows(gone)
        }
        upsert(messages)
    }

    override fun deleteRange(range: LongRange) = transaction {
        if (range.isEmpty()) return@transaction
        val args = arrayOf("${range.first}", "${range.last}")
        recordDeleted(rows("SELECT id, conversation FROM message WHERE id BETWEEN ? AND ?", args))
        db.delete("message", "id BETWEEN ? AND ?", args)
    }

    override fun delete(ids: Collection<Long>) = transaction { deleteRows(keysOf(ids)) }

    /** Deletes these rows, given with their conversation's key. */
    private fun deleteRows(rows: Map<Long, String>) {
        recordDeleted(rows)
        for (chunk in rows.keys.chunked(CHUNK)) db.delete("message", "id IN (${marks(chunk.size)})", strings(chunk))
    }

    private fun recordDeleted(rows: Map<Long, String>) {
        for ((id, key) in rows) {
            touched += key
            changes.deleted(id)
        }
    }

    override fun move(ids: Collection<Long>, move: Move) = transaction {
        val existing = keysOf(ids)
        if (existing.isEmpty()) return@transaction
        val key = MessageCodec.key(move.to)
        val links = if (move.replacesTopicLinks) ", topic_links = ?" else ""
        for (chunk in existing.keys.chunked(CHUNK)) {
            val args = listOf<Any?>(key, move.to.channelId, move.to.topic, move.movedAt) +
                (if (move.replacesTopicLinks) listOf(move.topicLinks) else emptyList()) + chunk
            db.compileStatement(
                "UPDATE message SET conversation = ?, channel_id = ?, topic = ?, direct_users = NULL, " +
                    "moved_at = COALESCE(?, moved_at)$links WHERE id IN (${marks(chunk.size)})",
            ).use { statement ->
                args.forEachIndexed { index, value -> statement.bind(index + 1, value) }
                statement.executeUpdateDelete()
            }
        }
        for ((id, oldKey) in existing) {
            touched += oldKey
            if (oldKey != key) changes.moved(id, move.to) else changes.updated(id)
        }
        touched += key
        // The topic's name may have changed only in case, which leaves the key and the newest message as they were.
        written += existing.keys
    }

    override fun edit(id: Long, edit: ContentEdit) = transaction {
        val key = keysOf(listOf(id))[id] ?: return@transaction
        val flags = longOrNull("SELECT flags FROM message WHERE id = ?", arrayOf("$id"))?.toInt() ?: 0
        val values = ContentValues().apply {
            put("content", edit.content)
            edit.isMeMessage?.let { put("is_me", if (it) 1 else 0) }
            edit.editedAt?.let { put("edited_at", it) }
            edit.contentFlags?.let { put("flags", flags and MessageFlags.FROM_CONTENT.inv() or (it and MessageFlags.FROM_CONTENT)) }
        }
        db.update("message", values, "id = ?", arrayOf("$id"))
        changes.updated(id)
        touched += key
        written += id
    }

    override fun setReactions(id: Long, reactions: List<Reaction>) = transaction {
        val values = ContentValues().apply { put("reactions", MessageCodec.encodeReactions(reactions)) }
        if (db.update("message", values, "id = ?", arrayOf("$id")) > 0) changes.updated(id)
    }

    override fun setSubmessages(id: Long, submessages: String?) = transaction {
        val values = ContentValues().apply { put("submessages", submessages) }
        if (db.update("message", values, "id = ?", arrayOf("$id")) > 0) changes.updated(id)
    }

    override fun setFlags(ids: Collection<Long>?, mask: Int, on: Boolean) = transaction {
        // Only rows that change, which the indexes on flags find quickly for "every message".
        val needed = when {
            !on -> "flags & $mask != 0"
            mask.countOneBits() == 1 -> "flags & $mask = 0"
            else -> "flags & $mask != $mask"
        }
        val set = if (on) "flags = flags | $mask" else "flags = flags & ${mask.inv()}"
        val changed = if (ids == null) {
            ids("SELECT id FROM message WHERE $needed", emptyArray())
        } else {
            ids.distinct().chunked(CHUNK).flatMap { chunk ->
                ids("SELECT id FROM message WHERE id IN (${marks(chunk.size)}) AND $needed", strings(chunk))
            }
        }
        for (chunk in changed.chunked(CHUNK)) {
            db.execSQL("UPDATE message SET $set WHERE id IN (${marks(chunk.size)})", chunk.toTypedArray())
        }
        changed.forEach(changes::updated)
    }

    // endregion

    // region Reading

    override fun get(ids: Collection<Long>): List<StoredMessage> = ids.distinct().chunked(CHUNK).flatMap { chunk ->
        messages("WHERE id IN (${marks(chunk.size)})", strings(chunk))
    }.sortedBy { it.id }

    override fun count(from: Long): Int =
        DatabaseUtils.longForQuery(db, "SELECT COUNT(*) FROM message WHERE id >= ?", arrayOf("$from")).toInt()

    override fun newestId(): Long? = longOrNull("SELECT MAX(id) FROM message", emptyArray())

    override fun oldest(from: Long): StoredMessage? = messages("WHERE id >= ? ORDER BY id LIMIT 1", arrayOf("$from")).firstOrNull()

    // SQLite would go over the messages themselves unless told not to.
    override fun allIds(): LongArray = db.rawQuery("SELECT id FROM message INDEXED BY message_conversation", null).use { cursor ->
        LongArray(cursor.count) {
            cursor.moveToPosition(it)
            cursor.getLong(0)
        }.apply { sort() }
    }

    override fun timestamp(id: Long): Long? = longOrNull("SELECT timestamp FROM message WHERE id = ?", arrayOf("$id"))

    override fun conversations(keys: Collection<String>?): List<ListedConversation> {
        fun query(where: String, args: Array<String>) = db.rawQuery(
            "SELECT channel_id, topic, direct_users, newest_id, newest_ts, sender_id, sender_name, preview, senders, topic_links " +
                "FROM conversation $where",
            args,
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        ListedConversation(
                            cursor.conversation(0),
                            cursor.getLong(3),
                            cursor.getLong(4),
                            cursor.getInt(5),
                            cursor.getString(6),
                            MessageCodec.decodePreview(cursor.getString(7)),
                            cursor.getString(8).split(',').map(String::toInt),
                            cursor.getString(9),
                        ),
                    )
                }
            }
        }
        if (keys == null) return query("", emptyArray())
        return keys.distinct().chunked(CHUNK).flatMap { chunk ->
            query("WHERE conversation IN (${marks(chunk.size)})", chunk.toTypedArray())
        }
    }

    // SQLite would go over the messages themselves unless told not to.
    override fun reacted(from: Long): List<ReactedMessage> = db.rawQuery(
        "SELECT id, conversation, reactions FROM message INDEXED BY message_reacted WHERE reactions IS NOT NULL AND id >= ?",
        arrayOf("$from"),
    ).use { cursor ->
        val conversations = HashMap<String, Conversation?>()
        buildList {
            while (cursor.moveToNext()) {
                val conversation = conversations.getOrPut(cursor.getString(1)) {
                    MessageCodec.conversationOfKey(cursor.getString(1), selfUserId)
                } ?: continue
                add(ReactedMessage(cursor.getLong(0), conversation, DecodedLater(cursor.getString(2))))
            }
        }
    }

    private class DecodedLater(json: String) : AbstractList<Reaction>() {
        private val reactions by lazy { MessageCodec.decodeReactions(json) }
        override val size get() = reactions.size
        override fun get(index: Int) = reactions[index]
    }

    override fun linkingIds(): List<Long> =
        ids("SELECT id FROM message INDEXED BY message_linking WHERE $IS_LINKING ORDER BY id DESC", emptyArray())

    override fun linking(ids: Collection<Long>): List<LinkingMessage> = ids.distinct().chunked(CHUNK).flatMap { chunk ->
        val sql = "SELECT id, channel_id, topic, sender_id, content FROM message INDEXED BY message_linking " +
            "WHERE $IS_LINKING AND id IN (${marks(chunk.size)})"
        db.rawQuery(sql, strings(chunk)).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val topic = Conversation.Topic(cursor.getInt(1), cursor.getString(2).orEmpty())
                    add(LinkingMessage(cursor.getLong(0), topic, cursor.getInt(3), cursor.getString(4)))
                }
            }
        }
    }

    override fun places(ids: Collection<Long>): List<MessagePlace> = ids.distinct().chunked(CHUNK).flatMap { chunk ->
        val sql = "SELECT id, channel_id, topic, direct_users, sender_id FROM message WHERE id IN (${marks(chunk.size)})"
        db.rawQuery(sql, strings(chunk)).use { cursor ->
            buildList { while (cursor.moveToNext()) add(MessagePlace(cursor.getLong(0), cursor.conversation(1), cursor.getInt(4))) }
        }
    }

    override fun senders(keys: Collection<String>?): List<ConversationSender> {
        // Only what the index has, so that no message is read. It gives a conversation's senders in a row.
        fun query(where: String, args: Array<String>): List<ConversationSender> {
            val sql = "SELECT conversation, sender_id, MAX(id) FROM message $where GROUP BY conversation, sender_id"
            return db.rawQuery(sql, args).use { cursor ->
                buildList {
                    var key: String? = null
                    var conversation: Conversation? = null
                    while (cursor.moveToNext()) {
                        val next = cursor.getString(0)
                        if (next != key) {
                            key = next
                            conversation = MessageCodec.conversationOfKey(next, selfUserId)
                        }
                        conversation?.let { add(ConversationSender(it, cursor.getInt(1), cursor.getLong(2))) }
                    }
                }
            }
        }
        if (keys == null) return query("", emptyArray())
        return keys.distinct().chunked(CHUNK).flatMap { chunk ->
            query("WHERE conversation IN (${marks(chunk.size)})", chunk.toTypedArray())
        }
    }

    override fun idsWithFlags(mask: Int, set: Boolean, ids: Collection<Long>?): List<Long> {
        val where = "flags & $mask ${if (set) "!=" else "="} 0"
        if (ids == null) return ids("SELECT id FROM message WHERE $where ORDER BY id", emptyArray())
        if (set && ids.size > MANY) {
            // Fewer reads than looking up each: the rest of all IDs. An index has those with a flag missing that has one.
            val without = idsWithFlags(mask, set = false).toHashSet()
            val wanted = ids.toHashSet()
            return allIds().filter { it in wanted && it !in without }
        }
        return ids.distinct().chunked(CHUNK).flatMap { chunk ->
            ids("SELECT id FROM message WHERE id IN (${marks(chunk.size)}) AND $where", strings(chunk))
        }.sorted()
    }

    override fun ids(filter: RowFilter, from: Long, to: Long, descending: Boolean, limit: Int, unreadOnly: Boolean): List<Long> {
        if (from > to) return emptyList()
        val (where, args) = filter.where()
        val unread = if (unreadOnly) " AND flags & 1 = 0" else ""
        return ids(
            "SELECT id FROM message WHERE $where AND id BETWEEN ? AND ?$unread " +
                "ORDER BY id ${if (descending) "DESC" else "ASC"} LIMIT $limit",
            args + arrayOf("$from", "$to"),
        )
    }

    override fun count(filter: RowFilter, from: Long, to: Long): Int {
        if (from > to) return 0
        val (where, args) = filter.where()
        return DatabaseUtils.longForQuery(
            db,
            "SELECT COUNT(*) FROM message WHERE $where AND id BETWEEN ? AND ?",
            args + arrayOf("$from", "$to"),
        ).toInt()
    }

    /** As the indexes have it, so that the queries use them. */
    private fun RowFilter.where(): Pair<String, Array<String>> = when (this) {
        is RowFilter.InConversation -> "conversation = ?" to arrayOf(key)
        is RowFilter.InChannel -> "channel_id = ?" to arrayOf("$channelId")
        RowFilter.Mentions -> "flags & ${MessageFlags.MENTIONS} != 0" to emptyArray()
        RowFilter.Starred -> "flags & 2 != 0" to emptyArray()
        is RowFilter.Reactions -> "reactions IS NOT NULL AND sender_id = ?" to arrayOf("$senderId")
        is RowFilter.SentBy -> "sender_id = ?" to arrayOf("$senderId")
        RowFilter.AllDirect -> "channel_id IS NULL" to emptyArray()
        RowFilter.All -> "1" to emptyArray()
    }

    // endregion

    // region What's known of channels and conversations

    override fun receivedFrom(): Map<Int, Long> =
        db.rawQuery("SELECT channel_id, received_from FROM channel_received", null).use { cursor ->
            HashMap<Int, Long>().apply { while (cursor.moveToNext()) put(cursor.getInt(0), cursor.getLong(1)) }
        }

    override fun setReceivedFrom(channelId: Int, from: Long?) {
        if (from == null) {
            db.delete("channel_received", "channel_id = ?", arrayOf("$channelId"))
        } else {
            db.execSQL("INSERT OR REPLACE INTO channel_received (channel_id, received_from) VALUES (?, ?)", arrayOf<Any>(channelId, from))
        }
    }

    override fun opened(limit: Int): List<String> =
        db.rawQuery("SELECT conversation FROM opened ORDER BY opened_at DESC LIMIT $limit", null).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }

    override fun touch(key: String, at: Long, keep: Int) = transaction {
        db.execSQL("INSERT OR REPLACE INTO opened (conversation, opened_at) VALUES (?, ?)", arrayOf<Any>(key, at))
        db.execSQL("DELETE FROM opened WHERE conversation NOT IN (SELECT conversation FROM opened ORDER BY opened_at DESC LIMIT $keep)")
    }

    // endregion

    // region Topic lists

    override fun topicList(channelId: Int): TopicList? {
        val stale = longOrNull("SELECT stale FROM topic_list WHERE channel_id = ?", arrayOf("$channelId")) ?: return null
        val topics = db.rawQuery("SELECT name, max_id FROM topic WHERE channel_id = ? ORDER BY max_id DESC, key", arrayOf("$channelId"))
            .use { cursor -> buildList { while (cursor.moveToNext()) add(ListedTopic(cursor.getString(0), cursor.getLong(1))) } }
        return TopicList(topics, stale != 0L)
    }

    override fun setTopicList(channelId: Int, list: TopicList?) = transaction {
        db.delete("topic", "channel_id = ?", arrayOf("$channelId"))
        db.delete("topic_list", "channel_id = ?", arrayOf("$channelId"))
        if (list == null) return@transaction
        db.execSQL("INSERT INTO topic_list (channel_id, stale) VALUES (?, ?)", arrayOf<Any>(channelId, if (list.isStale) 1 else 0))
        db.compileStatement("INSERT OR REPLACE INTO topic (channel_id, key, name, max_id) VALUES (?, ?, ?, ?)").use { insert ->
            for (topic in list.topics) {
                insert.clearBindings()
                insert.bindLong(1, channelId.toLong())
                insert.bindString(2, topic.key)
                insert.bindString(3, topic.name)
                insert.bindLong(4, topic.maxId)
                insert.executeInsert()
            }
        }
    }

    override fun setTopicMax(channelId: Int, name: String, maxId: Long, raiseOnly: Boolean) = transaction {
        if (longOrNull("SELECT stale FROM topic_list WHERE channel_id = ?", arrayOf("$channelId")) == null) return@transaction
        val key = name.lowercase()
        val old = longOrNull("SELECT max_id FROM topic WHERE channel_id = ? AND key = ?", arrayOf("$channelId", key))
        when {
            old == null -> db.execSQL(
                "INSERT INTO topic (channel_id, key, name, max_id) VALUES (?, ?, ?, ?)",
                arrayOf<Any>(channelId, key, name, maxId),
            )

            !raiseOnly || maxId > old -> db.execSQL(
                "UPDATE topic SET max_id = ? WHERE channel_id = ? AND key = ?",
                arrayOf<Any>(maxId, channelId, key),
            )
        }
    }

    override fun removeTopic(channelId: Int, name: String) {
        db.delete("topic", "channel_id = ? AND key = ?", arrayOf("$channelId", name.lowercase()))
    }

    override fun topicsWithMaxIn(ids: Collection<Long>): List<Pair<Int, ListedTopic>> = ids.distinct().chunked(CHUNK).flatMap { chunk ->
        db.rawQuery("SELECT channel_id, name, max_id FROM topic WHERE max_id IN (${marks(chunk.size)})", strings(chunk)).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getInt(0) to ListedTopic(cursor.getString(1), cursor.getLong(2))) }
        }
    }

    override fun markTopicListsStale(channelIds: Collection<Int>?) = transaction {
        if (channelIds == null) {
            db.execSQL("UPDATE topic_list SET stale = 1")
        } else {
            for (chunk in channelIds.distinct().chunked(CHUNK)) {
                db.execSQL("UPDATE topic_list SET stale = 1 WHERE channel_id IN (${marks(chunk.size)})", chunk.toTypedArray())
            }
        }
    }

    // endregion

    // region Spans

    override fun spans(): Map<String, Spans> =
        db.rawQuery("SELECT narrow, first, last, checked FROM span ORDER BY narrow, first", null).use { cursor ->
            val byNarrow = LinkedHashMap<String, MutableList<Span>>()
            while (cursor.moveToNext()) {
                val last = if (cursor.isNull(2)) LIVE else cursor.getLong(2)
                byNarrow.getOrPut(cursor.getString(0), ::ArrayList) += Span(cursor.getLong(1), last, cursor.getInt(3) != 0)
            }
            byNarrow.mapValues { Spans.fromSorted(it.value) }
        }

    override fun setSpans(narrow: String, spans: Spans) = transaction {
        db.delete("span", "narrow = ?", arrayOf(narrow))
        for (span in spans.list) {
            db.insertOrThrow(
                "span",
                null,
                ContentValues().apply {
                    put("narrow", narrow)
                    put("first", span.first)
                    if (span.isLive) putNull("last") else put("last", span.last)
                    put("checked", if (span.checked) 1 else 0)
                },
            )
        }
    }

    // endregion

    override fun clear() = transaction {
        for (table in TABLES) db.execSQL("DELETE FROM $table")
        touched.clear()
    }

    /** The conversation key of each of the saved ones among [ids]. */
    private fun keysOf(ids: Collection<Long>): Map<Long, String> = ids.distinct().chunked(CHUNK).fold(HashMap()) { keys, chunk ->
        keys.apply { putAll(rows("SELECT id, conversation FROM message WHERE id IN (${marks(chunk.size)})", strings(chunk))) }
    }

    private fun rows(sql: String, args: Array<String>): Map<Long, String> = db.rawQuery(sql, args).use { cursor ->
        HashMap<Long, String>(cursor.count).apply { while (cursor.moveToNext()) put(cursor.getLong(0), cursor.getString(1)) }
    }

    private fun ids(sql: String, args: Array<String>): List<Long> = db.rawQuery(sql, args).use { cursor ->
        ArrayList<Long>(cursor.count).apply { while (cursor.moveToNext()) add(cursor.getLong(0)) }
    }

    private fun messages(where: String, args: Array<String>): List<StoredMessage> = read("SELECT $SELECTED FROM message $where", args)

    private fun read(sql: String, args: Array<String>): List<StoredMessage> = db.rawQuery(sql, args).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                add(
                    StoredMessage(
                        id = cursor.getLong(0),
                        conversation = cursor.conversation(1),
                        senderId = cursor.getInt(4),
                        senderName = cursor.getString(5),
                        timestamp = cursor.getLong(6),
                        reactions = MessageCodec.decodeReactions(cursor.getString(7)),
                        content = cursor.getString(8).orEmpty(),
                        flags = cursor.getInt(9),
                        isMeMessage = cursor.getInt(10) != 0,
                        editedAt = cursor.longOrNull(11),
                        movedAt = cursor.longOrNull(12),
                        avatarUrl = cursor.getString(13),
                        submessages = cursor.getString(14),
                        topicLinks = cursor.getString(15),
                    ),
                )
            }
        }
    }

    /** Reads channel_id, topic and direct_users, from column [first] on. */
    private fun Cursor.conversation(first: Int) = MessageCodec.conversation(
        if (isNull(first)) null else getInt(first),
        getString(first + 1),
        getString(first + 2),
        selfUserId,
    )

    private fun Cursor.longOrNull(index: Int): Long? = if (isNull(index)) null else getLong(index)

    private fun longOrNull(sql: String, args: Array<String>): Long? = db.rawQuery(sql, args).use { cursor ->
        if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
    }

    private fun SQLiteStatement.bind(index: Int, value: Any?) = when (value) {
        null -> bindNull(index)
        is String -> bindString(index, value)
        is Number -> bindLong(index, value.toLong())
        else -> error("Can't bind $value")
    }

    private fun marks(count: Int) = List(count) { "?" }.joinToString(",")
    private fun strings(ids: List<Long>) = Array(ids.size) { ids[it].toString() }

    private companion object {
        /**
         * 4 added whole messages, 5 dropped rows without them, 6 added lists of topics, 7 keeps the
         * collapsed and hide_link_previews flags, 8 keeps what the lists show with the conversation, 9 has an
         * index of the messages with links to others, 10 has previews with commas between the items of lists and cells of tables,
         * 12 keeps the links in a topic's name with the conversation, 13 has a journal of events.
         */
        const val VERSION = 13

        /** Finding these without an index would read the text of every message. */
        const val IS_LINKING = "channel_id IS NOT NULL AND instr(content, '#narrow/') > 0"

        val TABLES =
            listOf("message", "meta", "queue", "journal", "conversation", "span", "channel_received", "opened", "topic_list", "topic")

        /** Every column but the ID, in the order rows are bound. */
        const val COLUMNS = "id, conversation, channel_id, topic, direct_users, sender_id, sender_name, timestamp, " +
            "reactions, content, flags, is_me, edited_at, moved_at, avatar_url, submessages, topic_links"
        const val COLUMN_COUNT = 17
        val UPDATE_COLUMNS = COLUMNS.removePrefix("id, ").split(", ").joinToString(", ") { "$it = ?" }

        /** What [read] reads, in its order. */
        const val SELECTED = "message.id, message.channel_id, message.topic, message.direct_users, sender_id, sender_name, " +
            "timestamp, reactions, content, flags, is_me, edited_at, moved_at, avatar_url, submessages, topic_links"

        /** Older phones take at most 999 values in one statement. */
        const val CHUNK = 500

        /** From how many IDs on, going over an index of all is quicker than looking each up. */
        const val MANY = 2000

        val json = Json { ignoreUnknownKeys = true }
    }
}
