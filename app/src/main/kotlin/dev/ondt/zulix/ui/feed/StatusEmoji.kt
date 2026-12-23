package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.RealmState
import java.text.Collator

/** The emoji of someone's status, ready to draw after their name. */
@Immutable
class StatusEmoji(val emoji: dev.ondt.zulix.core.model.Emoji, val imageUrls: List<String>, val asText: Boolean) {
    override fun equals(other: Any?) =
        other is StatusEmoji && other.emoji == emoji && other.emoji.name == emoji.name && other.imageUrls == imageUrls &&
            other.asText == asText
    override fun hashCode() = emoji.hashCode()
}

fun RealmState.statusEmojiOf(userId: Int): StatusEmoji? = statusEmoji(userId)?.let { StatusEmoji(it, emojiUrls(it), showsEmojiAsText) }

/**
 * The web app's status emoji is 16 px after a 14 px name (zulip.css .status-emoji), so 1.1429 times
 * the name's size, with 3 px (0.214 em) before it.
 */
private const val SIZE_EM = 1.1429f
private const val GAP_EM = 0.214f

/** Where the web app puts it right after the sender's name (message_body.hbs). [fontSize] is the size of a name in the web app's font. */
@Composable
fun StatusEmojiView(status: StatusEmoji, modifier: Modifier = Modifier, fontSize: TextUnit = LocalTextStyle.current.fontSize) {
    val density = LocalDensity.current
    if (status.asText) {
        // With the plain text emoji set it's the emoji's name, as there.
        Text(":${status.emoji.name}:", modifier.padding(start = 3.dp), maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        val size = with(density) { (fontSize * SIZE_EM).toDp() }
        val gap = with(density) { (fontSize * GAP_EM).toDp() }
        EmojiView(status.emoji, status.imageUrls, size, modifier.padding(start = gap))
    }
}

/**
 * A name in a list of names, with the emoji of that person's status, if any, and a [note] such as
 * "(you)" between the two.
 */
@Immutable
data class NameWithStatus(val name: String, val status: StatusEmoji?, val note: String? = null)

/**
 * Names joined with ", ", each followed by its status emoji as the web app's
 * users_with_status_icons.hbs draws them in the inbox and recent conversations. For a Text's
 * text and inlineContent.
 */
@Composable
fun namesWithStatus(
    names: List<NameWithStatus>,
    noteStyle: SpanStyle = SpanStyle(),
): Pair<AnnotatedString, Map<String, InlineTextContent>> = remember(names, noteStyle) {
    val emoji = HashMap<String, InlineTextContent>()
    val text = buildAnnotatedString {
        names.forEachIndexed { index, (name, status, note) ->
            if (index > 0) append(", ")
            append(name)
            if (note != null) {
                append(" ")
                withStyle(noteStyle) { append(note) }
            }
            when {
                status == null -> Unit

                status.asText -> append(" :${status.emoji.name}:")

                else -> {
                    val id = "status$index"
                    appendInlineContent(id, ":${status.emoji.name}:")
                    emoji[id] = InlineTextContent(
                        Placeholder((SIZE_EM + GAP_EM).em, SIZE_EM.em, PlaceholderVerticalAlign.TextCenter),
                    ) { InlineStatusEmoji(status) }
                }
            }
        }
    }
    text to emoji
}

@Composable
private fun InlineStatusEmoji(status: StatusEmoji) = BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
    val size = maxHeight
    EmojiView(status.emoji, status.imageUrls, size)
}

/**
 * The people of a direct conversation, as the inbox and recent conversations name them
 * (inbox_ui.ts format_dm, recent_view_ui.ts): everyone else, or you alone in a conversation with
 * yourself, sorted by name, each with their status emoji.
 */
fun RealmState.directNamesWithStatus(
    conversation: Conversation.Direct,
    order: Comparator<in String> = Collator.getInstance(),
): List<NameWithStatus> =
    conversation.recipientIds(selfUserId).map { NameWithStatus(userName(it), statusEmojiOf(it)) }.sortedWith(compareBy(order) { it.name })
