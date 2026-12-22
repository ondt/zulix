package dev.ondt.zulix.ui.feed

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheet
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Reaction
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.ContainerTransform
import dev.ondt.zulix.ui.LocalContainerTransform
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.SheetWindow
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.MessageLength
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.Instant
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A message whose menu is open, from the long press until the menu has closed. */
@Stable
class PressedMessage(val message: Message, val length: MessageLength) {
    /** Completes when the menu has closed. */
    val closed = Job()

    /** The top of its row in the feed, on the screen, or NaN if it was never there. */
    internal var rowTop by mutableFloatStateOf(Float.NaN)

    /** Whether the menu shows the message, so its row is an empty space. */
    internal var isLifted: State<Boolean>? by mutableStateOf(null)
}

/** The row of the message whose menu is open: the menu draws it instead, starting where the row is. */
internal fun Modifier.pressedRow(pressed: PressedMessage) = this
    .onGloballyPositioned { pressed.rowTop = it.positionOnScreen().y }
    .graphicsLayer { alpha = if (pressed.isLifted?.value == true) 0f else 1f }

private val CardMargin = 8.dp
private val CardShape = RoundedCornerShape(16.dp)

/** Between the message and the sheet, and above the message. */
private val CardGap = 12.dp
private val CardTop = 8.dp

/** What always shows of a message: its sender and two lines. Grows with the text size. */
private val CardMinHeight = 100.dp
private val CardFade = 36.dp
private const val SCRIM_ALPHA = 0.62f

/** The row goes a moment after the message starts moving: its window may draw a frame later than the feed's. */
private const val ROW_HIDDEN = 0.03f

