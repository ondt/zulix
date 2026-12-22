package dev.ondt.zulix.ui.feed

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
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
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Reaction
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.EmojiImages
import dev.ondt.zulix.data.LocalDebugOptions
import dev.ondt.zulix.ui.ContainerTransform
import dev.ondt.zulix.ui.LocalContainerTransform
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.SheetWindow
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.LocalMessageChanges
import dev.ondt.zulix.ui.content.MessageChanges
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
class PressedMessage(val message: Message, internal val changes: MessageChanges) {
    val length: MessageLength get() = changes.length

    /** Completes when the menu has closed. */
    val closed = Job()

    /** Something was chosen, or the menu was dismissed. */
    internal var isClosing by mutableStateOf(false)

    /** What the menu does once it has closed. */
    internal var then: () -> Unit = {}

    /** Opens a screen from the feed as it is now: after the screen turned, it's another one. */
    internal var navigate: (Screen) -> Unit = {}

    /** Its row in the feed, or null while the feed doesn't show it. */
    internal var row: PressedRow? by mutableStateOf(null)

    /** Where the text starts in the row, from the row's top. */
    internal var rowBody by mutableIntStateOf(0)

    /** The row as it's drawn now. */
    internal var picture: GraphicsLayer? by mutableStateOf(null)

    /** How much of its row the feed shows, from 0 to 1: nothing while the menu shows the message instead. */
    internal var rowAlpha: State<Float>? by mutableStateOf(null)

    /** The emoji picker's, from the first touch of the button for it. */
    internal var emojiChoices: EmojiChoices? by mutableStateOf(null)

    /** Whether the menu has turned into the emoji picker. */
    internal var isPicking by mutableStateOf(false)
}

/** Where a row is, on the screen, and between which heights the feed shows it, where it cuts it off. */
internal data class PressedRow(val position: Offset, val size: IntSize, val cutAbove: Float?, val cutBelow: Float?)

/** The row of the message whose menu is open: the menu draws it instead, starting where the row is. */
@Composable
internal fun Modifier.pressedRow(pressed: PressedMessage): Modifier {
    val picture = rememberGraphicsLayer()
    DisposableEffect(pressed, picture) {
        pressed.picture = picture
        onDispose {
            pressed.row = null
            pressed.picture = null
        }
    }
    return onGloballyPositioned {
        val position = it.positionOnScreen()
        val top = it.positionInWindow().y
        val bottom = top + it.size.height
        val shown = it.boundsInWindow()
        pressed.row = PressedRow(
            position,
            it.size,
            cutAbove = (position.y + shown.top - top).takeIf { shown.top > top },
            cutBelow = (position.y + shown.bottom - top).takeIf { shown.bottom < bottom },
        ).takeIf { !shown.isEmpty }
    }.graphicsLayer { alpha = pressed.rowAlpha?.value ?: 1f }
        .drawWithContent {
            picture.record { this@drawWithContent.drawContent() }
            drawLayer(picture)
        }
        .layout { measurable, constraints ->
            val row = measurable.measure(constraints)
            pressed.rowBody = row[BodyTop].takeIf { it != AlignmentLine.Unspecified } ?: 0
            layout(row.width, row.height) { row.place(0, 0) }
        }
}

private val CardMargin = 8.dp
private val CardCorner = 16.dp
private val CardShadow = 8.dp

/** Between the message and the sheet, and above the message. */
private val CardGap = 12.dp
private val CardTop = 8.dp

/** What always shows of a message: its sender and two lines. Grows with the text size. */
private val CardMinHeight = 100.dp
private val CardFade = 36.dp
private const val SCRIM_ALPHA = 0.62f

/** From here on the row counts as lifted: the message has moved by less than a pixel or so. */
private const val LIFTED = 0.001f

/** How long the menu takes to turn into the emoji picker, and the parts of that in which one fades out and the other in. */
private const val TURN_MILLIS = 250
private const val MENU_FADE = 0.3f
private const val PICKER_FADE_START = 0.15f
private const val PICKER_FADE = 0.45f

