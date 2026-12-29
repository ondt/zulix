package dev.ondt.zulix.ui.compose

import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.insert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.coerceIn
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastForEachIndexed
import coil3.compose.AsyncImage
import dev.ondt.zulix.R
import dev.ondt.zulix.core.compose.FilePlace
import dev.ondt.zulix.core.compose.filePlace
import dev.ondt.zulix.core.compose.isAloneOnLine
import dev.ondt.zulix.core.compose.moveFile
import dev.ondt.zulix.core.compose.moveFileByLine
import dev.ondt.zulix.data.AttachedFile
import dev.ondt.zulix.data.EmojiImages
import dev.ondt.zulix.data.UploadState
import dev.ondt.zulix.ui.WhileAwake
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.FloatingElevation
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Has nothing to see. Every file and emoji in it is as wide as it's high, also an emoji of several characters. */
private val FileSpace = FontFamily(Font(R.font.file_space))

/** How big the pills of files and the emoji are, which the text has to know to leave room for them. */
@Stable
internal class PillSizes(
    private val density: Density,
    private val measurer: TextMeasurer,
    private val style: TextStyle,
    val lineHeight: Float,
    /** What the text looks like. */
    private val text: TextStyle,
    /** Of the text. */
    private val width: Int,
) {
    /** Of a line with nothing but a file. It's easy to hit, and grows with the text. */
    private val ownLine = with(density) { maxOf(40.dp.toPx(), lineHeight + 16.dp.toPx()) }

    fun height(isAlone: Boolean) = if (isAlone) ownLine else lineHeight

    fun widthOf(file: AttachedFile): Float = with(density) {
        val label = measurer.measure(file.label, style, maxLines = 1, softWrap = false).size.width
        val whole = label + 1 + PillIcon.toPx() + PillGap.toPx() + PillStart.toPx() + PillEnd.toPx()
        // Longer ones end in dots. The cursor has room before and after them.
        if (width > 0) whole.coerceAtMost(width - cursorWidth * 2f) else whole
    }

    fun space(file: AttachedFile, isAlone: Boolean): SpanStyle {
        val height = height(isAlone)
        return SpanStyle(
            Color.Transparent,
            with(density) { height.toSp() },
            fontFamily = FileSpace,
            textGeometricTransform = TextGeometricTransform(scaleX = (cursorWidth + widthOf(file)) / height),
        )
    }

    /** That of an emoji's picture, as in a sent message. */
    val emojiWidth: Int = (with(density) { text.fontSize.toPx() } * EmojiImages.EMOJI_EM).roundToInt()

    /**
     * That of the text field's cursor, which it draws from its place on, over the start of what follows. Many pictures
     * fill their whole square, and some have the cursor's color, so each has this much room before it, and so has a file.
     */
    val cursorWidth: Int = with(density) { ceil(CursorWidth.toPx()).toInt() }

    /** Where what's drawn for the character [at] starts, if it's this [wide]: after the room for the cursor. */
    fun leftOf(at: Int, wide: Int, layout: TextLayoutResult): Float {
        val room = layout.getBoundingBox(at)
        // The field keeps the cursor behind the last one of a full line inside, so that needs the room there.
        return if (layout.layoutInput.layoutDirection == LayoutDirection.Rtl) {
            (room.right - cursorWidth - wide).coerceAtLeast(cursorWidth.toFloat())
        } else {
            (room.left + cursorWidth).coerceAtMost((layout.size.width - cursorWidth - wide).toFloat())
        }
    }

    private val emojiRoom = (cursorWidth + emojiWidth).toFloat()

    /** For an emoji: its characters, or the one that stands for its name. */
    val emojiSpace = lineHeight.let {
        SpanStyle(
            Color.Transparent,
            with(density) { it.toSp() },
            fontFamily = FileSpace,
            textGeometricTransform = TextGeometricTransform(scaleX = emojiRoom / it),
        )
    }

    override fun equals(other: Any?) = other is PillSizes && other.density == density && other.style == style &&
        other.lineHeight == lineHeight && other.text == text && other.width == width

    override fun hashCode() = width
}

