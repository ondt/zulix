package dev.ondt.zulix.ui.person

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.ui.components.Hold
import dev.ondt.zulix.ui.components.onHold
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.home.menuLabel
import kotlinx.serialization.Serializable

/**
 * What has a sheet of its own. Holding it in any list opens that, with [rememberHold]: over a screen, or in a sheet as its next
 * step. After it, the list is as it was, with what's typed and picked, and with the keyboard if that was open.
 */
@Serializable
sealed interface HasSheet {
    /** [conversation] is where they were opened from, if it was a message or another place of one. */
    @Serializable
    data class Person(val userId: Int, val conversation: Conversation? = null) : HasSheet

    /** A user group, whose sheet has its people. */
    @Serializable
    data class Group(val groupId: Int, val conversation: Conversation? = null) : HasSheet

    @Serializable
    data class InChannel(val channelId: Int) : HasSheet

    /** A topic or a direct conversation. */
    @Serializable
    data class Talk(val conversation: Conversation) : HasSheet
}

fun User.sheet() = HasSheet.Person(id)

/** Shows the sheet of something. In another sheet, it's a step of that. */
typealias OwnSheets = @Composable (HasSheet, onDismiss: () -> Unit) -> Unit

val LocalOwnSheets = compositionLocalOf<OwnSheets> { { _, _ -> } }

/** What holding a row does that is [held]: it opens the sheet of that. Null for what has none. */
@Composable
internal fun rememberHold(held: HasSheet?): Hold? {
    if (held == null) return null
    val open = LocalContentEnvironment.current.onOpenHeld
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    val label = when (held) {
        is HasSheet.Person -> R.string.person_open_short
        is HasSheet.Group -> R.string.group_people
        is HasSheet.InChannel -> R.string.channel_menu
        is HasSheet.Talk -> held.conversation.menuLabel
    }
    return rememberHold(label) { open(held, keyboard.getBottom(density) > 0) }
}

/** For a row that opens the same when it's tapped. */
@Composable
internal fun rememberHold(@StringRes label: Int, onHold: () -> Unit): Hold {
    val haptics = LocalHapticFeedback.current
    val hold by rememberUpdatedState(onHold)
    val name = stringResource(label)
    return remember(name, haptics) {
        Hold(name) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            hold()
        }
    }
}

/** The same for a button or a menu's row, which only know taps. */
@Composable
internal fun Modifier.opensHeld(held: HasSheet?): Modifier {
    val hold = rememberHold(held) ?: return this
    return onHold(hasHaptics = false, onHold = hold.onHold).semantics {
        onLongClick(hold.label) {
            hold.onHold()
            true
        }
    }
}
