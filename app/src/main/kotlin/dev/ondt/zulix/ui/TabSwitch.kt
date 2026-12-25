package dev.ondt.zulix.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Switching between the tabs of the navigation bar: a crossfade at an even pace
 * ([ScreenMotion.TabFade]). The new tab fades in over the old one, which stays as it is until it's
 * covered, and both are opaque, so the two blend into each other with nothing showing through
 * between them. Nothing moves or grows.
 *
 * The crossfade starts only once the new tab has been composed and drawn. That first frame can
 * take as long as several others, and an animation already running would skip ahead by as much.
 *
 * Back from any tab but the one the app starts on goes to that one ([backTo]), so that the app is
 * always left from there: Android's navigation principles give every app a fixed start
 * destination, the last screen before leaving ("exit through home" in Navigation 3's multiple back
 * stacks recipe). A back gesture fades the start tab in with the finger; going through, the
 * crossfade finishes from there, and let go early, the start tab fades back out. The back button
 * plays the same crossfade as tapping the tab: [ScreenBack] passes on only its end.
 *
 * Switching again while a crossfade runs goes on from what shows: back to the tab being left, it
 * fades back, also with the finger; to a third tab, the one of the two that's further along stays
 * under it.
 */
@Stable
internal class TabSwitch<T : Any>(initial: T, private val scope: CoroutineScope) {
    /** The tab underneath, fully drawn. */
    var shown by mutableStateOf(initial)
        private set

    /** The tab fading in or out over [shown], if any. */
    var coming by mutableStateOf<T?>(null)
        private set

    /** How far [coming] has faded in. */
    var level by mutableFloatStateOf(0f)
        private set

    var onBack: () -> Unit = {}
    var backTo: T = initial

    /** The tab the home screen asks for. */
    private var target: T = initial

    /** Where the crossfade under way ends: [shown] or [coming]. */
    private var toward: T = initial
    private var fading: Job? = null

    /** Gets a tab ready to show, before its crossfade. */
    var prepare: (suspend (T) -> Unit)? = null
    private var starting: Job? = null
    private var dragging = false
    private var dragFrom = 0f
    private var dragTo = 0f

    /** Fades to [view] when it's a different tab than before. */
    fun follow(view: T) {
        if (view == target) return
        target = view
        dragging = false
        val prepare = prepare
        if (prepare == null || view == shown || view == coming) {
            aim(view)
            play()
            return
        }
        starting?.cancel()
        starting = scope.launch {
            prepare(view)
            starting = null
            aim(view)
            play()
        }
    }

    /** Sets up a crossfade to [tab] from what shows now, without running it. */
    private fun aim(tab: T) {
        fading?.cancel()
        fading = null
        val over = coming
        starting?.cancel()
        starting = null
        // To either of the two already showing, the blend stays as it is and goes on from there.
        if (tab != over && tab != shown) {
            if (over != null && level >= 0.5f) shown = over
            coming = tab
            level = 0f
        }
        toward = tab
    }

    /** Runs the crossfade to [toward], then leaves only that tab. */
    private fun play() {
        val over = coming ?: return
        fading = scope.launch {
            // A tab that doesn't show yet is composed in the next frame, so the clock starts with the
            // one after it. With animations turned off there's nothing to wait for.
            val animated = coroutineContext[MotionDurationScale]?.scaleFactor != 0f
            if (animated && level == 0f && toward == over) withFrameNanos { }
            animate(level, if (toward == over) 1f else 0f, animationSpec = ScreenMotion.TabFade) { value, _ -> level = value }
            fading = null
            shown = toward
            coming = null
            level = 0f
        }
    }

    val handler = object : NavigationEventHandler<NavigationEventInfo>(NavigationEventInfo.None, false) {
        override fun onBackStarted(event: NavigationEvent) {
            aim(backTo)
            dragging = coming != null
            dragFrom = level
            dragTo = if (toward == coming) 1f else 0f
        }

        override fun onBackProgressed(event: NavigationEvent) {
            if (!dragging) return
            val eased = ScreenMotion.GestureEasing.transform(event.progress.coerceIn(0f, 1f))
            level = dragFrom + (dragTo - dragFrom) * eased
        }

        override fun onBackCompleted() {
            dragging = false
            target = backTo
            aim(backTo)
            play()
            onBack()
        }

        override fun onBackCancelled() {
            dragging = false
            aim(target)
            play()
        }
    }
}

/** The tabs' crossfade and their back, for a home screen showing [view]. */
@Composable
internal fun <T : Any> rememberTabSwitch(view: T, backTo: T, enabled: Boolean, onBack: () -> Unit): TabSwitch<T> {
    val scope = rememberCoroutineScope()
    val owner = checkNotNull(LocalNavigationEventDispatcherOwner.current) { "No back dispatcher" }
    val switch = remember(scope) { TabSwitch(view, scope) }
    SideEffect {
        switch.onBack = onBack
        switch.backTo = backTo
        switch.handler.isBackEnabled = enabled
        switch.follow(view)
    }
    DisposableEffect(owner, switch) {
        owner.navigationEventDispatcher.addHandler(switch.handler)
        onDispose { switch.handler.remove() }
    }
    return switch
}

/**
 * The tab [switch] shows, and while switching, the one fading in or out over it. Each tab is laid
 * on [background], so that the one underneath doesn't show through it. A tab that no longer shows goes at once.
 */
@Composable
internal fun <T : Any> TabCrossfade(
    switch: TabSwitch<T>,
    background: Color,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) = Box(modifier) {
    for (tab in listOfNotNull(switch.shown, switch.coming)) {
        key(tab) { FadingTab(switch, tab, background) { content(tab) } }
    }
}

/** The same with tabs in [places]: the others among [keep] that have shown stay built, at rest ([Place]). */
@Composable
internal fun <T : Any> TabCrossfade(
    switch: TabSwitch<T>,
    background: Color,
    modifier: Modifier,
    keep: List<T>,
    places: Places<T>,
    content: (T) -> @Composable () -> Unit,
) {
    SideEffect { switch.prepare = places::prepare }
    places.show(listOfNotNull(switch.shown, switch.coming), keep) { tab ->
        val inside = content(tab);
        { FadingTab(switch, tab, background, inside) }
    }
    PlacesLayout(places, modifier)
}

@Composable
private fun <T : Any> FadingTab(switch: TabSwitch<T>, tab: T, background: Color, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().graphicsLayer { if (tab == switch.coming) alpha = switch.level }.background(background)) { content() }
}
