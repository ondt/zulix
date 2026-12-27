package dev.ondt.zulix.ui.search

import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What search opens with.
 *
 * TODO: Only one of these will stay. Then this file and SearchStartRow in the settings go.
 *  Without ROWS, so do NarrowBy and the limit of the recent searches in SearchStart.kt. Without CHIPS, StartPage keeps
 *  the branches of ROWS.
 */
enum class SearchStart {
    /** The last few recent searches, then a row for each way to narrow the search. */
    ROWS,

    /** The ways to narrow the search as chips under the field, then every recent search. */
    CHIPS,
}

/** The chosen [SearchStart], kept on this phone. */
@Singleton
class SearchLooks @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.SEARCH_LOOK]

    val start: StateFlow<SearchStart> = store.state { saved -> SearchStart.entries.find { it.name == saved[START] } ?: SearchStart.CHIPS }

    fun choose(start: SearchStart) = store.change { it[START] = start.name }

    private companion object {
        val START = stringPreferencesKey("start")
    }
}

@HiltViewModel
class SearchLookViewModel @Inject constructor(private val looks: SearchLooks) : ViewModel() {
    val start: StateFlow<SearchStart> = looks.start

    fun choose(start: SearchStart) = looks.choose(start)
}
