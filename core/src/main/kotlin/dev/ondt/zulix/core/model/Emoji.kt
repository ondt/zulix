package dev.ondt.zulix.core.model

import kotlinx.serialization.Serializable

/**
 * An emoji as Zulip identifies it. [code] only means something together with
 * [type]: codepoints in hex for [UNICODE], the uploaded emoji's ID for [CUSTOM].
 * Two names can mean the same emoji, so the name doesn't count for equality.
 */
@Serializable
class Emoji(val type: String, val code: String, val name: String) {
    /** The characters to draw, or null for an emoji that's an image. */
    val text: String? get() = if (type == UNICODE) emojiText(code) else null

    /**
     * How it's written in a message: as its characters, which the server turns into the same emoji, or else as `:name:`.
     * The asterisk's key starts with one that would make what's between two of them italic.
     */
    val written: String get() = text?.takeIf { code != ASTERISK_KEY } ?: ":$name:"

    override fun equals(other: Any?) = other is Emoji && other.type == type && other.code == code
    override fun hashCode() = 31 * type.hashCode() + code.hashCode()
    override fun toString() = ":$name:"

    companion object {
        const val UNICODE = "unicode_emoji"
        const val CUSTOM = "realm_emoji"

        /** Just the Zulip logo, which comes with the server. */
        const val EXTRA = "zulip_extra_emoji"

        private const val ASTERISK_KEY = "002a-20e3"

        /** The only one of all servers that's [written] as its name. */
        val asteriskKey = Emoji(UNICODE, ASTERISK_KEY, "asterisk")
        val zulip = Emoji(EXTRA, "zulip", "zulip")

        /** The web app's short list. */
        val popular = listOf(
            "1f44d" to "+1",
            "1f389" to "tada",
            "1f642" to "slight_smile",
            "2764" to "heart",
            "1f6e0" to "working_on_it",
            "1f419" to "octopus",
        )
            .map { (code, name) -> Emoji(UNICODE, code, name) }
    }
}

/** Turns "1f468-200d-1f4bb" into 👨‍💻, or null if it isn't a list of codepoints. */
fun emojiText(code: String): String? {
    val codepoints = code.split('-').map { it.toIntOrNull(16)?.takeIf(Character::isValidCodePoint) ?: return null }
    return buildString {
        codepoints.forEachIndexed { index, codepoint ->
            appendCodePoint(codepoint)
            val next = codepoints.getOrNull(index + 1)
            // Without a variation selector it's plain text, to the phone's fonts and to the server alike. Zulip's codes leave it out.
            if (next == KEYCAP || (codepoint in textByDefault && next !in SKIN_TONES)) append(EMOJI_LOOK)
        }
    }
}

private const val EMOJI_LOOK = '\uFE0F'
private fun String.withoutLook() = replace("$EMOJI_LOOK", "")
private const val KEYCAP = 0x20E3
private val SKIN_TONES = 0x1F3FB..0x1F3FF

internal fun isTextByDefault(codepoint: Int) = codepoint in textByDefault

/** The emoji that Unicode shows as text unless told otherwise (emoji-data.txt, those that aren't Emoji_Presentation). */
private val textByDefault: Set<Int> by lazy {
    TEXT_BY_DEFAULT.split(' ').flatMapTo(HashSet()) {
        it.substringBefore('-').toInt(16)..it.substringAfter('-').toInt(16)
    }
}

private const val TEXT_BY_DEFAULT =
    "a9 ae 203c 2049 2122 2139 2194-2199 21a9-21aa 2328 23cf 23ed-23ef 23f1-23f2 23f8-23fa 24c2 25aa-25ab 25b6 25c0 " +
        "25fb-25fc 2600-2604 260e 2611 2618 261d 2620 2622-2623 2626 262a 262e-262f 2638-263a 2640 2642 265f-2660 2663 " +
        "2665-2666 2668 267b 267e 2692 2694-2697 2699 269b-269c 26a0 26a7 26b0-26b1 26c8 26cf 26d1 26d3 26e9 26f0-26f1 " +
        "26f4 26f7-26f9 2702 2708-2709 270c-270d 270f 2712 2714 2716 271d 2721 2733-2734 2744 2747 2763-2764 27a1 " +
        "2934-2935 2b05-2b07 3030 303d 3297 3299 1f170-1f171 1f17e-1f17f 1f202 1f237 1f321 1f324-1f32c 1f336 1f37d " +
        "1f396-1f397 1f399-1f39b 1f39e-1f39f 1f3cb-1f3ce 1f3d4-1f3df 1f3f3 1f3f5 1f3f7 1f43f 1f441 1f4fd 1f549-1f54a " +
        "1f56f-1f570 1f573-1f579 1f587 1f58a-1f58d 1f590 1f5a5 1f5a8 1f5b1-1f5b2 1f5bc 1f5c2-1f5c4 1f5d1-1f5d3 " +
        "1f5dc-1f5de 1f5e1 1f5e3 1f5e8 1f5ef 1f5f3 1f5fa 1f6cb 1f6cd-1f6cf 1f6e0-1f6e5 1f6e9 1f6f0 1f6f3"

/**
 * One of the looks the server offers for standard emoji, such as "google" or "twitter",
 * with the name the web app shows for it. [TEXT] shows emoji by name instead of a picture.
 */
@Serializable
data class Emojiset(val key: String, val name: String) {
    val isText get() = key == TEXT

