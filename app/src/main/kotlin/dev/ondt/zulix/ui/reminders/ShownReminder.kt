package dev.ondt.zulix.ui.reminders

import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.content.note
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.content.partsOf
import dev.ondt.zulix.core.content.plainText
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Reminder
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.data.Account
import java.time.Instant

/**
 * Your [note] if there is one, and in [content] a quote of the message. [text] is both as plain text. The message is in
 * [conversation], or null if that isn't known.
 */
class ShownReminder(
    val reminder: Reminder,
    val note: MessageContent?,
    val content: MessageContent,
    val text: String,
    val conversation: Conversation?,
)

/** What the app shows of a reminder of [account]. [place] is where its message is by now, if that's known. */
fun Reminder.shown(account: Account, users: Map<Int, User>, place: Conversation?): ShownReminder {
    val content = parseMessageContent(html)
    val parts = partsOf(content, account.realmUrl, account.userId)
        ?: return ShownReminder(this, note = null, content, content.plainText, place)
    val sender = parts.senderId?.let { users[it]?.name }.takeIf { parts.quote.isNotEmpty() }
    val quote = if (sender == null) parts.quote else parts.quote.under(sender)
    // It leads to the message, which a tap on the card in the list does, and which is right behind the sheet in a feed.
    val said = Block.Paragraph(parts.said.inlines.flatMap { if (it is Inline.Link) it.children else listOf(it) })
    val lead = listOfNotNull(said.takeIf { sender == null })
    return ShownReminder(
        this,
        note = content.copy(blocks = parts.note).takeIf { parts.note.isNotEmpty() },
        content.copy(blocks = if (quote.isEmpty()) lead else lead + Block.Quote(quote)),
        text = (parts.note + lead + quote).joinToString("\n") { it.plainText() },
        place ?: parts.conversation,
    )
}

/** With the name of who wrote them right above. */
private fun List<Block>.under(sender: String): List<Block> {
    val name = Inline.Styled(Inline.Style.BOLD, listOf(Inline.Text(sender)))
    val first = firstOrNull() as? Block.Paragraph ?: return listOf(Block.Paragraph(listOf(name))) + this
    return listOf(Block.Paragraph(listOf(name, Inline.LineBreak) + first.inlines)) + drop(1)
}

/** Sets [reminder] again after it was deleted. False if its time has passed. */
suspend fun ZulipSession.setAgain(reminder: Reminder): Boolean {
    if (reminder.at <= Instant.now()) return false
    api.createReminder(reminder.messageId, reminder.at, reminder.note)
    return true
}
