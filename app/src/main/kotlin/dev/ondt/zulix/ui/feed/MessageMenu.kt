package dev.ondt.zulix.ui.feed

import androidx.annotation.StringRes
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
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
class MessageMenu @Inject constructor(stores: ChoiceStores) {
    internal val store = stores[ChoiceFile.MESSAGE_MENU]

    val reactions: StateFlow<QuickReactions> =
        store.state { saved -> QuickReactions.entries.find { it.id == saved[REACTIONS] } ?: QuickReactions.DEFAULT }

    /** The actions shown as tiles, in order. It may be empty. */
    val tiles: StateFlow<List<MessageAction>> = store.state { it[TILES]?.let(::parseTiles) ?: MessageAction.defaultTiles }

    fun choose(reactions: QuickReactions) = store.change { it[REACTIONS] = reactions.id }

    fun chooseTiles(tiles: List<MessageAction>) = store.change {
        it[TILES] = tiles.distinct().take(MessageAction.MAX_TILES).joinToString(",") { tile -> tile.id }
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
class ReactionRow(private val menu: MessageMenu, private val session: ZulipSession, account: AccountKey) {
    private val customKey = stringPreferencesKey("custom_reactions ${account.name}")
    private val countedKey = stringPreferencesKey("counted_reactions ${account.name}")

    /** The emoji chosen for [QuickReactions.CUSTOM] in this account, always [QuickReactions.COUNT]. */
    val custom: Flow<List<Emoji>> = menu.store.flow(::customIn)

    private fun customIn(saved: Preferences?) =
        filledUp(read(saved?.get(customKey)) { Json.decodeFromString<List<SavedEmoji>>(it) }.orEmpty().map { it.emoji })

    private val _now = MutableStateFlow(Emoji.popular)

    /** The row itself, worked out ahead so the menu opens with it. */
    val now: StateFlow<List<Emoji>> = _now.asStateFlow()

    /** Goes up when the reactions may have changed. */
    private val refreshes = MutableStateFlow(0)

    /** Chooses the emoji of [QuickReactions.CUSTOM] in this account. Placeholders fill them up if there are too few. */
    fun chooseCustom(emoji: List<Emoji>) = menu.store.change { it[customKey] = Json.encodeToString(filledUp(emoji).map(::SavedEmoji)) }

    /** Those from a version that kept them differently start over. */
    private fun <T> read(json: String?, read: (String) -> T): T? = try {
        json?.let(read)
    } catch (_: SerializationException) {
        null
    }

    /** What the row shows for [reactions]. The default set fills up the most used ones, placeholders the ones you chose. */
    suspend fun emoji(reactions: QuickReactions): List<Emoji> = when (reactions) {
        QuickReactions.DEFAULT -> Emoji.popular
        QuickReactions.YOURS -> row(session.mostUsedEmoji(everyone = false))
        QuickReactions.EVERYONES -> row(session.mostUsedEmoji(everyone = true))
        QuickReactions.CUSTOM -> customReactions(customIn(menu.store.all.value)).map { it.shown }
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
        var counted = read(menu.store.all.filterNotNull().first()[countedKey]) { Json.decodeFromString<Counted>(it) }
        val organizations = session.state.map { it?.customEmoji }.distinctUntilChanged()
        combine(menu.reactions, custom, organizations, refreshes) { reactions, _, _, _ -> reactions }.collectLatest { reactions ->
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
            menu.store.change { it[countedKey] = Json.encodeToString(now) }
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