/**
 * The menu of a message: a sheet with quick reactions, the actions chosen as tiles and the rest as
 * a list, and above it the message itself, bright over the dimmed feed.
 *
 * The feed never scrolls for this, so it marks nothing as read and is where it was afterwards.
 * Instead the message leaves its row and goes to the sheet's top edge. Everything follows one
 * value, the sheet's place, whether it's opening, dragged or closing: up to where the sheet opens,
 * the message moves between its row and that edge and the feed dims with it; above that, it stays
 * on the edge, and where there's no more room it's cut short from the bottom, down to
 * [CardMinHeight], which the sheet always leaves free.
 *
 * [quickReactions] and [tiles] have to stay the same while it's open.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageActionsSheet(
    pressed: PressedMessage,
    /** The message as it is now, for showing it. */
    item: FeedItem.Posted,
    realm: RealmState,
    /** The message as plain text. */
    text: String,
    quickReactions: List<Emoji>,
    tiles: List<MessageAction>,
    extraActions: Collection<ExtraMessageAction>,
    onReact: (Emoji) -> Unit,
    onMoreEmoji: () -> Unit,
    onAction: (MessageAction) -> Unit,
    onExtraAction: (ExtraMessageAction) -> Unit,
    onCustomize: () -> Unit,
    onDismiss: () -> Unit,
) = SheetWindow(onDismiss) {
    val scope = rememberCoroutineScope()
    val sheet = rememberModalBottomSheetState()
    var isClosing by remember { mutableStateOf(false) }

    /** Runs [now], closes the menu, and then runs [then]. Only once, however often you tap. */
    fun close(now: () -> Unit = {}, then: () -> Unit = {}) {
        if (isClosing) return
        isClosing = true
        now()
        scope.launch {
            sheet.hide()
            onDismiss()
            then()
        }
    }

    LaunchedEffect(sheet) {
        // The window comes up with the message exactly over its row, so the row can go unnoticed once it moves.
        repeat(2) { withFrameNanos {} }
        sheet.show()
    }
    BoxWithConstraints(Modifier.fillMaxSize().semantics { isTraversalGroup = true }) {
        val density = LocalDensity.current
        val height = constraints.maxHeight
        val top = WindowInsets.safeDrawing.getTop(density) + with(density) { CardTop.roundToPx() }
        val gap = with(density) { CardGap.roundToPx() }
        // On a short screen with large text the menu needs the room more.
        val cardMin = min(with(density) { (CardMinHeight * fontScale.coerceAtLeast(1f)).roundToPx() }, height * 3 / 10)
        val place = remember(sheet) { SheetPlace(sheet) }
        SideEffect { place.windowHeight = height }
        val isLifted = remember(place) { derivedStateOf { place.lift > ROW_HIDDEN } }
        SideEffect { pressed.isLifted = isLifted }

        val closeLabel = stringResource(R.string.dismiss)
        Box(
            Modifier.fillMaxSize()
                .drawBehind { drawRect(Color.Black, alpha = SCRIM_ALPHA * place.lift) }
                .clickable(interactionSource = null, indication = null) { close() }
                .semantics {
                    contentDescription = closeLabel
                    traversalIndex = 1f
                },
        )
        val sides = Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
        BottomSheet(
            // Before the message in the layout, which needs to know where the sheet is, but drawn over it.
            sides.zIndex(1f).onSizeChanged { place.sheetHeight = it.height },
            sheet,
            onDismiss,
            contentWindowInsets = { WindowInsets(0) },
            containerColor = ZulixTheme.colors.navigation,
        ) {
            val maxHeight = with(density) { (height - top - cardMin - gap).toDp() } - HandleHeight
            MenuContent(
                pressed, realm, quickReactions, tiles, extraActions,
                onReact = { close(now = { onReact(it) }) },
                onMoreEmoji = { close(then = onMoreEmoji) },
                onAction = { close(now = { onAction(it) }) },
                onExtraAction = { close(now = { onExtraAction(it) }) },
                onCustomize = { close(then = onCustomize) },
                Modifier.heightIn(max = maxHeight),
            )
        }
        // The list scrolls behind the buttons of 3-button navigation, which need a plain ground.
        Box(
            Modifier.align(Alignment.BottomCenter).zIndex(2f)
                .widthIn(max = BottomSheetDefaults.SheetMaxWidth).fillMaxWidth()
                .windowInsetsBottomHeight(WindowInsets.tappableElement)
                .graphicsLayer { alpha = place.lift }
                .background(ZulixTheme.colors.navigation.copy(alpha = 0.9f)),
        )
        PressedCard(pressed, item, realm, text, place, top, gap, onClick = { close() }, sides)
    }
}

/** Where the sheet is, from the top of the window, in pixels. */
@OptIn(ExperimentalMaterial3Api::class)
@Stable
private class SheetPlace(private val sheet: SheetState) {
    var windowHeight by mutableIntStateOf(0)
    var sheetHeight by mutableIntStateOf(0)

    /** The sheet's top edge. Its state has none before the first layout. */
    val edge: Float get() = if (sheetHeight == 0) windowHeight.toFloat() else sheet.requireOffset()

    /** Where the edge is once the sheet has opened: halfway, or lower for a shorter sheet, as Material places it. */
    val opened: Float get() = max(windowHeight / 2f, (windowHeight - sheetHeight).toFloat())

    /** 0 while the sheet is out of sight, 1 once it's open or higher. */
    val lift: Float
        get() {
            val travel = windowHeight - opened
            return if (sheetHeight == 0 || travel <= 0f) 0f else ((windowHeight - edge) / travel).coerceIn(0f, 1f)
        }
}