/** Material's emphasized decelerate: it sets off at once, as what comes is there already. */
private val TurnEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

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
 * At its row, the message looks exactly as the row does, and it turns into a card on the way: see
 * [PressedCard].
 *
 * The button for more emoji turns the menu into the emoji picker, in the same sheet: see [MenuOrPicker].
 *
 * [quickReactions] and [tiles] have to stay the same while it's open. It stays open as the screen
 * turns.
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
    onReact: (Emoji) -> Unit,
    /** Makes what the emoji picker shows. [onDismiss] has to close it. */
    newEmojiChoices: () -> EmojiChoices,
    onAction: (MessageAction) -> Unit,
    onCustomize: () -> Unit,
    onDismiss: () -> Unit,
) = SheetWindow(onDismiss) { backShrinking ->
    val scope = rememberCoroutineScope()
    val menuSheet = rememberModalBottomSheetState()
    // The picker's has no half-open stop, and starts out open, where the menu was.
    val pickerSheet = rememberBottomSheetState(SheetValue.Expanded, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val sheet = if (pressed.isPicking) pickerSheet else menuSheet
    // From the menu, 0, to the emoji picker, 1.
    val turning = remember { Animatable(if (pressed.isPicking) 1f else 0f) }
    LaunchedEffect(pressed.isPicking) { if (pressed.isPicking) turning.animateTo(1f, tween(TURN_MILLIS, easing = LinearEasing)) }

    /** Waits until the feed has drawn the row again, under the message that's back over it. */
    suspend fun showRow() = repeat(2) { withFrameNanos {} }

    /** Runs [now], closes the menu, and then runs [then]. Only once, however often you tap. */
    fun close(now: () -> Unit = {}, then: () -> Unit = {}) {
        if (pressed.isClosing) return
        pressed.isClosing = true
        pressed.then = then
        now()
        scope.launch {
            sheet.hide()
            showRow()
            onDismiss()
            then()
        }
    }

    LaunchedEffect(Unit) {
        // The screen turned while it was closing.
        if (pressed.isClosing) {
            onDismiss()
            pressed.then()
            return@LaunchedEffect
        }
        // The window comes up with the message exactly over its row, so the row can go unnoticed.
        repeat(2) { withFrameNanos {} }
        // After the screen turned, it's open already.
        if (!pressed.isPicking && !menuSheet.isVisible) menuSheet.show()
    }
    BoxWithConstraints(Modifier.fillMaxSize().semantics { isTraversalGroup = true }) {
        val density = LocalDensity.current
        val height = constraints.maxHeight
        val top = WindowInsets.safeDrawing.getTop(density) + with(density) { CardTop.roundToPx() }
        val gap = with(density) { CardGap.roundToPx() }
        // On a short screen with large text the menu needs the room more.
        val cardMin = min(with(density) { (CardMinHeight * fontScale.coerceAtLeast(1f)).roundToPx() }, height * 3 / 10)
        val place = remember { SheetPlace(menuSheet, pickerSheet, turning::value, backShrinking) }
        SideEffect { place.windowHeight = height }
        // The row comes back in the dimmed feed as the message fades out for the picker.
        val rowAlpha = remember(place) { derivedStateOf { if (place.lift > LIFTED) turning.value else 1f } }
        DisposableEffect(pressed, rowAlpha) {
            pressed.rowAlpha = rowAlpha
            onDispose { pressed.rowAlpha = null }
        }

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
            onDismissRequest = {
                // It's closed already, by a swipe or back.
                if (!pressed.isClosing) {
                    pressed.isClosing = true
                    scope.launch {
                        showRow()
                        onDismiss()
                    }
                }
            },
            contentWindowInsets = { WindowInsets(0) },
            containerColor = ZulixTheme.colors.navigation,
        ) {
            val maxHeight = with(density) { (height - top - cardMin - gap).toDp() } - HandleHeight
            val react = { emoji: Emoji -> close(now = { onReact(emoji) }) }
            val prepare = { if (pressed.emojiChoices == null) pressed.emojiChoices = newEmojiChoices() }
            MenuOrPicker(
                place,
                turning::value,
                pressed.isPicking,
                menu = {
                    MenuContent(
                        pressed, realm, quickReactions, tiles, react,
                        onTouchMoreEmoji = prepare,
                        onMoreEmoji = {
                            if (!pressed.isClosing && !pressed.isPicking) {
                                prepare()
                                place.beforeTurn()
                                pressed.isPicking = true
                            }
                        },
                        onAction = { close(now = { onAction(it) }) },
                        onCustomize = { close(then = onCustomize) },
                        Modifier.heightIn(max = maxHeight),
                    )
                },
                picker = pressed.emojiChoices?.let { choices ->
                    {
                        val message = pressed.message
                        val yours = remember(message) {
                            message.reactions.filter { it.userId == realm.selfUserId }.mapTo(HashSet()) { it.emoji }
                        }
                        EmojiPicker(realm, yours, choices, react)
                    }
                },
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
        val showsCard by remember { derivedStateOf { turning.value < MENU_FADE } }
        if (showsCard) {
            val fading = Modifier.graphicsLayer { alpha = menuAlpha(turning.value) }
            PressedCard(pressed, item, realm, text, place, top, gap, onClick = { close() }, sides.then(fading))
        }
    }
}

private fun menuAlpha(turning: Float) = (1f - turning / MENU_FADE).coerceAtLeast(0f)

/**
 * What's in the sheet: the menu, or the emoji picker once [isPicking].
 *
 * One turns into the other as [turning] goes from 0 to 1. The sheet starts as tall as what showed
 * of it, so its edge doesn't jump, and grows to the picker's height, while the menu fades out and
 * the picker in. Both are laid out only once for that. The [picker] can be there before, so that
 * composing it doesn't hold up the turn: it's laid out then, but neither shows nor can be reached.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MenuOrPicker(
    place: SheetPlace,
    turning: () -> Float,
    isPicking: Boolean,
    menu: @Composable () -> Unit,
    picker: @Composable (() -> Unit)?,
) {
    val showsMenu by remember { derivedStateOf { turning() < MENU_FADE } }
    val title = stringResource(R.string.emoji_more)
    Layout(
        contents = listOf(
            { if (showsMenu) Box(if (isPicking) Modifier.clearAndSetSemantics {} else Modifier) { menu() } },
            {
                if (picker != null) {
                    // As Material's modal sheet has it: above the keyboard too.
                    Box(Modifier.semantics { paneTitle = title }.windowInsetsPadding(BottomSheetDefaults.standardWindowInsets)) { picker() }
                }
            },
        ),
    ) { (menus, pickers), constraints ->
        val loose = constraints.copy(minHeight = 0)
        val from = menus.firstOrNull()?.measure(loose)
        val to = pickers.firstOrNull()?.measure(loose)
        val height = if (isPicking && to != null) {
            lerp(place.heightBefore, to.height, TurnEasing.transform(turning()))
        } else {
            from?.height ?: 0
        }
        if (!isPicking) place.contentHeight = height
        layout(constraints.maxWidth, height) {
            from?.placeWithLayer(0, 0) { alpha = menuAlpha(turning()) }
            if (isPicking) to?.placeWithLayer(0, 0) { alpha = ((turning() - PICKER_FADE_START) / PICKER_FADE).coerceIn(0f, 1f) }
        }
    }
}

/** Where the sheet is, from the top of the window, in pixels. */
@OptIn(ExperimentalMaterial3Api::class)
@Stable
private class SheetPlace(
    private val menu: SheetState,
    private val picker: SheetState,
    private val turning: () -> Float,
    private val backShrinking: () -> Float,
) {
    var windowHeight by mutableIntStateOf(0)
    var sheetHeight by mutableIntStateOf(0)

    /** The menu's, without the sheet's handle. */
    var contentHeight = 0

    /** How much of the menu showed when it turned into the picker, how open it was, and where the message ended. */
    var heightBefore = 0
        private set
    private var liftBefore = 1f
    private var cardEdgeBefore by mutableStateOf<Float?>(null)

    /** The picker's is only there once the sheet has been laid out with it. */
    private val sheet get() = if (picker.hasExpandedState) picker else menu

    /** The menu turns into the picker now, from where it is. */
    fun beforeTurn() {
        val hidden = (edge + sheetHeight - windowHeight).coerceAtLeast(0f)
        heightBefore = (contentHeight - hidden.roundToInt()).coerceAtLeast(0)
        liftBefore = lift
        cardEdgeBefore = cardEdge
    }

    /** The edge the message stands on. It stays where it is while the picker opens. */
    val cardEdge: Float get() = cardEdgeBefore ?: min(edge, opened)

    /** The sheet's top edge. Its state has none before the first layout. */
    val edge: Float get() = if (sheetHeight == 0) windowHeight.toFloat() else sheet.requireOffset()

    /** Where the edge is once the sheet has opened: halfway, or lower for a shorter sheet, as Material places it. */
    val opened: Float get() = max(windowHeight / 2f, (windowHeight - sheetHeight).toFloat())

    /** 0 while the sheet is out of sight, 1 once it's open or higher. */
    val lift: Float
        get() {
            val travel = windowHeight - opened
            val lift = if (sheetHeight == 0 || travel <= 0f) 0f else ((windowHeight - edge) / travel).coerceIn(0f, 1f)
            // A menu that was still opening gets the rest of the way as it turns into the picker.
            return if (picker.hasExpandedState) lift * lerp(liftBefore, 1f, turning()) else lift
        }

    /** How much of its shrinking a back gesture has done, from 0 to 1. None is left once the sheet is out of sight. */
    val shrinking: Float get() = backShrinking() * lift

    /** How much further down the edge shows while the sheet shrinks by [height] at its full height: towards a point below the window. */
    fun lowering(height: Float): Float = if (sheetHeight == 0) 0f else height * shrinking * (edge + sheetHeight) / sheetHeight
}

/** How much narrower and shorter Material's sheet gets by the end of a back gesture. */
private val BackNarrowing = 48.dp
private val BackLowering = 24.dp

/**
 * The message, on its way between its row and the sheet: see [MessageActionsSheet].
 *
 * It's laid out once, as wide as its row, and scaled down a little for the card's margins, so its
 * lines never break anew. As it rises, its text goes straight from its place in the row to its
 * place in the card; and the card's height, margins, corners, outline and shadow grow. Over the
 * whole card, a cover in the message's color fades out, with a picture of the row on it, its text
 * exactly over the card's. So what only the row has, such as the unread strip and "Show more",
 * fades out, and what only the card has, such as the sender of a message that follows another,
 * fades in just as evenly wherever it is. All this happens as it's laid out and drawn, without
 * composing it again.
 *
 * Where the feed cuts the row off, at the top bar or the text box, the message comes out from
 * behind them. If the row isn't on the screen anymore, the card fades in its place instead.
 */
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
    var window by remember { mutableStateOf(Offset.Zero) }
    // Of the finished card, before it's scaled.
    var cardHeight by remember { mutableIntStateOf(0) }
    var isCut by remember { mutableStateOf(false) }
    // Where the row's picture starts in the card.
    var pictureTop by remember { mutableIntStateOf(0) }
    fun bottom() = place.cardEdge - gap

    /** 0 is the row, 1 the card. */
    fun rise() = if (pressed.row == null) 1f else place.lift
    Box(
        modifier.fillMaxSize().onGloballyPositioned { window = it.positionOnScreen() }.drawWithContent {
            val row = pressed.row
            clipRect(
                left = -window.x,
                top = row?.cutAbove?.let { lerp(it - window.y, 0f, rise()) } ?: 0f,
                right = size.width + window.x,
                bottom = row?.cutBelow?.let { lerp(it - window.y, size.height, rise()) } ?: size.height,
            ) { this@drawWithContent.drawContent() }
        },
    ) {
        Layout(
            {
                // The pictures' places belong to the row, for the image viewer.
                CompositionLocalProvider(
                    LocalContainerTransform provides remember { ContainerTransform() },
                    LocalMessageChanges provides pressed.changes,
                ) {
                    Box {
                        WholeMessage(
                            item,
                            realm.users[item.message.senderId],
                            realm.statusEmojiOf(item.message.senderId),
                            staysCollapsed = true,
                            breaksAsRow = true,
                        )
                    }
                }
                Box(
                    Modifier.graphicsLayer { alpha = 1f - rise() }.drawBehind {
                        pressed.picture?.let {
                            drawRect(background)
                            translate(top = pictureTop.toFloat()) { drawLayer(it) }
                        }
                    },
                )
                // It only shows the message: a tap closes the menu, as beside it.
                Box(Modifier.clickable(interactionSource = null, indication = null, onClick = onClick))
            },
            Modifier
                .layout { measurable, constraints ->
                    val card = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        card.placeWithLayer(0, 0) {
                            val row = pressed.row?.position?.minus(window)
                            val rise = rise()
                            // A back gesture shrinks it along with the sheet, still on the sheet's edge.
                            val narrower = 2 * CardMargin.toPx() + BackNarrowing.toPx() * place.shrinking
                            val scale = 1f - narrower / card.width
                            val edge = bottom() + place.lowering(BackLowering.toPx())
                            val open = Offset((constraints.maxWidth - card.width * scale) / 2, edge - cardHeight * scale)
                            val now = lerp(row ?: open, open, rise)
                            transformOrigin = TransformOrigin(0f, 0f)
                            translationX = now.x
                            translationY = now.y
                            scaleX = lerp(1f, scale, rise)
                            scaleY = scaleX
                            alpha = if (row == null) place.lift else 1f
                            shape = RoundedCornerShape(CardCorner * rise)
                            clip = true
                            shadowElevation = CardShadow.toPx() * rise
                        }
                    }
                }
                .clearAndSetSemantics {
                    contentDescription = description
                    traversalIndex = -1f
                }
                .drawWithContent {
                    drawRect(background)
                    drawContent()
                    val rise = rise()
                    if (isCut) {
                        val start = size.height - CardFade.toPx()
                        val end = background.copy(alpha = rise)
                        drawRect(Brush.verticalGradient(listOf(background.copy(alpha = 0f), end), start, size.height))
                    }
                    val line = 1.dp.toPx()
                    drawRoundRect(
                        outline,
                        Offset(line / 2, line / 2),
                        Size(size.width - line, size.height - line),
                        CornerRadius((CardCorner.toPx() * rise - line / 2).coerceAtLeast(0f)),
                        Stroke(line),
                        alpha = rise,
                    )
                },
        ) { (whole, cover, touch), constraints ->
            // All of it is laid out once, and only the part that shows changes.
            val row = pressed.row
            val width = row?.size?.width ?: constraints.maxWidth
            val message = whole.measure(Constraints.fixedWidth(width))
            val rise = rise()
            val padding = CardPadding.toPx()
            val full = (message.height + 2 * padding).roundToInt()
            val room = ((bottom() - top) / (1f - 2 * CardMargin.toPx() / width)).roundToInt().coerceAtLeast(0)
            isCut = full > room
            cardHeight = min(full, room)
            val height = lerp(row?.size?.height ?: cardHeight, cardHeight, rise)
            val body = message[BodyTop].takeIf { it != AlignmentLine.Unspecified } ?: 0
            val rowStart = body - pressed.rowBody
            val start = lerp(-rowStart.toFloat(), padding, rise).roundToInt()
            pictureTop = start + rowStart
            val covers = listOf(cover, touch).map { it.measure(Constraints.fixed(width, height)) }
            layout(width, height) {
                message.place(0, start)
                covers.forEach { it.place(0, 0) }
            }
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
    onReact: (Emoji) -> Unit,
    onTouchMoreEmoji: () -> Unit,
    onMoreEmoji: () -> Unit,
    onAction: (MessageAction) -> Unit,
    onCustomize: () -> Unit,
    modifier: Modifier,
) {
    val message = pressed.message
    // As they were when the menu opened, so nothing moves under your finger.
    val debugOptions = LocalDebugOptions.current
    val target = remember { MessageActionTarget(message, realm, Instant.now(), pressed.length.isCutShort, debugOptions) }
    val shown = remember { MessageAction.entries.filter { it.isShown(target) } }
    val tiles = remember { chosenTiles.filter { it in shown } }
    val groups = remember { (shown - tiles.toSet()).groupBy { it.group }.values.toList() }
    Column(modifier.verticalScroll(rememberScrollState())) {
        if (target.canReact) QuickReactionRow(message, realm, quickReactions, onReact, onTouchMoreEmoji, onMoreEmoji)
        if (tiles.isNotEmpty()) {
            TileRow(tiles, Modifier.padding(horizontal = 16.dp)) { tile, shift ->
                Tile(tile.lookFor(target), tile.isDestructive, shift) { onAction(tile) }
            }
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
        val muted = ZulixTheme.colors.textMuted
        ListRow(R.drawable.ic_gear, stringResource(R.string.action_customize), muted, muted, onCustomize)
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
    }
}

/** On the emoji picker's columns, on phones where it has as many as this row has places. */
@Composable
private fun QuickReactionRow(
    message: Message,
    realm: RealmState,
    emoji: List<Emoji>,
    onReact: (Emoji) -> Unit,
    onTouchMoreEmoji: () -> Unit,
    onMoreEmoji: () -> Unit,
) = BoxWithConstraints(Modifier.fillMaxWidth().padding(start = ReactionMargin, end = ReactionMargin, top = 4.dp, bottom = 8.dp)) {
    // Fewer where a row has no room for all, on a phone narrower than 360 dp.
    val places = ((maxWidth / MinReactionPlace).toInt() - 1).coerceIn(1, QuickReactions.COUNT)
    val size = (maxWidth / (places + 1)).coerceIn(MinReactionPlace, MaxReactionPlace)
    Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) {
        emoji.take(places).forEach {
            val isYours = Reaction(it, realm.selfUserId) in message.reactions
            EmojiButton(it, realm, isYours, onClick = { onReact(it) }, EmojiImages.QUICK_REACTION_DP.dp, Modifier.size(size))
        }
        // Fewer of your own choice stay where they would be in a full row.
        repeat(places - emoji.size) { Spacer(Modifier.size(size)) }
        MoreEmojiButton(onTouchMoreEmoji, onMoreEmoji, Modifier.size(size))
    }
}

/**
 * A circle smaller than what can be tapped, which [modifier] gives the size of. The ripple stays on
 * the circle. [onTouch] comes as a finger touches it, before it's clear that it's a tap.
 */
@Composable
private fun MoreEmojiButton(onTouch: () -> Unit, onClick: () -> Unit, modifier: Modifier) {
    val interactions = remember { MutableInteractionSource() }
    val touch by rememberUpdatedState(onTouch)
    val touches = Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            touch()
        }
    }
    Box(
        modifier.then(touches).clickable(interactions, indication = null, role = Role.Button, onClick = onClick),
        Alignment.Center,
    ) {
        Box(
            Modifier.size(MoreEmojiCircle).clip(CircleShape).background(ZulixTheme.colors.sheetField).indication(interactions, ripple()),
            Alignment.Center,
        ) { AppIcon(R.drawable.ic_smile, tint = ZulixTheme.colors.menuIcon, contentDescription = stringResource(R.string.emoji_more)) }
    }
}