@Composable
internal fun rememberPillSizes(text: TextStyle, width: Int): PillSizes {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    val lineHeight = with(density) { text.lineHeight.toPx() }
    return remember(density, measurer, style, lineHeight, text, width) { PillSizes(density, measurer, style, lineHeight, text, width) }
}

/**
 * Shows mentions and links in [color] while they're written, leaves room for the files and emoji, and has what's typed to
 * find an emoji at the cursor. It reads their [sizes] and that as state, since a field with another look starts its input
 * again, which opens the keyboard.
 */
internal class WrittenLook(
    private val message: MessageText,
    private val color: Color,
    private val findingColor: Color,
    private val selectionColor: Color,
    private val emoji: EmojiInText,
    private val sizes: () -> PillSizes,
    private val finding: () -> EmojiFinding?,
) : OutputTransformation {
    override fun TextFieldBuffer.transformOutput() {
        val sizes = sizes()
        finding()?.let {
            // This text can be a change behind the message, whose selection may be past its end then.
            val typed = it.field.text.toString()
            val at = it.range.first.coerceAtMost(length)
            val selection = it.selection.coerceIn(0, length)
            insert(at, typed)
            // What's still selected for it, without the field's own mark of that. After inserting, which would stretch it.
            addStyle(SpanStyle(background = selectionColor), selection.min, selection.max)
            if (typed.isNotEmpty()) addStyle(SpanStyle(findingColor), at, at + typed.length)
        }
        val text = asCharSequence()
        for (match in NAMED.findAll(text)) addStyle(SpanStyle(color), match.range.first, match.range.last + 1)
        for ((range) in emoji.find(text.toString())) {
            addStyle(sizes.emojiSpace, range.first, range.last + 1)
        }
        for (index in text.indices) {
            if (message.emoji(text[index]) != null) addStyle(sizes.emojiSpace, index, index + 1)
            val file = message.file(text[index]) ?: continue
            addStyle(sizes.space(file, isAloneOnLine(text, index)), index, index + 1)
        }
    }
}

/** In sp, so that they grow with the text. */
private val PillIcon = 20.sp
private val PillSymbol = 18.sp
private val PillRing = 16.sp

@Composable
private fun TextUnit.asDp(): Dp = with(LocalDensity.current) { toDp() }

private val PillGap = 6.dp
private val PillStart = 6.dp
private val PillEnd = 10.dp

/** The pill of a file being dragged, and where the finger is over the text. */
private class Dragged(val character: Char, val grip: Offset, val finger: Offset)

/**
 * The files of [message], each where its character is in the text under them. A tap is for [onTap], which selects
 * the file and opens its menu, and holding it drags it to another place, which a line shows.
 */
