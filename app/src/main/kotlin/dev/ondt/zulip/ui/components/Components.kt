package dev.ondt.zulip.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.ondt.zulip.R
import dev.ondt.zulip.core.api.ZulipException
import dev.ondt.zulip.core.model.Channel
import dev.ondt.zulip.ui.theme.BadgeColors
import dev.ondt.zulip.ui.theme.ZulipTheme
import java.io.IOException

@Composable
fun AppIcon(
    @DrawableRes id: Int, modifier: Modifier = Modifier, size: Dp = 20.dp,
    tint: Color = LocalContentColor.current, contentDescription: String? = null,
) = Icon(painterResource(id), contentDescription, modifier.size(size), tint)

@Composable
fun AppIconButton(
    @DrawableRes id: Int, contentDescription: String, onClick: () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true, tint: Color = LocalContentColor.current,
) = IconButton(onClick, modifier, enabled) {
    AppIcon(id, contentDescription = contentDescription, tint = if (enabled) tint else tint.copy(alpha = 0.38f))
}

/** Rounded square, as in the web app. */
@Composable
fun Avatar(url: String?, size: Dp, modifier: Modifier = Modifier) = AsyncImage(
    model = url,
    contentDescription = null,
    contentScale = ContentScale.Crop,
    modifier = modifier
        .size(size)
        .clip(RoundedCornerShape(size / 8))
        .background(ZulipTheme.colors.code))

/**
 * The number on a conversation, in the web app's grey. Quiet badges are for muted
 * ones. In the Inbox, a [channel]'s counts are filled with its color, like its icon.
 */
@Composable
fun UnreadBadge(count: Int, modifier: Modifier = Modifier, isQuiet: Boolean = false) {
    if (count == 0) return
    val colors = ZulipTheme.colors
    val description = pluralStringResource(R.plurals.unread_count, count, count)
    Box(
        modifier
            .clip(RoundedCornerShape(5.dp))
            .background(if (isQuiet) Color.Transparent else colors.countBadge)
            .defaultMinSize(minWidth = 22.dp)
            .padding(horizontal = 6.dp, vertical = 1.dp)
            .clearAndSetSemantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (count > 999) "999+" else "$count",
            style = MaterialTheme.typography.labelMedium,
            color = if (isQuiet) colors.quietBadgeText else colors.countBadgeText)
    }
}

/**
 * The Inbox's count: a little taller than wide, filled in the channel's color (see
 * [dev.ondt.zulip.ui.theme.ZulipColors.inboxBadge]). One digit makes it 17dp wide, 19dp high.
 */
@Composable
fun InboxCount(count: Int, badge: BadgeColors, modifier: Modifier = Modifier) {
    if (count == 0) return
    val description = pluralStringResource(R.plurals.unread_count, count, count)
    Box(
        modifier
            .clip(RoundedCornerShape(4.dp))
            .background(badge.fill)
            .defaultMinSize(minWidth = 17.dp, minHeight = 19.dp)
            .padding(horizontal = 5.dp)
            .clearAndSetSemantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(if (count > 999) "999+" else "$count", color = badge.text,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 14.sp, lineHeight = 16.sp))
    }
}

/** Hash, lock or globe in the channel's color. */
@Composable
fun ChannelIcon(channel: Channel?, modifier: Modifier = Modifier, size: Dp = 18.dp) {
    val colors = ZulipTheme.colors
    AppIcon(
        id = when {
            channel?.isWebPublic == true -> R.drawable.ic_globe
            channel?.isPrivate == true -> R.drawable.ic_lock
            else -> R.drawable.ic_hashtag
        },
        modifier = modifier,
        size = size,
        tint = if (channel == null) colors.textMuted else colors.channelIcon(channel.color))
}

@Composable
fun EmptyState(
    @DrawableRes icon: Int, title: String, modifier: Modifier = Modifier,
    text: String? = null, action: String? = null, onAction: () -> Unit = {},
) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        AppIcon(icon, size = 40.dp, tint = ZulipTheme.colors.icon)
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (text != null) {
            Text(text, color = ZulipTheme.colors.textMuted, textAlign = TextAlign.Center)
        }
        if (action != null) Button(onAction, Modifier.padding(top = 8.dp)) { Text(action) }
    }
}

/** An error in words a person can act on. */
@Composable
fun errorMessage(error: Throwable): String = when (error) {
    is ZulipException -> error.message
    is IOException -> stringResource(R.string.error_offline)
    else -> stringResource(R.string.error_unexpected, error.message ?: error.javaClass.simpleName)
}
