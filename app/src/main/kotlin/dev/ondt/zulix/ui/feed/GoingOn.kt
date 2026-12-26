package dev.ondt.zulix.ui.feed

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** How you go on from a conversation you've read, besides its menu. Kept on this phone. */
@Singleton
class GoingOn @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.GOING_ON]

    /** Whether the button that jumps to the newest message goes to the next unread conversation from there. */
    val hasArrow: StateFlow<Boolean> = store.state { it[ARROW] ?: true }

    fun setArrow(isOn: Boolean) = store.change { it[ARROW] = isOn }

    /** Whether a swipe on a conversation's top bar goes on to the next unread one. */
    val hasSwipe: StateFlow<Boolean> = store.state { it[SWIPE] ?: true }

    fun setSwipe(isOn: Boolean) = store.change { it[SWIPE] = isOn }

    private companion object {
        val ARROW = booleanPreferencesKey("arrow")
        val SWIPE = booleanPreferencesKey("swipe")
    }
}

@HiltViewModel
class GoingOnViewModel @Inject constructor(private val goingOn: GoingOn) : ViewModel() {
    val hasArrow: StateFlow<Boolean> = goingOn.hasArrow

    val hasSwipe: StateFlow<Boolean> = goingOn.hasSwipe

    fun setArrow(isOn: Boolean) = goingOn.setArrow(isOn)
    fun setSwipe(isOn: Boolean) = goingOn.setSwipe(isOn)
}
