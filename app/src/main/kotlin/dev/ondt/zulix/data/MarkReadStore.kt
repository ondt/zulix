package dev.ondt.zulix.data

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.ondt.zulix.core.model.MarkReadOnScroll
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Settings' "Automatically mark messages as read", for each account, kept on this phone only.
 * The account's own web app setting stays as it is, so other devices aren't affected; "Same as
 * desktop" only follows it.
 */
@Singleton
class MarkReadStore @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.MARK_READ]

    private fun of(account: Account) = store.flow { MarkReadOnScroll.fromStored(it[key(account)]) ?: MarkReadOnScroll.DEFAULT }

    /** Gives [session] the choice kept for [account]. Before any screen can show a feed. */
    suspend fun restore(session: ZulipSession, account: Account) = session.setMarkReadOnScroll(of(account).first())

    /** Tells [session] every change. Runs until cancelled. */
    suspend fun keep(session: ZulipSession, account: Account) = of(account).collect(session::setMarkReadOnScroll)

    fun choose(account: Account, policy: MarkReadOnScroll) = store.change { it[key(account)] = policy.stored }

    /** Whether a message counts as read only once all of its height was on the screen. The same for all accounts. */
    val needsWhole: StateFlow<Boolean> = store.state { it[NEEDS_WHOLE] ?: true }

    fun setNeedsWhole(needsWhole: Boolean) = store.change { it[NEEDS_WHOLE] = needsWhole }

    private fun key(account: Account) = stringPreferencesKey(account.key.name)

    private companion object {
        val NEEDS_WHOLE = booleanPreferencesKey("needs_whole")
    }
}
