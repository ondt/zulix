package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.LocalNameLinks
import dev.ondt.zulix.ui.components.NameWithState
import dev.ondt.zulix.ui.components.PathText
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.components.shownVisibility
import dev.ondt.zulix.ui.components.withLinks
import dev.ondt.zulix.ui.home.DirectPath
import dev.ondt.zulix.ui.home.nameStyle
import dev.ondt.zulix.ui.home.recipientBarName
import dev.ondt.zulix.ui.theme.drawnLine

/**
 * What names a conversation on one line, above messages, drafts and what a search found, with something at its [end].
 * Large text has the topic on a line of its own, or on as many as [topicLines]. Without [showsChannel] it's only the topic.
 */
@Composable
internal fun ConversationLine(
    conversation: Conversation,
    realm: RealmState,
    modifier: Modifier = Modifier,
    showsChannel: Boolean = true,
    /** Where in the topic's name a search found its words. */
    matches: List<IntRange> = emptyList(),
    topicLines: Int = 2,
    end: (@Composable () -> Unit)? = null,
) {
    val isLarge = isLargeFont()
    val (plainName, icons) = recipientBarName(conversation, realm)
    val name = plainName.withMatches(matches).withLinks(LocalNameLinks.current)
    val channel = (conversation as? Conversation.Topic)?.takeIf { showsChannel }?.let { realm.channel(it.channelId) }
    val state = shownVisibility(conversation, realm)
    val topic = @Composable { inner: Modifier, lines: Int ->
        NameWithState(name, state, inner, lines, RecipientBarText, fontStyle = conversation.nameStyle)
    }
    if (isLarge && conversation is Conversation.Topic && showsChannel) {
        Column(modifier, Arrangement.Center) {
            val line = RecipientBarText.drawnLine(LocalDensity.current)
            Row(Modifier.height(line), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    PathText(channel, end = null, maxLines = 1, style = RecipientBarText, channelWeight = FontWeight.Medium)
                }
                end?.invoke()
            }
            topic(if (end == null) Modifier else Modifier.padding(end = Gutter), topicLines)
        }
        return
    }
    val lines = if (isLarge) 2 else 1
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).padding(end = if (end == null) 0.dp else 6.dp)) {
            when (conversation) {
                is Conversation.Direct -> DirectPath(
                    conversation,
                    realm,
                    name,
                    maxLines = lines,
                    style = RecipientBarText,
                    pictureSize = 20.sp,
                    groupColor = LocalContentColor.current,
                    icons = icons,
                )

                is Conversation.Topic -> if (showsChannel) {
                    PathText(
                        channel,
                        name,
                        maxLines = 1,
                        style = RecipientBarText,
                        channelWeight = FontWeight.Medium,
                        endWeight = FontWeight.SemiBold,
                        endStyle = conversation.nameStyle,
                        maxChannelWidth = 130.dp,
                        state = state,
                    )
                } else {
                    topic(Modifier, lines)
                }
            }
        }
        end?.invoke()
    }
}
