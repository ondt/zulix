package dev.ondt.zulix.ui.components

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R

// The small icons beside the text of a row that say what's special about it, the same in every list.

/** 18 dp, and larger with large text, but not as much. */
val markSize: Dp @Composable get() = (18.dp * LocalDensity.current.fontScale).coerceIn(18.dp, 28.dp)

/** Such as that it's muted, followed or resolved. */
@Composable
fun Mark(@DrawableRes icon: Int, @StringRes description: Int, modifier: Modifier = Modifier) =
    AppIcon(icon, modifier, markSize, MaterialTheme.colorScheme.onSurfaceVariant, stringResource(description))

/** The @ of a row whose unread messages mention you. It's as quiet as a [Mark] if [onlyMuted] conversations have them. */
@Composable
fun MentionMark(modifier: Modifier = Modifier, onlyMuted: Boolean = false) = AppIcon(
    R.drawable.ic_symbol_alternate_email,
    modifier,
    markSize,
    if (onlyMuted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
    stringResource(R.string.mentioned),
)
