package dev.ondt.zulix.ui.person

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.ui.feed.ListRow

/** The card's last row: mutes [user], or unmutes them. */
@Composable
internal fun MuteRow(user: User, isMuted: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    HorizontalDivider(Modifier.padding(vertical = 4.dp))
    val label = when {
        isMuted && user.isBot -> R.string.person_unmute_bot
        isMuted -> R.string.person_unmute
        user.isBot -> R.string.person_mute_bot
        else -> R.string.person_mute
    }
    ListRow(
        if (isMuted) R.drawable.ic_symbol_visibility else R.drawable.ic_symbol_visibility_off,
        stringResource(label),
        colors.onSurfaceVariant,
        colors.onSurface,
        onClick,
    )
}

/** Asks before [name] is muted, in the web app's words (confirm_mute_user.hbs). */
@Composable
internal fun MuteUserDialog(name: String, onConfirm: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.mute_user_title)) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState())) { Text(stringResource(R.string.mute_user_text, name)) }
    },
    confirmButton = { TextButton(onConfirm) { Text(stringResource(R.string.mute)) } },
    dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
)
