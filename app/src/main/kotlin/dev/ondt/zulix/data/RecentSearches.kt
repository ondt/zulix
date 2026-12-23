package dev.ondt.zulix.data

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.Search
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** What you searched for, in every message or only in [scope]: a conversation or a channel. */
@Serializable
data class RecentSearch(val search: Search, val scope: Narrow? = null) {
    /** Keeps it out of logs. */
    override fun toString() = "RecentSearch"
}

/**
 * What you last searched for, for each account, the newest first. Only on this phone, not in its
 * backups (data_extraction_rules.xml), and gone when you log out.
 */
@Singleton
class RecentSearches @Inject constructor(@ApplicationContext context: Context) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("recent_searches") }

    fun of(account: Account): Flow<List<RecentSearch>> = store.data.map { read(it[key(account)]) }.catch {
        if (it !is IOException) throw it
        Log.w(TAG, "Couldn't read the recent searches", it)
        emit(emptyList())
    }

    /** Puts [search] first, once, and forgets the oldest past [MAX]. */
    suspend fun add(account: Account, search: RecentSearch) = change(account) { (listOf(search) + (it - search)).take(MAX) }

    suspend fun remove(account: Account, searches: List<RecentSearch>) = change(account) { it - searches.toSet() }

    /** Puts back [searches], as they were before [remove], below those made since. */
    suspend fun restore(account: Account, searches: List<RecentSearch>) = change(account) { (it - searches.toSet() + searches).take(MAX) }

    suspend fun clear(account: Account) = change(account) { emptyList() }

    private suspend fun change(account: Account, change: (List<RecentSearch>) -> List<RecentSearch>) {
        try {
            store.edit { saved ->
                val key = key(account)
                val searches = change(read(saved[key]))
                if (searches.isEmpty()) saved.remove(key) else saved[key] = Json.encodeToString(searches)
            }
        } catch (e: IOException) {
            Log.w(TAG, "Couldn't save the recent searches", e)
        }
    }

    private fun read(saved: String?): List<RecentSearch> = try {
        saved?.let { Json.decodeFromString<List<RecentSearch>>(it) }.orEmpty()
    } catch (_: IllegalArgumentException) {
        emptyList() // from a version that kept them differently
    }

    private fun key(account: Account) = stringPreferencesKey("${account.realmUrl} ${account.userId}")

    private companion object {
        const val TAG = "RecentSearches"
        const val MAX = 10
    }
}
