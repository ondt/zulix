package dev.ondt.zulix.data

import androidx.test.platform.app.InstrumentationRegistry
import dev.ondt.zulix.core.store.MessageDb
import dev.ondt.zulix.core.store.MessageDbContract

/** The shared contract of the message store, on the phone's SQLite. */
class SqliteMessageDbTest : MessageDbContract() {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    override fun create(): MessageDb {
        context.deleteDatabase(NAME)
        return SqliteMessageDb(context, NAME, selfUserId = 5)
    }

    override fun destroy(db: MessageDb) {
        (db as SqliteMessageDb).close()
        context.deleteDatabase(NAME)
    }

    private companion object {
        const val NAME = "message-db-contract-test.db"
    }
}