/** The message, on its way between its row and the sheet: see [MessageActionsSheet]. */
@Composable
private fun PressedCard(
    pressed: PressedMessage,
    item: FeedItem.Posted,
    realm: RealmState,
    text: String,
    place: SheetPlace,
    /** The highest it goes. */
    top: Int,
    gap: Int,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val background = messageBackground(item)
    val outline = if (ZulixTheme.colors.isDark) Color.White.copy(alpha = 0.1f) else Color.Transparent
    val time = Times.time(item.message.sentAt, LocalContentEnvironment.current.use24HourTime)
    val description = if (item.message.isCollapsed) {
        "${item.message.senderName}, $time"
    } else {
        stringResource(R.string.message_in_menu, item.message.senderName, time, text)
    }
    val senderLine = senderLineHeight(item)
    var windowTop by remember { mutableFloatStateOf(0f) }
    var isCut by remember { mutableStateOf(false) }
    fun bottom() = min(place.edge, place.opened).roundToInt() - gap
    Box(
        modifier.fillMaxSize().onGloballyPositioned { windowTop = it.positionOnScreen().y }.layout { measurable, constraints ->
            val card = measurable.measure(constraints.copy(minHeight = 0))
            layout(constraints.maxWidth, constraints.maxHeight) {
                val open = (bottom() - card.height).toFloat()
                // Its text exactly over the row's, as far as the row is in the window.
                val row = (pressed.rowTop - windowTop - (CardPadding + senderLine).toPx()).coerceIn(0f, constraints.maxHeight.toFloat())
                val lift = place.lift
                card.place(
                    ((constraints.maxWidth - card.width) / 2f - CardMargin.toPx() * (1f - lift)).roundToInt(),
                    lerp(if (row.isNaN()) open else row, open, lift).roundToInt(),
                )
            }
        },
    ) {
        Box(
            Modifier.padding(horizontal = CardMargin)
                .clearAndSetSemantics {
                    contentDescription = description
                    traversalIndex = -1f
                }
                .graphicsLayer {
                    shape = CardShape
                    clip = true
                    shadowElevation = 8.dp.toPx() * place.lift
                }
                .background(background)
                .border(1.dp, outline, CardShape),
        ) {
            Box(
                Modifier
                    .drawWithContent {
                        drawContent()
                        if (isCut) {
                            val start = size.height - CardFade.toPx()
                            drawRect(Brush.verticalGradient(listOf(background.copy(alpha = 0f), background), start, size.height))
                        }
                    }
                    // All of it is laid out once, and only the height that shows changes.
                    .layout { measurable, constraints ->
                        val message = measurable.measure(Constraints.fixedWidth(constraints.maxWidth))
                        val room = (bottom() - top).coerceAtLeast(0)
                        isCut = message.height > room
                        layout(message.width, min(message.height, room)) { message.place(0, 0) }
                    }
                    .padding(vertical = CardPadding),
            ) {
                // The pictures' places belong to the row, for the image viewer.
                CompositionLocalProvider(LocalContainerTransform provides remember { ContainerTransform() }) {
                    WholeMessage(
                        item,
                        realm.users[item.message.senderId],
                        realm.statusEmojiOf(item.message.senderId),
                        staysCollapsed = true,
                    )
                }
            }
            // It only shows the message: a tap closes the menu, as beside it.
            Box(Modifier.matchParentSize().clickable(interactionSource = null, indication = null, onClick = onClick))
        }
    }
}

/** On top of the message's own padding of 8 dp. */
private val CardPadding = 4.dp

/** Material's drag handle, with its padding. */
private val HandleHeight = 48.dp

