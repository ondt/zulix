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
 * TODO: Only one of these will stay. Then this enum, its half of [SearchLooks] and SearchStartRow in the settings go.
 *  Without ROWS, so do NarrowBy and the limit of the recent searches in SearchStart.kt. Without CHIPS, StartPage keeps
 *  the branches of ROWS.
 */
enum class SearchStart {
    /** The last few recent searches, then a row for each way to narrow the search. */
    ROWS,

    /** The ways to narrow the search as chips under the field, then every recent search. */
    CHIPS,
}

/**
 * How search shows what it found.
 *
 * TODO: Only one of these will stay. Then this enum, its half of [SearchLooks] and SearchResultsRow in the settings go.
 *  Without FEED, so do FeedItem.Posted.hasLineAbove and what [dev.ondt.zulix.ui.feed.FoundFeed] does in MessageList.
 *  Without CARDS, so do FoundCards.kt and Excerpt.kt in the core.
 */
enum class SearchResults {
    /** Like a feed, the newest at the bottom, with one topic bar for neighbors of the same conversation. */
    FEED,

    /** A card for each conversation with its newest matches, the newest on top. */
    CARDS,
}

/** The chosen [SearchStart] and [SearchResults], kept on this phone. */
@Singleton
class SearchLooks @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.SEARCH_LOOK]

    val start: StateFlow<SearchStart> = store.state { saved -> SearchStart.entries.find { it.name == saved[START] } ?: SearchStart.CHIPS }

    val results: StateFlow<SearchResults> =
        store.state { saved -> SearchResults.entries.find { it.name == saved[RESULTS] } ?: SearchResults.CARDS }

    fun choose(start: SearchStart) = store.change { it[START] = start.name }

    fun choose(results: SearchResults) = store.change { it[RESULTS] = results.name }

    private companion object {
        val START = stringPreferencesKey("start")
        val RESULTS = stringPreferencesKey("results")
    }
}

@HiltViewModel
class SearchLookViewModel @Inject constructor(private val looks: SearchLooks) : ViewModel() {
    val start: StateFlow<SearchStart> = looks.start
    val results: StateFlow<SearchResults> = looks.results

    fun choose(start: SearchStart) = looks.choose(start)
    fun choose(results: SearchResults) = looks.choose(results)
}
