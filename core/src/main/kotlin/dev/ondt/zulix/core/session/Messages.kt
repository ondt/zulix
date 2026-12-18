package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.MessageFlag
import dev.ondt.zulix.core.model.Reaction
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

        is Event.Reaction -> mutateKnown(listOf(event.messageId)) { message ->
            val reaction = Reaction(Emoji(event.type, event.code, event.name), event.userId)
            when {
                event.op == "remove" -> message.copy(reactions = message.reactions - reaction)
                reaction in message.reactions -> message // yours, shown before the server confirmed it
                else -> message.copy(reactions = message.reactions + reaction)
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
