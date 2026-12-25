package dev.ondt.zulix.ui.theme

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Whether the theme has Material's expressive motion, as it does until it's turned off, or the standard one. Kept on this phone. */
@Singleton
class BouncyAnimations @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.BOUNCY_ANIMATIONS]

    val isOn: StateFlow<Boolean> = store.state { it[IS_ON] ?: true }

    fun set(isOn: Boolean) = store.change { it[IS_ON] = isOn }

    private companion object {
        val IS_ON = booleanPreferencesKey("is_on")
    }
}

@HiltViewModel
class BouncyAnimationsViewModel @Inject constructor(private val animations: BouncyAnimations) : ViewModel() {
    val isOn: StateFlow<Boolean> = animations.isOn

    fun set(isOn: Boolean) = animations.set(isOn)
}
