package dev.ondt.zulix.core.content

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.Reminder

/**
 * What the server puts together to a reminder's text (reminders.py get_reminder_formatted_content), in the language of
 * your account: "You requested a reminder for the following message. Note:", your note, who said it and where, and what.
 */
class ReminderParts(
    /** Empty if you wrote none. */
    val note: List<Block>,
    /** "Mark Olsen said in #garden > seeds:", or sent a poll. */
    val said: Block.Paragraph,
    /** Empty for a poll or to-do list. */
    val quote: List<Block>,
    /** Where the message was when the reminder was set. */
    val conversation: Conversation,
    /** Null if the text doesn't tell. */
    val senderId: Int?,
)

/** The parts of [content], which is this reminder's text, or null if it's put together in another way. */
fun Reminder.partsOf(content: MessageContent, realmUrl: String, selfUserId: Int): ReminderParts? {
    val blocks = content.blocks
    fun conversationIn(block: Block): Conversation? = (block as? Block.Paragraph)?.inlines?.firstNotNullOfOrNull { inline ->
        val link = (inline as? Inline.Link)?.let { parseInternalLink(it.url, realmUrl, selfUserId) }
        (link?.narrow as? Narrow.InConversation)?.conversation?.takeIf { link.messageId == messageId }
    }
    // The last one, as a note may link to the message, too.
    val at = blocks.indexOfLast { conversationIn(it) != null }
    // The first paragraph says only that it's a reminder.
    if (at < 1) return null
    val said = blocks[at] as Block.Paragraph
    val conversation = conversationIn(said) ?: return null
    // Only its first paragraph is quoted.
    val note =
        blocks.subList(1, at).flatMapIndexed { index, block -> if (index == 0 && block is Block.Quote) block.blocks else listOf(block) }
    val quote = blocks.drop(at + 1).flatMap { if (it is Block.Quote) it.blocks else listOf(it) }
    val isNoteToSelf = conversation is Conversation.Direct && conversation.otherUserIds.isEmpty()
    val senderId = said.inlines.firstNotNullOfOrNull { (it as? Inline.Mention)?.userId } ?: selfUserId.takeIf { isNoteToSelf }
    return ReminderParts(note, said, quote, conversation, senderId)
}

/** Your note in Markdown, to set the reminder again. The server only sends it within [Reminder.content]. */
val Reminder.note: String
    get() {
        // The quote is fenced with more backticks than the message has in a row.
        val fence = content.substringAfterLast('\n')
        val beforeQuote = if (fence.startsWith("```")) content.substringBeforeLast("\n${fence}quote\n") else content
        val link = beforeQuote.lastIndexOf("/near/$messageId)")
        val end = if (link < 0) -1 else beforeQuote.lastIndexOf("\n\n", link)
        val start = beforeQuote.indexOf(NOTE_START)
        return if (start < 0 || start + NOTE_START.length > end) "" else beforeQuote.substring(start + NOTE_START.length, end)
    }

private const val NOTE_START = "\n > "
