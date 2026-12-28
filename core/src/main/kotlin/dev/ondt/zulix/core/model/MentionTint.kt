package dev.ondt.zulix.core.model

import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.content.MessageContent

/** The background a mention gives a whole message: of you by name, or of a group or everyone. */
enum class MentionTint { YOU, GROUP }

/**
 * The tint the web app gives this message's row (message_list_view.ts
 * get_calculated_message_container_variables, its mention_classname): none unless a flag says
 * it mentions you. Then
 * direct_mention ([MentionTint.YOU]) only if the server flagged it "mentioned" and the message
 * itself has a mention of you by name that isn't silent; in a channel you're not subscribed to
 * that gives no tint at all. Anything else that mentions you, a group you're in, @all or
 * @topic, is group_mention ([MentionTint.GROUP]), wherever it is.
 */
fun Message.mentionTint(selfUserId: Int, isSubscribed: (channelId: Int) -> Boolean): MentionTint? =
    mentionTint(flags, conversation, selfUserId, isSubscribed) { content }

/** The same for a message with these [flags] in [conversation]. */
fun mentionTint(
    flags: Set<String>,
    conversation: Conversation,
    selfUserId: Int,
    isSubscribed: (channelId: Int) -> Boolean,
    content: () -> MessageContent,
): MentionTint? = when {
    flags.none { it in MessageFlag.MENTIONS } -> null

    "mentioned" !in flags || !content().mentionsByName(selfUserId) -> MentionTint.GROUP

    else -> when (conversation) {
        is Conversation.Direct -> MentionTint.YOU
        is Conversation.Topic -> if (isSubscribed(conversation.channelId)) MentionTint.YOU else null
    }
}

/** Whether a non-silent mention of [userId] by name is anywhere in the message, as `.user-mention:not(.silent)`. */
private fun MessageContent.mentionsByName(userId: Int): Boolean = blocks.any { it.mentions(userId) }

private fun Block.mentions(userId: Int): Boolean = when (this) {
    is Block.Paragraph -> inlines.mentions(userId)
    is Block.Heading -> inlines.mentions(userId)
    is Block.Quote -> blocks.any { it.mentions(userId) }
    is Block.ItemList -> items.any { item -> item.any { it.mentions(userId) } }
    is Block.Spoiler -> (header + content).any { it.mentions(userId) }
    is Block.Table -> (listOf(header) + rows).any { row -> row.any { it.inlines.mentions(userId) } }
    is Block.Code, is Block.MathBlock, is Block.Images, is Block.Media, is Block.LinkPreview, is Block.Tweet, Block.Rule -> false
}

private fun List<Inline>.mentions(userId: Int): Boolean = any { inline ->
    when (inline) {
        is Inline.Mention -> inline.kind == Inline.MentionKind.USER && inline.userId == userId && !inline.isSilent
        is Inline.Styled -> inline.children.mentions(userId)
        is Inline.Link -> inline.children.mentions(userId)
        else -> false
    }
}
