package dev.ondt.zulix.ui.home

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.session.InboxFilter
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The Inbox's filter, kept on this phone for each account. The web app keeps it in the
 * browser's local storage ("inbox-filters" in inbox_ui.ts), so it isn't a Zulip setting and
 * isn't shared with your other devices.
 */
@Singleton
class InboxSettings @Inject constructor(@ApplicationContext context: Context, @AppScope private val scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("inbox_view") }

    fun filter(account: Account): Flow<InboxFilter> =
        store.data.map { InboxFilter.of(it[key(account)]) }.distinctUntilChanged()

    fun setFilter(account: Account, filter: InboxFilter) {
        scope.launch { store.edit { it[key(account)] = filter.key } }
    }

    private fun key(account: Account) = stringPreferencesKey("filter ${account.realmUrl} ${account.userId}")
}
