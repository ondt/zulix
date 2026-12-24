package dev.ondt.zulix.core.compose

import dev.ondt.zulix.core.content.BREAKS_TOPIC_LINK
import dev.ondt.zulix.core.content.decodeOperand
import dev.ondt.zulix.core.content.escapeMarkdown
import dev.ondt.zulix.core.content.narrowParts
import dev.ondt.zulix.core.content.withoutAddresses
import dev.ondt.zulix.core.session.RealmState

/** From this many characters on, pasted text can become a file instead (compose_paste.ts MINIMUM_PASTE_SIZE_FOR_FILE_TREATMENT). */
const val LONG_PASTE = 2_000

/** From this many on, you're asked first (compose_paste.ts MINIMUM_PASTE_SIZE_TO_AVOID_DIRECT_PASTE). */
const val HUGE_PASTE = 5_000

/** An address on its own. */
val ADDRESS = Regex("""(https?|zulip)://\S+|mailto:\S+""")

/** Whether [Writing.start] is where a link's address goes. */
fun isAtLinkAddress(text: CharSequence, position: Int) = text.startsWith("](", position - 2)

/**
 * What to write for [text] and its [html] pasted in place of what [into] has selected, or null to paste [text] as it
 * is (compose_paste.ts paste_handler). An address over selected words isn't changed here.
 */
fun RealmState.pasted(text: String, html: String?, into: Writing, realmUrl: String): String? {
    val address = text.trim()
    val isAddress = ADDRESS.matches(address)
    if (isAddress && (isAtLinkAddress(into.text, into.start) || into.selected.isNotBlank())) return null
    if (isInCode(into.text, into.start) || isInCodeSpan(into.text, into.start)) return null
    if (isAddress) return conversationSyntax(address, realmUrl)?.let { "$it " } ?: linkifiers.withoutAddresses(text)
    val formatted = if (html.isNullOrEmpty()) null else markdownFromHtml(html, text, realmUrl).ifEmpty { null }
    return linkifiers.withoutAddresses(formatted ?: text) ?: formatted?.takeIf { it != text }
}

/** `#**channel>topic@message**` for an address on this server, or null for anything else (compose_paste.ts try_stream_topic_syntax_text). */
internal fun RealmState.conversationSyntax(address: String, realmUrl: String): String? {
    val parts = narrowParts(address.removeSuffix("/"), realmUrl) ?: return null
    if (parts.size % 2 != 0 || parts.size > 6 || parts[0] !in setOf("channel", "stream")) return null
    val channelId = parts[1].substringBefore('-').toIntOrNull() ?: return null
    val channel = channels[channelId] ?: otherChannels[channelId] ?: return null
    val topic = if (parts.size > 2) {
        if (parts[2] !in setOf("topic", "subject")) return null
        decodeOperand(parts[3]) ?: return null
    } else {
        null
    }
    // "with" only names a message to find the topic by.
    val message = if (parts.size > 4) {
        when (parts[4]) {
            "with" -> null
            "near" -> parts[5].toLongOrNull() ?: return null
            else -> return null
        }
    } else {
        null
    }
    if (BREAKS_TOPIC_LINK in channel.name || (topic != null && BREAKS_TOPIC_LINK in topic)) {
        val name = "#" + escapeMarkdown(channel.name) + topic?.let { " > " + escapeMarkdown(it.ifEmpty { emptyTopicName }) }.orEmpty()
        return "[$name${if (message != null) " @ 💬" else ""}](#${address.substringAfter('#')})"
    }
    return "#**" + channel.name + topic?.let { ">$it" }.orEmpty() + message?.let { "@$it" }.orEmpty() + "**"
}
