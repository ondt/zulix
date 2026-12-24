package dev.ondt.zulix.ui.components

import android.os.Bundle
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.lifecycle.SavedStateHandle
import dagger.hilt.android.lifecycle.ActivityRetainedSavedState
import dagger.hilt.android.scopes.ActivityRetainedScoped
import dev.ondt.zulix.data.Account
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject

/**
 * What's typed in the forms of sheets, so that closing one never loses it, nor does Android stopping the app. It's there when
 * the same form is opened again, until it's used or cancelled. A form says by its key what it's about, such as the message.
 *
 * What's typed stays in the app: never put it in a log.
 */
@ActivityRetainedScoped
class UnfinishedForms @Inject constructor(@ActivityRetainedSavedState saved: SavedStateHandle) {
    /** What was [typed] in a form that started with [origin]. */
    @Serializable
    private class Kept(val key: String, val origin: List<String>, val typed: List<String>) {
        val size get() = typed.sumOf { it.length }
    }

    /** The one left last is the last. */
    private val left = ArrayDeque<Kept>()
    private val open = ArrayList<Unfinished>()

    init {
        saved.get<Bundle>(SAVED)?.getString(SAVED)?.let { left += Json.decodeFromString<List<Kept>>(it) }
        saved.setSavedStateProvider(SAVED) { Bundle().apply { putString(SAVED, save()) } }
    }

    private fun kept(form: Unfinished) = form.typed()?.let { Kept(form.key, form.origin, it) }

    private fun save(): String {
        var room = MOST_SAVED
        val latest = (left + open.mapNotNull(::kept)).asReversed().takeWhile {
            room -= it.size
            room >= 0
        }
        return Json.encodeToString(latest.asReversed())
    }

    /** Those of [account]. Another one's are let go. */
    fun of(account: Account): OfAccount {
        val prefix = "${account.realmUrl} ${account.userId} "
        left.removeAll { !it.key.startsWith(prefix) }
        return OfAccount(prefix)
    }

    inner class OfAccount internal constructor(private val prefix: String) {
        /**
         * A form opens. What was typed into it before is in [Unfinished.before], but only if it started with the same [origin]
         * then: for something that has changed since, it would be out of place. [typed] gives what there is to keep, or null.
         */
        fun open(key: String, origin: List<String> = emptyList(), typed: () -> List<String>?) = Unfinished(prefix + key, origin, typed)
    }

    inner class Unfinished internal constructor(
        internal val key: String,
        internal val origin: List<String>,
        internal val typed: () -> List<String>?,
    ) {
        val before: List<String>? = left.find { it.key == key }?.takeIf { it.origin == origin }?.typed

        init {
            left.removeAll { it.key == key }
            open += this
        }

        /** The sheet closes, and what's typed waits for the next time. Nothing more happens if it's [done] already. */
        fun leave() {
            if (!open.remove(this)) return
            left.removeAll { it.key == key }
            kept(this)?.let(left::addLast)
            while (left.size > MOST) left.removeFirst()
        }

        /** It was used or cancelled, maybe after its sheet had closed. */
        fun done() {
            if (!open.remove(this)) left.removeAll { it.key == key }
        }
    }

    private companion object {
        const val SAVED = "unfinished forms"
        const val MOST = 20

        /** In characters. Android takes about a megabyte for all of what an app saves. */
        const val MOST_SAVED = 60_000
    }
}

/** Puts back what was typed in it before. */
internal fun TextFieldState.putBack(text: String) {
    setTextAndPlaceCursorAtEnd(text)
    undoState.clearHistory()
}
