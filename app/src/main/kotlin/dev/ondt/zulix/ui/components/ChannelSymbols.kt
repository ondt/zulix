package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.shownVisibility

// In a list whose rows are channels to look through or pick from, the symbol is in a column of its own, as in the Channels tab.
// Where a channel's name is part of a text, such as a title or a sentence, the symbol is a character in front of the name.

/** The [channel]'s name on one line, for the row of such a list. "(archived)" or the icon of a muted one stays when the [name] is cut. */
@Composable
fun ChannelName(channel: Channel, modifier: Modifier = Modifier, name: AnnotatedString = AnnotatedString(channel.name)) =
    if (channel.isArchived) {
        Row(modifier) {
            Text(name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(" " + stringResource(R.string.archived_mark), color = rowDetailsColor, maxLines = 1)
        }
    } else {
        NameWithState(name, channel.shownVisibility, modifier)
    }

/** What a channel's symbol is in a text: a separator that's invisible and that TalkBack doesn't read. */
const val CHANNEL_SYMBOL = "\u2063"

/** The symbol in front of the [channel]'s name, which comes next and stays on its line. The text needs [channelSymbols]. */
fun AnnotatedString.Builder.appendSymbol(channel: Channel) {
    appendInlineContent(channel.symbolKey, CHANNEL_SYMBOL)
    append('\u00A0')
}

/** The inline content of a text with the symbols of [channels], as large and as far from the names as in a [PathText], and fitted to a [fill] behind them. */
@Composable
fun channelSymbols(channels: List<Channel>, fill: Color = Color.Unspecified): Map<String, InlineTextContent> = remember(channels, fill) {
    channels.associate { channel ->
        channel.symbolKey to InlineTextContent(Placeholder(1.25.em, 1.125.em, PlaceholderVerticalAlign.TextCenter)) {
            BoxWithConstraints(Modifier.fillMaxSize(), Alignment.CenterStart) { ChannelIcon(channel, size = maxHeight, fill = fill) }
        }
    }
}

private val Channel.symbolKey get() = "channel $id"

/** "# channel" in a sentence, or "# channel > topic", with the icon of its [state] behind the last word. */
@Immutable
data class NamedChannel(
    val channel: Channel,
    val topic: AnnotatedString? = null,
    val state: TopicVisibility? = if (topic == null) channel.shownVisibility else null,
)

/** The [topic] as in a sentence, or null in a channel that isn't known. */
@Composable
fun namedTopic(topic: Conversation.Topic, realm: RealmState): NamedChannel? =
    realm.channel(topic.channelId)?.let { NamedChannel(it, topicNameText(topic.topic, realm), shownVisibility(topic, realm)) }

/** A [text] in which a [CHANNEL_SYMBOL] stands for each of the [names], in their order. */
@Composable
fun TextWithChannels(
    text: AnnotatedString,
    names: List<NamedChannel>,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = LocalTextStyle.current,
    nameWeight: FontWeight? = null,
) {
    val archived = stringResource(R.string.archived_mark)
    val written = remember(text, names, nameWeight, archived) {
        buildAnnotatedString {
            var at = 0
            for (name in names) {
                val next = text.indexOf(CHANNEL_SYMBOL, at)
                if (next < 0) break
                append(text.subSequence(at, next))
                withStyle(SpanStyle(fontWeight = nameWeight)) { append(name, archived) }
                at = next + 1
            }
            append(text.subSequence(at, text.length))
        }
    }
    val states = names.mapNotNull { it.state }.distinct().associate { it.key to stateSymbol(it) }
    Text(written, modifier, color, inlineContent = channelSymbols(names.map { it.channel }) + states, style = style)
}

/** The icon of a [state] behind a name in a text that may be cut. */
@Composable
fun StateBehind(state: TopicVisibility) =
    StateIcon(state, with(LocalDensity.current) { LocalTextStyle.current.fontSize.toDp() } * 1.125f, Modifier.padding(start = 4.dp))

private fun AnnotatedString.Builder.append(name: NamedChannel, archived: String) {
    appendSymbol(name.channel)
    append(name.channel.name)
    if (name.channel.isArchived) append(" $archived")
    if (name.topic != null) {
        append(" > ")
        append(name.topic)
    }
    if (name.state != null) {
        append('\u00A0')
        appendInlineContent(name.state.key, CHANNEL_SYMBOL)
    }
}

private val TopicVisibility.key get() = "state $name"

private fun stateSymbol(state: TopicVisibility) = InlineTextContent(Placeholder(1.125.em, 1.125.em, PlaceholderVerticalAlign.TextCenter)) {
    BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) { StateIcon(state, maxHeight) }
}
