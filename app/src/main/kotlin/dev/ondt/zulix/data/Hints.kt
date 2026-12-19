package dev.ondt.zulix.data

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** One-time hints you dismissed, kept on this phone. */
@Singleton
class Hints @Inject constructor(@ApplicationContext context: Context) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("hints") }

    /** The one about "Send mobile notifications even if I'm online" being off. */
    val isPushesWhileOnlineDismissed: Flow<Boolean> = store.data.map { it[PUSHES_WHILE_ONLINE] == true }

    suspend fun dismissPushesWhileOnline() {
        store.edit { it[PUSHES_WHILE_ONLINE] = true }
    }

    private companion object {
        val PUSHES_WHILE_ONLINE = booleanPreferencesKey("pushes_while_online")
    }
}
