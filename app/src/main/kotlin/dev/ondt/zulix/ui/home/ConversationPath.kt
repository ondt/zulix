package dev.ondt.zulix.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.BotMark
import dev.ondt.zulix.ui.components.LocalNameLinks
import dev.ondt.zulix.ui.components.PathText
import dev.ondt.zulix.ui.components.UserPicture
import dev.ondt.zulix.ui.components.centeredOnLine
import dev.ondt.zulix.ui.components.shownVisibility
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.components.withLinks

/**
 * What names a conversation wherever there's room for more than one line: "# channel > topic" ([PathText]), or the
 * people of a direct one behind a picture or an icon. The icon of a topic's state is right behind its name.
 */
@Composable
internal fun ConversationPath(
    conversation: Conversation,
    realm: RealmState,
    modifier: Modifier = Modifier,
    maxLines: Int = 2,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    weight: FontWeight = FontWeight.Medium,
    channel: Channel? = (conversation as? Conversation.Topic)?.let { realm.channel(it.channelId) },
    /** Of a direct conversation, where they aren't what lists show. */
    names: AnnotatedString? = null,
    /** As of [PathText]. */
    splits: Boolean = false,
    keepsStateRoom: Boolean = false,
) = when (conversation) {
    is Conversation.Topic -> PathText(
        channel,
        topicNameText(conversation.topic, realm).withLinks(LocalNameLinks.current),
        modifier,
        maxLines,
        style,
        endWeight = weight,
        endStyle = conversation.nameStyle,
        splits = splits,
        state = shownVisibility(conversation, realm),
        keepsStateRoom = keepsStateRoom,
    )

    is Conversation.Direct ->
        DirectPath(
            conversation,
            realm,
            names ?: conversationNameText(conversation, realm),
            modifier,
            maxLines,
            style.copy(fontWeight = weight),
        )
}

/** The [names] of a direct conversation, behind the other person's picture or the icon of a group. */
@Composable
internal fun DirectPath(
    conversation: Conversation.Direct,
    realm: RealmState,
    names: AnnotatedString,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    style: TextStyle,
    pictureSize: TextUnit = 22.sp,
    groupColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    icons: Map<String, InlineTextContent> = emptyMap(),
) = Row(modifier, Arrangement.spacedBy(8.dp)) {
    val size = with(LocalDensity.current) { pictureSize.toDp() }
    val picture = Modifier.centeredOnLine(style)
    val person = realm.users[conversation.otherUserIds.firstOrNull() ?: realm.selfUserId]
    if (conversation.otherUserIds.size > 1) {
        AppIcon(R.drawable.ic_symbol_group, picture, size, groupColor)
    } else {
        UserPicture(person, size, picture)
    }
    Row(Modifier.weight(1f, fill = false)) {
        Text(
            names,
            Modifier.weight(1f, fill = false),
            color = LocalContentColor.current,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            style = style,
            inlineContent = icons,
        )
        // Unless the names have it, as they do between others.
        if (icons.isEmpty() && conversation.otherUserIds.size == 1 && person?.isBot == true) {
            Box(Modifier.centeredOnLine(style)) { BotMark() }
        }
    }
}
