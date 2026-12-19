package dev.ondt.zulix.ui.content

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * What drawing a message's body needs to know about the message itself, from its flags: the web
 * app's message.stream_wildcard_mentioned and topic_wildcard_mentioned, and whether its
 * row has a mention tint (the .direct_mention and .group_mention row classes).
 */
@Immutable
data class MessageContext(
    val isChannelWildcardMentioned: Boolean = false,
    val isTopicWildcardMentioned: Boolean = false,
    val isMentionTinted: Boolean = false,
) {
    companion object {
        fun of(flags: Set<String>, isMentionTinted: Boolean) = MessageContext(
            // "wildcard_mentioned" is the name servers before feature level 224 gave it.
            isChannelWildcardMentioned = "stream_wildcard_mentioned" in flags || "wildcard_mentioned" in flags,
            isTopicWildcardMentioned = "topic_wildcard_mentioned" in flags,
            isMentionTinted = isMentionTinted)
    }
}

/** The message being drawn; outside a message (previews, for one) it has no flags. */
val LocalMessageContext = staticCompositionLocalOf { MessageContext() }
