package dev.ondt.zulix.ui.home

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.recent.FolderFilter
import dev.ondt.zulix.core.recent.RecentSort
import dev.ondt.zulix.core.recent.RecentSortBy
import dev.ondt.zulix.data.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The recent conversations view's choices as the web app keeps them in local storage
 * (recent_view_ui.ts: recent_topic_filters, recent_topic_dropdown_filters and
 * recent_topic_folder_filter): first what the list is, then what narrows it down. The folder stays a number until a
 * realm says whether it exists.
 */
data class SavedRecentFilters(
    val includeDms: Boolean = false,
    val showsMuted: Boolean = false,
    /** The web app forgets it; here it is set in the same place as the other two. */
    val sort: RecentSort = RecentSort(),
    val unread: Boolean = false,
    val followed: Boolean = false,
    val participated: Boolean = false,
    val folder: Int = FolderFilter.Any.value,
)

/** Kept on this phone, whichever account you use, as the web app keeps them in the browser. */
@Singleton
class RecentSettings @Inject constructor(@ApplicationContext context: Context, @AppScope scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("recent_view") }

    private val _filters = MutableStateFlow<SavedRecentFilters?>(null)

    /** Null for a moment at startup. Changes show at once and are saved in the background. */
    val filters: StateFlow<SavedRecentFilters?> = _filters.asStateFlow()

    init {
        scope.launch {
            _filters.value = read(store.data.first())
            _filters.filterNotNull().drop(1).collect { filters ->
                store.edit {
                    it[INCLUDE_DMS] = filters.includeDms
                    it[SHOWS_MUTED] = filters.showsMuted
                    it[UNREAD] = filters.unread
                    it[FOLLOWED] = filters.followed
                    it[PARTICIPATED] = filters.participated
                    it[FOLDER] = filters.folder
                    it[SORT] = filters.sort.by.key
                    it[DESCENDING] = filters.sort.descending.mapTo(HashSet(), RecentSortBy::key)
                }
            }
        }
    }

    fun change(change: (SavedRecentFilters) -> SavedRecentFilters) = _filters.update { it?.let(change) }

    /** Takes back what narrows the list down, not what the list is. */
    fun resetFilters() = change { SavedRecentFilters(it.includeDms, it.showsMuted, it.sort) }

    private fun read(saved: Preferences) = SavedRecentFilters(
        includeDms = saved[INCLUDE_DMS] ?: false,
        showsMuted = saved[SHOWS_MUTED] ?: false,
        unread = saved[UNREAD] ?: false,
        followed = saved[FOLLOWED] ?: false,
        participated = saved[PARTICIPATED] ?: false,
        folder = saved[FOLDER] ?: FolderFilter.Any.value,
        sort = RecentSort(
            by = RecentSortBy.of(saved[SORT]),
            descending =
            saved[DESCENDING]?.let { keys -> RecentSortBy.entries.filterTo(HashSet()) { it.key in keys } } ?: RecentSort().descending,
        ),
    )

    private companion object {
        val INCLUDE_DMS = booleanPreferencesKey("include_dms")
        val SHOWS_MUTED = booleanPreferencesKey("shows_muted")
        val UNREAD = booleanPreferencesKey("unread")
        val FOLLOWED = booleanPreferencesKey("followed")
        val PARTICIPATED = booleanPreferencesKey("participated")
        val FOLDER = intPreferencesKey("folder")
        val SORT = stringPreferencesKey("sort")
        val DESCENDING = stringSetPreferencesKey("descending")
    }
}
