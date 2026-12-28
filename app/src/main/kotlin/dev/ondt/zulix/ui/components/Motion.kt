package dev.ondt.zulix.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

/*
 * How long things take to move and fade within a screen. The timing comes from the theme's motion scheme, chosen as
 * Material's own components do:
 *
 * - A fade by itself, or a change of color: defaultEffectsSpec.
 * - A button that comes or goes: it grows with fastSpatialSpec and fades with fastEffectsSpec ([FloatingButtonVisibility]).
 * - A small part that turns, grows or makes room, such as an arrow: fastSpatialSpec.
 * - A part of the screen that moves or grows, such as rows, bars and what's in a sheet: defaultSpatialSpec.
 *
 * Compose's own defaults don't follow the scheme, so each animation names its spec. Only scrolling to a place keeps
 * them: a lazy list takes no spec for it. Between screens and tabs it's [dev.ondt.zulix.ui.ScreenMotion]. What's
 * drawn inside a message has the web app's durations, but for its reactions, which move as anything else.
 *
 * Unless [dev.ondt.zulix.ui.theme.BouncyAnimations] is off, the theme's scheme goes past where it ends, by 1.5 % with
 * defaultSpatialSpec and by 9.5 % with fastSpatialSpec, and comes back. So it's only for what has room around it.
 * [SteadyMotion] is for the rest: what's joined to something else or fills the screen, where a gap would open at the edge.
 */

/** Material's standard motion, whichever the theme has. */
val SteadyMotion: MotionScheme = MotionScheme.standard()

/** Material's components in [content] move as [motion] says. All else about the theme stays. */
@Composable
fun MotionTheme(motion: MotionScheme, content: @Composable () -> Unit) {
    // The theme would set it back.
    val textStyle = LocalTextStyle.current
    MaterialTheme(motionScheme = motion) { CompositionLocalProvider(LocalTextStyle provides textStyle, content = content) }
}

/** Fades [content] in and out where nothing else about it moves. */
@Composable
fun FadeVisibility(isShown: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    AnimatedVisibility(isShown, modifier, enter = fadeIn(fade), exit = fadeOut(fade)) { content() }
}

/** A part of a scrolling page that comes and goes. Only what's below it moves, so it can't come above what's touched to show it. */
@Composable
fun PartVisibility(isShown: Boolean, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val motion = SteadyMotion
    AnimatedVisibility(
        isShown,
        modifier,
        enter = expandVertically(motion.defaultSpatialSpec(), Alignment.Top) + fadeIn(motion.defaultEffectsSpec()),
        exit = shrinkVertically(motion.defaultSpatialSpec(), Alignment.Top) + fadeOut(motion.defaultEffectsSpec()),
    ) { Column(content = content) }
}

/** The same for a part about [value], shown while there is one. It goes with the last one still in it. */
@Composable
fun <T : Any> PartVisibility(value: T?, content: @Composable ColumnScope.(T) -> Unit) {
    var last by remember { mutableStateOf(value) }
    if (value != null) last = value
    PartVisibility(value != null) { last?.let { content(it) } }
}

/** While something comes above the rows of a list that opens, as they're to be in their places from the start. */
val LocalStillRows = compositionLocalOf { false }

/** For a row of a lazy list with a key: it fades in and out, and glides to a new place. */
@Composable
fun LazyItemScope.animatedRow(): Modifier {
    if (LocalStillRows.current) return Modifier.animateItem(null, null, null)
    val motion = SteadyMotion
    return Modifier.animateItem(motion.defaultEffectsSpec(), motion.defaultSpatialSpec(), motion.defaultEffectsSpec())
}

/** The same for a tile of a lazy grid. */
@Composable
fun LazyGridItemScope.animatedTile(): Modifier {
    val motion = MaterialTheme.motionScheme
    return Modifier.animateItem(motion.defaultEffectsSpec(), motion.defaultSpatialSpec(), motion.defaultEffectsSpec())
}
