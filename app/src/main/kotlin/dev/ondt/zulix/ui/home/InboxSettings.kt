package dev.ondt.zulix.ui.home

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.session.InboxView
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the Inbox shows and what's folded in it and in the list of channels, kept on this phone for each account. The web app keeps
 * them in the browser's local storage ("inbox-filters" and "inbox_collapsed_containers" in
 * inbox_ui.ts), so they aren't Zulip settings and aren't shared with your other devices.
 */
@Singleton
class InboxSettings @Inject constructor(@ApplicationContext context: Context, @AppScope private val scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("inbox_view") }

    fun view(account: Account): Flow<InboxView> = store.data.map { InboxView.of(it[key(account)]) }.distinctUntilChanged()

    fun changeView(account: Account, change: (InboxView) -> InboxView) {
        scope.launch { store.edit { it[key(account)] = change(InboxView.of(it[key(account)])).key } }
    }

    /** By the names of their keys, or null for a moment at startup. */
    private val allFolded = MutableStateFlow<Map<String, Set<String>>?>(null)

    init {
        scope.launch {
            val saved = store.data.first().asMap()
            allFolded.value = saved.keys.filter { it.name.startsWith(FOLDED) }.associate { key ->
                key.name to (saved[key] as? Set<*>).orEmpty().filterIsInstance<String>().toSet() - NO_LONGER_FOLDED
            }
            allFolded.filterNotNull().drop(1).collect { all ->
                store.edit { for ((name, folded) in all) it[stringSetPreferencesKey(name)] = folded }
            }
        }
    }

    /**
     * The sections and channels whose rows are folded away, by their keys in the list. As in the web
     * app, they stay so until you unfold them, whatever arrives. Null for a moment at startup.
     */
    fun folded(account: Account, scope: CoroutineScope): StateFlow<Set<String>?> {
        fun of(all: Map<String, Set<String>>?) = all?.let { it[foldedKey(account)].orEmpty() }
        return allFolded.map(::of).stateIn(scope, SharingStarted.Eagerly, of(allFolded.value))
    }

    /** Shows at once and is saved in the background. */
    fun setFolded(account: Account, items: Set<String>, isFolded: Boolean) = allFolded.update { all ->
        all?.let {
            val folded = it[foldedKey(account)].orEmpty()
            it + (foldedKey(account) to if (isFolded) folded + items else folded - items)
        }
    }

    suspend fun delete(account: AccountKey) {
        allFolded.first { it != null } // or it would be read again from before
        allFolded.update { it?.minus("$FOLDED${account.name}") }
        store.edit {
            it -= stringSetPreferencesKey("$FOLDED${account.name}")
            it -= stringPreferencesKey("filter ${account.name}")
        }
    }

    private fun foldedKey(account: Account) = "$FOLDED${account.key.name}"

    private fun key(account: Account) = stringPreferencesKey("filter ${account.key.name}")

    private companion object {
        const val FOLDED = "folded "

        /** The Inbox's direct messages, in what earlier versions saved. */
        const val NO_LONGER_FOLDED = "direct"
    }
}
