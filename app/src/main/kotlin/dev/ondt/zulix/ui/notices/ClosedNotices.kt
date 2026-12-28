package dev.ondt.zulix.ui.notices

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

/** When notices were last closed in each account, by their IDs, in milliseconds since the epoch. Only on this phone. */
@Singleton
class ClosedNotices @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.OPENING]

    /** Whether it was less than [CLOSED_FOR] ago. The phone's clock may have been set back since. */
    fun isClosed(account: AccountKey, id: String): Boolean {
        val at = store.all.value?.let { read(it, account)[id] } ?: return false
        return (System.currentTimeMillis() - at).milliseconds.absoluteValue < CLOSED_FOR
    }

    fun onClosed(account: AccountKey, id: String) = store.change { saved ->
        val all = read(saved, account) + (id to System.currentTimeMillis())
        saved[key(account)] = all.entries.joinToString(",") { "${it.key}:${it.value}" }
    }

    suspend fun delete(account: AccountKey) {
        store.change { it -= key(account) }
        store.save()
    }

    private fun read(saved: Preferences, account: AccountKey): Map<String, Long> =
        saved[key(account)].orEmpty().split(',').mapNotNull { entry ->
            entry.substringAfter(':', "").toLongOrNull()?.let { entry.substringBefore(':') to it }
        }.toMap()

    private fun key(account: AccountKey) = stringPreferencesKey("closed_notices ${account.name}")

    private companion object {
        val CLOSED_FOR = 24.hours
    }
}
