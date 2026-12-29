package dev.ondt.zulix.data

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.compositionLocalOf
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.R
import dev.ondt.zulix.data.debug.Simulation
import dev.ondt.zulix.ui.channel.SwitchMotion
import dev.ondt.zulix.ui.newconversation.NewMessageLayout
import dev.ondt.zulix.ui.person.ProfileLook
import dev.ondt.zulix.ui.search.RecentSearchesLook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The switches of the debug page under the main one, in its order. An entry here is all a new one needs to be shown and
 * kept. [id] is what's saved, so it never changes.
 */
enum class DebugOption(
    val id: String,
    @param:StringRes val title: Int,
    @param:StringRes val summary: Int,
    /** How it is until it's switched, and for everybody while the main switch is off: on for what the app does normally. */
    val isOnByDefault: Boolean = false,
) {
    TEST_NOTIFICATION("test_notification", R.string.debug_test_notification, R.string.debug_test_notification_summary),
    MESSAGE_DETAILS("message_details", R.string.debug_message_details, R.string.debug_message_details_summary),

    /** The details of a loading screen's text, in [dev.ondt.zulix.ui.home.LoadingText]. */
    LOADING_STEPS("loading_steps", R.string.debug_loading_steps, R.string.debug_loading_steps_summary),

    /** Why the media viewer couldn't load a picture, under the plain words. */
    IMAGE_ERRORS("image_errors", R.string.debug_image_errors, R.string.debug_image_errors_summary),

    /** The line under the top bar exactly while [dev.ondt.zulix.core.session.ZulipSession.isSyncing]. */
    EXACT_SYNC("exact_sync", R.string.debug_exact_sync, R.string.debug_exact_sync_summary),

    /** All of [dev.ondt.zulix.ui.channel.ChannelColorPicker] instead of one. */
    EXTRA_COLOR_PICKERS("extra_color_pickers", R.string.debug_color_pickers, R.string.debug_color_pickers_summary),

    /** After those that are picked for a message, or typed in it by their name. */
    SPACE_AFTER_EMOJI("space_after_emoji", R.string.debug_emoji_space, R.string.debug_emoji_space_summary, isOnByDefault = true),
}

/**
 * What's on in the debug page. Everywhere but on that page it's [DebugOptions.effective], in which
 * all is as at first while the main switch is off.
 */
data class DebugSettings(
    /** The main switch. */
    val isOn: Boolean = false,
    val options: Set<DebugOption> = DebugOption.entries.filterTo(LinkedHashSet()) { it.isOnByDefault },
    /** What [dev.ondt.zulix.data.debug.NetworkSimulation] does. Lasts until the app is started from scratch. */
    val simulation: Simulation = Simulation.NORMAL,
    /** Whether [simulation] stays for the next start from scratch, once. */
    val isSimulationForNextStart: Boolean = false,
    /** One of [AnimationSpeeds]: at 0.5, animations take twice as long. */
    val animationSpeed: Float = 1f,
    // Parts of the app that have another look or motion to try. The first of each is the one in use.
    val switchMotion: SwitchMotion = SwitchMotion.SMALL,
    val newMessageLayout: NewMessageLayout = NewMessageLayout.ONE_LIST,
    val profileLook: ProfileLook = ProfileLook.PAGE,
    val recentSearchesLook: RecentSearchesLook = RecentSearchesLook.PILLS,
) {
    /** Nothing under the main switch differs from how it was at first. */
    val isDefault get() = this == DebugSettings(isOn = isOn)

    operator fun contains(option: DebugOption) = option in options
}

/** What [DebugSettings.animationSpeed] can be, slowest first. */
val AnimationSpeeds = listOf(0.1f, 0.25f, 0.5f, 1f, 2f)

/** [DebugOptions.effective] as of now, for any part of the screen. */
val LocalDebugOptions = compositionLocalOf { DebugSettings() }

/**
 * The main switch of the debug page and the switches under it, kept on this phone. Everything made
 * for debugging asks [effective], or [LocalDebugOptions] on the screen, and does no work while it's off.
 */
@Singleton
class DebugOptions @Inject constructor(@ApplicationContext context: Context, @AppScope scope: CoroutineScope) {
    private val store = preferencesStore(context, FILE)

    // One change after the other, in the order they were asked for.
    private val inOrder = CoroutineScope(scope.coroutineContext + Dispatchers.Default.limitedParallelism(1))

    private val _saved = MutableStateFlow(DebugSettings())

    /** The switches as they were set, even with the main switch off. Only for the debug page. */
    val saved: StateFlow<DebugSettings> = _saved.asStateFlow()

    private val _effective = MutableStateFlow(DebugSettings())

    /** What's on, with the main switch counted in: with that off, everything has its default, as it has until it's [loaded]. */
    val effective: StateFlow<DebugSettings> = _effective.asStateFlow()

    /** All of it as it's stored. Only touched [inOrder]. */
    private var stored = emptyPreferences()

    /** Whether this start has [SIMULATION] from the last run, which is stored until the app was on screen. */
    @Volatile private var isStartUnseen = false

    private val loading = inOrder.launch {
        try {
            stored = store.data.first()
        } catch (_: IOException) {
            return@launch // the defaults
        }
        stored = stored.toMutablePreferences().apply {
            // Only the start it was asked for has it, once.
            if (this[SIMULATION_NEXT_START] == true) isStartUnseen = true else this -= SIMULATION
            this -= SIMULATION_NEXT_START
        }.toPreferences()
        show()
    }

