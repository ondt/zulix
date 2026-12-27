package dev.ondt.zulix.data

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.model.Search
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What you last searched for, for each account, the newest first. Only on this phone, not in its
 * backups (data_extraction_rules.xml), and gone when you log out.
 */
@Singleton
class RecentSearches @Inject constructor(@ApplicationContext context: Context) {
    private val store = preferencesStore(context, FILE)

    fun of(account: Account): Flow<List<Search>> = store.data.map { read(it[key(account)]) }.catch {
        if (it !is IOException) throw it
        Log.w(TAG, "Couldn't read the recent searches", it)
        emit(emptyList())
    }

    /** Puts [search] first, once, and forgets the oldest past [MAX]. */
    suspend fun add(account: Account, search: Search) = change(account) { (listOf(search) + (it - search)).take(MAX) }

    suspend fun remove(account: Account, searches: List<Search>) = change(account) { it - searches.toSet() }

    suspend fun clear(account: Account) = change(account) { emptyList() }

    private suspend fun change(account: Account, change: (List<Search>) -> List<Search>) {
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

    private fun read(saved: String?): List<Search> = try {
        saved?.let { Json.decodeFromString<List<Search>>(it) }.orEmpty()
    } catch (_: IllegalArgumentException) {
        emptyList() // from a version that kept them differently
    }

    private fun key(account: Account) = stringPreferencesKey(account.key.name)

    /** All of it, for an export. */
    internal suspend fun stored(): Preferences = store.data.first()

    companion object {
        internal const val FILE = "recent_searches"
        private const val TAG = "RecentSearches"
        private const val MAX = 10
    }
}