@Composable
internal fun FilePills(
    message: MessageText,
    sizes: PillSizes,
    layout: () -> TextLayoutResult?,
    scroll: ScrollState,
    isEnabled: Boolean,
    openMenuOf: Char?,
    onTap: (Char) -> Unit,
    modifier: Modifier = Modifier,
    menu: @Composable (Char, AttachedFile) -> Unit,
) {
    val files = message.shownFiles
    if (files.isEmpty()) return
    var dragged by remember { mutableStateOf<Dragged?>(null) }
    val place by remember(message, layout, scroll) {
        derivedStateOf {
            val now = dragged ?: return@derivedStateOf null
            val result = layout() ?: return@derivedStateOf null
            placeAt(result, message.field, now.finger.x, now.finger.y + scroll.value)
        }
    }
    val haptics = LocalHapticFeedback.current
    val edge = with(LocalDensity.current) { 32.dp.toPx() }
    var height by remember { mutableIntStateOf(0) }
    if (dragged != null) {
        LaunchedEffect(scroll) {
            while (true) {
                withFrameNanos { }
                val y = dragged?.finger?.y ?: break
                val by = if (y < edge) y - edge else (y - (height - edge)).coerceAtLeast(0f)
                if (by != 0f) scroll.dispatchRawDelta((by / 4).coerceIn(-edge / 3, edge / 3))
            }
        }
        LaunchedEffect(place) { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) }
    }
    val lineColor = MaterialTheme.colorScheme.primary
    Layout(
        {
            for ((index, entry) in files.withIndex()) {
                val (character, file) = entry
                key(character) {
                    val interactions = remember { MutableInteractionSource() }
                    val at = message.field.text.indexOf(character)
                    val isAlone = at >= 0 && isAloneOnLine(message.field.text, at)
                    val actions = fileActions(message, character)
                    val name = fileDescription(file, index, files.size)
                    val state = stateDescription(file)
                    val corner by rememberUpdatedState { corner(layout(), character, message, sizes, scroll) }
                    Box(
                        Modifier.alpha(if (dragged?.character == character) 0.38f else 1f)
                            .pointerInput(character, isEnabled) {
                                if (!isEnabled) return@pointerInput
                                awaitEachGesture {
                                    val down = awaitFirstDown()
                                    // The text would put the cursor there.
                                    down.consume()
                                    val press = PressInteraction.Press(down.position)
                                    interactions.tryEmit(press)
                                    var isTap = false
                                    val isOver = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                        waitForUpOrCancellation()?.let {
                                            it.consume()
                                            isTap = true
                                        }
                                        true
                                    } == true
                                    interactions.tryEmit(if (isTap) PressInteraction.Release(press) else PressInteraction.Cancel(press))
                                    if (isTap) onTap(character)
                                    if (isOver) return@awaitEachGesture
                                    val start = corner() ?: return@awaitEachGesture
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    dragged = Dragged(character, down.position, start + down.position)
                                    val isDropped = drag(down.id) { change ->
                                        change.consume()
                                        // The pill's own place moves as the text scrolls.
                                        dragged = Dragged(character, down.position, (corner() ?: start) + change.position)
                                    }
                                    val target = place
                                    dragged = null
                                    if (isDropped && target != null) message.move(character, target)
                                }
                            }
                            .semantics(mergeDescendants = true) {
                                role = Role.Button
                                contentDescription = name
                                if (state != null) stateDescription = state
                                if (isEnabled) {
                                    customActions = actions
                                    onClick {
                                        onTap(character)
                                        true
                                    }
                                }
                            },
                        Alignment.CenterStart,
                    ) {
                        FilePill(
                            file,
                            isMarked = message.marked == character,
                            Modifier.padding(vertical = if (isAlone) 4.dp else 1.dp).fillMaxSize(),
                            interactions,
                        )
                        if (openMenuOf == character) menu(character, file)
                    }
                }
            }
            dragged?.let { now ->
                message.file(now.character)?.let {
                    FilePill(it, isMarked = false, Modifier.shadow(FloatingElevation, MaterialTheme.shapes.small))
                }
            }
        },
        modifier.clipToBounds().onSizeChanged { height = it.height }.drawBehind {
            val now = place ?: return@drawBehind
            val result = layout() ?: return@drawBehind
            drawPlace(result, now, scroll.value, lineColor)
        },
    ) { measurables, constraints ->
        val result = layout()
        val text = result?.layoutInput?.text?.text.orEmpty()
        val pills = measurables.take(files.size).mapIndexed { index, pill ->
            val (character, file) = files[index]
            val at = text.indexOf(character)
            val isAlone = at >= 0 && isAloneOnLine(text, at)
            pill.measure(Constraints.fixed(sizes.widthOf(file).toInt(), sizes.height(isAlone).roundToInt()))
        }
        val floating = measurables.getOrNull(files.size)?.let { pill ->
            val file = dragged?.let { message.file(it.character) }
            val width = file?.let { sizes.widthOf(it).toInt() } ?: 0
            pill.measure(Constraints.fixed(width, (sizes.height(true) - 8.dp.toPx()).roundToInt()))
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            pills.fastForEachIndexed { index, pill ->
                val corner = corner(result, files[index].first, message, sizes, scroll) ?: return@fastForEachIndexed
                pill.place(corner.x.roundToInt(), corner.y.roundToInt())
            }
            dragged?.let { now ->
                floating?.place(IntOffset((now.finger.x - now.grip.x).roundToInt(), (now.finger.y - now.grip.y).roundToInt()), 1f)
            }
        }
    }
}

