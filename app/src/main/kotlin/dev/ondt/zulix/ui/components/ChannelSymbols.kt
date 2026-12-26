package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.unit.em
import dev.ondt.zulix.core.model.Channel

/** What a channel's symbol is in a text: a separator that's invisible and that TalkBack doesn't read. */
const val CHANNEL_SYMBOL = '\u2063'

/** The symbol in front of the [channel]'s name, which comes next and stays on its line. The text needs [channelSymbols]. */
fun AnnotatedString.Builder.appendSymbol(channel: Channel) {
    appendInlineContent(channel.symbolKey, "$CHANNEL_SYMBOL")
    append('\u00A0')
}

/** The inline content of a text with the symbols of [channels], as large and as far from the names as in a [PathText]. */
@Composable
fun channelSymbols(channels: List<Channel>): Map<String, InlineTextContent> = remember(channels) {
    channels.associate { channel ->
        channel.symbolKey to InlineTextContent(Placeholder(1.25.em, 1.125.em, PlaceholderVerticalAlign.TextCenter)) {
            BoxWithConstraints(Modifier.fillMaxSize(), Alignment.CenterStart) { ChannelIcon(channel, size = maxHeight) }
        }
    }
}

private val Channel.symbolKey get() = "channel $id"
