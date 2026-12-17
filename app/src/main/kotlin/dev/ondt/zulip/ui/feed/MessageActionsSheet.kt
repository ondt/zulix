package dev.ondt.zulip.ui.feed

import android.content.ClipData
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ondt.zulip.R
import dev.ondt.zulip.core.model.Emoji
import dev.ondt.zulip.core.model.Message
import dev.ondt.zulip.core.model.Reaction
import dev.ondt.zulip.core.session.RealmState
import dev.ondt.zulip.ui.components.AppIcon
import dev.ondt.zulip.ui.components.AppIconButton
import dev.ondt.zulip.ui.theme.ZulipTheme
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageActionsSheet(
    message: Message, realm: RealmState, canQuote: Boolean, link: String, onReact: (Emoji) -> Unit, onMoreEmoji: () -> Unit,
    onQuote: () -> Unit, onStar: () -> Unit, onMarkUnread: () -> Unit, onOpenConversation: () -> Unit, onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val sheet = rememberModalBottomSheetState()
    val clipboard = LocalClipboard.current

    @Composable
    fun action(@StringRes text: Int, @DrawableRes icon: Int, run: suspend () -> Unit) = Row(
        Modifier.fillMaxWidth()
            .clickable { scope.launch { run(); sheet.hide(); onDismiss() } }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(icon, tint = ZulipTheme.colors.icon)
        Text(stringResource(text), style = MaterialTheme.typography.bodyLarge)
    }

    fun close(then: () -> Unit) { scope.launch { sheet.hide(); onDismiss(); then() } }

    ModalBottomSheet(onDismiss, sheetState = sheet, containerColor = ZulipTheme.colors.navigation) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), Arrangement.SpaceBetween) {
            Emoji.popular.forEach { emoji ->
                val isYours = Reaction(emoji, realm.selfUserId) in message.reactions
                EmojiButton(emoji, realm, onClick = { onReact(emoji); close {} },
                    Modifier.background(if (isYours) ZulipTheme.colors.quietBadge else Color.Transparent, CircleShape)
                        .semantics { selected = isYours })
            }
            AppIconButton(R.drawable.ic_smile, stringResource(R.string.emoji_more), onClick = { close(onMoreEmoji) })
        }
        Text("${message.senderName}: ${message.content.plainText.replace('\n', ' ')}",
            Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp), color = ZulipTheme.colors.textMuted,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        HorizontalDivider(color = ZulipTheme.colors.divider)
        if (canQuote) action(R.string.action_quote, R.drawable.ic_quote_message) { onQuote() }
        else action(R.string.action_open_conversation, R.drawable.ic_reply) { onOpenConversation() }
        if (message.isStarred) action(R.string.action_unstar, R.drawable.ic_star_filled) { onStar() }
        else action(R.string.action_star, R.drawable.ic_star) { onStar() }
        action(R.string.action_mark_unread, R.drawable.ic_mark_as_unread) { onMarkUnread() }
        action(R.string.action_copy, R.drawable.ic_copy) {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, message.content.plainText)))
        }
        action(R.string.action_copy_link, R.drawable.ic_link_alt) {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, link)))
        }
    }
}
