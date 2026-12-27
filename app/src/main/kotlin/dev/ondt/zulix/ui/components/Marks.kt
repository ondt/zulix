package dev.ondt.zulix.ui.components

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.theme.ZulixTheme

// The small icons beside the text of a row that say what's special about it, the same in every list.

/** 18 dp, and larger with large text, but not as much. */
val markSize: Dp @Composable get() = (18.dp * LocalDensity.current.fontScale).coerceIn(18.dp, 28.dp)

/** Such as that it's muted, followed or resolved. */
@Composable
fun Mark(@DrawableRes icon: Int, @StringRes description: Int, modifier: Modifier = Modifier, size: Dp = markSize) =
    AppIcon(icon, modifier, size, rowIconColor, stringResource(description))

/** The robot behind a bot's name, which should leave it its room. */
@Composable
fun BotMark(tint: Color = if (LocalIsInMarkedRow.current) rowIconColor else ZulixTheme.colors.botIcon) =
    AppIcon(R.drawable.ic_bot, Modifier.padding(start = 6.dp), markSize, tint, stringResource(R.string.bot))

/**
 * The @ of a row whose unread messages mention you, right before their [count]. It belongs to the count, not to the
 * [Mark]s: both are pale if it only counts what [isMuted], whatever the row is. TalkBack also says it if [onlyMuted]
 * conversations mention you.
 */
@Composable
fun MentionAndCount(
    hasMention: Boolean,
    modifier: Modifier = Modifier,
    isMuted: Boolean = isInMutedRow,
    onlyMuted: Boolean = isInMutedRow,
    count: @Composable (isMuted: Boolean) -> Unit,
) = Row(modifier, Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
    if (hasMention) {
        // A muted row says so itself.
        val description = if (onlyMuted && !isInMutedRow) R.string.mentioned_in_muted else R.string.mentioned
        AppIcon(
            R.drawable.ic_symbol_alternate_email,
            size = markSize,
            tint = ZulixTheme.colors.counter(isMuted).mention,
            contentDescription = stringResource(description),
        )
    }
    count(isMuted)
}

/** Of the time in a row, which goes with the unread counter's color. */
@Composable
fun timeColor(isUnread: Boolean): Color = when {
    isInMutedRow || isUnread -> ZulixTheme.colors.counter(isInMutedRow).time
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** That there's a mention or direct message in an organization that isn't open, which [description] says. */
@Composable
fun NewsDot(@StringRes description: Int) {
    val spoken = stringResource(description)
    Badge(Modifier.semantics { contentDescription = spoken }, containerColor = ZulixTheme.colors.newsDot)
}
