package dev.ondt.zulix.ui.home

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dev.ondt.zulix.core.recent.FolderFilter
import dev.ondt.zulix.core.recent.RecentSort
import dev.ondt.zulix.core.recent.RecentSortBy
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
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
class RecentSettings @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.RECENT]

    /** Starts once they're read. */
    fun filters(account: Account): Flow<SavedRecentFilters> {
        val keys = Keys(account.key)
        return store.flow { read(it, keys) }
    }

    fun change(account: Account, change: (SavedRecentFilters) -> SavedRecentFilters) = store.change {
        val keys = Keys(account.key)
        write(it, keys, change(read(it, keys)))
    }

    /** Takes back what narrows the list down, not what the list is. */
    fun resetFilters(account: Account) = change(account) { SavedRecentFilters(it.includeDms, it.showsMuted, it.sort) }

    /** Takes back what the list is, not what narrows it down. */
    fun resetView(account: Account) = change(account) {
        val standard = SavedRecentFilters()
        it.copy(includeDms = standard.includeDms, showsMuted = standard.showsMuted, sort = standard.sort)
    }

    suspend fun delete(account: AccountKey) {
        store.change { saved -> Keys(account).all.forEach { saved.remove(it) } }
        store.save()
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

    private class Keys(account: AccountKey) {
        val includeDms = booleanPreferencesKey("include_dms ${account.name}")
        val showsMuted = booleanPreferencesKey("shows_muted ${account.name}")
        val unread = booleanPreferencesKey("unread ${account.name}")
        val followed = booleanPreferencesKey("followed ${account.name}")
        val participated = booleanPreferencesKey("participated ${account.name}")
        val folder = intPreferencesKey("folder ${account.name}")
        val sort = stringPreferencesKey("sort ${account.name}")
        val descending = stringSetPreferencesKey("descending ${account.name}")

        val all = listOf(includeDms, showsMuted, unread, followed, participated, folder, sort, descending)
    }
}