/** Where the pill of [character] starts, in what's seen of the text. */
private fun corner(result: TextLayoutResult?, character: Char, message: MessageText, sizes: PillSizes, scroll: ScrollState): Offset? {
    val file = message.file(character)
    if (result == null || file == null) return null
    val at = result.layoutInput.text.text.indexOf(character)
    if (at < 0) return null
    return Offset(sizes.leftOf(at, sizes.widthOf(file).toInt(), result), result.getLineTop(result.getLineForOffset(at)) - scroll.value)
}

/** Between two lines near their edges, or else between the words under the finger. */
private fun placeAt(result: TextLayoutResult, field: TextFieldState, x: Float, y: Float): FilePlace? {
    val text = field.text.toString()
    if (text != result.layoutInput.text.text) return null
    val line = result.getLineForVerticalPosition(y)
    val offset = result.getOffsetForPosition(Offset(x, y)).coerceIn(0, text.length)
    val start = text.lastIndexOf('\n', offset - 1) + 1
    val end = text.indexOf('\n', offset).let { if (it < 0) text.length else it }
    val part = (y - result.getLineTop(line)) / (result.getLineBottom(line) - result.getLineTop(line))
    val hasWords = text.substring(start, end).any { !it.isWhitespace() && it !in FILE_CHARACTERS }
    val isFirst = result.getLineForOffset(start) == line
    val isLast = result.getLineForOffset(end) == line
    return when {
        !hasWords -> FilePlace(if (part < 0.5f) start else end, hasOwnLine = true)
        part < 0.3f && isFirst -> FilePlace(start, hasOwnLine = true)
        part > 0.7f && isLast -> FilePlace(end, hasOwnLine = true)
        else -> filePlace(text, offset)
    }
}

/** A line between two lines, or between two words. */
private fun DrawScope.drawPlace(result: TextLayoutResult, place: FilePlace, scrolled: Int, color: Color) {
    val at = place.at.coerceAtMost(result.layoutInput.text.length)
    val line = result.getLineForOffset(at)
    val top = result.getLineTop(line) - scrolled
    val bottom = result.getLineBottom(line) - scrolled
    val stroke = 2.dp.toPx()
    if (place.hasOwnLine) {
        val isStart = at == 0 || result.layoutInput.text[at - 1] == '\n'
        // Whole, also at the edges.
        val y = (if (isStart) top else bottom).coerceIn(stroke * 2, size.height - stroke * 2)
        drawLine(color, Offset(stroke * 2, y), Offset(size.width, y), stroke)
        drawCircle(color, stroke * 2, Offset(stroke * 2, y))
    } else {
        val x = result.getHorizontalPosition(at, usePrimaryDirection = true)
        drawLine(color, Offset(x, top), Offset(x, bottom), stroke)
    }
}

private fun MessageText.move(character: Char, place: FilePlace) {
    val text = field.text.toString()
    val at = text.indexOf(character)
    if (at >= 0 && place.at <= text.length) field.write(moveFile(text, at, place))
}

/** [character]'s file one line up or down, or null where it can't go. */
internal fun MessageText.moveByLine(character: Char, up: Boolean): (() -> Unit)? {
    val text = field.text.toString()
    val moved = moveFileByLine(text, text.indexOf(character).takeIf { it >= 0 } ?: return null, up) ?: return null
    return {
        marked = null
        field.write(moved)
    }
}

/** What its menu has, for TalkBack to do without it. */
@Composable
private fun fileActions(message: MessageText, character: Char): List<CustomAccessibilityAction> = listOfNotNull(
    message.moveByLine(character, up = true)?.let { move ->
        CustomAccessibilityAction(stringResource(R.string.file_move_up)) {
            move()
            true
        }
    },
    message.moveByLine(character, up = false)?.let { move ->
        CustomAccessibilityAction(stringResource(R.string.file_move_down)) {
            move()
            true
        }
    },
    CustomAccessibilityAction(stringResource(R.string.file_remove)) {
        message.remove(character)
        true
    },
)

