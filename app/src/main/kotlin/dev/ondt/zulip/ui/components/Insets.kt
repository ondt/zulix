package dev.ondt.zulip.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection

/** Leaves the bottom to the caller, who has to fill it or the navigation buttons will cover something. */
@Composable
fun PaddingValues.withoutBottom(): PaddingValues {
    val direction = LocalLayoutDirection.current
    return PaddingValues(calculateStartPadding(direction), calculateTopPadding(), calculateEndPadding(direction))
}

/**
 * For lists that scroll behind the thin gesture bar. They stop above navigation
 * buttons, where text showing through would be a mess. Whatever is at the bottom
 * has to add [bottomBehind], or the bar will cover it.
 */
@Composable
fun PaddingValues.behindGestureBar(): PaddingValues {
    val hasButtons = WindowInsets.tappableElement.getBottom(LocalDensity.current) > 0
    return if (hasButtons) this else withoutBottom()
}

/** The part of the bottom padding that [used] leaves out. */
fun PaddingValues.bottomBehind(used: PaddingValues) = calculateBottomPadding() - used.calculateBottomPadding()
