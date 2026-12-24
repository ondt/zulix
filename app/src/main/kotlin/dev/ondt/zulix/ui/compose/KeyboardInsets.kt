package dev.ondt.zulix.ui.compose

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.flow.collectLatest

/**
 * [WindowInsets.ime] without a flash of the keyboard's full height before it slides in. Compose passes on new insets as
 * they are, unless Android has announced an animation to them. Now and then they come before that, and the
 * first step of the animation takes them back.
 *
 * So a keyboard that's all there at once counts only after [HELD_FRAMES] frames. One that slides in is followed from its first step.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun rememberKeyboardInsets(): WindowInsets {
    val density = LocalDensity.current
    val now = WindowInsets.ime
    val target = WindowInsets.imeAnimationTarget
    val insets = remember(now, target, density) { SettledKeyboard(now, target, isOpen = now.getBottom(density) > 0) }
    LaunchedEffect(insets) {
        snapshotFlow { now.getBottom(density) > 0 }.collectLatest { isOpen ->
            if (isOpen && !insets.isOpen) repeat(HELD_FRAMES) { withFrameNanos {} }
            insets.isOpen = isOpen
        }
    }
    return insets
}

@Stable
private class SettledKeyboard(private val now: WindowInsets, private val target: WindowInsets, isOpen: Boolean) : WindowInsets {
    var isOpen by mutableStateOf(isOpen)

    override fun getLeft(density: Density, layoutDirection: LayoutDirection) = now.getLeft(density, layoutDirection)
    override fun getTop(density: Density) = now.getTop(density)
    override fun getRight(density: Density, layoutDirection: LayoutDirection) = now.getRight(density, layoutDirection)
    override fun getBottom(density: Density) = now.getBottom(density).let { if (isOpen || it < target.getBottom(density)) it else 0 }
}

private const val HELD_FRAMES = 3
