package dev.ondt.zulix.ui.components

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.theme.ZulixTheme

// Whether you follow, unmuted or muted a topic, or muted a channel: an icon right behind the end of its name.

/** What the icon behind the name of a [conversation] tells, or null for none. */
@Composable
fun shownVisibility(conversation: Conversation, realm: RealmState): TopicVisibility? =
    (conversation as? Conversation.Topic)?.let { realm.shownVisibility(it, ZulixTheme.differences.topicsFollowChannel) }

val TopicVisibility.symbol
    get() = when (this) {
        TopicVisibility.MUTED -> R.drawable.ic_mute
        TopicVisibility.UNMUTED -> R.drawable.ic_unmute
        TopicVisibility.INHERIT -> R.drawable.ic_inherit
        TopicVisibility.FOLLOWED -> R.drawable.ic_follow
    }

/** For TalkBack. */
val TopicVisibility.description
    get() = when (this) {
        TopicVisibility.MUTED -> R.string.muted
        TopicVisibility.UNMUTED -> R.string.topic_unmuted
        TopicVisibility.FOLLOWED, TopicVisibility.INHERIT -> R.string.recent_followed
    }

@Composable
fun StateIcon(state: TopicVisibility, size: Dp, modifier: Modifier = Modifier) = Mark(state.symbol, state.description, modifier, size)

/** The [name] of a channel or a topic by itself, with its [state] right behind the last word, or behind the "…" of what's cut. */
@Composable
fun NameWithState(
    name: AnnotatedString,
    state: TopicVisibility?,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    fontStyle: FontStyle? = null,
    /** What a tap on the icon does, as of [PathText]. */
    onStateClick: (() -> Unit)? = null,
) {
    if (state == null && !name.hasStringAnnotations(NAME_LINK, 0, name.length)) {
        Text(
            name,
            modifier,
            color,
            fontStyle = fontStyle,
            fontWeight = fontWeight,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            style = style,
        )
    } else {
        PathText(
            name = "",
            name,
            spokenName = "",
            modifier,
            maxLines,
            style.copy(color = color.takeOrElse { style.color.takeOrElse { LocalContentColor.current } }),
            endWeight = fontWeight ?: style.fontWeight ?: FontWeight.Normal,
            endStyle = fontStyle,
            state = state,
            onStateClick = onStateClick,
        )
    }
}
