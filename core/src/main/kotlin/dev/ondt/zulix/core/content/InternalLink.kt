package dev.ondt.zulix.core.content

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/** A link into Zulip itself, such as `/#narrow/channel/7-design/topic/lunch/near/123`. */
data class InternalLink(
    val narrow: Narrow,
    val messageId: Long?,
    /** Whether it's to that message, and not to a conversation, which has one only to be found by after it has moved. */
    val isToMessage: Boolean = false,
)

/** The operators and operands of a link to messages on your server, one after the other. Null for any other link. */
internal fun narrowParts(url: String, realmUrl: String): List<String>? {
    val fragment = url.substringAfter("#narrow/", missingDelimiterValue = "").ifEmpty { return null }
    val base = url.substringBefore("#")
    if (base.isNotEmpty() && base != "/" && !isSameOrigin(base, realmUrl)) return null
    return fragment.substringBefore('?').split('/')
}

/**
 * Parses links as described at https://zulip.com/api/zulip-urls. Null for anything else, and for
 * searches, which [dev.ondt.zulix.core.search.parseSearchLink] reads.
 */
fun parseInternalLink(url: String, realmUrl: String, selfUserId: Int): InternalLink? {
    val parts = narrowParts(url, realmUrl) ?: return null
    var channelId: Int? = null
    var topic: String? = null
    var direct: Conversation.Direct? = null
    var messageId: Long? = null
    var isToMessage = false
    var flag: String? = null
    var senderId: Int? = null
    for ((operator, operand) in parts.chunked(2).filter { it.size == 2 }.map { it[0] to it[1] }) {
        when (operator) {
            "channel", "stream" -> channelId = operand.substringBefore('-').toIntOrNull() ?: return null

            "topic", "subject" -> topic = decodeOperand(operand) ?: return null

            "dm", "pm-with" -> {
                val ids = operand.substringBefore('-').split(',').map { it.toIntOrNull() ?: return null }
                direct = Conversation.Direct.of(ids, selfUserId)
            }

            "near" -> {
                messageId = operand.toLongOrNull()
                isToMessage = messageId != null
            }

            "with" -> messageId = operand.toLongOrNull()

            "is" -> flag = operand

            "sender", "from" -> senderId = if (operand == "me") selfUserId else operand.substringBefore('-').toIntOrNull() ?: return null

            else -> return null // a search
        }
    }
    // Together with anything else, that's a search.
    if (senderId != null && (channelId != null || topic != null || direct != null || flag != null)) return null
    val narrow = when {
        senderId != null -> Narrow.SentBy(senderId)
        channelId != null && topic != null -> Narrow.InConversation(Conversation.Topic(channelId, topic))
        channelId != null -> Narrow.InChannel(channelId)
        direct != null -> Narrow.InConversation(direct)
        flag == "starred" -> Narrow.Starred
        flag == "mentioned" -> Narrow.Mentions
        flag == "dm" || flag == "private" -> Narrow.AllDirect
        else -> return null
    }
    return InternalLink(narrow, messageId, isToMessage)
}

/** The person a link such as `/#user/11` or `/#user/11/profile` is to, or null for anything else. */
fun parseUserLink(url: String, realmUrl: String): Int? {
    val fragment = url.substringAfter("#user/", missingDelimiterValue = "").ifEmpty { return null }
    val base = url.substringBefore("#")
    if (base.isNotEmpty() && base != "/" && !isSameOrigin(base, realmUrl)) return null
    return fragment.substringBefore('/').toIntOrNull()
}

/**
 * The parts of a link to any place in the web app on your server, `channels`, `7`, `design` and `general` for
 * `/#channels/7/design/general`, or null for anything else.
 */
fun webAppPlace(url: String, realmUrl: String): List<String>? {
    val base = url.substringBefore('#')
    if (base.isNotEmpty() && base != "/") {
        if (!isSameOrigin(base, realmUrl)) return null
        if (runCatching { URI(base).path }.getOrNull().orEmpty().trim('/').isNotEmpty()) return null
    }
    val place = url.substringAfter('#', missingDelimiterValue = "").substringBefore('?')
    return place.split('/').takeUnless { it.first().isEmpty() }
}

/** The shareable link to a message. */
fun messageLink(realmUrl: String, conversation: Conversation, messageId: Long, selfUserId: Int): String {
    val place = when (conversation) {
        is Conversation.Topic -> "channel/${conversation.channelId}/topic/${encodeOperand(conversation.topic)}"
        is Conversation.Direct -> "dm/${(conversation.otherUserIds + selfUserId).distinct().sorted().joinToString(",")}"
    }
    return "${realmUrl.trimEnd('/')}/#narrow/$place/near/$messageId"
}

