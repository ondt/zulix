package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.tapArea
import dev.ondt.zulix.ui.content.LocalMessageChanges
import dev.ondt.zulix.ui.content.LocalMessageInFeed
import dev.ondt.zulix.ui.content.em
import dev.ondt.zulix.ui.content.leavesLongPress

/** Whether a message shows neither who sent it nor what's in it, as you muted them and didn't reveal it. */
@Composable
internal fun FeedItem.Posted.isHidden(): Boolean = isFromMuted && LocalMessageChanges.current?.isRevealed == false

/** In place of the picture of someone you muted, as in the lists of people. */
@Composable
internal fun MutedAvatar(size: Dp, modifier: Modifier = Modifier) = Box(modifier.size(size), Alignment.Center) {
    AppIcon(R.drawable.ic_user, size = size * 0.6f, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
}

/** In place of the picture of someone you muted, beside a message: the web app's gray picture (muted-sender.png), at half opacity. */
@Composable
internal fun MutedSenderPicture(size: Dp, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.onSurface
    Box(modifier.size(size).background(color.copy(alpha = 0.2f), RoundedCornerShape(4.dp)), Alignment.Center) {
        AppIcon(R.drawable.ic_symbol_person, size = size * 0.75f, tint = color.copy(alpha = 0.5f))
    }
}

/**
 * What a hidden message has instead of its content: a button to reveal it (message_hidden_dialog.hbs). As narrow as a
 * phone, the web app leaves out the notice that it's from someone you muted, as the name says so already.
 */
@Composable
internal fun HiddenMessage(modifier: Modifier = Modifier) = RevealButton(
    R.string.muted_reveal,
    R.string.muted_reveal_label,
    R.drawable.ic_symbol_visibility,
    reveals = true,
    modifier.padding(start = 1.5.dp, top = 1.5.dp),
)

/** Below a message you revealed, to hide it again (revealed_message_hide_button.hbs). */
@Composable
internal fun HideAgainButton() =
    RevealButton(R.string.muted_hide, R.string.muted_hide_label, R.drawable.ic_symbol_visibility_off, reveals = false)

/** The web app's .action-button: 28px tall with its 1.25em line, 10px at the sides and 6px between the icon and the text. */
@Composable
private fun RevealButton(text: Int, label: Int, icon: Int, reveals: Boolean, modifier: Modifier = Modifier) {
    val changes = LocalMessageChanges.current ?: return
    val inFeed = LocalMessageInFeed.current
    val description = stringResource(label)
    val color = MaterialTheme.colorScheme.primary
    val presses = remember { MutableInteractionSource() }
    val reveal = {
        inFeed?.keepInView()
        changes.isRevealed = reveals
    }
    Row(
        modifier
            .clip(RoundedCornerShape(4.dp))
            .tapArea(reveal, presses)
            .leavesLongPress()
            .clickable(role = Role.Button, interactionSource = presses, onClick = reveal)
            .semantics { contentDescription = description }
            .padding(horizontal = 10.dp, vertical = 2.75.dp),
        Arrangement.spacedBy(6.dp),
        Alignment.CenterVertically,
    ) {
        AppIcon(icon, size = em(), tint = color)
        // The message's own text style has a color.
        Text(stringResource(text), color = color, fontWeight = FontWeight.Medium)
    }
}
