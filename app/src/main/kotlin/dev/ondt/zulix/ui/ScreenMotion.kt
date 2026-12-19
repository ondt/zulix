// TODO: When moving to a stable Compose Material 3 1.6, replace these copies with the library's
// HorizontalSharedAxisNavigationTransitions and FadeThroughNavigationTransitions. Waiting because
// 1.6 is only in alpha (1.6.0-alpha03, December 16, 2026) and Zulix stays on the stable 1.5.0.
// The back gesture's drawing in ScreenBack.kt waits on Navigation 3's predictivePopTransformSpec.
package dev.ondt.zulix.ui

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Material 3's transitions between screens, with the values of Compose Material 3's own
 * HorizontalSharedAxisNavigationTransitions and FadeThroughNavigationTransitions
 * (NavigationTransitions.kt, added in material3 1.6.0-alpha01). Zulix is on 1.5.0, which
 * doesn't have them yet; when it does, these can be replaced by them.
 *
 * - Opening a screen and going back from it is "forward and backward", a shared x-axis: both
 *   screens slide a fifth of the width the same way while one fades out and the other in.
 * - Switching between the tabs of the navigation bar is "top level", a fade through: the old tab
 *   fades out quickly, then the new one fades in while growing from 80%.
 * - A back gesture shrinks the screen with the finger. See [ScreenBack] and [TabBack].
 *
 * The slides use the default spring of slideInHorizontally, as Material's do.
 */
internal object ScreenMotion {
    private const val SLIDE_FRACTION = 0.2f
    private val SharedAxisFade = tween<Float>(durationMillis = 90, delayMillis = 50, easing = LinearEasing)

    /** Opening a screen: the new one comes in from the right, over the old one going left. */
    fun forward(): ContentTransform =
        (slideInHorizontally { (it * SLIDE_FRACTION).toInt() } + fadeIn(SharedAxisFade)) togetherWith
            (slideOutHorizontally { (-it * SLIDE_FRACTION).toInt() } + fadeOut(SharedAxisFade))

    /** The back arrow and a tap on Android's back: the reverse, with the old screen still on top. */
    fun backward(): ContentTransform =
        ((slideInHorizontally { (-it * SLIDE_FRACTION).toInt() } + fadeIn(SharedAxisFade)) togetherWith
            (slideOutHorizontally { (it * SLIDE_FRACTION).toInt() } + fadeOut(SharedAxisFade)))
            .apply { targetContentZIndex = BELOW }

    /**
     * The end of a back gesture that went through. The screen below already shows (see
     * [ScreenBack]), so it only slides into place, as Material's backward transform catches up
     * from the gesture.
     */
    fun backwardAfterGesture(): ContentTransform =
        (slideInHorizontally { (-it * SLIDE_FRACTION).toInt() } togetherWith
            (slideOutHorizontally { (it * SLIDE_FRACTION).toInt() } + fadeOut(SharedAxisFade)))
            .apply { targetContentZIndex = BELOW }

    /** Between the tabs of the navigation bar. */
    fun fadeThrough(): ContentTransform =
        (fadeIn(tween(FADE_THROUGH_IN_MILLIS, delayMillis = FADE_THROUGH_OUT_MILLIS, easing = LinearEasing)) +
            scaleIn(initialScale = FADE_THROUGH_INITIAL_SCALE)) togetherWith
            (fadeOut(tween(FADE_THROUGH_OUT_MILLIS, easing = LinearEasing)) + scaleOut(targetScale = FADE_THROUGH_TARGET_SCALE))

    const val FADE_THROUGH_OUT_MILLIS = 90
    const val FADE_THROUGH_IN_MILLIS = 210
    private const val FADE_THROUGH_INITIAL_SCALE = 0.8f
    private const val FADE_THROUGH_TARGET_SCALE = 1.05f
    private const val BELOW = -10f

    // region Back gestures

    /**
     * How a back gesture's progress becomes movement: quickly at first. Android's design guidance
     * for predictive back gives these values, to match the system's own animations; Material
     * uses the same curve (material3's internal PredictiveBack).
     */
    val GestureEasing = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)

    /** A whole gesture shrinks the screen by this much. */
    const val GESTURE_SHRINK = 0.15f

    /** The screen below starts this much smaller still, and grows to full size when the gesture goes through. */
    const val BELOW_SHRINK = 0.05f

    /** Where a screen shrinks toward: near the right edge for a swipe from the left, the middle otherwise. */
    const val PIVOT_LEFT_EDGE = 0.9f
    const val PIVOT_RIGHT_EDGE = 0.5f

    /** What a shrunk screen keeps from the display's edges. */
    val DisplayMargin = 8.dp

    /** The scale of the screen being left, for an eased progress from 0 to 1. */
    fun gestureScale(eased: Float) = 1f - eased * GESTURE_SHRINK

    /** How far a screen at [scale] moves sideways toward [pivot] (a fraction of the width). */
    fun gestureShiftX(width: Float, scale: Float, pivot: Float) = (1f - scale) * (pivot - 0.5f) * width

    /** How far a screen at [scale] follows the finger up or down: less and less, within the margin. */
    fun gestureShiftY(rawDelta: Float, height: Float, scale: Float, margin: Float): Float {
        if (height <= 0f) return 0f
        val most = max(0f, (height - height * scale) / 2f - margin)
        val ratio = min(1f, abs(rawDelta) / (height / 2f))
        val eased = 1f - (1f - ratio) * (1f - ratio)
        return most * eased * if (rawDelta < 0f) -1f else 1f
    }

    /** The veil over the screen below during a back gesture: Material's scrim, lighter on a light theme. */
    val scrim: Color
        @Composable @ReadOnlyComposable
        get() {
            val isDark = MaterialTheme.colorScheme.onSurface.luminance() > 0.5f
            return MaterialTheme.colorScheme.scrim.copy(alpha = if (isDark) 0.8f else 0.2f)
        }

    // endregion
}
