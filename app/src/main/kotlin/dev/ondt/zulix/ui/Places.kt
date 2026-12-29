package dev.ondt.zulix.ui

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Remeasurement
import androidx.compose.ui.layout.RemeasurementModifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.SubcomposeLayoutState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.util.fastMap
import androidx.core.content.getSystemService
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.rememberLifecycleOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import dev.ondt.zulix.ui.components.FirstShown
import dev.ondt.zulix.ui.components.LocalFirstShown
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlin.time.Duration.Companion.seconds

/**
 * A screen or tab among [Places].
 *
 * It's at rest while it's built but doesn't show. Its lifecycle is then only created, so what it collects with the lifecycle
 * stops, it isn't measured or drawn, back passes it by, and it has no sheets or menus over what shows instead. It's resumed
 * only while it shows.
 */
@Stable
internal class Place(
    /** For a tab, the screen it's on: it can't show without that. */
    private val outer: Place? = null,
) : BuiltAhead {
    /** Its turn to show. */
    var isUp by mutableStateOf(false)
        private set

    private var isWoken by mutableStateOf(false)
    private var ownReturns by mutableIntStateOf(0)

    override val isShown: Boolean get() = isUp && outer?.isShown != false

    /** Whether it's brought up to date just before it shows. */
    val isAwake: Boolean get() = isWoken || (isUp && outer?.isAwake == true)

    val isAtRest: Boolean get() = !isShown && !isAwake

    val isMeasured: Boolean get() = isWoken || isBuilding || isRehearsing

    /** How many times it has come up. */
    var shows by mutableIntStateOf(0)
        private set

    /** How many times it came back from rest. */
    val returns: Int get() = ownReturns + (outer?.returns ?: 0)

    /** What's in it, as of when it last wasn't at rest. */
    var content by mutableStateOf<@Composable () -> Unit>({})

    /** The furthest its lifecycle gets while it shows. */
    var limit by mutableStateOf(Lifecycle.State.RESUMED)

    /** Whether it's being built, in steps. */
    var isBuilding by mutableStateOf(false)

    /** Whether it's placed and drawn unseen, under what shows. */
    var isRehearsing by mutableStateOf(false)
        private set
    private var isRehearsed = false

    /** Whether what's in it has a place on the screen, seen or not. Otherwise it's measured at most. */
    val isPlaced: Boolean get() = isShown || isRehearsing

    /** Whether it was built only because it may come next. Until it shows, it asks the server nothing. */
    var isBeside = false
    val isAhead: Boolean get() = isBeside && !isShown && !firstShown.hasCome

    /** Building waits for this, or goes on in every frame without it. */
    var still: Stillness? = null

    /** Pictures are only fetched once it has been shown. */
    val firstShown = FirstShown()

    /** Whether it has a list that's laid out in slices. */
    private var hasSlices = false
    private var isBuilt by mutableStateOf(false)

    override suspend fun untilFree(): Long {
        if (isUp && outer != null) return outer.untilFree()
        val still = still ?: return HURRIED_NANOS
        still.await()
        return BUILDING_NANOS
    }

    override fun onSliced() {
        hasSlices = true
        if (isUp) outer?.onSliced()
    }

    override fun onBuilt() {
        isBuilt = true
        if (isUp) outer?.onBuilt()
    }

    /** Once it's composed, until everything that would show is laid out. */
    suspend fun awaitBuilt() {
        withFrameNanos {}
        if (hasSlices) snapshotFlow { isBuilt || isUp }.first { it } else withFrameNanos {}
    }

    /** Places and draws it once, as the first time takes much longer than any other and would fall into the movement. */
    suspend fun rehearse() {
        if (isRehearsed || isUp) return
        try {
            withFrameNanos { isRehearsing = true }
            withFrameNanos {}
            isRehearsed = true
        } finally {
            isRehearsing = false
        }
    }

    suspend fun untilShown() {
        snapshotFlow { isShown }.first { it }
    }

    /** Until it's the open one, and not only on its way in. */
    suspend fun untilOpen() {
        snapshotFlow { isShown && limit == Lifecycle.State.RESUMED }.first { it }
    }

    fun wake() {
        if (isUp || isWoken) return
        isWoken = true
        ownReturns++
    }

    /** Puts it back to rest, as it didn't show after all, or with [isOutdated] to wake and [rehearse] it again. */
    fun rest(isOutdated: Boolean = false) {
        isWoken = false
        if (isOutdated) isRehearsed = false
    }

    fun show(isNowUp: Boolean) {
        if (isUp == isNowUp) return
        if (isNowUp) {
            wake()
            shows++
        }
        isUp = isNowUp
        isWoken = false
        if (isNowUp) firstShown.come()
    }
}

/** The screen or tab this is on, or null outside of any. */
internal val LocalPlace = staticCompositionLocalOf<Place?> { null }

/** The page of the screen this is on, or null where it has none. */
internal val LocalPage = staticCompositionLocalOf<BuiltAhead?> { null }

