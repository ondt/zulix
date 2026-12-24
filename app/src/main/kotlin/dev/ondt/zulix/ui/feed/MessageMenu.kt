package dev.ondt.zulix.ui.feed

import android.content.Context
import androidx.annotation.StringRes
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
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
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Where the message menu's row of reactions comes from. [id] is what's saved. */
enum class QuickReactions(val id: String, @param:StringRes val title: Int) {
    /** The web app's short list. */
    DEFAULT("default", R.string.quick_reactions_default),

    /** The ones you react with. */
    YOURS("yours", R.string.quick_reactions_yours),

    /** The ones everybody reacts with, you included, in the messages this phone has. */
    EVERYONES("everyone", R.string.quick_reactions_everyone),

    /** The ones you chose, for each account, because an organization's own emoji are only there. */
    CUSTOM("custom", R.string.quick_reactions_custom),
    ;

    companion object {
        /** With the button for all emoji, what fits in one row on a phone 360 dp wide. */
        const val COUNT = 6

        /** What [CUSTOM] shows where nothing was chosen: the keycaps 1 to [COUNT], by their names on the server. */
        val placeholders = listOf("one", "two", "three", "four", "five", "six")
            .mapIndexed { i, name -> Emoji(Emoji.UNICODE, "003${i + 1}-20e3", name) }
    }
}

/** One of the [QuickReactions.CUSTOM] ones: [shown] is a placeholder while the organization doesn't have the [chosen] one. */
data class CustomReaction(val chosen: Emoji, val shown: Emoji)

/** What the menu of a message shows first. Kept on this phone. */
@Singleton
class MessageMenu @Inject constructor(@ApplicationContext context: Context, @AppScope private val scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("message_menu") }

    private val _reactions = MutableStateFlow(QuickReactions.DEFAULT)
    val reactions: StateFlow<QuickReactions> = _reactions.asStateFlow()

    private val _tiles = MutableStateFlow(MessageAction.defaultTiles)

    /** The actions shown as tiles, in order. It may be empty. */
    val tiles: StateFlow<List<MessageAction>> = _tiles.asStateFlow()

    val loading = scope.launch {
        val saved = try {
            store.data.first()
        } catch (_: IOException) {
            return@launch // the defaults
        }
        QuickReactions.entries.find { it.id == saved[REACTIONS] }?.let { _reactions.value = it }
        saved[TILES]?.let { _tiles.value = parseTiles(it) }
    }

    fun choose(reactions: QuickReactions) {
        _reactions.value = reactions
        scope.launch { store.edit { it[REACTIONS] = _reactions.value.id } }
    }

    fun chooseTiles(tiles: List<MessageAction>) {
        _tiles.value = tiles.distinct().take(MessageAction.MAX_TILES)
        scope.launch { store.edit { it[TILES] = _tiles.value.joinToString(",") { tile -> tile.id } } }
    }

    internal suspend fun saved(key: Preferences.Key<String>): String? = try {
        store.data.first()[key]
    } catch (_: IOException) {
        null
    }

    internal suspend fun save(key: Preferences.Key<String>, value: String) {
        try {
            store.edit { it[key] = value }
        } catch (_: IOException) {
            // Until the app ends, it's as chosen.
        }
    }

    internal companion object {
        private val REACTIONS = stringPreferencesKey("quick_reactions")
        private val TILES = stringPreferencesKey("tiles")

        /** Skips actions this version doesn't have, for example after going back to an older one. */
        fun parseTiles(saved: String): List<MessageAction> =
            saved.split(',').mapNotNull { id -> MessageAction.choosable.find { it.id == id } }.distinct().take(MessageAction.MAX_TILES)
    }
}

