package dev.ondt.zulix.ui.feed

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Whether feeds say when messages stay unread there, as they do until it's turned off. Kept on this phone. */
@Singleton
class UnreadNoteSetting @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.UNREAD_NOTE]

    val isOn: StateFlow<Boolean> = store.state { it[IS_ON] ?: true }

    fun set(isOn: Boolean) = store.change { it[IS_ON] = isOn }

    private companion object {
        val IS_ON = booleanPreferencesKey("is_on")
    }
}

@HiltViewModel
class UnreadNoteViewModel @Inject constructor(private val setting: UnreadNoteSetting) : ViewModel() {
    val isOn: StateFlow<Boolean> = setting.isOn

    fun set(isOn: Boolean) = setting.set(isOn)
}
