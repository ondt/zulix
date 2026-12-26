package dev.ondt.zulix.ui.home

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dev.ondt.zulix.core.session.InboxView
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the Inbox shows and what's folded in it and in the list of channels, kept on this phone for each account. The web app keeps
 * them in the browser's local storage ("inbox-filters" and "inbox_collapsed_containers" in
 * inbox_ui.ts), so they aren't Zulip settings and aren't shared with your other devices.
 */
@Singleton
class InboxSettings @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.INBOX]

    fun view(account: Account): Flow<InboxView> = store.flow { InboxView.of(it[viewKey(account.key)]) }

    fun changeView(account: Account, change: (InboxView) -> InboxView) = store.change {
        val key = viewKey(account.key)
        it[key] = change(InboxView.of(it[key])).key
    }

    /**
     * The sections and channels whose rows are folded away, by their keys in the list. As in the web
     * app, they stay so until you unfold them, whatever arrives. Null for a moment at startup.
     */
    fun folded(account: Account, scope: CoroutineScope): StateFlow<Set<String>?> {
        fun of(all: Preferences?) = all?.let { it[foldedKey(account.key)].orEmpty() }
        return store.all.map(::of).stateIn(scope, SharingStarted.Eagerly, of(store.all.value))
    }

    /** The same as they are now. */
    fun foldedNow(account: Account): Set<String> = store.all.value?.get(foldedKey(account.key)).orEmpty()

    fun setFolded(account: Account, items: Set<String>, isFolded: Boolean) =
        changeFolded(account) { if (isFolded) it + items else it - items }

    fun changeFolded(account: Account, change: (Set<String>) -> Set<String>) = store.change {
        val key = foldedKey(account.key)
        it[key] = change(it[key].orEmpty())
    }

    suspend fun delete(account: AccountKey) {
        store.change {
            it -= foldedKey(account)
            it -= viewKey(account)
        }
        store.save()
    }

    private fun foldedKey(account: AccountKey) = stringSetPreferencesKey("folded ${account.name}")

    private fun viewKey(account: AccountKey) = stringPreferencesKey("filter ${account.name}")
}
