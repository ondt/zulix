package dev.ondt.zulix.ui.content

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * What you changed on the screen in a message of a feed: spoilers you opened, and code, tables and
 * formulas you scrolled. Its row keeps them, and its menu, which draws the message a second time,
 * shows the same ones.
 */
@Stable
class MessageChanges {
    private class Kept(val part: Any, val state: Any)

    private val kept = mutableStateListOf<Kept>()

    /** Keeps [state] of [part] of the message, also after its row is gone: the menu may still show it. */
    internal fun keep(part: Any, state: Any) {
        kept.removeAll { it.part === part }
        kept += Kept(part, state)
    }

    /** The one kept for this very [part], or else for an equal one: hiding link previews copies some. */
    internal fun find(part: Any): Any? = (kept.find { it.part === part } ?: kept.findLast { it.part == part })?.state
}

/** Of the message being drawn, where it's the row of a feed, or null. */
val LocalMessageChanges = staticCompositionLocalOf<MessageChanges?> { null }

/** Of the row that the message being drawn is a copy of, or null where it isn't one. */
val LocalChangesOfRow = staticCompositionLocalOf<MessageChanges?> { null }

/** [own], or in a copy of a row, what the row has for the same [part] of the message. */
@Composable
internal inline fun <reified T : Any> asInRow(part: Any, own: T): T {
    KeepInRow(part, own)
    val row = LocalChangesOfRow.current ?: return own
    return row.find(part) as? T ?: own
}

@Composable
internal fun KeepInRow(part: Any, state: Any) {
    val changes = LocalMessageChanges.current ?: return
    DisposableEffect(changes, part, state) {
        changes.keep(part, state)
        onDispose {}
    }
}

/** For a [part] of a message that scrolls sideways. */
@Composable
internal fun rememberPartScroll(part: Any): ScrollState = asInRow(part, rememberScrollState())

/** For one row of a feed. */
@Composable
fun rememberMessageChanges(): MessageChanges = remember { MessageChanges() }
