package dev.ondt.zulix.ui.components

import android.content.res.Resources
import androidx.annotation.DrawableRes
import androidx.annotation.PluralsRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.decode.DataSource
import coil3.request.ImageRequest
import coil3.size.Precision
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.MovePartlyAllowedException
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.data.AvatarStore
import dev.ondt.zulix.data.LoginException
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.home.ChannelAction
import dev.ondt.zulix.ui.theme.Roboto
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.toScreen
import kotlinx.coroutines.flow.collectLatest
import java.io.IOException

@Composable
fun AppIcon(
    @DrawableRes id: Int,
    modifier: Modifier = Modifier,
    /** Material's, for lists and bars. Chips, menus and buttons have a smaller one of their own in the library. */
    size: Dp = 24.dp,
    tint: Color = LocalContentColor.current,
    contentDescription: String? = null,
) {
    val pixels = with(LocalDensity.current) { size.roundToPx() }.coerceAtLeast(1)
    Icon(sharpIconPainter(id, pixels), contentDescription, modifier.size(size), tint)
}

@Composable
fun AppIconButton(
    @DrawableRes id: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = LocalContentColor.current,
    interactionSource: MutableInteractionSource? = null,
    /** Unless holding it does something of its own. */
    showsName: Boolean = true,
) {
    val name = if (showsName) rememberHeldName() else null
    IconButton(
        onClick,
        IconButtonDefaults.shapes(),
        if (name == null) modifier else modifier.then(name.hold()),
        enabled,
        IconButtonDefaults.iconButtonColors(contentColor = tint),
        interactionSource,
    ) {
        AppIcon(id, contentDescription = contentDescription)
        name?.Tooltip(contentDescription)
    }
}

/**
 * An icon button that shows whether something is on. Then it has a color and another shape, both the library's. Holding it
 * shows its name.
 */
@Composable
fun OnOffIconButton(
    @DrawableRes id: Int,
    contentDescription: String,
    isOn: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** On the page the weaker fill is enough. */
    isInBox: Boolean = false,
) {
    val name = rememberHeldName()
    val colors = MaterialTheme.colorScheme
    IconToggleButton(
        isOn,
        { onClick() },
        IconButtonDefaults.toggleableShapes(),
        modifier.then(name.hold()),
        enabled,
        IconButtonDefaults.iconToggleButtonColors(
            contentColor = colors.onSurfaceVariant,
            checkedContainerColor = if (isInBox) colors.primaryContainer else colors.secondaryContainer,
            checkedContentColor = if (isInBox) colors.onPrimaryContainer else colors.onSecondaryContainer,
        ),
    ) {
        AppIcon(id, contentDescription = contentDescription)
        name.Tooltip(contentDescription)
    }
}

/**
 * Rounded square, as in the web app (4 px corners on 28 to 40 px pictures there). Grey while the
 * picture loads, if it fails, or without one; once it's drawn, nothing is behind it, so a picture
 * with transparent corners shows the row's own background there. A picture already in memory
 * comes in the first frame, without the grey; one that has to load fades in as the grey fades out.
 *
 * Drawn larger than the server's usual 100 px, it changes to a sharper one ([AvatarStore]) once that's
 * in memory, with the usual one there until then.
 *
 * With a [square], the picture is a little smaller, on that color. Choose it before giving the [url], or the picture moves.
 */
