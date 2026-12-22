package dev.ondt.zulix.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import dev.ondt.zulix.core.store.NarrowKey
import java.io.File
import java.time.Instant

/** What's in one account's database of messages, in numbers and dates only. */
data class MessageFile(
    val messages: Long,
    /** The oldest message kept, which may be a single one, such as an old starred one. */
    val oldest: Instant?,
    /** From here to now, every message is kept. */
    val completeSince: Instant?,
    /** Room in the file that nothing uses now. */
    val freeBytes: Long,
    /** Tables and indexes, largest first. */
    val tables: List<Table>,
) {
    /** [bytes] is null if this phone's SQLite can't tell, [rows] for an index. */
    data class Table(val name: String, val bytes: Long?, val rows: Long?)
}

/** Reads each file through a connection of its own, beside the one that's in use. One that can't be read is left out. */
internal fun MessageDatabases.measure(): List<MessageFile> =
    folder.listFiles { file -> file.name.endsWith(".db") }.orEmpty().sortedBy { it.name }.mapNotNull(::measure)

private fun measure(file: File): MessageFile? = try {
    // The usual handler of damage deletes the file. That's for the connection that writes to decide.
    SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS) {}.use { db ->
        fun long(sql: String, vararg values: String) = db.rows(sql, *values) { if (it.isNull(0)) null else it.getLong(0) }.firstOrNull()

        // Null without SQLite's dbstat, which Android's only has since version 12 or so.
        val sizes = try {
            db.rows("SELECT name, SUM(pgsize) FROM dbstat GROUP BY name") { it.getString(0) to it.getLong(1) }.toMap()
        } catch (_: SQLiteException) {
            null
        }
        val schema = db.rows("SELECT name, type FROM sqlite_master WHERE type IN ('table', 'index')") { it.getString(0) to it.getString(1) }
        val tables = schema.map { (name, type) ->
            MessageFile.Table(name, sizes?.let { it[name] ?: 0L }, if (type == "table") long("SELECT COUNT(*) FROM \"$name\"") else null)
        }
        // By ID, which is the order of time too, so that nothing has to read every message.
        val completeFrom = long("SELECT first FROM span WHERE narrow = ? AND last IS NULL ORDER BY first LIMIT 1", NarrowKey.ALL)
        MessageFile(
            messages = tables.firstOrNull { it.name == "message" }?.rows ?: 0,
            oldest = long("SELECT timestamp FROM message ORDER BY id LIMIT 1")?.let(Instant::ofEpochSecond),
            completeSince = completeFrom?.let { long("SELECT timestamp FROM message WHERE id >= ? ORDER BY id LIMIT 1", "$it") }
                ?.let(Instant::ofEpochSecond),
            freeBytes = (long("PRAGMA freelist_count") ?: 0) * (long("PRAGMA page_size") ?: 0),
            tables = tables.sortedWith(compareByDescending<MessageFile.Table> { it.bytes ?: 0L }.thenByDescending { it.rows ?: 0L }),
        )
    }
} catch (_: SQLiteException) {
    null // deleted or started over just now
}

private fun <T> SQLiteDatabase.rows(sql: String, vararg values: String, read: (Cursor) -> T): List<T> =
    rawQuery(sql, values).use { cursor -> buildList { while (cursor.moveToNext()) add(read(cursor)) } }
