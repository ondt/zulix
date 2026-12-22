package dev.ondt.zulix.ui.feed

import android.content.Context
import androidx.annotation.StringRes
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** Where the message menu's row of reactions comes from. [id] is what's saved. */
enum class QuickReactions(val id: String, @param:StringRes val title: Int, @param:StringRes val summary: Int? = null) {
    /** The web app's short list. */
    DEFAULT("default", R.string.quick_reactions_default),

    /** The ones you react with. */
    YOURS("yours", R.string.quick_reactions_yours, R.string.quick_reactions_yours_summary),

    /** The ones everybody reacts with, you included, in the messages this phone has. */
    EVERYONES("everyone", R.string.quick_reactions_everyone, R.string.quick_reactions_everyone_summary),

    /** The ones you chose, for each account, because an organization's own emoji are only there. */
    CUSTOM("custom", R.string.quick_reactions_custom, R.string.quick_reactions_custom_summary),
    ;

    companion object {
        /** With the button for all emoji, what fits in one row on a phone 360 dp wide. */
        const val COUNT = 6
    }
}

/** What the menu of a message shows first. Kept on this phone. */
@Singleton
class MessageMenu @Inject constructor(@ApplicationContext context: Context, @AppScope private val scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("message_menu") }

    private val _reactions = MutableStateFlow(QuickReactions.DEFAULT)
    val reactions: StateFlow<QuickReactions> = _reactions.asStateFlow()

    private val _tiles = MutableStateFlow(MessageAction.defaultTiles)

    /** The actions shown as tiles, in order. It may be empty. */
    val tiles: StateFlow<List<MessageAction>> = _tiles.asStateFlow()

    private val _custom = MutableStateFlow<List<Emoji>?>(null)

    /** The emoji chosen for [QuickReactions.CUSTOM] in this account, or null if none ever were. */
    val custom: StateFlow<List<Emoji>?> = _custom.asStateFlow()

    private val _quickReactions = MutableStateFlow(Emoji.popular)

    /** The row itself, worked out ahead so the menu opens with it. */
    val quickReactions: StateFlow<List<Emoji>> = _quickReactions.asStateFlow()

    /** Goes up when the reactions may have changed. */
    private val refreshes = MutableStateFlow(0)

    init {
        scope.launch {
            val saved = try {
                store.data.first()
            } catch (_: IOException) {
                return@launch // the defaults
            }
            QuickReactions.entries.find { it.id == saved[REACTIONS] }?.let { _reactions.value = it }
            saved[TILES]?.let { _tiles.value = parseTiles(it) }
        }
    }

    fun choose(reactions: QuickReactions) {
        _reactions.value = reactions
        scope.launch { store.edit { it[REACTIONS] = _reactions.value.id } }
    }

    fun chooseTiles(tiles: List<MessageAction>) {
        _tiles.value = tiles.distinct().take(MessageAction.MAX_TILES)
        scope.launch { store.edit { it[TILES] = _tiles.value.joinToString(",") { tile -> tile.id } } }
    }

    /** Chooses the emoji of [QuickReactions.CUSTOM] for [account]. */
    fun chooseCustom(emoji: List<Emoji>, account: Account) {
        _custom.value = emoji.distinct().take(QuickReactions.COUNT)
        scope.launch { store.edit { it[customKey(account)] = Json.encodeToString(_custom.value.orEmpty().map(::SavedEmoji)) } }
    }

    /**
     * What the row shows for [reactions]. The default set fills up the most used ones, but not the
     * ones you chose, unless you never did.
     */
    suspend fun emoji(reactions: QuickReactions, session: ZulipSession): List<Emoji> = when (reactions) {
        QuickReactions.DEFAULT -> Emoji.popular
        QuickReactions.YOURS -> session.mostUsedEmoji(everyone = false) + Emoji.popular
        QuickReactions.EVERYONES -> session.mostUsedEmoji(everyone = true) + Emoji.popular
        QuickReactions.CUSTOM -> _custom.value?.let { session.usableEmoji(it) } ?: Emoji.popular
    }.distinct().take(QuickReactions.COUNT)

    /** Counts the reactions again, for the next time a menu opens. */
    fun refresh() = refreshes.update { it + 1 }

    /** Keeps [quickReactions] up to date with [session]'s messages and emoji. Runs until cancelled. */
    suspend fun follow(session: ZulipSession, account: Account) = try {
        _custom.value = try {
            store.data.first()[customKey(account)]?.let { Json.decodeFromString<List<SavedEmoji>>(it) }?.map { it.emoji }
        } catch (_: IOException) {
            null
        } catch (_: SerializationException) {
            null // from a version that kept them differently
        }
        val organizations = session.state.map { it?.customEmoji }.distinctUntilChanged()
        combine(reactions, _custom, session.emojiPicks, organizations, refreshes) { reactions, _, _, _, _ -> reactions }
            .collectLatest { _quickReactions.value = emoji(it, session) }
    } finally {
        _custom.value = null
        _quickReactions.value = Emoji.popular
    }

    @Serializable
    private data class SavedEmoji(val type: String, val code: String, val name: String) {
        constructor(emoji: Emoji) : this(emoji.type, emoji.code, emoji.name)

        val emoji get() = Emoji(type, code, name)
    }

    internal companion object {
        private val REACTIONS = stringPreferencesKey("quick_reactions")
        private val TILES = stringPreferencesKey("tiles")
        private fun customKey(account: Account) = stringPreferencesKey("custom_reactions ${account.realmUrl} ${account.userId}")

        /** Skips actions this version doesn't have, for example after going back to an older one. */
        fun parseTiles(saved: String): List<MessageAction> =
            saved.split(',').mapNotNull { id -> MessageAction.choosable.find { it.id == id } }.distinct().take(MessageAction.MAX_TILES)
    }
}
