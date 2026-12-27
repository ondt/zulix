package dev.ondt.zulix.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.model.EmojiPick
import dev.ondt.zulix.core.session.ZulipSession
import kotlinx.coroutines.flow.first
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The emoji you reacted with from this phone, for each account, so "Frequently used"
 * remembers them beyond the messages the app has loaded.
 */
@Singleton
class EmojiPickStore @Inject constructor(@ApplicationContext context: Context) {
    private val store = preferencesStore(context, FILE)

    /** Gives [session] what was kept for [account], then keeps every change. Runs until cancelled. */
    suspend fun keep(session: ZulipSession, account: Account) {
        val key = stringPreferencesKey(account.key.name)
        val saved = store.data.first()[key]?.let {
            try {
                Json.decodeFromString<List<EmojiPick>>(it)
            } catch (_: SerializationException) {
                null // from a version that kept them differently
            }
        }
        session.restoreEmojiPicks(saved.orEmpty())
        session.emojiPicks.collect { picks -> store.edit { it[key] = Json.encodeToString(picks) } }
    }

    /** All of it, for an export. */
    internal suspend fun stored(): Preferences = store.data.first()

    internal companion object {
        const val FILE = "emoji_picks"
    }
}
