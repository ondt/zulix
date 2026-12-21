package dev.ondt.zulix.ui.feed

import android.content.ClipData
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Reaction
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.content.InlineText
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.widget.copyText
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageActionsSheet(
    message: Message,
    realm: RealmState,
    canQuote: Boolean,
    link: String,
    onReact: (Emoji) -> Unit,
    onMoreEmoji: () -> Unit,
    onQuote: () -> Unit,
    onStar: () -> Unit,
    onMarkUnread: () -> Unit,
    onOpenConversation: () -> Unit,
    onDismiss: () -> Unit,
    extraActions: Collection<ExtraMessageAction> = emptyList(),
    onExtraAction: (ExtraMessageAction) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val sheet = rememberModalBottomSheetState()
    val clipboard = LocalClipboard.current
    val text = copyText(message, realm)

    @Composable
    fun action(@StringRes text: Int, @DrawableRes icon: Int, run: suspend () -> Unit) = Row(
        Modifier.fillMaxWidth()
            .clickable {
                scope.launch {
                    run()
                    sheet.hide()
                    onDismiss()
                }
            }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(icon, tint = ZulixTheme.colors.menuIcon)
        Text(stringResource(text), style = MaterialTheme.typography.bodyLarge)
    }

    fun close(then: () -> Unit) {
        scope.launch {
            sheet.hide()
            onDismiss()
            then()
        }
    }

    AppBottomSheet(onDismiss, sheet) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), Arrangement.SpaceBetween) {
            Emoji.popular.forEach { emoji ->
                val isYours = Reaction(emoji, realm.selfUserId) in message.reactions
                EmojiButton(emoji, realm, isYours, onClick = {
                    onReact(emoji)
                    close {}
                })
            }
            AppIconButton(
                R.drawable.ic_smile,
                stringResource(R.string.emoji_more),
                onClick = { close(onMoreEmoji) },
                tint = ZulixTheme.colors.menuIcon,
            )
        }
        InlineText(
            listOf(Inline.Text("${message.senderName}: ")) + message.content.preview,
            Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp),
            LocalTextStyle.current.copy(color = ZulixTheme.colors.textMuted),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        HorizontalDivider(color = ZulixTheme.colors.divider)
        if (canQuote) {
            action(R.string.action_quote, R.drawable.ic_quote_message) { onQuote() }
        } else {
            action(R.string.action_open_conversation, R.drawable.ic_reply) { onOpenConversation() }
        }
        if (message.isStarred) {
            action(R.string.action_unstar, R.drawable.ic_star_filled) { onStar() }
        } else {
            action(R.string.action_star, R.drawable.ic_star) { onStar() }
        }
        action(R.string.action_mark_unread, R.drawable.ic_mark_as_unread) { onMarkUnread() }
        action(R.string.action_copy, R.drawable.ic_copy) {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, text)))
        }
        action(R.string.action_copy_link, R.drawable.ic_link_alt) {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, link)))
        }
        extraActions.forEach { action(it.label, it.icon) { onExtraAction(it) } }
    }
}