@Composable
fun Avatar(url: String?, size: Dp, modifier: Modifier = Modifier, square: Color? = null) {
    val context = LocalPlatformContext.current
    val pixels = with(LocalDensity.current) { size.roundToPx() }
    // A known size lets Coil find the picture in memory before the first layout. Inexact, so a
    // copy kept for a larger avatar of the same person serves a smaller one too.
    val avatars = remember(context) { AvatarStore.get(context) }
    val shown = LocalFirstShown.current
    val sharp = remember(url, pixels, avatars) { avatars.sharp(url, pixels) }
    var isSharp by remember(sharp, pixels) { mutableStateOf(sharp != null && avatars.isInMemory(sharp, pixels)) }
    if (sharp != null && !isSharp) {
        LaunchedEffect(sharp, pixels) {
            shown?.await()
            avatars.isUnmetered.collectLatest { if (avatars.load(sharp, pixels)) isSharp = true }
        }
    }
    val tries = rememberPictureTries(url)
    val request = remember(url, pixels, context, sharp, isSharp) {
        if (sharp != null && isSharp) {
            avatars.request(sharp, pixels)
        } else {
            ImageRequest.Builder(context).data(url).untilShown(shown).size(pixels).precision(Precision.INEXACT).build()
        }
    }
    val placeholder = ZulixTheme.colors.code
    val filter = if (isInMutedRow) ZulixTheme.colors.muted.pictureFilter else null
    // Read only while drawing, so the picture's arrival redraws this avatar and nothing else.
    var cover by remember(url, pixels) { mutableFloatStateOf(1f) }
    var fading by remember(url, pixels) { mutableStateOf(false) }
    LaunchedEffect(fading) {
        if (fading) animate(cover, 0f, animationSpec = tween(CROSSFADE_MS, easing = LinearEasing)) { value, _ -> cover = value }
    }
    key(tries.number) {
        AsyncImage(
            model = request,
            contentDescription = null,
            imageLoader = if (isSharp) avatars.loader else SingletonImageLoader.get(context),
            contentScale = ContentScale.Crop,
            colorFilter = filter,
            modifier = modifier
                .triedAgain(tries)
                .size(size)
                .clip(avatarShape(size))
                .drawBehind {
                    if (square != null) drawRect(square)
                    if (cover > 0f) drawRect(placeholder, alpha = cover, colorFilter = filter)
                }
                .padding(if (square == null) 0.dp else size / 10),
            onState = { state ->
                if (state is AsyncImagePainter.State.Success) {
                    tries.onSuccess()
                    val source = state.result.dataSource
                    if (source == DataSource.MEMORY_CACHE || source == DataSource.MEMORY) cover = 0f else fading = true
                } else if (state is AsyncImagePainter.State.Error && isSharp) {
                    isSharp = false // gone from memory and disk since
                } else if (state is AsyncImagePainter.State.Error && url != null) {
                    tries.onError(state.result.throwable)
                } else if (state.painter == null) {
                    cover = 1f
                    fading = false
                }
            },
        )
    }
}

/** Of a picture this large. */
fun avatarShape(size: Dp) = RoundedCornerShape(size / 8)

/** Coil's crossfade, which every picture but one from memory gets. */
private const val CROSSFADE_MS = 200

/**
 * The unread count in every list, sized as the web app's (app_components.css .unread_count):
 * digits at 0.8571em of the base at normal weight, so 14sp there and 13sp in Roboto, on a box
 * of 18.5sp, with 4sp each side and 4sp corners. Like there it has no minimum width: every
 * digit of Roboto is as wide, so one digit is always a 15 by 18.5 pill. Every size is in
 * sp, so the box grows with the phone's font size instead of clipping the digits.
 */
@Composable
fun UnreadCount(
    count: Int,
    modifier: Modifier = Modifier,
    /** What it's drawn on. */
    background: Color = rowContainer(),
    /** What it counts, for TalkBack. */
    @PluralsRes description: Int = R.plurals.unread_count,
    /** Whether it only counts what's muted. */
    isMuted: Boolean = isInMutedRow,
    /** Marks what it counts as read, on a tap. Compose widens its touch target to 48dp. */
    onMarkRead: (() -> Unit)? = null,
    /** What holding the row does. The count takes the row's touches, so it has to do the same. */
    onHold: () -> Unit = {},
) {
    if (count == 0) return
    val spoken = pluralStringResource(description, count, count)
    val (height, padding, corner) = with(LocalDensity.current) {
        listOf(18.5.sp.toDp(), 4.sp.toDp(), 4.sp.toDp())
    }
    val colors = ZulixTheme.colors.counter(isMuted)
    val touch = if (onMarkRead == null) {
        Modifier
    } else {
        Modifier.onHold(onHold = onHold)
            .clickable(onClickLabel = stringResource(R.string.recent_mark_read), role = Role.Button, onClick = onMarkRead)
    }
    Box(
        modifier
            .clip(RoundedCornerShape(corner))
            .then(touch)
            .background(colors.fill.compositeOver(background))
            .defaultMinSize(minHeight = height)
            .padding(horizontal = padding)
            .clearAndSetSemantics { contentDescription = spoken },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (count > 999) "999+" else "$count",
            color = colors.digits,
            style = UnreadCountStyle,
        )
    }
}

