package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * The shadow of what floats over messages and lists. Material's toolbars have none, but they're for screens of another
 * color, and messages have nearly the same. It's the floating button's own, so all that floats is on one level.
 */
val FloatingElevation = 6.dp

/** Above and below what's in a [FloatingNote]. */
val FloatingPadding = 8.dp

/** A few words over a list, such as where you are in it. */
@Composable
fun FloatingNote(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) = Surface(
    modifier,
    shape = MaterialTheme.shapes.extraLarge,
    color = MaterialTheme.colorScheme.surfaceContainerHighest,
    contentColor = MaterialTheme.colorScheme.onSurface,
    shadowElevation = FloatingElevation,
) {
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = FloatingPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

val FloatingButtonSize = 56.dp

/** The floating button with its margins, which nothing else at the bottom of the screen may cover. */
val BesideButton = FloatingButtonSize + 32.dp
