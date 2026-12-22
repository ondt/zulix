package dev.ondt.zulix.data

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.compositionLocalOf
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The switches of the debug page, in its order, all off at first. An entry here is all a new one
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

/** Which [DebugOption]s are on, as of now, for any part of the screen. */
val LocalDebugOptions = compositionLocalOf { emptySet<DebugOption>() }

/** The switches of the debug page. Kept on this phone. */
@Singleton
class DebugOptions @Inject constructor(@ApplicationContext context: Context, @AppScope private val scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("debug") }

    private val _on = MutableStateFlow(emptySet<DebugOption>())
    val on: StateFlow<Set<DebugOption>> = _on.asStateFlow()

    init {
        scope.launch {
            val saved = try {
                store.data.first()
            } catch (_: IOException) {
                return@launch // all off
            }
            _on.update { on -> on + DebugOption.entries.filter { saved[key(it)] == true } }
        }
    }

    operator fun contains(option: DebugOption) = option in on.value

    fun set(option: DebugOption, isOn: Boolean) {
        _on.update { if (isOn) it + option else it - option }
        scope.launch { store.edit { it[key(option)] = option in this@DebugOptions } }
    }

    private fun key(option: DebugOption) = booleanPreferencesKey(option.id)
}
