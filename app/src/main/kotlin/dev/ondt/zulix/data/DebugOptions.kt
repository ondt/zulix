package dev.ondt.zulix.data

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.compositionLocalOf
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.R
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
 * The switches of the debug page under the main one, in its order, all off at first. An entry here is all a new one
 * needs to be shown and kept. [id] is what's saved, so it never changes.
 */
enum class DebugOption(val id: String, @param:StringRes val title: Int, @param:StringRes val summary: Int) {
    TEST_NOTIFICATION("test_notification", R.string.debug_test_notification, R.string.debug_test_notification_summary),
    MESSAGE_DETAILS("message_details", R.string.debug_message_details, R.string.debug_message_details_summary),

    /** What a loading screen waits for, in [dev.ondt.zulix.ui.home.StartupTasks]. */
    LOADING_STEPS("loading_steps", R.string.debug_loading_steps, R.string.debug_loading_steps_summary),

    /** Why the image viewer couldn't load a picture, under the plain words. */
    IMAGE_ERRORS("image_errors", R.string.debug_image_errors, R.string.debug_image_errors_summary),
}

/**
 * What's on in the debug page. Everywhere but on that page it's [DebugOptions.effective], in which
 * nothing is on while the main switch is off.
 */
data class DebugSettings(
    /** The main switch. */
    val isOn: Boolean = false,
    val options: Set<DebugOption> = emptySet(),
) {
    /** Nothing under the main switch differs from how it was at first. */
    val isDefault get() = this == DebugSettings(isOn = isOn)

    operator fun contains(option: DebugOption) = option in options
}

/** [DebugOptions.effective] as of now, for any part of the screen. */
val LocalDebugOptions = compositionLocalOf { DebugSettings() }

/**
 * The main switch of the debug page and the switches under it, kept on this phone. Everything made
 * for debugging asks [effective], or [LocalDebugOptions] on the screen, and does no work while it's off.
 */
@Singleton
class DebugOptions @Inject constructor(@ApplicationContext context: Context, @AppScope scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("debug") }

    // One change after the other, in the order they were asked for.
    private val inOrder = CoroutineScope(scope.coroutineContext + Dispatchers.Default.limitedParallelism(1))

    private val _saved = MutableStateFlow(DebugSettings())

    /** The switches as they were set, even with the main switch off. Only for the debug page. */
    val saved: StateFlow<DebugSettings> = _saved.asStateFlow()

    private val _effective = MutableStateFlow(DebugSettings())

    /** What's on, with the main switch counted in: with that off, no option is. All off until [loaded]. */
    val effective: StateFlow<DebugSettings> = _effective.asStateFlow()

    /** All of it as it's stored. Only touched [inOrder]. */
    private var stored = emptyPreferences()

    private val loading = inOrder.launch {
        try {
            stored = store.data.first()
        } catch (_: IOException) {
            return@launch // all off
        }
        show()
    }

    /** [effective] once it's read from the phone, for what has to know it from the app's start. */
    suspend fun loaded(): DebugSettings {
        loading.join()
        return effective.value
    }

    fun setOn(isOn: Boolean) = change { it[MAIN] = isOn }

    fun set(option: DebugOption, isOn: Boolean) = change { it[key(option)] = isOn }

    /**
     * Puts everything back to its default but the main switch, whatever is stored here, now or later.
     * [onDone] gets what undoes it, apart from what was changed since.
     */
    fun reset(onDone: (undo: () -> Unit) -> Unit) {
        lateinit var before: Map<Preferences.Key<*>, Any>
        change { stored ->
            before = stored.asMap() - MAIN
            before.keys.forEach { stored -= it }
            onDone { change { now -> before.forEach { (key, value) -> if (key !in now) now.putAny(key, value) } } }
        }
    }

    @Suppress("UNCHECKED_CAST") // it came from the same key
    private fun MutablePreferences.putAny(key: Preferences.Key<*>, value: Any) = set(key as Preferences.Key<Any>, value)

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
        options = DebugOption.entries.filterTo(LinkedHashSet()) { stored[key(it)] == true },
    )

    private fun key(option: DebugOption) = booleanPreferencesKey(option.id)

    private companion object {
        const val TAG = "DebugOptions"
        val MAIN = booleanPreferencesKey("on")
    }
}