    /** [effective] once it's read from the phone, for what has to know it from the app's start. */
    suspend fun loaded(): DebugSettings {
        loading.join()
        return effective.value
    }

    /** Turning it off ends [DebugSettings.simulation] for good, so that turning it on doesn't bring back a broken network. */
    fun setOn(isOn: Boolean) = change {
        it[MAIN] = isOn
        if (!isOn) it.forgetSimulation()
    }

    fun set(option: DebugOption, isOn: Boolean) = change { it[key(option)] = isOn }

    /** Puts everything back to its default but the main switch, whatever is stored here, now or later. */
    fun reset() = change { stored -> (stored.asMap().keys - MAIN).forEach { stored -= it } }

    fun setSimulation(mode: Simulation) = change {
        it[SIMULATION] = mode.name
        if (mode == Simulation.NORMAL) it.forgetSimulation()
    }

    fun setAnimationSpeed(speed: Float) = change { it[ANIMATION_SPEED] = speed }

    fun choose(motion: SwitchMotion) = change { it[SWITCH_MOTION] = motion.name }

    fun choose(look: ProfileLook) = change { it[PROFILE_LOOK] = look.name }

    fun choose(layout: NewMessageLayout) = change { it[NEW_MESSAGE_LAYOUT] = layout.name }

    fun choose(look: RecentSearchesLook) = change { it[RECENT_SEARCHES_LOOK] = look.name }

    fun setSimulationForNextStart(isWanted: Boolean) = change { it[SIMULATION_NEXT_START] = isWanted }

    /** For when it would be in the way, as at a logout, with no way to the debug page to end it. */
    suspend fun endSimulation() {
        loading.join()
        if (_saved.value.simulation == Simulation.NORMAL) return
        change { it.forgetSimulation() }
        inOrder.launch {}.join() // it holds by then, if it isn't stored yet
    }

    /** Call once the app is on screen. Until then, a start for a push doesn't use up what was kept for the next. */
    fun onStartSeen() {
        if (!isStartUnseen) return
        isStartUnseen = false
        change {} // stores it as it is now, without it
    }

    private fun MutablePreferences.forgetSimulation() {
        this -= SIMULATION
        this -= SIMULATION_NEXT_START
    }

    private fun change(change: (MutablePreferences) -> Unit) {
        inOrder.launch {
            loading.join()
            stored = stored.toMutablePreferences().also(change).toPreferences()
            show()
            val all = stored
            try {
                store.updateData { all }
            } catch (e: IOException) {
                Log.w(TAG, "Couldn't save the debug options", e)
            }
        }
    }

    private fun show() {
        val settings = read(stored)
        _saved.value = settings
        _effective.value = if (settings.isOn) settings else DebugSettings()
    }

    /** What isn't stored has its default. */
    private fun read(stored: Preferences) = DebugSettings(
        isOn = stored[MAIN] == true,
        options = DebugOption.entries.filterTo(LinkedHashSet()) { stored[key(it)] ?: it.isOnByDefault },
        simulation = Simulation.entries.find { it.name == stored[SIMULATION] } ?: Simulation.NORMAL,
        isSimulationForNextStart = stored[SIMULATION_NEXT_START] == true,
        animationSpeed = stored[ANIMATION_SPEED]?.takeIf { it in AnimationSpeeds } ?: 1f,
        newMessageLayout = NewMessageLayout.entries.find { it.name == stored[NEW_MESSAGE_LAYOUT] } ?: NewMessageLayout.ONE_LIST,
        profileLook = ProfileLook.entries.find { it.name == stored[PROFILE_LOOK] } ?: ProfileLook.PAGE,
        recentSearchesLook = RecentSearchesLook.entries.find { it.name == stored[RECENT_SEARCHES_LOOK] } ?: RecentSearchesLook.PILLS,
        switchMotion = SwitchMotion.entries.find { it.name == stored[SWITCH_MOTION] } ?: SwitchMotion.SMALL,
    )

    private fun key(option: DebugOption) = booleanPreferencesKey(option.id)

    /** All of it, for an export. */
    internal suspend fun stored(): Preferences = store.data.first()

    internal companion object {
        const val FILE = "debug"

        /** [all] for an export or import: a broken network shouldn't come along. */
        fun withoutSimulation(all: Preferences): Preferences = all.toMutablePreferences().also {
            it -= SIMULATION
            it -= SIMULATION_NEXT_START
        }

        private const val TAG = "DebugOptions"
        private val MAIN = booleanPreferencesKey("on")
        private val SIMULATION = stringPreferencesKey("simulation")
        private val SIMULATION_NEXT_START = booleanPreferencesKey("simulation_next_start")

        /** Of the variants, each the name of an enum's entry. */
        internal val VARIANT_NAMES
            get() = setOf(
                SWITCH_MOTION.name,
                PROFILE_LOOK.name,
                NEW_MESSAGE_LAYOUT.name,
                RECENT_SEARCHES_LOOK.name,
            )
        const val SPEED_NAME = "animation_speed"
        private val ANIMATION_SPEED = floatPreferencesKey(SPEED_NAME)
        private val NEW_MESSAGE_LAYOUT = stringPreferencesKey("new_message_layout")
        private val PROFILE_LOOK = stringPreferencesKey("profile_look")
        private val RECENT_SEARCHES_LOOK = stringPreferencesKey("recent_searches_look")
        private val SWITCH_MOTION = stringPreferencesKey("switch_motion")
    }
}
