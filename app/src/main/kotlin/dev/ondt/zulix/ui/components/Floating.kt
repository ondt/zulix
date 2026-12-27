package dev.ondt.zulix.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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

/**
 * A floating button grows from its middle where it [isShown], and shrinks away where not, as Material has it. While [isAtOnce],
 * as nobody sees it, it's simply there.
 */
@Composable
fun FloatingButtonVisibility(isShown: Boolean, modifier: Modifier = Modifier, isAtOnce: Boolean = false, button: @Composable () -> Unit) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        isShown,
        modifier,
        enter = if (isAtOnce) EnterTransition.None else scaleIn(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
        exit = if (isAtOnce) ExitTransition.None else scaleOut(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
    ) { button() }
}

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