/** For a row with an [UnreadCount]: gives TalkBack what a tap on the count does as an action of the row. Null while nothing is unread. */
@Composable
fun Modifier.markReadAction(onMarkRead: (() -> Unit)?): Modifier {
    val label = stringResource(R.string.recent_mark_read)
    if (onMarkRead == null) return this
    return semantics {
        customActions = listOf(
            CustomAccessibilityAction(label) {
                onMarkRead()
                true
            },
        )
    }
}

private val UnreadCountStyle = TextStyle(
    fontFamily = Roboto,
    fontWeight = FontWeight.Normal,
    fontSize = 13.sp,
    lineHeight = 18.5.sp,
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

/** What a tap and a long press on a channel do, with what TalkBack calls them. */
class ChannelPresses(val label: String?, val onClick: () -> Unit, val longLabel: String? = null, val onLongClick: (() -> Unit)? = null)

/**
 * What a channel in a list does when you touch it: a tap does what [tap] says, which the Channels tab and the Inbox let
 * you choose, and a long press opens its menu. For [ChannelAction.FOLD] it also takes [isFolded] and [onFold]. A channel
 * with only the general chat opens that conversation whatever [tap] is, like the web app.
 */
@Composable
fun channelPresses(
    channel: Channel,
    onNavigate: (Screen) -> Unit,
    tap: ChannelAction,
    onMenu: () -> Unit,
    isFolded: Boolean = false,
    onFold: () -> Unit = {},
): ChannelPresses {
    val haptics = LocalHapticFeedback.current
    return ChannelPresses(
        if (channel.isGeneralChatOnly) stringResource(R.string.action_open_conversation) else tap.label(isFolded),
        onClick = {
            when {
                channel.isGeneralChatOnly -> onNavigate(Conversation.Topic(channel.id, "").toScreen())
                tap == ChannelAction.TOPICS -> onNavigate(Screen.ChannelTopics(channel.id))
                tap == ChannelAction.FEED -> onNavigate(Screen.Feed(Narrow.InChannel(channel.id)))
                else -> onFold()
            }
        },
        stringResource(R.string.channel_menu),
        onLongClick = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onMenu()
        },
    )
}

/** For what isn't a Material row, which takes [channelPresses] itself. */
fun Modifier.channelClickable(presses: ChannelPresses): Modifier = combinedClickable(
    onClickLabel = presses.label,
    onClick = presses.onClick,
    onLongClickLabel = presses.longLabel,
    onLongClick = presses.onLongClick,
)

/** Clickable, also to be held if it has [onHold], for what isn't a Material row. */
fun Modifier.holdable(
    holdLabel: String?,
    onHold: (() -> Unit)?,
    onClickLabel: String? = null,
    role: Role? = null,
    onClick: () -> Unit,
): Modifier = if (onHold == null) {
    clickable(onClickLabel = onClickLabel, role = role, onClick = onClick)
} else {
    combinedClickable(onClickLabel = onClickLabel, role = role, onLongClickLabel = holdLabel, onLongClick = onHold, onClick = onClick)
}

@Composable
private fun ChannelAction.label(isFolded: Boolean) = when (this) {
    ChannelAction.TOPICS -> stringResource(R.string.open_topic_list)
    ChannelAction.FEED -> stringResource(R.string.open_channel_feed)
    ChannelAction.FOLD -> foldLabel(isFolded)
}

/** Tells TalkBack whether what's under this heading is folded away. */
@Composable
fun Modifier.foldState(isFolded: Boolean): Modifier {
    val state = stringResource(if (isFolded) R.string.state_collapsed else R.string.state_expanded)
    return semantics { stateDescription = state }
}

/** What folding or unfolding such a heading is called. */
@Composable
fun foldLabel(isFolded: Boolean) = stringResource(if (isFolded) R.string.action_expand_short else R.string.action_collapse_short)

