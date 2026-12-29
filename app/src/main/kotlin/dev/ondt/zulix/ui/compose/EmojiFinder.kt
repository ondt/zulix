package dev.ondt.zulix.ui.compose

import android.os.SystemClock
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.ui.components.BackspaceInterceptor
import dev.ondt.zulix.ui.components.EnterMark
import dev.ondt.zulix.ui.components.backBeforeKeyboard
import dev.ondt.zulix.ui.feed.EmojiChoices
import dev.ondt.zulix.ui.feed.EmojiNameKeyboard
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

/** What the emoji picker above a message box shows. */
@Stable
internal interface EmojiPicking {
    val typed: String

    /** Which of the [found] Enter takes. */
    val mark: EnterMark

    /** What [typed] finds. Null if the picker is to look for that itself. */
    val found: List<Emoji>?
}

/** An emoji being found by its name in the message itself, from a colon to the cursor. It stays as it was last once that's over. */
@Stable
internal class TypedEmoji(first: Suggested) : EmojiPicking {
    var now by mutableStateOf(first)
        internal set

    override val typed get() = now.query.text
    override val mark get() = now.mark
    override val found by derivedStateOf { now.list.mapNotNull { (it as? Suggestion.AnEmoji)?.emoji } }
}

/**
 * An emoji being found for a message, after its button was pressed. What's typed for it is in a [field] of its own and only
 * looks as if it was in the message, at its cursor (see [WrittenLook]). So it's never sent or kept as a draft, undoing knows
 * nothing of it, and the keyboard can't join it with the word before it.
 */
@Stable
internal class EmojiFinding(private val message: MessageText) : EmojiPicking {
    val field = TextFieldState()

    private val textBefore = message.field.text.toString()
    private val selectionBefore = message.field.selection

    /** What the emoji takes the place of. A field drops its selection with the focus, so it's kept here. */
    val selection: TextRange
        get() = if (message.field.text.contentEquals(textBefore)) selectionBefore else message.field.selection

    /** Selects that again in the message. */
    fun restoreSelection() {
        val selection = selection
        if (selection != message.field.selection) message.field.edit { this.selection = selection }
    }

    override val typed get() = field.text.toString()
    override val found: List<Emoji>? get() = null
    override val mark by derivedStateOf { EnterMark(if (field.text.isBlank()) EnterMark.NONE else 0) }

    private var deletedAt = 0L

    /** With nothing typed, deletes from the message. Returns whether it has done all there is to do. */
    fun onBackspace(): Boolean {
        val now = SystemClock.uptimeMillis()
        // A key that is still held has only deleted the letters.
        val isHeld = now < deletedAt + PAUSE
        if (field.text.isNotEmpty() || isHeld) {
            deletedAt = now
            return field.text.isEmpty()
        }
        restoreSelection()
        message.backspace()
        return true
    }

    /** Where it is among the text of the message as that's shown. */
    val range: IntRange
        get() = message.field.selection.max.let { it until it + this.field.text.length }
}

/** In milliseconds. */
private const val PAUSE = 500L

