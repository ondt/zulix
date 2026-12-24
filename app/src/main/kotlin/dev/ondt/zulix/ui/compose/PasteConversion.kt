package dev.ondt.zulix.ui.compose

import dev.ondt.zulix.core.compose.Writing
import dev.ondt.zulix.core.compose.pasted
import dev.ondt.zulix.core.session.RealmState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds

/** [pasted] away from the main thread, as a long page takes a while. */
internal class PasteConversion(realm: RealmState, text: String, html: String?, into: Writing, realmUrl: String) {
    /** What to write instead of the text, or null for the text itself. */
    private class Result(val written: String?)

    private val conversion = background.async {
        // A page can be nested deeper than there's room for.
        Result(
            try {
                realm.pasted(text, html, into, realmUrl)
            } catch (_: StackOverflowError) {
                null
            },
        )
    }

    /** Runs [onDone] with it if it's there within a moment, which it nearly always is, and returns whether it was. */
    fun ifQuick(onDone: (String?) -> Unit): Boolean {
        val result = runBlocking { withTimeoutOrNull(MOMENT) { conversion.await() } } ?: return false
        onDone(result.written)
        return true
    }

    suspend fun await(): String? = conversion.await().written

    private companion object {
        /** Shorter than one notices, as the screen waits for it. */
        val MOMENT = 80.milliseconds

        val background = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}
