package dev.ondt.zulix.ui.feed

import android.view.WindowManager
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.zIndex
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Reaction
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.EmojiImages
import dev.ondt.zulix.data.LocalDebugOptions
import dev.ondt.zulix.ui.BuiltInParts
import dev.ondt.zulix.ui.ContainerTransform
import dev.ondt.zulix.ui.LocalContainerTransform
import dev.ondt.zulix.ui.LocalEntryTransition
import dev.ondt.zulix.ui.MessagePlace
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.GivesWay
import dev.ondt.zulix.ui.components.Hold
import dev.ondt.zulix.ui.components.LocalStepWaits
import dev.ondt.zulix.ui.components.MotionTheme
import dev.ondt.zulix.ui.components.PlainRow
import dev.ondt.zulix.ui.components.SheetContent
import dev.ondt.zulix.ui.components.SheetDivider
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetWindow
import dev.ondt.zulix.ui.components.SteadyMotion
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.components.rememberHeldName
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.LocalMessageChanges
import dev.ondt.zulix.ui.content.MessageChanges
import dev.ondt.zulix.ui.content.MessageLength
import dev.ondt.zulix.ui.theme.Veil
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

/** A message whose menu is open, from the long press until the menu has closed. */
@Stable
class PressedMessage(val message: Message, internal val changes: MessageChanges) {
    val length: MessageLength get() = changes.length

    /** What the menu leads to, such as the emoji picker: a sheet written as any other, which is a step in the menu's. */
    internal class Next(val content: @Composable (dismiss: () -> Unit) -> Unit)

    internal var next by mutableStateOf<Next?>(null)
        private set

    /** Whether the menu goes to [next], rather than only having it ready. */
    internal var isNextOpen by mutableStateOf(false)
        private set

    /** Lays [content] out unseen, so that composing it doesn't hold up the way to it, if [showNext] comes. */
    internal fun prepare(content: () -> @Composable (dismiss: () -> Unit) -> Unit) {
        if (next == null) next = Next(content())
    }

    /** Goes to what was prepared. */
    internal fun showNext() {
        isNextOpen = next != null
    }

    internal fun show(content: @Composable (dismiss: () -> Unit) -> Unit) {
        next = Next(content)
        isNextOpen = true
    }

    internal fun leave(left: Next) {
        if (next !== left) return
        next = null
        isNextOpen = false
    }

    /** A question over the menu. */
    internal var question: (@Composable (dismiss: () -> Unit) -> Unit)? by mutableStateOf(null)

    /** The answer to [question] leaves nothing to do in the menu. */
    internal var isDone by mutableStateOf(false)

    /** Something was chosen, or the menu was dismissed. */
    internal var isClosing by mutableStateOf(false)

    /** Another screen is opening, over the message's row. */
    internal var isLeaving by mutableStateOf(false)
        private set

    /** Lets the menu leave along with the feed. Call it just before opening another screen. */
    fun leave() {
        isLeaving = true
    }

    /** Its row in the feed, or null while the feed doesn't show it. */
    internal var row: PressedRow? by mutableStateOf(null)

    /** Finds where its row is in the feed's list now, if it's on screen. */
    internal var place: () -> MessagePlace? = { null }

    /** Where the text starts in the row, from the row's top. */
    internal var rowBody by mutableIntStateOf(0)

    /** The row as it's drawn now. */
    internal var picture: GraphicsLayer? by mutableStateOf(null)

    /** How much of its row the feed shows, from 0 to 1: nothing while the menu shows the message instead. */
    internal var rowAlpha: State<Float>? by mutableStateOf(null)
}

/** Where a row is, on the screen, and between which heights the feed shows it, where it cuts it off. */
internal data class PressedRow(val position: Offset, val size: IntSize, val cutAbove: Float?, val cutBelow: Float?)

/**
 * The row of the message whose menu is open: the menu draws it instead, starting where the row is.
 * [feedTop] is from where on the feed shows its rows, in the window.
 */