/** The message menu's row of reactions in one account. */
class ReactionRow(
    private val menu: MessageMenu,
    private val session: ZulipSession,
    account: AccountKey,
    /** For saving, which goes on after the login ends. */
    private val scope: CoroutineScope,
) {
    private val customKey = stringPreferencesKey("custom_reactions ${account.name}")
    private val countedKey = stringPreferencesKey("counted_reactions ${account.name}")

    private val _custom = MutableStateFlow<List<Emoji>?>(null)

    /** The emoji chosen for [QuickReactions.CUSTOM] in this account, always [QuickReactions.COUNT], or null until they're read. */
    val custom: StateFlow<List<Emoji>?> = _custom.asStateFlow()

    private val _now = MutableStateFlow(Emoji.popular)

    /** The row itself, worked out ahead so the menu opens with it. */
    val now: StateFlow<List<Emoji>> = _now.asStateFlow()

    /** Goes up when the reactions may have changed. */
    private val refreshes = MutableStateFlow(0)

    /** Chooses the emoji of [QuickReactions.CUSTOM] in this account. Placeholders fill them up if there are too few. */
    fun chooseCustom(emoji: List<Emoji>) {
        _custom.value = filledUp(emoji)
        scope.launch { menu.save(customKey, Json.encodeToString(_custom.value.orEmpty().map(::SavedEmoji))) }
    }

    /** What the row shows for [reactions]. The default set fills up the most used ones, placeholders the ones you chose. */
    suspend fun emoji(reactions: QuickReactions): List<Emoji> = when (reactions) {
        QuickReactions.DEFAULT -> Emoji.popular
        QuickReactions.YOURS -> row(session.mostUsedEmoji(everyone = false))
        QuickReactions.EVERYONES -> row(session.mostUsedEmoji(everyone = true))
        QuickReactions.CUSTOM -> customReactions(_custom.value ?: QuickReactions.placeholders).map { it.shown }
    }

    /**
     * What to show for the [chosen] ones. One the organization doesn't have stays chosen, as the
     * session may only not know it yet.
     */
    suspend fun customReactions(chosen: List<Emoji>): List<CustomReaction> {
        val usable = session.usableEmoji(chosen).associateBy { it }
        // By code, so that each keeps its placeholder when they're reordered.
        val standIns = (chosen - usable.keys).sortedBy { it.code }.zip(QuickReactions.placeholders - usable.keys).toMap()
        return chosen.map { CustomReaction(it, usable[it] ?: standIns.getValue(it)) }
    }

    private fun filledUp(custom: List<Emoji>) =
        (custom.distinct().take(QuickReactions.COUNT) + QuickReactions.placeholders).distinct().take(QuickReactions.COUNT)

    private fun row(mostUsed: List<Emoji>) = (mostUsed + Emoji.popular).distinct().take(QuickReactions.COUNT)

    /** Has the reactions counted again if that's due, for the next time a menu opens. */
    fun refresh() = refreshes.update { it + 1 }

    /**
     * Keeps [now] up to date with the session's messages and emoji. Counting goes over every
     * saved reaction, so what was last counted shows, across starts too, and is counted again
     * at most once in [COUNT_AGAIN], a moment after what asked for it. Runs until cancelled.
     */
    suspend fun follow() {
        // Those from a version that kept them differently start over.
        fun <T> read(json: String?, read: (String) -> T): T? = try {
            json?.let(read)
        } catch (_: SerializationException) {
            null
        }
        val custom = read(menu.saved(customKey)) { Json.decodeFromString<List<SavedEmoji>>(it) }?.map { it.emoji }
        _custom.value = filledUp(custom.orEmpty())
        var counted = read(menu.saved(countedKey)) { Json.decodeFromString<Counted>(it) }
        val organizations = session.state.map { it?.customEmoji }.distinctUntilChanged()
        combine(menu.reactions, _custom, organizations, refreshes) { reactions, _, _, _ -> reactions }.collectLatest { reactions ->
            if (reactions != QuickReactions.YOURS && reactions != QuickReactions.EVERYONES) {
                _now.value = emoji(reactions)
                return@collectLatest
            }
            counted?.takeIf { it.reactions == reactions.id }?.let { last ->
                _now.value = row(session.usableEmoji(last.emoji.map { it.emoji }))
                if (System.currentTimeMillis() - last.at in 0..<COUNT_AGAIN.inWholeMilliseconds) return@collectLatest
                delay(COUNT_DELAY)
            }
            val emoji = emoji(reactions)
            _now.value = emoji
            val now = Counted(reactions.id, System.currentTimeMillis(), emoji.map(::SavedEmoji)).also { counted = it }
            menu.save(countedKey, Json.encodeToString(now))
        }
    }

    /** What [follow] last counted, for the [QuickReactions] with this ID. */
    @Serializable
    private data class Counted(val reactions: String, val at: Long, val emoji: List<SavedEmoji>)

    @Serializable
    private data class SavedEmoji(val type: String, val code: String, val name: String) {
        constructor(emoji: Emoji) : this(emoji.type, emoji.code, emoji.name)

        val emoji get() = Emoji(type, code, name)
    }

    private companion object {
        /** How often the reactions are counted at most, and how long after what asked for it. */
        val COUNT_AGAIN = 10.minutes
        val COUNT_DELAY = 5.seconds
    }
}
