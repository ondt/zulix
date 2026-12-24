// TODO: When moving to a stable Compose Material 3 1.6, replace the shared axis copies here with the
// library's HorizontalSharedAxisNavigationTransitions. Waiting because 1.6 is only in alpha
// (1.6.0-alpha03, December 16, 2026) and Zulix stays on the stable 1.5.0. (The tabs' crossfade is
// Zulix's own, not 1.6's FadeThroughNavigationTransitions, so it stays.)
// The back gesture's drawing in ScreenBack.kt waits on Navigation 3's predictivePopTransformSpec.
package dev.ondt.zulix.ui

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.PathEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The transitions between screens. Opening a screen and going back from it have the values of
 * Compose Material 3's own HorizontalSharedAxisNavigationTransitions (NavigationTransitions.kt,
 * added in material3 1.6.0-alpha01). Zulix is on 1.5.0, which doesn't have it yet; when it does,
 * these can be replaced by it.
 *
 * - Opening a screen and going back from it is "forward and backward", a shared x-axis: both
 *   screens slide a fifth of the width the same way while one fades out and the other in.
 * - Switching between the tabs of the navigation bar is a crossfade ([TabFade]), not
 *   Material's fade through with its zoom: the new tab fades in over the old one, nothing moves.
 *   See [TabSwitch].
 * - A screen opened from something on the screen below, such as the New message button or a
 *   picture, grows out of it and shrinks back into it: a container transform, see
 *   [ContainerTransform].
 * - A back gesture shrinks the screen with the finger ([ScreenBack]); between tabs, it fades the
 *   start tab in with the finger instead ([TabSwitch]).
 *
 * The slides use the default spring of slideInHorizontally, as Material's do.
 */
internal object ScreenMotion {
    const val SLIDE_FRACTION = 0.2f

    /** The same slide as a part of its way, for what isn't a screen but goes forward and backward as one: a sheet's steps. */
    val SharedAxisSlide = spring<Float>(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 0.001f)
    val SharedAxisFade = tween<Float>(durationMillis = 90, delayMillis = 50, easing = LinearEasing)

    /** Opening a screen: the new one comes in from the right, over the old one going left. */
    fun forward(): ContentTransform = (slideInHorizontally { (it * SLIDE_FRACTION).toInt() } + fadeIn(SharedAxisFade)) togetherWith
        (slideOutHorizontally { (-it * SLIDE_FRACTION).toInt() } + fadeOut(SharedAxisFade))

    /** The back arrow and a tap on Android's back: the reverse, with the old screen still on top. */
    fun backward(): ContentTransform = (
        (slideInHorizontally { (-it * SLIDE_FRACTION).toInt() } + fadeIn(SharedAxisFade)) togetherWith
            (slideOutHorizontally { (it * SLIDE_FRACTION).toInt() } + fadeOut(SharedAxisFade))
        )
        .apply { targetContentZIndex = BELOW }

    /**
     * The end of a back gesture that went through. The screen below already shows (see
     * [ScreenBack]), so it only slides into place, as Material's backward transform catches up
     * from the gesture.
     */
    fun backwardAfterGesture(): ContentTransform = (
        slideInHorizontally { (-it * SLIDE_FRACTION).toInt() } togetherWith
            (slideOutHorizontally { (it * SLIDE_FRACTION).toInt() } + fadeOut(SharedAxisFade))
        )
        .apply { targetContentZIndex = BELOW }

    private const val BELOW = -10f

    // region Tabs

    /** Material 3's motionDurationShort4. */
    const val TAB_FADE_MILLIS = 200

    /**
     * Between the tabs of the navigation bar: how the new tab fades in over the old one, and a
     * tab fades back out when a back gesture is let go early. Nothing but the fade shows that the
     * tab changed, so it has motionEasingLinear: Material's other curves and its springs do most of
     * a fade in the first few frames, where it looks like a cut.
     */
    val TabFade = tween<Float>(TAB_FADE_MILLIS, easing = LinearEasing)

    // endregion

    // region Container transform

    /*
     * Material Components for Android's MaterialContainerTransform, as its Material 3 theme sets
     * it up (maybeApplyThemeValues): motionDurationLong2 (500ms) opening, motionDurationMedium4
     * (400ms) going back, both with motionEasingEmphasizedInterpolator; its default thresholds and
     * its 32% black scrim.
     */

    /** Opening a screen from a spot: both screens hold still while [ContainerTransform] draws, for as long as it does. */
    fun containerOpen(): ContentTransform = EnterTransition.None togetherWith ExitTransition.None

    /** Going back to the spot: the same, with the screen being left on top. */
    fun containerClose(): ContentTransform = (EnterTransition.None togetherWith ExitTransition.None).apply { targetContentZIndex = BELOW }

    const val CONTAINER_OPEN_MILLIS = 500
    const val CONTAINER_CLOSE_MILLIS = 400

    /**
     * How long the screens hold still for a screen dragged closed, which moves itself into the
     * spot with a spring meanwhile: longer than that takes.
     */
    const val DRAG_CLOSE_MILLIS = 450

    /**
     * Material 3's emphasized easing, m3_sys_motion_easing_emphasized_path_data: two cubic curves,
     * quick to start and long to settle.
     */
    val EmphasizedEasing by lazy {
        // lazily, as a Path needs Android
        PathEasing(
            Path().apply {
                moveTo(0f, 0f)
                cubicTo(0.05f, 0f, 0.133333f, 0.06f, 0.166666f, 0.4f)
                cubicTo(0.208333f, 0.82f, 0.25f, 1f, 1f, 1f)
            },
        )
    }

    fun containerSpec(opening: Boolean): FiniteAnimationSpec<Float> =
        tween(if (opening) CONTAINER_OPEN_MILLIS else CONTAINER_CLOSE_MILLIS, easing = EmphasizedEasing)

    /** MaterialContainerTransform's default scrim, 0x52000000. */
    const val CONTAINER_SCRIM_ALPHA = 0x52 / 255f

    /** A part of the progress, from [start] to [end], over which something happens. */
    class Span(val start: Float, val end: Float) {
        fun of(progress: Float) = ((progress - start) / (end - start)).coerceIn(0f, 1f)
    }

    /** When the incoming content fades in, the mask resizes and the corners change. */
    class Thresholds(val fade: Span, val mask: Span, val shape: Span)

    /** MaterialContainerTransform's DEFAULT_ENTER_THRESHOLDS. */
    val ContainerEnter = Thresholds(fade = Span(0f, 0.25f), mask = Span(0f, 1f), shape = Span(0f, 0.75f))

    /** MaterialContainerTransform's DEFAULT_RETURN_THRESHOLDS. */
    val ContainerReturn = Thresholds(fade = Span(0.6f, 0.9f), mask = Span(0f, 0.9f), shape = Span(0.3f, 0.9f))

    // endregion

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
