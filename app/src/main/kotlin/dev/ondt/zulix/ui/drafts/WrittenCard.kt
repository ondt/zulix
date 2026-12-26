package dev.ondt.zulix.ui.drafts

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.description
import dev.ondt.zulix.ui.components.groupShapes
import dev.ondt.zulix.ui.components.shownVisibility
import dev.ondt.zulix.ui.compose.composeTarget
import dev.ondt.zulix.ui.content.InterelementSpace
import dev.ondt.zulix.ui.feed.ConversationLine
import dev.ondt.zulix.ui.theme.messageTextStyle

/**
 * A message you wrote that isn't sent yet, or a reminder of one, as a group of two: its conversation, with a [stamp], and
 * the [content] as it will look, with [buttons]. A longer one is cut, fading out. A tap anywhere is [onClick]: links and pictures in it
 * don't open here.
 */
@Composable
internal fun WrittenCard(
    /** Null if it was still to be chosen, or isn't known. */
    conversation: Conversation?,
    realm: RealmState,
    stamp: String,
    /** For TalkBack, in place of the content. */
    text: String,
    onClickLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Null while nothing is being selected. */
    isSelected: Boolean? = null,
    isEnabled: Boolean = true,
    onLongClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    /** What went wrong with it. */
    error: String? = null,
    /** In place of the [conversation], if there's none. */
    noConversation: String = stringResource(R.string.draft_no_conversation),
    /** Above the [content], and never cut. */
    note: (@Composable () -> Unit)? = null,
    buttons: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val background = if (isSelected == true) colors.secondaryContainer else colors.surfaceContainer
    val name = if (conversation == null) noConversation else composeTarget(conversation, realm)
    val state = conversation?.let { shownVisibility(it, realm) }?.let { stringResource(it.description) }
    val touches = remember { MutableInteractionSource() }
    val part = Modifier.fillMaxWidth().clip(groupShapes().shape).background(background)
    Group(
        modifier.combinedClickable(
            touches,
            ripple(),
            isEnabled,
            onClickLabel = onClickLabel,
            onLongClickLabel = onLongClickLabel,
            onLongClick = onLongClick,
            onClick = onClick,
        ).semantics(mergeDescendants = true) {
            contentDescription = listOfNotNull(name.toString(), state, stamp, error, text).joinToString(". ")
            if (isSelected != null) selected = isSelected
        },
    ) {
        Row(
            part.clearAndSetSemantics {}.heightIn(min = 48.dp).padding(horizontal = SidePadding, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isSelected != null) Checkbox(isSelected, onCheckedChange = null)
            CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
                val time = @Composable {
                    Text(stamp, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                }
                if (conversation == null) {
                    Text(name.toString(), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    time()
                } else {
                    ConversationLine(conversation, realm, Modifier.weight(1f)) { time() }
                }
            }
        }
        Row(
            part.padding(start = SidePadding, end = if (buttons == null) SidePadding else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).clearAndSetSemantics {}) {
                Box(Modifier.padding(vertical = 12.dp)) {
                    CompositionLocalProvider(LocalTextStyle provides messageTextStyle.copy(color = colors.onSurface)) {
                        Column(verticalArrangement = Arrangement.spacedBy(InterelementSpace)) {
                            note?.invoke()
                            Box(Modifier.fadingOut(background)) { content() }
                        }
                    }
                    // Over it, with the card's own ripple.
                    Box(
                        Modifier.matchParentSize().combinedClickable(
                            touches,
                            indication = null,
                            isEnabled,
                            onLongClick = onLongClick,
                            onClick = onClick,
                        ),
                    )
                }
                if (error != null) {
                    Text(
                        error,
                        Modifier.padding(bottom = 12.dp),
                        color = colors.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            if (buttons != null) CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant) { buttons() }
        }
    }
}

private val SidePadding = 16.dp

/** A longer message is cut there, fading out: 12 lines of text. */
private val LongestText = 270.sp

/** At most [LongestText] high, and if there's more, its end fades into the [background]. */
@Composable
private fun Modifier.fadingOut(background: Color): Modifier {
    val longest = with(LocalDensity.current) { LongestText.toDp() }
    return heightIn(max = longest)
        .drawWithContent {
            drawContent()
            if (size.height >= longest.toPx() - 1f) {
                val fade = 48.dp.toPx()
                drawRect(
                    Brush.verticalGradient(listOf(background.copy(alpha = 0f), background), size.height - fade, size.height),
                    Offset(0f, size.height - fade),
                    Size(size.width, fade),
                )
            }
        }
        .clipToBounds()
        .wrapContentHeight(Alignment.Top, unbounded = true)
}
