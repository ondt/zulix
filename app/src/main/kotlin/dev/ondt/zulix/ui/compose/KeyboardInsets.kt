package dev.ondt.zulix.ui.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import dev.ondt.zulix.ui.components.SteadyMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * [WindowInsets.ime] without a flash of the keyboard's full height before it slides in. Compose passes on new insets as
 * they are, unless Android has announced an animation to them. Now and then they come before that, and the
 * first step of the animation takes them back.
 *
 * So a keyboard that's all there at once counts only after [HELD_FRAMES] frames. One that slides in is followed from its first step.
 *
 * When a sheet or menu takes the focus, Android moves the keyboard down for that window, and tells this one at once that it has gone.
 * Then the height glides down here too. A keyboard that opens for the window of a sheet doesn't count: nothing has to make room for it
 * below that.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun rememberKeyboardInsets(): KeyboardInsets {
    val density = LocalDensity.current
    val now = WindowInsets.ime
    val target = WindowInsets.imeAnimationTarget
    val window = LocalWindowInfo.current
    val insets = remember(now, target, density) { KeyboardInsets(now, target, isOpen = now.getBottom(density) > 0) }
    val motion = SteadyMotion.defaultSpatialSpec<Float>()
    LaunchedEffect(insets) { insets.glide(density, motion) }
    LaunchedEffect(insets, window) {
        snapshotFlow { Triple(window.isWindowFocused, now.getBottom(density) > 0, target.getBottom(density) > 0) }
            .collect { (isFocused, isOpen, isOpening) ->
                if (!isFocused && !isOpen) insets.isOthers = true
                if (isFocused && (!isOpen || isOpening)) insets.isOthers = false
            }
    }
    LaunchedEffect(insets) {
        snapshotFlow { now.getBottom(density) > 0 }.collectLatest { isOpen ->
            if (isOpen && !insets.isOpen) repeat(HELD_FRAMES) { withFrameNanos {} }
            insets.isOpen = isOpen
        }
    }
    return insets
}

@Stable
internal class KeyboardInsets(private val now: WindowInsets, private val target: WindowInsets, isOpen: Boolean) : WindowInsets {
    var isOpen by mutableStateOf(isOpen)

    /** The next keyboard is the one of a window above, or this one is. */
    var isOthers by mutableStateOf(false)

    /** Where the height is going, as [WindowInsets.imeAnimationTarget]. */
    val goal = object : WindowInsets by target {
        override fun getBottom(density: Density) = if (isOthers) 0 else target.getBottom(density)
    }

    /** The keyboard's last height, until it's known how it went. */
    private var last by mutableIntStateOf(0)

    /** Comes down after a keyboard that went at once. */
    private val left = Animatable(0f)

    suspend fun glide(density: Density, motion: AnimationSpec<Float>) = coroutineScope {
        var gliding: Job? = null
        snapshotFlow { if (isOthers) 0 else now.getBottom(density) }.collect { height ->
            if (height > 0) {
                last = height
            } else if (last > 0) {
                gliding?.cancel()
                gliding = launch {
                    left.snapTo(last.toFloat())
                    last = 0
                    left.animateTo(0f, motion)
                }
            }
        }
    }

    override fun getLeft(density: Density, layoutDirection: LayoutDirection) = now.getLeft(density, layoutDirection)
    override fun getTop(density: Density) = now.getTop(density)
    override fun getRight(density: Density, layoutDirection: LayoutDirection) = now.getRight(density, layoutDirection)
    override fun getBottom(density: Density): Int {
        val height = if (isOthers) 0 else now.getBottom(density)
        val open = when {
            height == 0 -> last
            isOpen || height < target.getBottom(density) -> height
            else -> 0
        }
        return maxOf(open, left.value.roundToInt())
    }
}

private const val HELD_FRAMES = 3