    companion object {
        const val GOOGLE = "google"
        const val TEXT = "text"

        /**
         * Where the server keeps the 64 px picture of a standard emoji in [set], as the web app's
         * settings and the server's email notifications use it. The octopus is Zulip's mascot,
         * so the web app always draws Google's.
         */
        fun imageUrl(set: String, code: String): String {
            val folder = if (code == OCTOPUS) GOOGLE else set
            return "/static/generated/emoji/images-$folder-64/$code.png"
        }

        /**
         * The pictures to try for a standard emoji, best first: [set]'s, then Google's, because the
         * Twitter set of an older server lacks newer emoji and the web app fills its gaps with Google's.
         * The "text" set gets Google's, which is what the web app's emoji picker shows then.
         */
        fun imageUrls(set: String, code: String): List<String> {
            val drawn = set.takeUnless { it == TEXT } ?: GOOGLE
            return listOf(imageUrl(drawn, code), imageUrl(GOOGLE, code)).distinct()
        }

        /**
         * [urls] with a copy that comes with the app tried before each of the server's pictures,
         * for the codes [bundled] has under that picture's set. Those are the same pictures at
         * higher resolution (except Sark's flag, where the server wrongly has Saudi Arabia's). The server's stays next in line, in case the copy can't be read.
         */
        fun bundledFirst(
            urls: List<String>,
            bundled: Map<String, Set<String>>,
            bundledUrl: (set: String, code: String) -> String,
        ): List<String> = urls.flatMap { url ->
            val (set, code) = SET_PICTURE.find(url)?.destructured ?: return@flatMap listOf(url)
            if (code in bundled[set].orEmpty()) listOf(bundledUrl(set, code), url) else listOf(url)
        }.distinct()

        private val SET_PICTURE = Regex("/static/generated/emoji/images-([a-z]+)-64/([0-9a-f-]+)\\.png$")

        private const val OCTOPUS = "1f419"
    }
}

data class Reaction(val emoji: Emoji, val userId: Int)

/** Everyone who reacted with the same emoji. */
data class ReactionGroup(val emoji: Emoji, val userIds: List<Int>)

/** An emoji your organization uploaded. */
@Serializable
data class CustomEmoji(
    val id: String,
    val name: String,
    val url: String,
    val isActive: Boolean,
    /** Null if the server doesn't know who added it. */
    val authorId: Int?,
)

/** What's wrong with the name of a new custom emoji, by the server's rules (emoji.py check_valid_emoji_name). */
enum class EmojiNameProblem { MISSING, CHARACTERS, END }

/** The name that the server gives an emoji for what was typed. */
fun emojiNameOf(typed: String): String = typed.trim().replace(' ', '_')

/** [name] is one of [emojiNameOf]. */
fun emojiNameProblem(name: String): EmojiNameProblem? = when {
    name.isEmpty() -> EmojiNameProblem.MISSING
    name.any { it !in 'a'..'z' && it !in '0'..'9' && it != '-' && it != '_' } -> EmojiNameProblem.CHARACTERS
    name.last() == '-' || name.last() == '_' -> EmojiNameProblem.END
    else -> null
}

/** An emoji you can pick, with every name it can be found by. */
data class EmojiChoice(val emoji: Emoji, val names: List<String>)

/**
 * The emoji the web app's picker finds for [query], in its order
 * (web/src/emoji_picker.ts filter_emojis and web/src/typeahead.ts sort_emojis).
 *
 * An emoji is found by its first name that holds every word of the query, or
 * when the query holds the emoji itself. Then come, in turn: the emoji with
 * exactly that name, those in [preferred] with a word of the name that starts
 * with the query, those whose name starts with it or has a word that does, and
 * the rest. In each of the last two groups your organization's own emoji go
 * first. Otherwise the order of this list stays, so it should be the
 * picker's catalog order.
 */
fun List<EmojiChoice>.search(query: String, preferred: Set<Emoji> = emptySet()): List<EmojiChoice> {
    val cleaned = query.trim().trim(':').lowercase()
    if (cleaned.isEmpty()) return this
    val terms = cleaned.split(' ')
    // Every emoji has a character beyond ASCII.
    val characters = cleaned.withoutLook().takeIf { text -> text.any { it.code > 0x7F } }
    val wanted = cleaned.replace(' ', '_')

    class Found(val choice: EmojiChoice, val name: String) {
        val isOwn get() = choice.emoji.type != Emoji.UNICODE
    }
    val found = flatMap { choice ->
        val byName = choice.names.firstOrNull { name -> terms.all { it in name } }?.let { Found(choice, it) }
        val literal = if (characters == null) null else choice.emoji.text?.withoutLook()
        val byEmoji = if (literal != null && literal in characters.orEmpty()) Found(choice, choice.names.first()) else null
        listOfNotNull(byName, byEmoji)
    }

    val (perfect, others) = found.partition { it.name == wanted }
    val (popular, rest) = others.partition { found ->
        !found.isOwn && found.choice.emoji in preferred && found.name.split('_').any { it.startsWith(wanted) }
    }
    val wordStart = Regex("[ _/-]" + Regex.escape(wanted))
    fun group(name: String) = when {
        name == wanted -> 0
        name.startsWith(wanted) -> 1
        wordStart.containsMatchIn(name) -> 2
        else -> 3
    }
    // A letter finds hundreds, so not in the comparisons.
    val groups = rest.groupBy { group(it.name) }
    val matches = (0..2).flatMap { groups[it].orEmpty() }
    val unmatched = groups[3].orEmpty()
    fun List<Found>.ownFirst() = filter { it.isOwn } + filterNot { it.isOwn }

    // The same emoji can be found twice, and your organization's emoji replace standard ones of the same name.
    val ownNames = found.filter { it.isOwn }.mapTo(HashSet()) { it.name }
    val seen = HashSet<Emoji>()
    return (perfect + popular + matches.ownFirst() + unmatched.ownFirst())
        .filter { it.isOwn || (it.name !in ownNames && seen.add(it.choice.emoji)) }
        .map { it.choice }
}
