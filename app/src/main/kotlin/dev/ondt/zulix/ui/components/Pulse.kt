package dev.ondt.zulix.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import dev.ondt.zulix.ui.AnimationSpeed
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

/** Tints what a link or the like led to once, for a moment, so that one sees where to look. [PulseTint] draws it. */
@Stable
internal class Pulse {
    private val tint = Animatable(0f)

    /** How much of the tint shows. Only drawing reads it. */
    val strength: () -> Float = { tint.value }

    /**
     * It isn't shorter where Android's animations are faster than usual, and with animations turned off the tint is there
     * without fading.
     */
    suspend fun run() {
        val scale = currentCoroutineContext()[MotionDurationScale]
        if (scale?.scaleFactor == 0f) {
            tint.snapTo(1f)
            delay(STILL)
            tint.snapTo(0f)
        } else {
            withContext((scale as? AnimationSpeed)?.neverFaster ?: currentCoroutineContext()) {
                tint.animateTo(1f, tween(RISE_MILLIS, easing = LinearOutSlowInEasing))
                tint.animateTo(0f, tween(FALL_MILLIS, delayMillis = HOLD_MILLIS))
            }
        }
    }
}

private const val RISE_MILLIS = 200
private const val HOLD_MILLIS = 150
private const val FALL_MILLIS = 650
private val STILL = 1000.milliseconds

/**
 * The tint of a [Pulse] with this [strength], over the rest of the box, so that it's the same on any background, and in a layer
 * of its own, so that only that changes.
 */
@Composable
internal fun BoxScope.PulseTint(strength: () -> Float, shape: Shape = RectangleShape) =
    Box(Modifier.matchParentSize().graphicsLayer { alpha = strength() }.background(ZulixTheme.colors.pulse, shape))
