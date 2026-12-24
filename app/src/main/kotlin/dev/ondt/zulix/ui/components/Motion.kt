package dev.ondt.zulix.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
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
 * drawn inside a message has the web app's durations.
 */

/** Fades [content] in and out where nothing else about it moves. */
@Composable
fun FadeVisibility(isShown: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    AnimatedVisibility(isShown, modifier, enter = fadeIn(fade), exit = fadeOut(fade)) { content() }
}

/** For a row of a lazy list with a key: it fades in and out, and glides to a new place. */
@Composable
fun LazyItemScope.animatedRow(): Modifier {
    val motion = MaterialTheme.motionScheme
    return Modifier.animateItem(motion.defaultEffectsSpec(), motion.defaultSpatialSpec(), motion.defaultEffectsSpec())
}

/** The same for a tile of a lazy grid. */
@Composable
fun LazyGridItemScope.animatedTile(): Modifier {
    val motion = MaterialTheme.motionScheme
    return Modifier.animateItem(motion.defaultEffectsSpec(), motion.defaultSpatialSpec(), motion.defaultEffectsSpec())
}
