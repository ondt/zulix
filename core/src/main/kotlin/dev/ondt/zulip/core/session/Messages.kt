package dev.ondt.zulip.core.session

import dev.ondt.zulip.core.api.Event
import dev.ondt.zulip.core.content.parseMessageContent
import dev.ondt.zulip.core.model.Message
import dev.ondt.zulip.core.model.MessageFlag
import kotlinx.collections.immutable.PersistentMap

/** Keeps fetched messages current as the server reports edits, moves, flags and deletions. */
internal fun PersistentMap<Long, Message>.reduce(event: Event, selfUserId: Int): PersistentMap<Long, Message> =
    when (event) {
        is Event.NewMessage -> put(event.message.id, event.message.toMessage(selfUserId, event.flags))

        is Event.UpdateMessage -> {
            val destination = event.movedTo()
            mutateKnown(event.messageIds + event.messageId) { message ->
                var updated = message
                if (destination != null && message.id in event.messageIds) {
                    updated = updated.copy(conversation = destination)
                }
                if (message.id == event.messageId) {
                    val html = event.renderedContent
                    if (html != null) {
                        updated = updated.copy(html = html, content = parseMessageContent(html),
                            isMeMessage = event.isMeMessage ?: message.isMeMessage,
                            isEdited = message.isEdited || !event.renderingOnly)
                    }
                    if (!event.renderingOnly && event.flags.isNotEmpty()) {
                        updated = updated.copy(flags = event.flags.toSet())
                    }
                }
                updated
            }
        }

        is Event.UpdateFlags -> {
            val ids: Collection<Long> =
                if (event.all && event.flag == MessageFlag.READ && event.op == "add") keys else event.messages
            mutateKnown(ids) {
                it.copy(flags = if (event.op == "add") it.flags + event.flag else it.flags - event.flag)
            }
        }

        is Event.DeleteMessages ->
            builder().apply { (event.messageIds + listOfNotNull(event.messageId)).forEach(::remove) }.build()

        else -> this
    }

private fun PersistentMap<Long, Message>.mutateKnown(
    ids: Collection<Long>, change: (Message) -> Message,
): PersistentMap<Long, Message> = builder().also { builder ->
    for (id in ids.toSet()) builder[id]?.let { builder[id] = change(it) }
}.build()