@Composable
private fun MenuContent(
    pressed: PressedMessage,
    realm: RealmState,
    quickReactions: List<Emoji>,
    chosenTiles: List<MessageAction>,
    extraActions: Collection<ExtraMessageAction>,
    onReact: (Emoji) -> Unit,
    onMoreEmoji: () -> Unit,
    onAction: (MessageAction) -> Unit,
    onExtraAction: (ExtraMessageAction) -> Unit,
    onCustomize: () -> Unit,
    modifier: Modifier,
) {
    val message = pressed.message
    // As they were when the menu opened, so nothing moves under your finger.
    val target = remember { MessageActionTarget(message, realm, Instant.now(), pressed.length.isCutShort) }
    val shown = remember { MessageAction.entries.filter { it.isShown(target) } }
    val tiles = remember { chosenTiles.filter { it in shown } }
    val groups = remember { (shown - tiles.toSet()).groupBy { it.group }.values.toList() }
    Column(modifier.verticalScroll(rememberScrollState())) {
        if (target.canReact) QuickReactionRow(message, realm, quickReactions, onReact, onMoreEmoji)
        if (tiles.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(IntrinsicSize.Min),
                Arrangement.spacedBy(8.dp),
            ) { tiles.forEach { Tile(it.lookFor(target), it.isDestructive, Modifier.weight(1f)) { onAction(it) } } }
        }
        if (target.canReact || tiles.isNotEmpty()) {
            HorizontalDivider(Modifier.padding(top = 12.dp, bottom = 4.dp), color = ZulixTheme.colors.divider)
        }
        groups.forEach { group ->
            group.forEach {
                val look = it.lookFor(target)
                val color = if (it.isDestructive) ZulixTheme.colors.error else null
                ListRow(look.icon, stringResource(look.label), color ?: ZulixTheme.colors.menuIcon, color ?: ZulixTheme.colors.text) {
                    onAction(it)
                }
            }
            GroupDivider()
        }
        if (extraActions.isNotEmpty()) {
            extraActions.forEach {
                ListRow(it.icon, stringResource(it.label), ZulixTheme.colors.menuIcon, ZulixTheme.colors.text) { onExtraAction(it) }
            }
            GroupDivider()
        }
        val muted = ZulixTheme.colors.textMuted
        ListRow(R.drawable.ic_gear, stringResource(R.string.action_customize), muted, muted, onCustomize)
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
    }
}

@Composable
private fun QuickReactionRow(message: Message, realm: RealmState, emoji: List<Emoji>, onReact: (Emoji) -> Unit, onMoreEmoji: () -> Unit) =
    BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)) {
        // Fewer where a row has no room for all, on a phone narrower than 360 dp.
        val places = ((maxWidth / ReactionSize).toInt() - 1).coerceIn(1, QuickReactions.COUNT)
        // As much around the emoji as in the picker, where there's room.
        val size = (maxWidth / (places + 1)).coerceIn(ReactionSize, MaxReactionSize)
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            emoji.take(places).forEach {
                val isYours = Reaction(it, realm.selfUserId) in message.reactions
                EmojiButton(it, realm, isYours, onClick = { onReact(it) }, Modifier.size(size))
            }
            // Fewer of your own choice stay where they would be in a full row.
            repeat(places - emoji.size) { Spacer(Modifier.size(size)) }
            AppIconButton(
                R.drawable.ic_smile,
                stringResource(R.string.emoji_more),
                onMoreEmoji,
                Modifier.size(ReactionSize).background(ZulixTheme.colors.sheetField, CircleShape),
                tint = ZulixTheme.colors.menuIcon,
            )
        }
    }

private val ReactionSize = 48.dp
private val MaxReactionSize = 56.dp

@Composable
private fun Tile(look: MessageAction.Look, isDestructive: Boolean, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.fillMaxHeight().heightIn(min = 72.dp).clip(RoundedCornerShape(16.dp)).background(ZulixTheme.colors.sheetField)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 4.dp, vertical = 14.dp),
    // From the top, so the icons are in line where only some labels take two lines.
    Arrangement.spacedBy(6.dp),
    Alignment.CenterHorizontally,
) {
    val colors = ZulixTheme.colors
    AppIcon(look.icon, tint = if (isDestructive) colors.error else colors.menuIcon)
    Text(
        stringResource(look.short),
        color = if (isDestructive) colors.error else colors.text,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.labelMedium,
    )
}

@Composable
private fun ListRow(@DrawableRes icon: Int, label: String, iconColor: Color, textColor: Color, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
    Arrangement.spacedBy(16.dp),
    Alignment.CenterVertically,
) {
    AppIcon(icon, tint = iconColor)
    Text(label, color = textColor, style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun GroupDivider() = HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), color = ZulixTheme.colors.divider)