private val ReactionMargin = EmojiImages.PICKER_MARGIN_DP.dp
private val MinReactionPlace = 48.dp
private val MaxReactionPlace = 56.dp
private val MoreEmojiCircle = 40.dp

/**
 * [tiles] beside each other, all as wide and as tall. Their icons are in line, and so are the first
 * lines of their labels. [tile] gets how far down its content starts, in pixels: where the content
 * is centered, or if some labels take a line more than others, halfway between where the short and
 * the tall ones would be, so that neither look far off.
 */
@Composable
private fun TileRow(tiles: List<MessageAction>, modifier: Modifier, tile: @Composable (MessageAction, shift: () -> Int) -> Unit) {
    var shift by remember { mutableIntStateOf(0) }
    Layout({ tiles.forEach { tile(it) { shift } } }, modifier.fillMaxWidth()) { measurables, constraints ->
        val gap = TileGap.roundToPx()
        val width = ((constraints.maxWidth - gap * (measurables.size - 1)) / measurables.size).coerceAtLeast(0)
        val contents = measurables.map { it.minIntrinsicHeight(width) }
        val height = max(TileMinHeight.roundToPx(), contents.max() + 2 * TilePadding.roundToPx())
        shift = (height - (contents.min() + contents.max()) / 2) / 2
        val placeables = measurables.map { it.measure(Constraints.fixed(width, height)) }
        layout(constraints.maxWidth, height) {
            placeables.forEachIndexed { index, placeable -> placeable.placeRelative(index * (width + gap), 0) }
        }
    }
}

private val TileGap = 8.dp
private val TileMinHeight = 72.dp
private val TilePadding = 14.dp

/** The icons' own empty space above what they draw, which differs a little between them: 0.6 to 4 dp, mostly about this. */
private val IconInset = 1.5.dp

/** Its content is centered by what's seen, from the top of the icon to the label's baseline, and starts [shift] down. */
@Composable
private fun Tile(look: MessageAction.Look, isDestructive: Boolean, shift: () -> Int, onClick: () -> Unit) = Box(
    Modifier.clip(RoundedCornerShape(16.dp)).background(ZulixTheme.colors.sheetField).clickable(role = Role.Button, onClick = onClick),
) {
    val colors = ZulixTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp).layout { measurable, constraints ->
            val content = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
            val belowBaseline = content.height - content[LastBaseline]
            layout(content.width, content.height) {
                content.place(0, shift() + ((belowBaseline - IconInset.toPx()) / 2).roundToInt())
            }
        },
        Arrangement.spacedBy(6.dp),
        Alignment.CenterHorizontally,
    ) {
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
