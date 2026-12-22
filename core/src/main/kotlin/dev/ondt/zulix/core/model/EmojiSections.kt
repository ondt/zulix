package dev.ondt.zulix.core.model

import kotlinx.serialization.Serializable

/** The emoji picker's sections, in the web app's order. */
enum class EmojiCategory(internal val catalogName: String? = null) {
    FREQUENT,
    SMILEYS("Smileys & Emotion"),
    PEOPLE("People & Body"),
    ANIMALS("Animals & Nature"),
    FOOD("Food & Drink"),
    ACTIVITIES("Activities"),
    TRAVEL("Travel & Places"),
    OBJECTS("Objects"),
    SYMBOLS("Symbols"),
    FLAGS("Flags"),
    CUSTOM,
}

data class EmojiSection(val category: EmojiCategory, val choices: List<EmojiChoice>)

/** Which emoji go in which category, and in what order. Made by tools/generate-emoji-catalog.py. */
internal val emojiCatalog: Map<EmojiCategory, List<String>> by lazy {
    val lines = checkNotNull(EmojiSection::class.java.getResourceAsStream("/emoji/catalog.txt")) { "No emoji catalog" }
        .bufferedReader().use { it.readLines() }.filterNot { it.startsWith("#") || it.isBlank() }
    lines.associate { line ->
        val (name, codes) = line.split('\t')
        EmojiCategory.entries.first { it.catalogName == name } to codes.split(' ')
    }
}

/**
 * Sorts what the server offers into sections. [names] has the standard emoji
 * by code. Empty sections are left out.
 */
fun emojiSections(names: Map<String, List<String>>, custom: List<Emoji>, frequent: List<Emoji>): List<EmojiSection> {
    fun choice(code: String): EmojiChoice? =
        names[code]?.takeIf { it.isNotEmpty() }?.let { EmojiChoice(Emoji(Emoji.UNICODE, code, it.first()), it) }

    val known = emojiCatalog.values.flatMapTo(HashSet()) { it }
    val customChoices = custom.map { EmojiChoice(it, listOf(it.name)) }
    return EmojiCategory.entries.map { category ->
        EmojiSection(
            category,
            when (category) {
                EmojiCategory.FREQUENT -> frequent.mapNotNull { emoji ->
                    if (emoji.type == Emoji.UNICODE) choice(emoji.code) else customChoices.find { it.emoji == emoji }
                }

                EmojiCategory.CUSTOM -> customChoices

                // A newer server can have emoji this catalog has never heard of. They still need a place.
                EmojiCategory.SYMBOLS -> (emojiCatalog.getValue(category) + (names.keys - known)).mapNotNull(::choice)

                else -> emojiCatalog.getValue(category).mapNotNull(::choice)
            },
        )
    }.filter { it.choices.isNotEmpty() }
}

/** Only the whole rows of [rowLength], or everything if that's less than one row. */
fun <T> List<T>.wholeRows(rowLength: Int): List<T> = if (size > rowLength) take(size / rowLength * rowLength) else this

/** Every emoji once, your organization's own first, because they win in a search. */
fun List<EmojiSection>.allChoices(): List<EmojiChoice> = (
    filter { it.category == EmojiCategory.CUSTOM } +
        filter { it.category != EmojiCategory.CUSTOM && it.category != EmojiCategory.FREQUENT }
    ).flatMap { it.choices }

/** One emoji you reacted with from this app, kept beyond the messages the app has loaded. */
@Serializable
data class EmojiPick(val messageId: Long, val type: String, val code: String) {
    val emoji get() = Emoji(type, code, code)
}

/** The web app's picker row, which its scoring counts in. */
const val WEB_EMOJI_ROW = 6

/** As many rows as the web app's "Frequently used" holds. */
const val WEB_FREQUENT_ROWS = 5
private const val OTHERS_WEIGHT = 0.2
private const val OTHERS_CAP = 40.0
private const val POPULAR_BONUS = 2.4

