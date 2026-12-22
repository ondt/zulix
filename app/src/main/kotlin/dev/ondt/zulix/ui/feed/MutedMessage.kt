package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.content.LocalMessageChanges
import dev.ondt.zulix.ui.content.LocalMessageInFeed
import dev.ondt.zulix.ui.theme.ZulixTheme

/** Whether a message shows neither who sent it nor what's in it, as you muted them and didn't reveal it. */
@Composable
internal fun FeedItem.Posted.isHidden(): Boolean = isFromMuted && LocalMessageChanges.current?.isRevealed == false

/** In place of the picture of someone you muted, as in the lists of people. */
@Composable
internal fun MutedAvatar(size: Dp, modifier: Modifier = Modifier) = Box(modifier.size(size), Alignment.Center) {
    AppIcon(R.drawable.ic_user, size = size * 0.6f, tint = ZulixTheme.colors.text.copy(alpha = 0.7f))
}

/** What a hidden message says instead, with a button to reveal it (message_hidden_dialog.hbs). */
@Composable
internal fun HiddenMessage(modifier: Modifier = Modifier) =
    FlowRow(modifier, Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.muted_message), color = ZulixTheme.colors.textMuted, fontStyle = FontStyle.Italic)
        RevealButton(R.string.muted_reveal, R.string.muted_reveal_label, reveals = true)
    }

/** Below a message you revealed, to hide it again. */
@Composable
internal fun HideAgainButton() =
    RevealButton(R.string.muted_hide, R.string.muted_hide_label, reveals = false, Modifier.offset(x = -ButtonPadding))

private val ButtonPadding = 12.dp

@Composable
private fun RevealButton(text: Int, label: Int, reveals: Boolean, modifier: Modifier = Modifier) {
    val changes = LocalMessageChanges.current ?: return
    val inFeed = LocalMessageInFeed.current
    val description = stringResource(label)
    TextButton(
        {
            inFeed?.keepInView()
            changes.isRevealed = reveals
        },
        modifier.semantics { contentDescription = description },
        contentPadding = PaddingValues(horizontal = ButtonPadding, vertical = 8.dp),
        // The message's own text style has a color.
    ) { Text(stringResource(text), color = MaterialTheme.colorScheme.primary) }
}
