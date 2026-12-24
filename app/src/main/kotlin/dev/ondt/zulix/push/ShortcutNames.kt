package dev.ondt.zulix.push

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.data.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private val Context.shortcutNames by preferencesDataStore("shortcut_names")

/** Whether shortcuts of group conversations shorten people's names (`shortNames`), as you chose on this phone. */
@Singleton
class ShortcutNames @Inject constructor(@param:ApplicationContext private val context: Context) {
    val areShort: Flow<Boolean> = context.shortcutNames.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { it[SHORT] ?: true }

    suspend fun setShort(areShort: Boolean) {
        context.shortcutNames.edit { it[SHORT] = areShort }
    }

    private companion object {
        val SHORT = booleanPreferencesKey("short")
    }
}

@HiltViewModel
class ShortcutNamesViewModel @Inject constructor(
    private val names: ShortcutNames,
    private val notifications: MessageNotifications,
    @param:AppScope private val scope: CoroutineScope,
) : ViewModel() {
    val areShort: StateFlow<Boolean> = names.areShort.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Changes the shortcuts there are too, even if the settings are left meanwhile. */
    fun setShort(areShort: Boolean) {
        scope.launch(Dispatchers.IO) {
            names.setShort(areShort)
            notifications.renameShortcuts()
        }
    }
}