/**
 * The emoji you and the people around you react with, scored the web app's way
 * (web/src/emoji_frequency_data.ts): each message counts once per emoji. One you
 * reacted to with it counts 1, one only others did counts at most 0.2, and all
 * of others' together never add more than 40. Each count loses half a message, so
 * a single use is no habit. The popular emoji get 2.4 more. A row of [rowLength] only
 * starts with an emoji scoring 1.5 or more, and is filled with ones scoring 0.5.
 * At most [rows] rows, five like the web app unless given.
 *
 * [reactions] has the reactions on each message the app knows, by message ID.
 * [picks] are your own reactions from this app. They count for messages that
 * aren't in [reactions], which already says whether you still react there.
 * Unlike the web app, the popular emoji are always included.
 */
fun frequentEmoji(
    reactions: Map<Long, List<Reaction>>,
    selfUserId: Int,
    picks: Collection<EmojiPick> = emptyList(),
    rowLength: Int = WEB_EMOJI_ROW,
    rows: Int = WEB_FREQUENT_ROWS,
): List<Emoji> {
    class Usage(val messages: MutableSet<Long> = HashSet(), val yours: MutableSet<Long> = HashSet())
    val usage = LinkedHashMap<Emoji, Usage>()
    Emoji.popular.forEach { usage[it] = Usage() }
    for ((messageId, onMessage) in reactions) {
        for (reaction in onMessage) {
            val used = usage.getOrPut(reaction.emoji, ::Usage)
            used.messages += messageId
            if (reaction.userId == selfUserId) used.yours += messageId
        }
    }
    for (pick in picks) {
        if (pick.messageId in reactions) continue
        val used = usage.getOrPut(pick.emoji, ::Usage)
        used.messages += pick.messageId
        used.yours += pick.messageId
    }
    fun Usage.others() = messages.size - yours.size
    val weight = minOf(OTHERS_WEIGHT, OTHERS_CAP / usage.values.sumOf { it.others() }.coerceAtLeast(1))
    return usage.entries
        .map { (emoji, used) ->
            emoji to (used.yours.size - 0.5).coerceAtLeast(0.0) + weight * (used.others() - 0.5).coerceAtLeast(0.0) +
                if (emoji in Emoji.popular) POPULAR_BONUS else 0.0
        }
        .sortedByDescending { it.second }
        .take(rows * rowLength)
        .withIndex()
        // Starting another row takes more than joining one.
        .takeWhile { (index, scored) -> scored.second >= if (index % rowLength == 0) 1.5 else 0.5 }
        .map { it.value.first }
}

/**
 * The emoji you react with, the most used first, by the same [reactions] and [picks] as
 * [frequentEmoji], but with nobody else's reactions and nothing extra for the popular emoji.
 */
fun yourMostUsedEmoji(reactions: Map<Long, List<Reaction>>, selfUserId: Int, picks: Collection<EmojiPick> = emptyList()): List<Emoji> {
    val yours = reactions.mapValues { (_, onMessage) -> onMessage.filter { it.userId == selfUserId }.map { it.emoji } }
    return mostUsed(
        yours.entries.map { it.toPair() } + picks.filter { it.messageId !in reactions }.map { it.messageId to listOf(it.emoji) },
    )
}

/** The emoji everyone together has reacted with most in [reactions], where each person's reaction counts the same. */
fun everyonesMostUsedEmoji(reactions: Map<Long, List<Reaction>>): List<Emoji> =
    mostUsed(reactions.map { (messageId, onMessage) -> messageId to onMessage.map { it.emoji } })

/** Of two used as often, the one used on the newer message goes first. */
private fun mostUsed(uses: List<Pair<Long, List<Emoji>>>): List<Emoji> =
    uses.flatMap { (messageId, emoji) -> emoji.map { it to messageId } }.groupBy({ it.first }, { it.second }).entries
        .sortedWith(compareByDescending<Map.Entry<Emoji, List<Long>>> { it.value.size }.thenByDescending { it.value.max() })
        .map { it.key }
