package dev.ondt.zulix.data

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import dev.ondt.zulix.core.store.MessageDb
import dev.ondt.zulix.core.store.MessageDbContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The shared contract of the message store, on the phone's SQLite. */
class SqliteMessageDbTest : MessageDbContract() {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val file get() = File(context.cacheDir, "messages/$NAME")

    override fun create(): MessageDb {
        SQLiteDatabase.deleteDatabase(file)
        return SqliteMessageDb(context, file.path, selfUserId = 5)
    }

    override fun destroy(db: MessageDb) {
        (db as SqliteMessageDb).close()
        SQLiteDatabase.deleteDatabase(file)
    }

    @Test fun aFileThatGoesWhileOpenIsMadeAnew() {
        db.upsert(listOf(full(1)))
        val made = db.generation
        assertTrue(file.exists())
        SQLiteDatabase.deleteDatabase(file) // as "Clear cache" does
        db.upsert(listOf(full(2)))
        assertEquals(made + 1, db.generation)
        assertEquals(listOf(2L), db.get(listOf(1, 2)).map { it.id })
        assertTrue(file.exists())
    }

    private companion object {
        const val NAME = "message-db-contract-test.db"
    }
}
