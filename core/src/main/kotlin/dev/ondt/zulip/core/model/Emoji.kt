package dev.ondt.zulip.core.model

/**
 * An emoji as Zulip identifies it. [code] only means something together with
 * [type]: codepoints in hex for [UNICODE], the uploaded emoji's ID for [CUSTOM].
 * Two names can mean the same emoji, so the name doesn't count for equality.
 */
class Emoji(val type: String, val code: String, val name: String) {
    /** The characters to draw, or null for an emoji that's an image. */
    val text: String? get() = if (type == UNICODE) emojiText(code) else null

    override fun equals(other: Any?) = other is Emoji && other.type == type && other.code == code
    override fun hashCode() = 31 * type.hashCode() + code.hashCode()
    override fun toString() = ":$name:"

    companion object {
        const val UNICODE = "unicode_emoji"
        const val CUSTOM = "realm_emoji"

        /** Just the Zulip logo, which comes with the server. */
        const val EXTRA = "zulip_extra_emoji"
        val zulip = Emoji(EXTRA, "zulip", "zulip")

        /** The web app's short list. */
        val popular = listOf("1f44d" to "+1", "1f389" to "tada", "1f642" to "slight_smile",
            "2764" to "heart", "1f6e0" to "working_on_it", "1f419" to "octopus")
            .map { (code, name) -> Emoji(UNICODE, code, name) }
    }
}

/** Turns "1f468-200d-1f4bb" into 👨‍💻, or null if it isn't a list of codepoints. */
fun emojiText(code: String): String? {
    val codepoints = code.split('-').map { it.toIntOrNull(16)?.takeIf(Character::isValidCodePoint) ?: return null }
    val text = buildString { codepoints.forEach(::appendCodePoint) }
    // A lone symbol such as ❤ needs a variation selector, or the system may draw it as plain text.
    return if (codepoints.size == 1 && codepoints[0] < 0x1F000) "$text\uFE0F" else text
}

data class Reaction(val emoji: Emoji, val userId: Int)

/** Everyone who reacted with the same emoji. */
data class ReactionGroup(val emoji: Emoji, val userIds: List<Int>)

/** An emoji your organization uploaded. */
data class CustomEmoji(val id: String, val name: String, val url: String, val isActive: Boolean)

/** An emoji you can pick, with every name it can be found by. */
data class EmojiChoice(val emoji: Emoji, val names: List<String>)

/** Best matches first: the whole name, then emoji in [preferred], then the start of a name, then the start of a later word. */
fun List<EmojiChoice>.search(query: String, preferred: Set<Emoji> = emptySet()): List<EmojiChoice> {
    val wanted = query.trim().trim(':').lowercase().replace(' ', '_')
    if (wanted.isEmpty()) return this
    fun rank(name: String) = when {
        name == wanted -> 0
        name.startsWith(wanted) -> 2
        "_$wanted" in name -> 3
        wanted.length > 2 && wanted in name -> 4
        else -> null
    }
    return mapNotNull { choice ->
        val rank = choice.names.mapNotNull(::rank).minOrNull() ?: return@mapNotNull null
        (if (rank in 2..3 && choice.emoji in preferred) 1 else rank) to choice
    }
        .sortedBy { it.first }.map { it.second }
}
