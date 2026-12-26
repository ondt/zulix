package dev.ondt.zulix.ui.feed

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import dev.ondt.zulix.ui.LocalPlace
import dev.ondt.zulix.ui.components.BackBeforeKeyboard
import dev.ondt.zulix.ui.components.backBeforeKeyboard

/**
 * Back closes the [box] of a feed of several conversations, as its cross does. An empty one goes together with the keyboard. With
 * something written, the keyboard goes first, as Android does it, so that the feed can be read meanwhile.
 *
 * What's open in the box closes before it: its own handlers come later, so they're asked first.
 */
@Composable
internal fun ClosedByBack(writing: FeedWriting?, box: @Composable () -> Unit) {
    if (writing == null) return box()
    // A feed under another screen, or in another tab, stays composed.
    val isShown = LocalPlace.current?.isShown != false
    val isEmpty by remember(writing) {
        derivedStateOf { writing.canClose && !writing.box.state.isInUse && writing.text.field.text.isBlank() }
    }
    BackHandler(isShown && writing.canClose, writing::close)
    if (isShown && isEmpty) BackBeforeKeyboard(writing::close)
    Box(Modifier.backBeforeKeyboard(writing::close) { isEmpty }, propagateMinConstraints = true) { box() }
}
