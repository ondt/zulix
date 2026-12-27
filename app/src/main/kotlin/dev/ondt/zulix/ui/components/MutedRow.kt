package dev.ondt.zulix.ui.components

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import dev.ondt.zulix.ui.theme.ZulixTheme

// What's muted looks the same in every list: gray all over, on the page's own color, with pictures that have lost theirs.
// A row says once whether it's muted, with [MutedRow]. The parts it's made of (icons, marks, counters, pictures, emoji)
// follow, and it takes the colors of its texts from here.

/** Not static, so that muting composes only what reads it again. */
private val LocalIsMuted = compositionLocalOf { false }

/** Whether this is part of a muted row. */
val isInMutedRow: Boolean @Composable get() = LocalIsMuted.current

/** Around all of a row that may be muted, always, so that it stays the same row when that changes. */
@Composable
fun MutedRow(isMuted: Boolean, content: @Composable () -> Unit) = CompositionLocalProvider(
    LocalIsMuted provides isMuted,
    LocalContentColor provides if (isMuted) ZulixTheme.colors.muted.name else LocalContentColor.current,
    content = content,
)

/** Behind a row. One that's muted never stands out, whatever is unread in it. */
@Composable
fun rowContainer(isUnread: Boolean = false): Color = when {
    isInMutedRow -> ZulixTheme.colors.muted.row
    isUnread -> ZulixTheme.colors.unreadCard
    else -> MaterialTheme.colorScheme.surfaceContainer
}

/** What a row is called. */
val rowNameColor: Color
    @Composable get() = if (isInMutedRow) ZulixTheme.colors.muted.name else MaterialTheme.colorScheme.onSurface

/** Whether it's in the title of a row marked with the accent color, on which the usual gray is hard to read. */
internal val LocalIsInMarkedRow = compositionLocalOf { false }

/** The rest of a row's text. */
val rowDetailsColor: Color
    @Composable get() = when {
        LocalIsInMarkedRow.current -> MaterialTheme.colorScheme.onPrimaryContainer
        isInMutedRow -> ZulixTheme.colors.muted.name
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

/** The icons beside it. */
val rowIconColor: Color
    @Composable get() = when {
        LocalIsInMarkedRow.current -> MaterialTheme.colorScheme.onPrimaryContainer
        isInMutedRow -> ZulixTheme.colors.muted.icon
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
