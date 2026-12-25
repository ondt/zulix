package dev.ondt.zulix.ui.home

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Whether topics in the Inbox start where their channel's name does, rather than at the margin. Kept on this phone. */
@Singleton
class InboxIndent @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.INBOX_INDENT]

    val isOn: StateFlow<Boolean> = store.state { it[IS_ON] ?: true }

    fun set(isOn: Boolean) = store.change { it[IS_ON] = isOn }

    private companion object {
        val IS_ON = booleanPreferencesKey("is_on")
    }
}

@HiltViewModel
class InboxIndentViewModel @Inject constructor(private val indent: InboxIndent) : ViewModel() {
    val isOn: StateFlow<Boolean> = indent.isOn

    fun set(isOn: Boolean) = indent.set(isOn)
}
