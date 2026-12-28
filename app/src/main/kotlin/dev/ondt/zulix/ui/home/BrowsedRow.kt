package dev.ondt.zulix.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canRead
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.ChannelName
import dev.ondt.zulix.ui.components.ChannelPresses
import dev.ondt.zulix.ui.components.channelPresses
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.components.rowDetailsColor

/** The same as in the Channels tab, but one whose messages you can't read has nothing to open but its sheet. */
@Composable
internal fun browsePresses(
    channel: Channel,
    realm: RealmState?,
    tap: ChannelAction,
    onNavigate: (Screen) -> Unit,
    onMenu: () -> Unit,
): ChannelPresses {
    val presses = channelPresses(channel, onNavigate, tap, onMenu)
    val canRead = remember(channel, realm) { realm?.canRead(channel) != false }
    return if (canRead) presses else ChannelPresses(presses.longLabel, onMenu, presses.longLabel, onMenu)
}

/**
 * A channel with what it's about. With [hasJoin] there's a button to subscribe to it, or that you have, or that you may not, and with
 * [hasFigures] how many are subscribed and how much is written there.
 */
@Composable
internal fun BrowsedRow(
    channel: Channel,
    realm: RealmState,
    shapes: ListItemShapes,
    presses: ChannelPresses,
    joinWidth: Dp,
    hasJoin: Boolean,
    hasFigures: Boolean,
    isMarked: Boolean,
    onSubscribe: () -> Unit,
) {
    val isLarge = isLargeFont()
    val isYours = channel.id in realm.channels
    val canJoin = remember(realm, channel) { isYours || realm.canRead(channel) }
    val end: (@Composable () -> Unit)? = when {
        !hasJoin -> null

        canJoin -> {
            {
                Join(
                    stringResource(R.string.channels_subscribe),
                    stringResource(R.string.channels_subscribed),
                    isYours,
                    isMarked,
                    joinWidth,
                    onClick = onSubscribe,
                )
            }
        }

        else -> {
            {
                val color = quietColor(isMarked)
                Text(
                    stringResource(R.string.channels_invite_only),
                    color = color,
                    maxLines = 1,
                    style = ButtonDefaults.textStyleFor(JoinHeight),
                )
            }
        }
    }
    ChannelLine(shapes, presses, isMarked = isMarked, lead = { ChannelIcon(channel, size = 20.dp) }) {
        val quiet = if (isMarked) LocalContentColor.current else rowDetailsColor
        Column(Modifier.weight(1f)) {
            ChannelName(channel)
            val description = remember(channel.description) { channel.description.replace('\n', ' ').trim() }
            if (description.isNotEmpty()) {
                Text(
                    description,
                    color = quiet,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (hasFigures) Figures(channel, quiet)
            if (isLarge && end != null) Box(Modifier.padding(top = 4.dp)) { end() }
        }
        if (end != null && !isLarge) {
            Spacer(Modifier.width(12.dp))
            end()
        }
    }
}

/** How many are subscribed, and how many messages a week there are, as the web app has them (browse_streams_list_item.hbs). */
@Composable
private fun Figures(channel: Channel, color: Color) {
    val subscribers = channel.subscriberCount
    val weekly = channel.weeklyTraffic
    val new = stringResource(R.string.channels_new)
    val spoken = listOfNotNull(
        subscribers?.let { pluralStringResource(R.plurals.channel_subscribers, it, it) },
        weekly?.let { pluralStringResource(R.plurals.channels_weekly_spoken, it, it) } ?: new,
    ).joinToString()
    Row(
        Modifier.padding(top = 2.dp).clearAndSetSemantics { contentDescription = spoken },
        Arrangement.spacedBy(16.dp),
        Alignment.CenterVertically,
    ) {
        if (subscribers != null) Figure(R.drawable.ic_symbol_group, "$subscribers", color)
        val traffic = weekly?.let { stringResource(R.string.channels_weekly, it) } ?: new
        Figure(R.drawable.ic_symbol_bar_chart.takeIf { weekly != null }, traffic, color)
    }
}

@Composable
internal fun Figure(
    icon: Int?,
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodySmall,
) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    // As large as the line of text.
    if (icon != null) AppIcon(icon, Modifier.padding(end = 4.dp), with(LocalDensity.current) { 16.sp.toDp() }, color)
    Text(text, color = color, maxLines = 1, style = style)
}

/** The button [join], or [joined] if you're in it. Both take the same room, the [width], so that nothing moves in between. */
@Composable
internal fun Join(
    join: String,
    joined: String,
    isYours: Boolean,
    isMarked: Boolean,
    width: Dp,
    isEnabled: Boolean = true,
    onClick: () -> Unit,
) = Box(
    Modifier.minimumInteractiveComponentSize().widthIn(min = width),
    // It's below the text then, not at the row's end.
    if (isLargeFont()) Alignment.CenterStart else Alignment.CenterEnd,
) {
    val height = JoinHeight
    val style = ButtonDefaults.textStyleFor(height)
    val onMark = LocalContentColor.current
    if (isYours) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val quiet = quietColor(isMarked)
            AppIcon(R.drawable.ic_symbol_check, size = ButtonDefaults.iconSizeFor(height), tint = quiet)
            Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(height)))
            Text(joined, color = quiet, maxLines = 1, style = style)
        }
    } else {
        OutlinedButton(
            onClick,
            ButtonDefaults.shapesFor(height),
            Modifier.heightIn(min = height),
            isEnabled,
            // Material's is gray, like the rest of the row. On the mark, violet and the usual outline would be lost.
            colors = ButtonDefaults.outlinedButtonColors(contentColor = if (isMarked) onMark else MaterialTheme.colorScheme.primary),
            border = if (isMarked) BorderStroke(1.dp, onMark) else ButtonDefaults.outlinedButtonBorder(isEnabled),
            contentPadding = ButtonDefaults.contentPaddingFor(height),
        ) { Text(join, maxLines = 1, style = style) }
    }
}

/** The usual gray is hard to read on the mark. */
@Composable
private fun quietColor(isMarked: Boolean): Color = if (isMarked) LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant

/** Material's smallest button, as there's one in every row. */
private val JoinHeight = ButtonDefaults.ExtraSmallContainerHeight

/** What the wider of [Join]'s two takes. */
@Composable
internal fun rememberJoinWidth(
    join: String = stringResource(R.string.channels_subscribe),
    joined: String = stringResource(R.string.channels_subscribed),
): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val height = JoinHeight
    val style = ButtonDefaults.textStyleFor(height)
    val padding = ButtonDefaults.contentPaddingFor(height)
    val icon = ButtonDefaults.iconSizeFor(height) + ButtonDefaults.iconSpacingFor(height)
    return remember(measurer, density, direction, style, join, joined) {
        fun width(text: String) = with(density) { measurer.measure(text, style, maxLines = 1).size.width.toDp() }
        maxOf(
            width(join) + padding.calculateLeftPadding(direction) + padding.calculateRightPadding(direction),
            width(joined) + icon,
        )
    }
}
