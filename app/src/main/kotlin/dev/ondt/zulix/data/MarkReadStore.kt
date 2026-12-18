package dev.ondt.zulix.data

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.model.MarkReadOnScroll
import dev.ondt.zulix.core.session.ZulipSession
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Settings' "Automatically mark messages as read", for each account, kept on this phone only.
 * The account's own web app setting stays as it is, so other devices aren't affected; "Same as
 * desktop" only follows it.
 */
@Singleton
class MarkReadStore @Inject constructor(@ApplicationContext context: Context) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("mark_read") }

    private fun key(account: Account) = stringPreferencesKey("${account.realmUrl} ${account.userId}")

    /** Gives [session] the choice kept for [account], if you made one. Before any screen can show a feed. */
    suspend fun restore(session: ZulipSession, account: Account) {
        val saved = try {
            store.data.first()[key(account)]
        } catch (_: IOException) {
            null // the default, rather than no session at all
        }
        MarkReadOnScroll.fromStored(saved)?.let(session::setMarkReadOnScroll)
    }

    /** Keeps every change you make from now on. Runs until cancelled. */
    suspend fun keep(session: ZulipSession, account: Account) {
        val key = key(account)
        session.markReadOnScroll.drop(1).collect { policy -> store.edit { it[key] = policy.stored } }
    }
}
