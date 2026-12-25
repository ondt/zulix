package dev.ondt.zulix.ui.theme

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.data.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** Whether the theme has Material's expressive motion, as it does until it's turned off, or the standard one. Kept on this phone. */
@Singleton
class BouncyAnimations @Inject constructor(@ApplicationContext context: Context, @AppScope private val scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("bouncy_animations") }

    private val _isOn = MutableStateFlow(true)
    val isOn: StateFlow<Boolean> = _isOn.asStateFlow()

    val loading = scope.launch {
        try {
            _isOn.value = store.data.first()[IS_ON] ?: return@launch
        } catch (_: IOException) {
            // the default
        }
    }

    /** Shows at once and is saved in the background. */
    fun set(isOn: Boolean) {
        scope.launch {
            loading.join() // or it could put the saved one back
            _isOn.value = isOn
            store.edit { it[IS_ON] = isOn }
        }
    }

    private companion object {
        val IS_ON = booleanPreferencesKey("is_on")
    }
}

@HiltViewModel
class BouncyAnimationsViewModel @Inject constructor(private val animations: BouncyAnimations) : ViewModel() {
    val isOn: StateFlow<Boolean> = animations.isOn

    fun set(isOn: Boolean) = animations.set(isOn)
}