@Composable
internal fun Modifier.pressedRow(pressed: PressedMessage, feedTop: () -> Float): Modifier {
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
        val shown = it.boundsInWindow().let { shown -> shown.copy(top = max(shown.top, feedTop())) }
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

/** From here on the row counts as lifted: the message has moved by less than a pixel or so. */
private const val LIFTED = 0.001f

/** The menu leaves without the next screen if that hasn't come by then. */
private val LEAVING_WAITS = 1.seconds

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
 * Nothing waits for the menu to close. The emoji picker, and any action with a sheet of its own,
 * are steps in this one, and back leads from there to the menu again: see [MenuSteps]. A dialog
 * comes up over the menu, which stays under a question and closes under one that covers the whole screen.
 * Where another screen opens, the message doesn't go back to its row, which is leaving too, but goes
 * with the sheet, once that screen comes in.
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
    /** Whether the feed has nothing but the message's conversation. */
    isInConversation: Boolean,
    onReact: (Emoji) -> Unit,
    /** Makes the emoji picker, as a sheet. */
    newEmojiPicker: () -> @Composable (dismiss: () -> Unit) -> Unit,
    /** Does what an action says for a tap or a long press, at once. */
    onAction: (suspend MessageActionScope.() -> Unit) -> Unit,
    onCustomize: () -> Unit,
    /** May come more than once. */
    onDismiss: () -> Unit,
) = SheetWindow(onDismiss, shrinksOnBack = { !pressed.isNextOpen }) { backShrinking ->
    val scope = rememberCoroutineScope()
    val sheet = rememberMenuSteps()
    val screen = LocalEntryTransition.current

    /** Waits until the feed has drawn the row again, under the message that's back over it. */
    suspend fun showRow() = repeat(2) { withFrameNanos {} }

    /** Closes the menu. Only once, however often you tap. */
    fun close() {
        if (pressed.isClosing) return
        pressed.isClosing = true
        scope.launch {
            // Composing the next screen takes a moment, in which the feed would show again.
            if (pressed.isLeaving) {
                withTimeoutOrNull(LEAVING_WAITS) { snapshotFlow { screen?.targetState }.first { it == EnterExitState.PostExit } }
            }
            try {
                sheet.state.hide()
            } catch (e: CancellationException) {
                // A finger caught the sheet, so it's open again.
                if (isActive && !pressed.isLeaving) pressed.isClosing = false
                throw e
            }
            showRow()
            sheet.dismiss()
        }
    }

    /** For a tap outside the sheet. */
    fun dismiss() = when {
        // The spot of a double tap may be outside by the second one.
        sheet.isMoving -> Unit

        sheet.isLeaving -> Unit

        pressed.isNextOpen -> sheet.close {}

        else -> close()
    }
    LaunchedEffect(pressed.isDone) { if (pressed.isDone) close() }

    // The screen turned while it was closing, or the feed left before it had.
    DisposableEffect(pressed) { onDispose { if (pressed.isClosing) onDismiss() } }
    if (pressed.isLeaving) {
        val view = LocalView.current
        // The next screen gets back and touches, and may show the keyboard, before the menu is out of sight.
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window
                ?.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        }
    }
    // For a step that leads on.
    GivesWay(sheet)
    val card = remember { BuiltInParts(isShown = sheet.menuState.isVisible) }
    LaunchedEffect(Unit) {
        // The window comes up with the message exactly over its row, so the row can go unnoticed.
        repeat(2) { withFrameNanos {} }
        // After the screen turned, it's open already, unless it was still opening then. Back may lead to it later.
        if (!sheet.menuState.isVisible) {
            sheet.first.built.awaitShown()
            card.buildAndShow()
            sheet.menuState.show()
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().semantics { isTraversalGroup = true }) {
        val density = LocalDensity.current
        val height = constraints.maxHeight
        val top = WindowInsets.safeDrawing.getTop(density) + with(density) { CardTop.roundToPx() }
        val gap = with(density) { CardGap.roundToPx() }
        // On a short screen with large text the menu needs the room more.
        val cardMin = min(with(density) { (CardMinHeight * fontScale.coerceAtLeast(1f)).roundToPx() }, height * 3 / 10)
        val place = remember { SheetPlace(sheet, backShrinking) }
        SideEffect { sheet.windowHeight = height }
        // The row comes back in the dimmed feed as the message fades out for the step after the menu, and at once to leave.
        val rowAlpha = remember(place) { derivedStateOf { if (sheet.lift > LIFTED && !pressed.isLeaving) 1f - sheet.menuAlpha else 1f } }
        DisposableEffect(pressed, rowAlpha) {
            pressed.rowAlpha = rowAlpha
            onDispose { pressed.rowAlpha = null }
        }

        val closeLabel = stringResource(R.string.dismiss)
        Box(
            Modifier.fillMaxSize()
                .drawBehind { drawRect(Veil, alpha = sheet.lift) }
                .clickable(interactionSource = null, indication = null, onClick = ::dismiss)
                .semantics {
                    contentDescription = closeLabel
                    traversalIndex = 1f
                },
        )
        val statusBar = WindowInsets.safeDrawing
        val topInset = remember(sheet, statusBar) { TopInset(statusBar, sheet) }
        val sides = Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
        val motion = MaterialTheme.motionScheme
        MotionTheme(SteadyMotion) {
            BottomSheet(
                // Before the message in the layout, which needs to know where the sheet is, but drawn over it.
                sides.zIndex(1f).placing(sheet),
                sheet.state,
                onDismissRequest = {
                    // It's closed already, by a swipe or back.
                    if (pressed.isNextOpen) {
                        sheet.dismiss()
                    } else if (!pressed.isClosing) {
                        pressed.isClosing = true
                        scope.launch {
                            showRow()
                            sheet.dismiss()
                        }
                    }
                },
                gesturesEnabled = !sheet.isLeaving,
                contentWindowInsets = { topInset },
            ) {
                val maxHeight = with(density) { (height - top - cardMin - gap).toDp() } - HandleHeight
                val prepareEmoji = { pressed.prepare(newEmojiPicker) }

                /** Runs [action], and unless it leads to a step or asks something, closes the menu. */
                fun choose(action: () -> Unit) {
                    if (pressed.isClosing || pressed.isNextOpen) return
                    action()
                    if (!pressed.isNextOpen && pressed.question == null) close()
                }
                MotionTheme(motion) {
                    SheetContent(
                        sheet,
                        onDismiss,
                        Modifier.onPlaced { sheet.handleHeight = it.positionInParent().y.roundToInt() },
                        close = ::close,
                    ) {
                        MenuContent(
                            pressed, realm, quickReactions, tiles, isInConversation,
                            onReact = { choose { onReact(it) } },
                            onTouchMoreEmoji = prepareEmoji,
                            onMoreEmoji = {
                                choose {
                                    prepareEmoji()
                                    pressed.showNext()
                                }
                            },
                            onAction = { choose { onAction(it) } },
                            onCustomize = { choose(onCustomize) },
                            Modifier.heightIn(max = maxHeight),
                        )
                        pressed.next?.let { next ->
                            key(next) {
                                CompositionLocalProvider(LocalStepWaits provides !pressed.isNextOpen) {
                                    next.content { pressed.leave(next) }
                                }
                            }
                        }
                    }
                }
            }
        }
        // The list scrolls behind the buttons of 3-button navigation, which need a plain ground.
        Box(
            Modifier.align(Alignment.BottomCenter).zIndex(2f)
                .widthIn(max = BottomSheetDefaults.SheetMaxWidth).fillMaxWidth()
                .windowInsetsBottomHeight(WindowInsets.tappableElement)
                .graphicsLayer { alpha = sheet.lift }
                .background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.9f)),
        )
        // Out of sight it stays laid out, to come back with the menu as it was.
        val showsCard by remember(sheet) { derivedStateOf { sheet.menuAlpha > 0f } }
        val fading = Modifier.layout { measurable, constraints ->
            val card = measurable.measure(constraints)
            layout(card.width, card.height) { if (showsCard) card.placeWithLayer(0, 0) { alpha = sheet.menuAlpha } }
        }
        CompositionLocalProvider(LocalMessageChanges provides pressed.changes) {
            Box(sides) {
                BuiltInParts(card) { PressedCard(pressed, item, realm, text, place, top, gap, onClick = ::dismiss, fading) }
            }
        }
        pressed.question?.let { question -> question { pressed.question = null } }
    }
}

