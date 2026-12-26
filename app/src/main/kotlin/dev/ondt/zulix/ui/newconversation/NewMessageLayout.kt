package dev.ondt.zulix.ui.newconversation

import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** How New message lists channels and people. */
enum class NewMessageLayout {
    /** All together, the last used first. */
    ONE_LIST,

    /** Each kind under its title, by name. */
    SECTIONS,
}

/** The [NewMessageLayout] you chose, kept on this phone. */
@Singleton
class NewMessageLayouts @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.NEW_MESSAGE]

    val chosen: StateFlow<NewMessageLayout> =
        store.state { saved -> NewMessageLayout.entries.find { it.name == saved[LAYOUT] } ?: NewMessageLayout.ONE_LIST }

    fun choose(layout: NewMessageLayout) = store.change { it[LAYOUT] = layout.name }

    private companion object {
        val LAYOUT = stringPreferencesKey("layout")
    }
}

@HiltViewModel
class NewMessageLayoutViewModel @Inject constructor(private val layouts: NewMessageLayouts) : ViewModel() {
    val chosen: StateFlow<NewMessageLayout> = layouts.chosen

    fun choose(layout: NewMessageLayout) = layouts.choose(layout)
}