/**
 * The web app's link to a topic, as "Copy link to topic" makes it: the channel's ID with its name
 * as a hint, and the newest message so the link follows the topic when it moves (internal_url.ts).
 */
fun topicLink(realmUrl: String, channelId: Int, channelName: String?, topic: String, messageId: Long?): String {
    val with = messageId?.let { "/with/$it" }.orEmpty()
    val channel = channelOperand(channelId, channelName)
    return "${realmUrl.trimEnd('/')}/#narrow/channel/$channel/topic/${encodeHashComponent(topic)}$with"
}

/** A channel in a link: its ID with its name as a hint, unless that would be long (internal_url.ts encode_stream_id). */
internal fun channelOperand(channelId: Int, channelName: String?): String {
    val slug = "$channelId-${channelName ?: "unknown"}".replace(" ", "-")
    val encoded = encodeHashComponent(slug)
    return if (encoded.length - slug.length > 10 || encoded.length > slug.length * 1.5) "$channelId" else encoded
}

/**
 * A link to a topic in a message's Markdown, `#**channel>topic**`, as the web app writes it
 * (topic_link_util.ts get_stream_topic_link_syntax). Names with characters that would break that get
 * an ordinary link instead, which finds the topic by [messageId] if there is one. [topicName] is how [topic] shows.
 */
fun topicLinkMarkdown(channelId: Int, channelName: String, topic: String, topicName: String, messageId: Long? = null): String {
    if (BREAKS_TOPIC_LINK !in channelName && BREAKS_TOPIC_LINK !in topic) return "#**$channelName>$topic**"
    val url = topicLink("", channelId, channelName, topic, messageId).removePrefix("/")
    return "[#${escapeMarkdown(channelName)} > ${escapeMarkdown(topicName)}]($url)"
}

/** A link to a channel in a message's Markdown (topic_link_util.ts get_stream_link_syntax). */
fun channelLinkMarkdown(channelId: Int, channelName: String): String = if (BREAKS_TOPIC_LINK !in
    channelName
) {
    "#**$channelName**"
} else {
    "[#${escapeMarkdown(channelName)}](#narrow/channel/${channelOperand(channelId, channelName)})"
}

internal val BREAKS_TOPIC_LINK = Regex("[`>*&\\[\\]]|\\$\\$")

/** As HTML entities. Any will do, so these aren't the web app's names for > and &. */
internal fun escapeMarkdown(name: String) =
    BREAKS_TOPIC_LINK.replace(name) { match -> match.value.map { "&#${it.code};" }.joinToString("") }

/**
 * internal_url.encodeHashComponent: encodeURIComponent, with % written as a dot and the
 * characters it leaves alone that matter in a link escaped the same way.
 */
internal fun encodeHashComponent(text: String): String = buildString {
    for (byte in text.encodeToByteArray()) {
        val c = (byte.toInt() and 0xFF).toChar()
        when {
            c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "-_~" -> append(c)
            else -> append('.').append("%02X".format(byte.toInt() and 0xFF)) // also . ! ' ( ) *
        }
    }
}

internal fun decodeOperand(operand: String): String? =
    runCatching { URLDecoder.decode(operand.replace("+", "%2B").replace('.', '%'), "UTF-8") }.getOrNull()

private fun encodeOperand(operand: String): String =
    URLEncoder.encode(operand, "UTF-8").replace("+", "%20").replace("*", "%2A").replace(".", "%2E").replace('%', '.')

/**
 * [url] made absolute against your server, as a browser on its pages does: the server writes
 * "user_uploads/…" without a leading slash. The base gets a "/" path first, because Android's
 * java.net.URI resolves against "https://host" by gluing the two ("https://hostuser_uploads/…").
 * It never names a login, see [withoutLogin].
 */
fun resolveRealmUrl(realmUrl: String, url: String): String =
    runCatching { URI(realmUrl.trimEnd('/') + "/").resolve(url).toString() }.getOrDefault(url).withoutLogin()

fun isSameOrigin(a: String, b: String): Boolean = runCatching { origin(a) == origin(b) }.getOrDefault(false)

private fun origin(url: String): Triple<String, String, Int> = URI(url).let {
    val scheme = it.scheme.lowercase()
    Triple(
        scheme,
        it.host.lowercase(),
        if (it.port != -1) {
            it.port
        } else if (scheme == "https") {
            443
        } else {
            80
        },
    )
}
