package dev.ondt.zulix.ui.home

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import dev.ondt.zulix.ui.LocalPlace
import kotlinx.coroutines.flow.Flow

/**
 * Taps on the tab that is already selected, for the tab's own content. Material 3's navigation
 * bar guidelines: re-selecting the active destination resets the scroll position to the top.
 * Null outside a tab, where nothing is sent.
 */
internal val LocalTabReselected = compositionLocalOf<Flow<Unit>?> { null }

/** Whether the content that is being left is one of a tab that isn't selected anymore, rather than having something opened over it. */
internal val LocalIsTabLeft = staticCompositionLocalOf<() -> Boolean> { { false } }

/** Calls [onLeft] when the list is left for another tab. */
@Composable
internal fun WhenTabIsLeft(onLeft: () -> Unit) {
    val isTabLeft = LocalIsTabLeft.current
    val isShown = LocalPlace.current?.isShown != false
    val left by rememberUpdatedState(onLeft)
    DisposableEffect(isShown) { onDispose { if (isTabLeft()) left() } }
}

/** A list's state that goes back to the top when its tab is tapped again. */
@Composable
internal fun rememberTabListState(): LazyListState {
    val state = rememberLazyListState()
    val reselected = LocalTabReselected.current
    LaunchedEffect(state, reselected) { reselected?.collect { state.animateScrollToItem(0) } }
    return state
}

/** The same, for a column that scrolls. */
@Composable
internal fun rememberTabScrollState(): ScrollState {
    val state = rememberScrollState()
    val reselected = LocalTabReselected.current
    LaunchedEffect(state, reselected) { reselected?.collect { state.animateScrollTo(0) } }
    return state
}
