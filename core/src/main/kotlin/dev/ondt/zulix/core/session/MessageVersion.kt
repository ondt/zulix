package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.ApiMessageVersion
import dev.ondt.zulix.core.content.MessageVersionContent
import dev.ondt.zulix.core.content.parseMessageDiff
import dev.ondt.zulix.core.content.parseMessageVersion
import java.time.Instant

/** One change of a message, or how it was sent, as its history lists it. */
class MessageVersion(
    val kind: Kind,
    /** Who did it. */
    val userId: Int,
    val at: Instant,
    /** The channel it was in from then on, or null for a direct message. */
    val channelId: Int?,
    /** The text, with what this edit changed marked. Null if it only moved. */
    val content: MessageVersionContent?,
    /** Where it moved. For the first version, where it was sent, if that's all the organization shows. */
    val channel: Move<Int>?,
    val topic: Move<String>?,
) {
    enum class Kind { POSTED, EDITED, MOVED }

    /** [from] is null for where the message was sent. */
    class Move<T>(val from: T?, val to: T)
}

/**
 * The versions of a message from the server's [history], in its order, oldest first, as the web app
 * reads it (message_edit_history.ts fetch_and_render_message_history). The message is in [channelId] now.
 * With [movesOnly], the organization shows only where messages were. The web app leaves out changes
 * from before the server kept who made them, and so does this.
 */
fun messageVersions(history: List<ApiMessageVersion>, channelId: Int?, movesOnly: Boolean): List<MessageVersion> {
    var channel = channelId
    return history.withIndex().reversed().mapNotNull { (index, version) ->
        val now = version.channelId ?: channel
        val previousChannel = version.previousChannelId
        val previousTopic = version.previousTopic
        channel = previousChannel ?: now
        val isFirst = index == 0
        val isMove = previousTopic != null || previousChannel != null
        val showsPlace = isFirst && movesOnly
        MessageVersion(
            kind = when {
                isFirst -> MessageVersion.Kind.POSTED
                isMove && version.previousContent == null -> MessageVersion.Kind.MOVED
                else -> MessageVersion.Kind.EDITED
            },
            userId = version.userId ?: return@mapNotNull null,
            at = Instant.ofEpochSecond(version.timestamp),
            channelId = now,
            content = when {
                movesOnly -> null

                isFirst -> version.renderedContent?.let(::parseMessageVersion)

                else -> version.contentDiff?.let {
                    parseMessageDiff(it, version.previousRenderedContent.orEmpty(), version.renderedContent.orEmpty())
                }
            },
            channel = now?.takeIf { showsPlace || previousChannel != null }?.let { MessageVersion.Move(previousChannel, it) },
            topic = version.topic.takeIf { showsPlace || previousTopic != null }?.let { MessageVersion.Move(previousTopic, it) },
        )
    }.reversed()
}