/** Keeps what's in a sheet as tall as the window below the status bar, as Material's modal sheet does. */
@OptIn(ExperimentalMaterial3Api::class)
internal class TopInset(private val insets: WindowInsets, private val sheet: MenuSteps) : WindowInsets {
    override fun getTop(density: Density) = if (sheet.height == 0) 0 else (insets.getTop(density) - sheet.edge.toInt()).coerceAtLeast(0)
    override fun getBottom(density: Density) = 0
    override fun getLeft(density: Density, layoutDirection: LayoutDirection) = 0
    override fun getRight(density: Density, layoutDirection: LayoutDirection) = 0
}

/** Where the message goes with the [sheet], from the top of the window, in pixels. */
@OptIn(ExperimentalMaterial3Api::class)
@Stable
private class SheetPlace(private val sheet: MenuSteps, private val backShrinking: () -> Float) {
    /** The edge the message standsOut on. It stays where the menu has it as the sheet goes to a step. */
    val cardEdge: Float get() = if (sheet.isStepped) sheet.menuEdge.toFloat() else min(sheet.edge, sheet.opened)
    val lift: Float get() = sheet.lift

    /** How much of its shrinking a back gesture has done, from 0 to 1. None is left once the sheet is out of sight. */
    val shrinking: Float get() = backShrinking() * lift