/** A channel's symbol: hash, lock or globe. */
@DrawableRes
fun channelSymbol(isPrivate: Boolean, isWebPublic: Boolean): Int = when {
    isWebPublic -> R.drawable.ic_globe
    isPrivate -> R.drawable.ic_lock
    else -> R.drawable.ic_hashtag
}

/** The name, with "(archived)" after it as in [PathText] if the channel is. */
@Composable
fun channelName(channel: Channel): AnnotatedString {
    val mark = if (channel.isArchived) stringResource(R.string.archived_mark) else null
    val markColor = MaterialTheme.colorScheme.onSurfaceVariant
    return buildAnnotatedString {
        append(channel.name)
        if (mark != null) withStyle(SpanStyle(markColor)) { append(" $mark") }
    }
}

/** Hash, lock or globe in the channel's color, fitted to a [fill] behind it, or a box if it's archived. Gray in a muted row. */
@Composable
fun ChannelIcon(channel: Channel?, modifier: Modifier = Modifier, size: Dp = 18.dp, fill: Color = Color.Unspecified) {
    val colors = ZulixTheme.colors
    AppIcon(
        id = if (channel?.isArchived == true) {
            R.drawable.ic_archive
        } else {
            channelSymbol(isPrivate = channel?.isPrivate == true, isWebPublic = channel?.isWebPublic == true)
        },
        modifier = modifier,
        size = size,
        tint = when {
            channel == null || isInMutedRow -> rowDetailsColor
            fill.isSpecified -> colors.channelIconOn(fill, channel.color)
            else -> colors.channelIcon(channel.color)
        },
    )
}

/**
 * A page with nothing on it, and what to do about it. It scrolls, for small screens and large text. It's in the middle, or
 * [isAtTop] where something above it filters the page, as in a list: there it would be easy to miss above the keyboard.
 */
@Composable
fun EmptyState(
    @DrawableRes icon: Int,
    title: String,
    modifier: Modifier = Modifier,
    text: String? = null,
    action: String? = null,
    onAction: () -> Unit = {},
    secondAction: String? = null,
    onSecondAction: () -> Unit = {},
    bottomPadding: Dp = 0.dp,
    isAtTop: Boolean = false,
) = Column(
    modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = bottomPadding),
    verticalArrangement = if (isAtTop) Arrangement.Top else Arrangement.Center,
) {
    EmptyMessage(
        icon,
        title,
        text = text,
        action = action,
        onAction = onAction,
        secondAction = secondAction,
        onSecondAction = onSecondAction,
    )
}

/** The same where something else scrolls, such as a list with a field or chips above it. */
@Composable
fun EmptyMessage(
    @DrawableRes icon: Int,
    title: String,
    modifier: Modifier = Modifier,
    text: String? = null,
    action: String? = null,
    onAction: () -> Unit = {},
    /** A quieter one, below [action]. */
    secondAction: String? = null,
    onSecondAction: () -> Unit = {},
) = Column(
    modifier.fillMaxWidth().padding(32.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    AppIcon(icon, size = 48.dp, tint = MaterialTheme.colorScheme.primary)
    Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    if (text != null) {
        Text(
            text,
            // Short lines read better in the middle.
            Modifier.widthIn(max = 280.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
    }
    if (action != null) MainButton(action, onAction, Modifier.padding(top = 8.dp))
    if (secondAction != null) TextAction(secondAction, onSecondAction)
}

/** In a list that a field above it filters. */
@Composable
fun NoMatches(modifier: Modifier = Modifier) = EmptyMessage(R.drawable.ic_symbol_filter_alt, stringResource(R.string.no_matches), modifier)

/** Whether text is so large that some rows need another layout. */
@Composable
fun isLargeFont() = LocalDensity.current.fontScale >= 1.3f

/** An error in words a person can act on. */
@Composable
fun errorMessage(error: Throwable): String = LocalResources.current.errorMessage(error)

/** The same for a snackbar or a toast. */
fun Resources.errorMessage(error: Throwable): String = when (error) {
    // The web app asks about these. This is for where nothing can.
    is MovePartlyAllowedException -> getString(R.string.move_too_old)

    is ZulipException -> error.message

    is LoginException -> error.message.orEmpty()

    is IOException -> getString(R.string.error_offline)

    else -> getString(R.string.error_unexpected, error.message ?: error.javaClass.simpleName)
}
