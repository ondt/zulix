package dev.ondt.zulix.core.model

import kotlinx.serialization.Serializable
import java.time.Instant
import kotlin.time.Duration

/** Who may invite people to the organization, and what an invitation starts with. */
@Serializable
data class InviteRules(
    val canInviteByEmail: GroupSetting = GroupSetting.NOBODY,
    val canCreateLinks: GroupSetting = GroupSetting.NOBODY,
    /** The channels new people are subscribed to. The server doesn't tell guests. */
    val defaultChannelIds: Set<Int> = emptySet(),
    /** What Welcome Bot adds to its first message. Empty if there's nothing. */
    val welcomeMessage: String = "",
    /** Whose people guests can see. If that isn't everyone, a guest sees only those in their channels. */
    val canSeeEveryone: GroupSetting = GroupSetting.NOBODY,
) {
    internal fun without(userId: Int) = copy(
        canInviteByEmail = canInviteByEmail.without(userId),
        canCreateLinks = canCreateLinks.without(userId),
        canSeeEveryone = canSeeEveryone.without(userId),
    )
}

/** Someone to invite: a real [address], with the [name] it was written with or an empty one. */
@Serializable
data class Invitee(val address: String, val name: String = "") {
    /** As the server reads it. */
    override fun toString() = if (name.isEmpty()) address else "\"${name.replace("\"", "")}\" <$address>"
}

/** What inviting by email and by link have in common. */
data class InviteTerms(
    /** One of [User]'s roles. */
    val role: Int,
    /** Null if the invitation never expires. */
    val expiresIn: Duration?,
    /** Whether they join the organization's default channels, and then not [channelIds]. */
    val hasDefaultChannels: Boolean,
    val channelIds: Set<Int>,
    val groupIds: Set<Int>,
    /** What Welcome Bot adds instead of the organization's own text. Null leaves that as it is. */
    val welcomeMessage: String?,
) {
    companion object {
        /** In Unicode code points (zerver/models/realms.py). */
        const val MAX_WELCOME_MESSAGE_LENGTH = 8000
    }
}

/** An invitation that wasn't used yet, revoked, or expired. [email] is null for a link, and [link] for one by email. */
data class Invitation(
    val id: Int,
    val email: String?,
    val link: String?,
    val role: Int,
    val invitedBy: Int,
    val invitedAt: Instant,
    /** Null if it never expires. */
    val expiresAt: Instant?,
)

/** Why the server didn't invite [address]. */
data class RefusedInvitee(
    val address: String,
    /** In the server's words. */
    val reason: String,
    /** It has an account, which was deactivated. */
    val isDeactivated: Boolean,
)

/** What [InviteeText.read] made of a text: the addresses in it, and the [rest] that isn't one. */
class ReadInvitees(val invitees: List<Invitee>, val rest: String)

object InviteeText {
    // The server has the last word on what's an address: this only tells one from other text.
    private val address = Regex("""[^\s@<>,;"]+@[^\s@<>,;"]+""")
    private val named = Regex("""(.*?)\s*<\s*([^\s@<>,;"]+@[^\s@<>,;"]+)\s*>""")
    private val spaces = Regex("""\s+""")

    /** Reads a typed or pasted list, with commas, semicolons or lines between addresses, which may be written as "Name <address>". */
    fun read(text: String): ReadInvitees {
        val invitees = ArrayList<Invitee>()
        val rest = ArrayList<String>()
        for (part in parts(text)) {
            val withName = named.matchEntire(part)
            val words = part.split(spaces)
            when {
                withName != null -> invitees += Invitee(withName.groupValues[2], withName.groupValues[1].replace("\"", "").trim())
                words.all(address::matches) -> words.mapTo(invitees, ::Invitee)
                else -> rest += part
            }
        }
        return ReadInvitees(invitees.distinctBy { it.address.lowercase() }, rest.joinToString(", "))
    }

    /** Whether typing [char] ends an address. Not a space, which may be in a name. */
    fun isSeparator(char: Char) = char == ',' || char == ';' || char == '\n'

    // A comma in quotes is part of a name.
    private fun parts(text: String): List<String> {
        val parts = ArrayList<String>()
        val part = StringBuilder()
        var isQuoted = false
        for (char in text) {
            if (char == '"') isQuoted = !isQuoted
            if (char == '\n' || (!isQuoted && isSeparator(char))) {
                parts += part.toString()
                part.clear()
                isQuoted = false
            } else {
                part.append(char)
            }
        }
        parts += part.toString()
        return parts.map(String::trim).filter(String::isNotEmpty)
    }
}
