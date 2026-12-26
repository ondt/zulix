package dev.ondt.zulix.core.model

import kotlinx.serialization.Serializable

/**
 * What someone set as their status: a few words, an emoji, or both. The web app shows the emoji
 * after their name and the words in their card, the user list, and the compose box's placeholder.
 * [away] is the server's old name for having turned presence off, kept as it sends it; the web
 * app goes by presence for that.
 */
@Serializable
data class UserStatus(val text: String = "", val emoji: Emoji? = null, val away: Boolean = false) {
    val isEmpty: Boolean get() = text.isEmpty() && emoji == null && !away

    /**
     * With the fields of a user_status event, of which only those that changed are there:
     * a missing one leaves its part as it was, an empty one clears it. The emoji goes by its
     * name, as in the web app's set_status_emoji.
     */
    fun with(away: Boolean?, text: String?, emojiName: String?, emojiCode: String?, reactionType: String?) = UserStatus(
        text = text ?: this.text,
        emoji = if (emojiName == null) emoji else of(emojiName, emojiCode, reactionType),
        away = away ?: this.away,
    )

    companion object {
        /** How long [text] can be, in Unicode code points: zerver/views/presence.py. */
        const val MAX_LENGTH = 60

        /** An empty name means no emoji. Without a type it's a standard one. */
        fun of(emojiName: String?, emojiCode: String?, reactionType: String?): Emoji? = if (emojiName.isNullOrEmpty()) {
            null
        } else {
            Emoji(reactionType?.ifEmpty { null } ?: Emoji.UNICODE, emojiCode.orEmpty(), emojiName)
        }
    }
}