    /** How much further down the edge shows while the sheet shrinks by [height] at its full height: towards a point below the window. */
    fun lowering(height: Float): Float = if (sheet.height == 0) 0f else height * shrinking * (sheet.edge + sheet.height) / sheet.height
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
 * behind them. A message too long for the card shows the part of it that was on the screen, so it
 * never runs through the rest of it on its way: the card starts as that part of the row. If the
 * row isn't on the screen anymore, or another screen opens, the card fades in its place instead.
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
    val outline = if (ZulixTheme.colors.isDark) MaterialTheme.colorScheme.outlineVariant else Color.Transparent
    val time = Times.time(item.message.sentAt, LocalContentEnvironment.current.use24HourTime)
    val description = if (item.isHidden()) {
        stringResource(R.string.message_in_menu, stringResource(R.string.widget_muted_user), time, stringResource(R.string.muted_message))
    } else if (item.message.isCollapsed) {
        "${item.message.senderName}, $time"
    } else {
        stringResource(R.string.message_in_menu, item.message.senderName, time, text)
    }
    var window by remember { mutableStateOf(Offset.Zero) }
    // Of the finished card, before it's scaled.
    var cardHeight by remember { mutableIntStateOf(0) }
    var isCutAbove by remember { mutableStateOf(false) }
    var isCutBelow by remember { mutableStateOf(false) }
    // Where the row's picture starts in the card.
    var pictureTop by remember { mutableIntStateOf(0) }
    // How much of the row's top is left out of the card where it starts, or goes back to.
    var rowSkipped by remember { mutableIntStateOf(0) }
    // How much of the message's top was off the screen as the menu opened. The feed may move
    // under the open menu, and the card keeps still.
    val hiddenAtFirst = remember {
        object {
            var height: Int? = null
        }
    }
    fun bottom() = place.cardEdge - gap

    /** None if it doesn't go back there. */
    fun row() = pressed.row.takeUnless { pressed.isLeaving }