/**
 * What the keyboard types into while [finding], over the text of the message with the [layout]. The text there shows what's
 * typed, so this draws only what sets it apart, and the cursor.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun EmojiFindField(
    finding: EmojiFinding,
    message: MessageText,
    choices: EmojiChoices,
    layout: () -> TextLayoutResult?,
    scroll: ScrollState,
    style: TextStyle,
    isAboveField: Boolean,
    onEnter: () -> Unit,
    onSend: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(finding) {
        focus.requestFocus()
        keyboard?.show()
    }

    /** The text's layout once it has what's typed now. */
    fun current() = layout()?.takeIf { it.layoutInput.text.length == message.field.text.length + finding.field.text.length }

    fun cursor(): Rect? = current()?.let { result ->
        val at = message.field.selection.max + finding.field.selection.max
        result.getCursorRect(at.coerceIn(0, result.layoutInput.text.length))
    }

    // Without the focus the message doesn't scroll to its cursor, also when the picker takes some of its room.
    LaunchedEffect(finding, scroll) {
        snapshotFlow { cursor()?.let { it to scroll.viewportSize } }.filterNotNull().collectLatest { (cursor) ->
            withFrameNanos { }
            val hidden = cursor.bottom.roundToInt() - (scroll.value + scroll.viewportSize)
            if (hidden > 0) scroll.scrollTo(scroll.value + hidden)
            if (cursor.top < scroll.value) scroll.scrollTo(cursor.top.toInt())
        }
    }
    var isLit by remember { mutableStateOf(true) }
    LaunchedEffect(finding) {
        snapshotFlow { finding.field.text.length to finding.field.selection }.collectLatest {
            isLit = true
            while (true) {
                delay(BLINK)
                isLit = !isLit
            }
        }
    }
    val color = MaterialTheme.colorScheme.primary
    val label = stringResource(R.string.emoji_find)
    Layout(
        {
            InterceptPlatformTextInput(remember(finding) { BackspaceInterceptor(finding::onBackspace) }) {
                BasicTextField(
                    finding.field,
                    Modifier.fillMaxSize().focusRequester(focus).backBeforeKeyboard(onBack).onPreviewKeyEvent { event ->
                        val isDown = event.type == KeyEventType.KeyDown
                        when (event.key) {
                            Key.Backspace -> isDown && finding.onBackspace()

                            Key.Escape -> {
                                if (isDown) onBack()
                                true
                            }

                            Key.Enter, Key.NumPadEnter -> {
                                val sends = event.isCtrlPressed || event.isMetaPressed || event.isAltPressed
                                if (isDown && event.nativeKeyEvent.repeatCount == 0) if (sends) onSend() else onEnter()
                                true
                            }

                            else -> {
                                val typed = finding.field.text.toString()
                                typed.isNotBlank() &&
                                    finding.mark.takeKey(event, choices.sections.value?.find(typed).orEmpty().size, isAboveField) {
                                        onEnter()
                                        true
                                    }
                            }
                        }
                    }.semantics { contentDescription = label },
                    textStyle = style.copy(color = Color.Transparent),
                    keyboardOptions = EmojiNameKeyboard,
                    onKeyboardAction = { onEnter() },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    cursorBrush = SolidColor(Color.Transparent),
                )
            }
        },
        modifier.clipToBounds().drawBehind {
            val cursor = cursor() ?: return@drawBehind
            if (!isLit || message.marked != null) return@drawBehind
            // From its place on, as the field's own.
            val x = cursor.left.coerceAtMost(size.width - CursorWidth.toPx()) + CursorWidth.toPx() / 2
            drawLine(color, Offset(x, cursor.top - scroll.value), Offset(x, cursor.bottom - scroll.value), CursorWidth.toPx())
        },
    ) { measurables, constraints ->
        // Over what's typed on the cursor's line, so that a tap there moves the cursor in it.
        val result = current()
        val range = finding.range
        val line = result?.getLineForOffset(range.last + 1)
        val left = if (result == null || line == null) {
            0f
        } else if (result.getLineStart(line) > range.first) {
            result.getLineLeft(line)
        } else {
            result.getHorizontalPosition(range.first, usePrimaryDirection = true)
        }
        val right = if (result == null) 0f else result.getHorizontalPosition(range.last + 1, usePrimaryDirection = true)
        val top = if (result == null || line == null) 0f else result.getLineTop(line)
        val height = if (result == null || line == null) 0f else result.getLineBottom(line) - top
        val width = (right - left).roundToInt().coerceAtLeast(CursorWidth.roundToPx())
        val field = measurables.first().measure(Constraints.fixed(width, height.roundToInt().coerceAtLeast(1)))
        layout(constraints.maxWidth, constraints.maxHeight) { field.place(left.roundToInt(), top.roundToInt() - scroll.value) }
    }
}

/** Behind the text of the message with the [layout], what's typed to find an emoji, so that it isn't taken for the message. */
@Composable
internal fun Modifier.markFinding(finding: EmojiFinding?, layout: () -> TextLayoutResult?, scroll: ScrollState): Modifier {
    val color = MaterialTheme.colorScheme.primaryContainer
    if (finding == null) return this
    return clipToBounds().drawBehind {
        val range = finding.range
        val result = layout() ?: return@drawBehind
        val corner = CornerRadius(4.dp.toPx())
        if (range.isEmpty() || range.last >= result.layoutInput.text.length) return@drawBehind
        for (line in result.getLineForOffset(range.first)..result.getLineForOffset(range.last)) {
            val first = maxOf(range.first, result.getLineStart(line))
            val boxes = (first..minOf(range.last, result.getLineEnd(line, visibleEnd = true) - 1)).map(result::getBoundingBox)
            if (boxes.isEmpty()) continue
            val left = boxes.minOf { it.left } - MarkInset.toPx()
            val right = boxes.maxOf { it.right } + MarkInset.toPx()
            val top = result.getLineTop(line) - scroll.value
            drawRoundRect(color, Offset(left, top), Size(right - left, result.getLineBottom(line) - result.getLineTop(line)), corner)
        }
    }
}

private val MarkInset = 2.dp

/** Also of the field's own, which doesn't say it. */
internal val CursorWidth = 2.dp
private val BLINK = 500.milliseconds
