package dev.ondt.zulix.ui.compose

import dev.ondt.zulix.core.compose.Writing
import dev.ondt.zulix.core.compose.pasted
import dev.ondt.zulix.core.content.Linkifier
import dev.ondt.zulix.core.session.RealmState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * [pasted] away from the main thread, and only for so long. The organization's linkifiers are regular expressions that
 * the server runs with RE2. Android's engine can take forever for some of them, and can't be interrupted.
 */
internal class PasteConversion(
    private val realm: RealmState,
    private val text: String,
    private val html: String?,
    private val into: Writing,
    private val realmUrl: String,
) {
    /** What to write instead of the text, or null for the text itself. */
    private class Result(val written: String?)

    private fun convert(realm: RealmState): Deferred<Result> = threads.async {
        // A page can be nested deeper than there's room for.
        Result(
            try {
                realm.pasted(text, html, into, realmUrl)
            } catch (_: StackOverflowError) {
                null
            },
        )
    }

    private val withoutLinkifiers = realm.copy(linkifiers = emptyList())
    private val conversion = convert(if (realm.linkifiers == tooSlow) withoutLinkifiers else realm)

    /** Runs [onDone] with it if it's there within a moment, which it nearly always is, and returns whether it was. */
    fun ifQuick(onDone: (String?) -> Unit): Boolean {
        val result = runBlocking { withTimeoutOrNull(MOMENT) { conversion.await() } } ?: return false
        onDone(result.written)
        return true
    }

    suspend fun await(): String? {
        withTimeoutOrNull(LONGEST) { conversion.await() }?.let { return it.written }
        // The thread stays busy with it, so once has to be enough.
        tooSlow = realm.linkifiers
        return withTimeoutOrNull(LONGEST) { convert(withoutLinkifiers).await() }?.written
    }

    private companion object {
        /** Shorter than one notices, as the screen waits for it. */
        val MOMENT = 80.milliseconds
        val LONGEST = 2.seconds

        /** It has many threads, so one that never comes back does no harm. */
        val threads = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @Volatile var tooSlow: List<Linkifier>? = null
    }
}
