package dev.ondt.zulix.core.model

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
        EmojiSection(category, when (category) {
            EmojiCategory.FREQUENT -> frequent.mapNotNull { emoji ->
                if (emoji.type == Emoji.UNICODE) choice(emoji.code) else customChoices.find { it.emoji == emoji }
            }
            EmojiCategory.CUSTOM -> customChoices
            // A newer server can have emoji this catalog has never heard of. They still need a place.
            EmojiCategory.SYMBOLS -> (emojiCatalog.getValue(category) + (names.keys - known)).mapNotNull(::choice)
            else -> emojiCatalog.getValue(category).mapNotNull(::choice)
        })
    }.filter { it.choices.isNotEmpty() }
}

/** Every emoji once, your organization's own first, because they win in a search. */
fun List<EmojiSection>.allChoices(): List<EmojiChoice> =
    (filter { it.category == EmojiCategory.CUSTOM } +
        filter { it.category != EmojiCategory.CUSTOM && it.category != EmojiCategory.FREQUENT }).flatMap { it.choices }

private const val ROW = 6
private const val MAX_FREQUENT = 5 * ROW
private const val OTHERS_WEIGHT = 0.2
private const val OTHERS_CAP = 40.0
private const val POPULAR_BONUS = 2.4

/**
 * The emoji you and the people around you react with, scored the web app's way:
 * your own reactions count most, and a few popular emoji start with a bonus.
 * Unlike there, the popular ones are always included.
 */
fun frequentEmoji(messages: Collection<Message>, selfUserId: Int): List<Emoji> {
    class Usage(var yours: Int = 0, var others: Int = 0)
    val usage = LinkedHashMap<Emoji, Usage>()
    Emoji.popular.forEach { usage[it] = Usage() }
    for (message in messages) for ((emoji, userIds) in message.reactionGroups) {
        val used = usage.getOrPut(emoji, ::Usage)
        if (selfUserId in userIds) used.yours++ else used.others++
    }
    val weight = minOf(OTHERS_WEIGHT, OTHERS_CAP / usage.values.sumOf { it.others }.coerceAtLeast(1))
    return usage.entries
        .map { (emoji, used) ->
            emoji to (used.yours - 0.5).coerceAtLeast(0.0) + weight * (used.others - 0.5).coerceAtLeast(0.0) +
                if (emoji in Emoji.popular) POPULAR_BONUS else 0.0
        }
        .sortedByDescending { it.second }
        .take(MAX_FREQUENT)
        .withIndex()
        // Starting another row takes more than joining one.
        .takeWhile { (index, scored) -> scored.second >= if (index % ROW == 0) 1.5 else 0.5 }
        .map { it.value.first }
}
