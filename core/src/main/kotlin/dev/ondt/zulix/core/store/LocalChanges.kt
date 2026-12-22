package dev.ondt.zulix.core.store

/**
 * What you changed in messages that the server may not know of yet. The [MessageStore] lays it
 * over what it fetches, so that an older answer doesn't undo what you see. Only on the session's dispatcher.
 */
interface LocalChanges {
    /** Call it before asking the server, and [Watch.end] once the answer is dealt with. */
    fun watch(): Watch

    interface Watch {
        /**
         * [rows] as you left them: with what waited for the server when the watch began, or has
         * since. What the server got to know meanwhile counts too, as the answer may be older.
         */
        fun over(rows: List<StoredMessage>): List<StoredMessage>

        fun end()
    }

    /** For a store of its own, as in tests. */
    object None : LocalChanges, Watch {
        override fun watch() = this
        override fun over(rows: List<StoredMessage>) = rows
        override fun end() = Unit
    }
}
