package dev.ondt.zulix.push

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.data.AppScope
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Whether shortcuts of group conversations shorten people's names (`shortNames`), as you chose on this phone. */
@Singleton
class ShortcutNames @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.SHORTCUT_NAMES]

    val areShort: Flow<Boolean> = store.flow { it[SHORT] ?: true }

    fun setShort(areShort: Boolean) = store.change { it[SHORT] = areShort }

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
