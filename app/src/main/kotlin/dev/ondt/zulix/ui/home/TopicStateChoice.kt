package dev.ondt.zulix.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.ui.WithWidth
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ButtonPadding
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.appendSymbol
import dev.ondt.zulix.ui.components.channelSymbols
import dev.ondt.zulix.ui.components.connectedButtonColors
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.components.symbol

/**
 * Whether you mute, unmute or follow a topic, or it's the same as its [channel], which says what that is. One choice in one
 * block: Material's connected buttons, but in two rows, as that one needs the width. With large text each has a row.
 */
@Composable
internal fun TopicStateChoice(chosen: TopicVisibility, channel: Channel, onChoose: (TopicVisibility) -> Unit) {
    // Only where it means something, as in the web app. It stays while the sheet is open, so that nothing moves.
    var hasUnmute by remember(channel.id) { mutableStateOf(channel.isMuted) }
    if (chosen == TopicVisibility.UNMUTED) hasUnmute = true
    val own = listOfNotNull(TopicVisibility.MUTED, TopicVisibility.UNMUTED.takeIf { hasUnmute }, TopicVisibility.FOLLOWED)
        .map { it to stringResource(it.label) }
    val gap = ButtonGroupDefaults.ConnectedSpaceBetween

    WithWidth(Modifier.fillMaxWidth().padding(horizontal = SheetMargin), margins = SheetMargin * 2) { width ->
        val measurer = rememberTextMeasurer()
        val style = MaterialTheme.typography.labelLarge
        val widest =
            with(LocalDensity.current) { own.maxOf { (_, label) -> measurer.measure(label, style, maxLines = 1).size.width }.toDp() }
        val needed = widest + ToggleButtonDefaults.IconSize + ToggleButtonDefaults.IconSpacing + ButtonPadding * 2
        val isBeside = needed * own.size + gap * (own.size - 1) <= width

        Column(Modifier.selectableGroup(), Arrangement.spacedBy(gap)) {
            StateButton(
                chosen == TopicVisibility.INHERIT,
                { onChoose(TopicVisibility.INHERIT) },
                blockShapes(isTop = true),
                Modifier.fillMaxWidth(),
                ToggleButtonDefaults.contentPaddingFor(ToggleButtonDefaults.MinHeight),
            ) { SameAsChannel(channel, isChosen = chosen == TopicVisibility.INHERIT) }
            if (isBeside) {
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    own.forEachIndexed { index, (state, label) ->
                        val shapes = blockShapes(isBottomStart = index == 0, isBottomEnd = index == own.lastIndex)
                        StateButton(state == chosen, { onChoose(state) }, shapes, Modifier.weight(1f)) { OwnState(state, label) }
                    }
                }
            } else {
                own.forEachIndexed { index, (state, label) ->
                    val isLast = index == own.lastIndex
                    val shapes = blockShapes(isBottomStart = isLast, isBottomEnd = isLast)
                    StateButton(state == chosen, { onChoose(state) }, shapes, Modifier.fillMaxWidth()) { OwnState(state, label) }
                }
            }
        }
    }
}

@Composable
private fun StateButton(
    isChosen: Boolean,
    onChoose: () -> Unit,
    shapes: ToggleButtonShapes,
    modifier: Modifier,
    padding: PaddingValues = PaddingValues(horizontal = ButtonPadding),
    content: @Composable RowScope.() -> Unit,
) = ToggleButton(
    checked = isChosen,
    onCheckedChange = { if (!isChosen) onChoose() },
    // As high as what a finger needs. Lower ones would get that room around them, which would tear the rows apart.
    modifier = modifier.heightIn(min = LocalMinimumInteractiveComponentSize.current).semantics { role = Role.RadioButton },
    shapes = shapes,
    colors = connectedButtonColors(),
    contentPadding = padding,
    content = content,
)

@Composable
private fun OwnState(state: TopicVisibility, label: String) {
    AppIcon(state.symbol, size = ToggleButtonDefaults.IconSize)
    Spacer(Modifier.width(ToggleButtonDefaults.IconSpacing))
    Text(label, maxLines = 1, softWrap = false)
}

/** "Same as # garden" and what that gives now, whatever the topic has instead. A long name is cut, the rest never. */
@Composable
private fun RowScope.SameAsChannel(channel: Channel, isChosen: Boolean) {
    val fill = if (isChosen) MaterialTheme.colorScheme.primaryContainer else Color.Unspecified
    val given = stringResource(if (channel.isMuted) R.string.muted else R.string.recent_not_muted)
    val spoken = stringResource(R.string.topic_visibility_same, channel.name)
    val (before, after) = stringResource(R.string.topic_visibility_same, "\n").split('\n')
    val text = buildAnnotatedString {
        append(before)
        appendSymbol(channel)
        append(channel.name)
        append(after)
    }
    val symbols = channelSymbols(listOf(channel), fill)
    val state = @Composable {
        AppIcon((if (channel.isMuted) TopicVisibility.MUTED else TopicVisibility.INHERIT).symbol, size = ToggleButtonDefaults.IconSize)
        Spacer(Modifier.width(ToggleButtonDefaults.IconSpacing))
        Text(given, maxLines = 1, softWrap = false)
    }
    val whole = Modifier.weight(1f).clearAndSetSemantics { contentDescription = "$spoken, $given" }
    if (isLargeFont()) {
        Column(whole) {
            Text(text, inlineContent = symbols, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) { state() }
        }
    } else {
        Row(whole, verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), inlineContent = symbols, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(ToggleButtonDefaults.IconSpacing))
            state()
        }
    }
}

/** Material's shapes of connected buttons, round only where the button is at a corner of the whole block. */
@Composable
private fun blockShapes(isTop: Boolean = false, isBottomStart: Boolean = false, isBottomEnd: Boolean = false): ToggleButtonShapes {
    val inner = ButtonGroupDefaults.connectedMiddleButtonShapes()
    val outer = ButtonGroupDefaults.connectedButtonCheckedShape
    fun Shape.rounded() = (this as CornerBasedShape).run {
        copy(
            topStart = if (isTop) outer.topStart else topStart,
            topEnd = if (isTop) outer.topEnd else topEnd,
            bottomEnd = if (isBottomEnd) outer.bottomEnd else bottomEnd,
            bottomStart = if (isBottomStart) outer.bottomStart else bottomStart,
        )
    }
    return inner.copy(shape = inner.shape.rounded(), pressedShape = inner.pressedShape.rounded())
}

private val TopicVisibility.label get() = when (this) {
    TopicVisibility.MUTED -> R.string.topic_visibility_mute
    TopicVisibility.UNMUTED -> R.string.topic_visibility_unmute
    TopicVisibility.FOLLOWED -> R.string.topic_visibility_follow
    TopicVisibility.INHERIT -> R.string.topic_visibility_same
}