/** For what opens in a window of its own, which would stay over the screens when its own no longer shows. It comes back with it. */
@Composable
internal fun WhileShown(content: @Composable () -> Unit) {
    if (LocalPlace.current?.isShown != false) content()
}

/** For what moves by itself, such as a spinner, which would go on where nobody sees it. */
@Composable
internal fun WhileAwake(content: @Composable () -> Unit) {
    if (!isAtRest()) content()
}

/** Whether the screen, tab or page this is on is built but doesn't show. */
@Composable
internal fun isAtRest() = LocalPlace.current?.isAtRest == true || LocalPage.current?.isShown == false

/** Screens or tabs by their keys, of which one or two show. Others can be kept built, to show again without building them. */
@Stable
internal class Places<K : Any>(val canBuildAhead: Boolean, private val outer: Place? = null) {
    internal val layout = SubcomposeLayoutState()
    private val places = HashMap<K, Place>()
    private val contents = HashMap<K, @Composable () -> Unit>()

    /**
     * What each has in it. It isn't one composable that gets the key: changes would reach that everywhere at once, also in
     * those at rest.
     */
    private var content: (K) -> @Composable () -> Unit = { {} }

    /** The one that a step back shows. */
    internal var below: K? = null

    /** What shows, from the bottom up. */
    internal var shown by mutableStateOf(emptyList<K>())
        private set

    /** What's built but doesn't show. */
    internal val kept = mutableStateListOf<K>()

    private var building: K? = null
    internal var remeasurement: Remeasurement? = null

    operator fun get(key: K): Place = places.getOrPut(key) { Place(outer) }

    fun isBuilt(key: K) = key in shown || key in kept

    /** Always the same for a key, as another one would be composed again. */
    internal fun contentOf(key: K): @Composable () -> Unit = contents.getOrPut(key) { { PlaceContent(this[key]) } }

    private fun update(key: K) {
        this[key].content = content(key)
    }

    /** Shows [keys], with [content]. What has shown until now is kept if it's in [keep], and goes otherwise. */
    fun show(keys: List<K>, keep: Collection<K>, content: (K) -> @Composable () -> Unit) {
        val isNew = content !== this.content
        this.content = content
        if (keys != shown) shown = keys
        for (key in keys) if (isNew || this[key].isAtRest) update(key)
        if (isNew) for (key in keep) if (key !in keys && places[key]?.isAtRest == false) update(key)
        kept.removeAll { it !in keep || it in keys }
        for ((key, place) in places) {
            val isShown = key in keys
            if (!isShown && place.isUp && key in keep) kept += key
            place.show(isShown)
        }
        places.keys.retainAll { it in keys || it in kept || it == building }
        contents.keys.retainAll(places.keys)
    }

    /**
     * Builds [key] out of sight, a part in each frame, for it to show without a frame that takes long. It waits for [still]
     * before each part, or without it goes on in every frame. Returns once it's built, or something else already shows it.
     */
    suspend fun build(key: K, still: Stillness?, isBeside: Boolean = false) {
        if (isBuilt(key)) return
        building = key
        update(key)
        val place = this[key]
        place.still = still
        place.isBeside = isBeside
        if (still == null) {
            place.firstShown.come()
            place.wake()
        } else if (isBeside) {
            // It has nothing yet, and gets it only while it's awake.
            place.wake()
        }
        place.isBuilding = true
        val composition = layout.createPausedPrecomposition(key, contentOf(key))
        var slot: SubcomposeLayoutState.PrecomposedSlotHandle? = null
        try {
            // Right after what asked for it, so that the movement starts a frame sooner.
            if (still == null) (System.nanoTime() + place.untilFree()).let { end -> composition.resume { System.nanoTime() > end } }
            while (slot == null && !isBuilt(key)) {
                val room = place.untilFree()
                withFrameNanos {
                    val start = System.nanoTime()
                    if (!composition.isComplete) composition.resume { System.nanoTime() > start + room }
                    // Composing, applying and then measuring take a frame each if they take long.
                    if (composition.isComplete && System.nanoTime() < start + room / 2) {
                        slot = composition.apply()
                        if (System.nanoTime() < start + room / 2) kept += key
                    }
                }
            }
            if (slot == null) return
            if (!isBuilt(key)) withFrameNanos { if (!isBuilt(key)) kept += key }
            place.awaitBuilt()
            if (still != null) place.untilFree()
            place.rehearse()
        } finally {
            if (slot == null) {
                composition.cancel()
            } else if (!isBuilt(key)) {
                slot.dispose()
            }
            place.isBuilding = false
            if (building == key) building = null
        }
    }

    /** Before it starts to come in: builds [key], or brings it up to date. */
    suspend fun prepare(key: K) = if (isBuilt(key)) wake(key) else build(key, still = null)

