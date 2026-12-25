package dev.ondt.zulix.ui.person

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.ui.components.PlainRow
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.SheetDivider

/** The card's last row: mutes [user], or unmutes them. */
@Composable
internal fun MuteRow(user: User, isMuted: Boolean, onClick: () -> Unit) {
    SheetDivider()
    val label = when {
        isMuted && user.isBot -> R.string.person_unmute_bot
        isMuted -> R.string.person_unmute
        user.isBot -> R.string.person_mute_bot
        else -> R.string.person_mute
    }
    PlainRow(
        stringResource(label),
        onClick,
        icon = if (isMuted) R.drawable.ic_symbol_visibility else R.drawable.ic_symbol_visibility_off,
    )
}

/** Asks before [name] is muted, saying what the web app does (confirm_mute_user.hbs). */
@Composable
internal fun MuteUserDialog(name: String, onConfirm: () -> Unit, onDismiss: () -> Unit) = QuestionDialog(
    Question.MUTE_PERSON,
    stringResource(R.string.mute_user_title, name),
    stringResource(R.string.mute),
    onConfirm,
    onDismiss,
) { Text(stringResource(R.string.mute_user_text)) }
