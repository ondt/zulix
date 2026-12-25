package dev.ondt.zulix.ui.home

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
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
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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

/** Kept on this phone for each account, as the web app keeps them in the browser for each organization. */
@Singleton
class RecentSettings @Inject constructor(@ApplicationContext context: Context, @AppScope scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("recent_view") }

    /** By [AccountKey.name], those of accounts that changed any. Null for a moment at startup. */
    private val all = MutableStateFlow<Map<String, SavedRecentFilters>?>(null)

    init {
        scope.launch {
            val saved = store.data.first()
            all.value = saved.asMap().keys.map { it.name }.filter { it.startsWith("$SORT ") }.map { it.removePrefix("$SORT ") }
                .associateWith { read(saved, Keys(it)) }
            all.filterNotNull().drop(1).collect { all ->
                store.edit { for ((account, filters) in all) write(it, Keys(account), filters) }
            }
        }
    }

    /** Starts once they're read. Changes show at once and are saved in the background. */
    fun filters(account: Account): Flow<SavedRecentFilters> =
        all.filterNotNull().map { it[account.key.name] ?: SavedRecentFilters() }.distinctUntilChanged()

    fun change(account: Account, change: (SavedRecentFilters) -> SavedRecentFilters) = all.update {
        it?.plus(account.key.name to change(it[account.key.name] ?: SavedRecentFilters()))
    }

    /** Takes back what narrows the list down, not what the list is. */
    fun resetFilters(account: Account) = change(account) { SavedRecentFilters(it.includeDms, it.showsMuted, it.sort) }

    suspend fun delete(account: AccountKey) {
        all.first { it != null } // or they would be read again from before
        all.update { it?.minus(account.name) }
        store.edit { saved -> Keys(account.name).all.forEach { saved -= it } }
    }

    private fun read(saved: Preferences, keys: Keys) = SavedRecentFilters(
        includeDms = saved[keys.includeDms] ?: false,
        showsMuted = saved[keys.showsMuted] ?: false,
        unread = saved[keys.unread] ?: false,
        followed = saved[keys.followed] ?: false,
        participated = saved[keys.participated] ?: false,
        folder = saved[keys.folder] ?: FolderFilter.Any.value,
        sort = RecentSort(
            by = RecentSortBy.of(saved[keys.sort]),
            descending = saved[keys.descending]?.let { names -> RecentSortBy.entries.filterTo(HashSet()) { it.key in names } }
                ?: RecentSort().descending,
        ),
    )

    private fun write(saved: MutablePreferences, keys: Keys, filters: SavedRecentFilters) {
        saved[keys.includeDms] = filters.includeDms
        saved[keys.showsMuted] = filters.showsMuted
        saved[keys.unread] = filters.unread
        saved[keys.followed] = filters.followed
        saved[keys.participated] = filters.participated
        saved[keys.folder] = filters.folder
        saved[keys.sort] = filters.sort.by.key
        saved[keys.descending] = filters.sort.descending.mapTo(HashSet(), RecentSortBy::key)
    }

    private class Keys(account: String) {
        val includeDms = booleanPreferencesKey("include_dms $account")
        val showsMuted = booleanPreferencesKey("shows_muted $account")
        val unread = booleanPreferencesKey("unread $account")
        val followed = booleanPreferencesKey("followed $account")
        val participated = booleanPreferencesKey("participated $account")
        val folder = intPreferencesKey("folder $account")
        val sort = stringPreferencesKey("$SORT $account")
        val descending = stringSetPreferencesKey("descending $account")

        val all = listOf(includeDms, showsMuted, unread, followed, participated, folder, sort, descending)
    }

    private companion object {
        const val SORT = "sort"
    }
}