@Composable
private fun fileDescription(file: AttachedFile, index: Int, count: Int) =
    stringResource(if (file.isPicture) R.string.file_picture_of else R.string.file_file_of, file.label, index + 1, count)

/** In steps, as TalkBack would read each one. */
@Composable
private fun stateDescription(file: AttachedFile): String? = when (val state = file.state) {
    UploadState.Waiting -> stringResource(R.string.file_waiting)
    is UploadState.Running -> stringResource(R.string.file_uploading, (state.part * 4).toInt() * 25)
    is UploadState.Failed -> stringResource(R.string.file_failed)
    UploadState.Done -> null
}

/** How much of the ring shows where the upload hasn't got to. */
private const val TRACK_ALPHA = 0.3f

@Composable
private fun FilePill(
    file: AttachedFile,
    isMarked: Boolean,
    modifier: Modifier = Modifier,
    interactions: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val state = file.state
    val colors = MaterialTheme.colorScheme
    val hasFailed = state is UploadState.Failed
    val content = if (hasFailed) colors.onErrorContainer else colors.onPrimaryContainer
    val shape = MaterialTheme.shapes.small
    Row(
        modifier.clip(shape).background(if (hasFailed) colors.errorContainer else colors.primaryContainer)
            .then(if (isMarked) Modifier.border(2.dp, content, shape) else Modifier)
            .indication(interactions, ripple())
            .padding(start = PillStart, end = PillEnd),
        Arrangement.spacedBy(PillGap),
        Alignment.CenterVertically,
    ) {
        Box(Modifier.size(PillIcon.asDp()), Alignment.Center) {
            when {
                hasFailed -> AppIcon(R.drawable.ic_symbol_error, size = PillSymbol.asDp(), tint = content)

                // Another app can take a while to give it.
                state == UploadState.Waiting -> WhileAwake {
                    CircularProgressIndicator(
                        Modifier.size(PillRing.asDp()),
                        color = content,
                        trackColor = content.copy(alpha = TRACK_ALPHA),
                        strokeWidth = 2.dp,
                        gapSize = 1.dp,
                    )
                }

                state is UploadState.Running -> CircularProgressIndicator(
                    progress = { (file.state as? UploadState.Running)?.part ?: 1f },
                    // Material's is too big and thick for a line of text, and waves can't be told apart at this size.
                    Modifier.size(PillRing.asDp()),
                    // Material's are made for the page.
                    color = content,
                    trackColor = content.copy(alpha = TRACK_ALPHA),
                    strokeWidth = 2.dp,
                    gapSize = 1.dp,
                )

                file.isPicture -> Picture(file, content)

                else -> AppIcon(iconOf(file.type), size = PillSymbol.asDp(), tint = content)
            }
        }
        Text(file.label, color = content, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Picture(file: AttachedFile, tint: Color) {
    val small = file.thumbnail
    val modifier = Modifier.size(PillSymbol.asDp()).clip(MaterialTheme.shapes.extraSmall)
    if (small != null) {
        Image(small, contentDescription = null, modifier, contentScale = ContentScale.Crop)
        return
    }
    var isLoaded by remember(file.link) { mutableStateOf(false) }
    if (!isLoaded) AppIcon(R.drawable.ic_symbol_image, size = PillSymbol.asDp(), tint = tint)
    val url = file.link?.url?.let(::thumbnailUrl) ?: return
    AsyncImage(
        LocalContentEnvironment.current.absolute(url),
        contentDescription = null,
        modifier,
        contentScale = ContentScale.Crop,
        onSuccess = { isLoaded = true },
    )
}

/** The server's small picture of an uploaded one, in the size it always makes (zerver/lib/thumbnail.py THUMBNAIL_OUTPUT_FORMATS). */
internal fun thumbnailUrl(url: String): String = url.replaceFirst("/user_uploads/", "/user_uploads/thumbnail/") + "/840x560.webp"

internal fun iconOf(type: String?): Int = when (type?.substringBefore('/')) {
    "audio" -> R.drawable.ic_symbol_music_note
    "video" -> R.drawable.ic_symbol_movie
    else -> R.drawable.ic_symbol_description
}