    /** Lets go of everything that doesn't show, also while Zulix is in the background, where nothing is composed. */
    fun letGo() {
        if (kept.isEmpty()) return
        kept.clear()
        remeasurement?.forceRemeasure()
    }

    /** Brings [key] up to date before it shows. */
    suspend fun wake(key: K) {
        if (key !in kept || this[key].isAwake) return
        if (this[key].isAtRest) update(key)
        // Its pictures would otherwise all begin in the frame in which it comes into view.
        this[key].firstShown.come()
        this[key].wake()
        // It starts collecting in the first, and has what it got in the second.
        repeat(2) { withFrameNanos {} }
        this[key].rehearse()
    }

    suspend fun wakeBelow() {
        below?.let { wake(it) }
    }

    /**
     * Something changed for the screen below that it only takes in as it comes back from rest: it does that again. With [hasTime]
     * it's also placed unseen, so that it scrolls to where it's to be before it shows.
     */
    fun outdateBelow(hasTime: Boolean) {
        below?.takeIf { it in kept }?.let { this[it].rest(isOutdated = hasTime) }
    }

    /** Puts back to rest what was woken but didn't show after all. */
    internal suspend fun settle() = snapshotFlow { kept.filter { this[it].isAwake && !this[it].isBuilding } }.collectLatest { awake ->
        delay(AWAKE_FOR)
        awake.forEach { this[it].rest() }
    }

    private companion object {
        val AWAKE_FOR = 1.seconds
    }
}

/** Lets go of what's kept when Android asks for memory. */
@Composable
internal fun <K : Any> rememberPlaces(): Places<K> {
    val context = LocalContext.current
    val outer = LocalPlace.current
    val places = remember(outer) { Places<K>(canBuildAhead = context.getSystemService<ActivityManager>()?.isLowRamDevice != true, outer) }
    LaunchedEffect(places) { places.settle() }
    DisposableEffect(places) {
        val callbacks = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                // Not for TRIM_MEMORY_UI_HIDDEN, which only says that Zulix has left the screen.
                @Suppress("DEPRECATION") // those of a running app don't come any more since Android 14
                val isNeeded = level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                    level in ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW..ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
                if (isNeeded) places.letGo()
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = places.letGo()
        }
        context.registerComponentCallbacks(callbacks)
        onDispose { context.unregisterComponentCallbacks(callbacks) }
    }
    return places
}

/** What [places] show, over each other. Each keeps its own state only while it's there. */
@Composable
internal fun <K : Any> PlacesLayout(places: Places<K>, modifier: Modifier = Modifier) {
    val remeasured = remember(places) {
        object : RemeasurementModifier {
            override fun onRemeasurementAvailable(remeasurement: Remeasurement) {
                places.remeasurement = remeasurement
            }
        }
    }
    SubcomposeLayout(places.layout, modifier.then(remeasured)) { constraints ->
        fun built(key: K) = subcompose(key, places.contentOf(key))
        val shown = places.shown.fastMap { key -> built(key).fastMap { it.measure(constraints) } }
        // Those at rest are only composed, not measured.
        val rehearsing = places.kept.toList().fastMap { key ->
            val it = built(key)
            val measured = if (places[key].isMeasured) it.fastMap { it.measure(constraints) } else emptyList()
            if (places[key].isRehearsing) measured else emptyList()
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            rehearsing.fastForEach { it.fastForEach { it.placeWithLayer(0, 0) { alpha = 0f } } }
            shown.fastForEach { it.fastForEach { it.place(0, 0) } }
        }
    }
}

@Composable
private fun PlaceContent(place: Place) {
    val owner = rememberLifecycleOwner(
        when {
            place.isAtRest -> Lifecycle.State.CREATED

            // It collects already, but nothing in it counts as seen.
            !place.isShown -> minOf(place.limit, Lifecycle.State.STARTED)

            else -> place.limit
        },
    )
    val back = rememberNavigationEventDispatcherOwner(enabled = place.isShown)
    val focusManager = LocalFocusManager.current
    val focus = remember { booleanArrayOf(false) }
    // Typing would go on into what's covered.
    if (!place.isShown) {
        DisposableEffect(Unit) {
            if (focus[0]) focusManager.clearFocus(force = true)
            onDispose {}
        }
    }
    CompositionLocalProvider(
        LocalPlace provides place,
        LocalFirstShown provides place.firstShown,
        LocalLifecycleOwner provides owner,
        LocalNavigationEventDispatcherOwner provides back,
    ) {
        // Without the group, a hardware keyboard would bring the focus to what's covered.
        val focusable = Modifier.onFocusChanged { focus[0] = it.hasFocus }
            .focusProperties { onEnter = { if (!place.isShown) cancelFocusChange() } }
            .focusGroup()
        Layout(place.content, focusable) { measurables, constraints ->
            val inside = measurables.fastMap { it.measure(constraints) }
            layout(constraints.maxWidth, constraints.maxHeight) { inside.fastForEach { it.place(0, 0) } }
        }
    }
}
