package dev.ondt.zulix.ui.search

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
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
 *  Without CARDS, so do FoundCards.kt, Excerpt.kt in the core and Screen.Feed.opensAtNewest.
 */
enum class SearchResults {
    /** Like a feed, the newest at the bottom, with one topic bar for neighbors of the same conversation. */
    FEED,

    /** A card for each conversation with its newest matches, the newest on top. */
    CARDS,
}

/** The chosen [SearchStart] and [SearchResults], kept on this phone. */
@Singleton
class SearchLooks @Inject constructor(@ApplicationContext context: Context, @AppScope private val scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("search_look") }

    private val _start = MutableStateFlow(SearchStart.CHIPS)
    val start: StateFlow<SearchStart> = _start.asStateFlow()

    private val _results = MutableStateFlow(SearchResults.CARDS)
    val results: StateFlow<SearchResults> = _results.asStateFlow()

    private val loading = scope.launch {
        try {
            val saved = store.data.first()
            SearchStart.entries.find { it.name == saved[START] }?.let { _start.value = it }
            SearchResults.entries.find { it.name == saved[RESULTS] }?.let { _results.value = it }
        } catch (_: IOException) {
            // the defaults
        }
    }

    /** Shows at once and is saved in the background. */
    fun choose(start: SearchStart) {
        scope.launch {
            loading.join() // or it could put the saved one back
            _start.value = start
            store.edit { it[START] = start.name }
        }
    }

    /** The same. */
    fun choose(results: SearchResults) {
        scope.launch {
            loading.join()
            _results.value = results
            store.edit { it[RESULTS] = results.name }
        }
    }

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