    /** 0 is the row, 1 the card. */
    fun rise() = if (row() == null) 1f else place.lift
    Box(
        modifier.fillMaxSize().onGloballyPositioned { window = it.positionOnScreen() }.drawWithContent {
            val row = row()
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
                    val card = measurable.measure(Constraints(maxWidth = constraints.maxWidth))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        card.placeWithLayer(0, 0) {
                            val row = row()?.position?.minus(window)
                            val rise = rise()
                            // A back gesture shrinks it along with the sheet, still on the sheet's edge.
                            val narrower = 2 * CardMargin.toPx() + BackNarrowing.toPx() * place.shrinking
                            val scale = 1f - narrower / card.width
                            val edge = bottom() + place.lowering(BackLowering.toPx())
                            val open = Offset((constraints.maxWidth - card.width * scale) / 2, edge - cardHeight * scale)
                            val now = lerp(row?.plus(Offset(0f, rowSkipped.toFloat())) ?: open, open, rise)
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
                    val fade = listOf(background.copy(alpha = 0f), background.copy(alpha = rise))
                    if (isCutAbove) drawRect(Brush.verticalGradient(fade, CardFade.toPx(), 0f))
                    if (isCutBelow) drawRect(Brush.verticalGradient(fade, size.height - CardFade.toPx(), size.height))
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
            val row = row()
            val width = row?.size?.width ?: constraints.maxWidth
            val message = whole.measure(Constraints.fixedWidth(width))
            val rise = rise()
            val padding = CardPadding.toPx()
            val full = (message.height + 2 * padding).roundToInt()
            val room = ((bottom() - top) / (1f - 2 * CardMargin.toPx() / width)).roundToInt().coerceAtLeast(0)
            cardHeight = min(full, room)
            // What was off the screen stays under the fade, so the first line that showed is clear.
            fun skippedOf(hidden: Int) = (hidden - CardFade.roundToPx()).coerceIn(0, full - cardHeight)
            val hidden = row?.cutAbove?.let { (it - row.position.y).roundToInt() } ?: 0
            if (row != null && hiddenAtFirst.height == null) hiddenAtFirst.height = hidden
            val skipped = skippedOf(hiddenAtFirst.height ?: 0)
            isCutAbove = skipped > 0
            isCutBelow = skipped < full - cardHeight
            rowSkipped = skippedOf(hidden)
            val rowHeight = row?.let {
                val shownTo = it.cutBelow?.minus(it.position.y)?.roundToInt() ?: it.size.height
                min(it.size.height - rowSkipped, max(shownTo - rowSkipped, cardHeight))
            }
            val height = lerp(rowHeight ?: cardHeight, cardHeight, rise)
            val body = message[BodyTop].takeIf { it != AlignmentLine.Unspecified } ?: 0
            val rowStart = body - pressed.rowBody
            val start = lerp(-(rowStart + rowSkipped).toFloat(), padding - skipped, rise).roundToInt()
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
    isInConversation: Boolean,
    onReact: (Emoji) -> Unit,
    onTouchMoreEmoji: () -> Unit,
    onMoreEmoji: () -> Unit,
    onAction: (suspend MessageActionScope.() -> Unit) -> Unit,
    onCustomize: () -> Unit,
    modifier: Modifier,
) {
    val message = pressed.message
    // As they were when the menu opened, so nothing moves under your finger.
    val debugOptions = LocalDebugOptions.current
    val target = remember {
        val isHidden = message.senderId in realm.mutedUserIds && !pressed.changes.isRevealed
        MessageActionTarget(message, realm, Instant.now(), pressed.length.isCutShort, debugOptions, isHidden, isInConversation)
    }
    val shown = remember { MessageAction.entries.filter { it.isShown(target) } }
    val tiles = remember { chosenTiles.filter { it in shown } }
    val groups = remember { (shown - tiles.toSet()).groupBy { it.group }.values.toList() }
    var holds by remember { mutableIntStateOf(0) }

    /** What's held is out of sight before the finger lets go of it, isn't told so and ignores the next touch. So it's a new one then. */
    @Composable
    fun Holdable(action: MessageAction, content: @Composable (Hold?) -> Unit) {
        val hold = action.hold?.takeIf { it.isShown(target) }
        key(holds.takeIf { hold != null }) {
            content(
                hold?.let {
                    Hold(stringResource(it.label)) {
                        holds++
                        onAction(it.run)
                    }
                },
            )
        }
    }
    Column(modifier.verticalScroll(rememberScrollState())) {
        Text(
            stringResource(R.string.message_sent_at, Times.exact(message.sentAt, LocalContentEnvironment.current.use24HourTime)),
            Modifier.fillMaxWidth().padding(horizontal = SheetMargin).padding(bottom = 8.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
        )
        if (target.canReact) QuickReactionRow(message, realm, quickReactions, onReact, onTouchMoreEmoji, onMoreEmoji)
        if (tiles.isNotEmpty()) {
            Tiles(tiles, Modifier.padding(horizontal = 16.dp)) { tile, shift ->
                Holdable(tile) { hold -> Tile(tile.lookFor(target), tile.isDestructive, shift, hold) { onAction(tile.run) } }
            }
        }
        if (target.canReact || tiles.isNotEmpty()) {
            SheetDivider(Modifier.padding(top = 8.dp))
        }
        groups.forEach { group ->
            group.forEach {
                val look = it.lookFor(target)
                Holdable(it) { hold ->
                    PlainRow(
                        stringResource(look.label),
                        { onAction(it.run) },
                        icon = look.icon,
                        isDestructive = it.isDestructive,
                        hold = hold,
                    )
                }
            }
            SheetDivider()
        }
        PlainRow(stringResource(R.string.action_customize), onCustomize, icon = R.drawable.ic_symbol_settings)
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

/** In a place that [modifier] gives the size of. [onTouch] comes as a finger touches it, before it's clear that it's a tap. */
@Composable
private fun MoreEmojiButton(onTouch: () -> Unit, onClick: () -> Unit, modifier: Modifier) {
    val touch by rememberUpdatedState(onTouch)
    val touches = Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            touch()
        }
    }
    val label = stringResource(R.string.emoji_more)
    val name = rememberHeldName()
    Box(modifier, Alignment.Center) {
        FilledTonalIconButton(
            onClick,
            IconButtonDefaults.shapes(),
            touches.then(name.hold()),
            // The same as the tiles below it.
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                MaterialTheme.colorScheme.surfaceContainerHigh,
                MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        ) {
            AppIcon(R.drawable.ic_symbol_sentiment_satisfied, contentDescription = label)
            name.Tooltip(label)
        }
    }
}

private val ReactionMargin = EmojiImages.PICKER_MARGIN_DP.dp
private val MinReactionPlace = 48.dp
private val MaxReactionPlace = 56.dp

/** Up to four [tiles] in a row, or in large text two, since four would have no room for whole words. See [TileRow]. */
@Composable
internal fun <T> Tiles(tiles: List<T>, modifier: Modifier, isEven: Boolean = false, tile: @Composable (T, shift: () -> Int) -> Unit) =
    Column(modifier, Arrangement.spacedBy(TileGap)) {
        tiles.chunked(if (isLargeFont()) 2 else tiles.size).forEach { TileRow(it, isEven, tile) }
    }

/**
 * [tiles] beside each other, all as wide and as tall. Their icons are in line, and so are the first
 * lines of their labels. [tile] gets how far down its content starts, in pixels: where the content
 * is centered, or if some labels take a line more than others, halfway between where the short and
 * the tall ones would be, so that neither look far off. If it [isEven], the tall ones have as much room below as above.
 */
@Composable
private fun <T> TileRow(tiles: List<T>, isEven: Boolean, tile: @Composable (T, shift: () -> Int) -> Unit) {
    var shift by remember { mutableIntStateOf(0) }
    Layout({ tiles.forEach { tile(it) { shift } } }, Modifier.fillMaxWidth()) { measurables, constraints ->
        val gap = TileGap.roundToPx()
        val width = ((constraints.maxWidth - gap * (measurables.size - 1)) / measurables.size).coerceAtLeast(0)
        val contents = measurables.map { it.minIntrinsicHeight(width) }
        val height = max(TileMinHeight.roundToPx(), contents.max() + 2 * TilePadding.roundToPx())
        shift = (height - (if (isEven) contents.max() else (contents.min() + contents.max()) / 2)) / 2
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
internal fun Tile(
    look: MessageAction.Look,
    isDestructive: Boolean,
    shift: () -> Int,
    hold: Hold? = null,
    isMain: Boolean = false,
    onClick: () -> Unit,
) {
    val standsOut = look.isOn || isMain
    val colors = MaterialTheme.colorScheme
    val interactions = remember { MutableInteractionSource() }
    Box(
        Modifier.tileShape(look.isOn, interactions).background(if (standsOut) colors.primaryContainer else colors.surfaceContainerHigh)
            .combinedClickable(
                interactions,
                ripple(),
                role = Role.Button,
                onLongClickLabel = hold?.label,
                onLongClick = hold?.onHold,
                onClick = onClick,
            ),
    ) { TileContent(look, isDestructive, standsOut, shift) }
}

/** As Material's buttons, which can't be held: round while it's on, with corners that tighten while it's pressed. Its size stays. */
@Composable
private fun Modifier.tileShape(isOn: Boolean, interactions: InteractionSource): Modifier {
    val isPressed by interactions.collectIsPressedAsState()
    val pressed by animateFloatAsState(if (isPressed) 1f else 0f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "pressed")
    val shape = if (isOn) CircleShape else MaterialTheme.shapes.large
    val pressedShape = MaterialTheme.shapes.small
    return graphicsLayer {
        val corner = lerp(shape.topStart.toPx(size, this), pressedShape.topStart.toPx(size, this), pressed)
        this.shape = RoundedCornerShape(corner.coerceAtLeast(0f))
        clip = true
    }
}

@Composable
private fun TileContent(look: MessageAction.Look, isDestructive: Boolean, standsOut: Boolean, shift: () -> Int) {
    val colors = MaterialTheme.colorScheme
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
        AppIcon(
            look.icon,
            tint = when {
                isDestructive -> colors.error
                standsOut -> colors.onPrimaryContainer
                else -> colors.onSurfaceVariant
            },
        )
        Text(
            stringResource(look.short),
            color = when {
                isDestructive -> colors.error
                standsOut -> colors.onPrimaryContainer
                else -> colors.onSurface
            },
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}
