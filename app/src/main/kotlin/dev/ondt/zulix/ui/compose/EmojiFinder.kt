package dev.ondt.zulix.ui.compose

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.BackspaceInterceptor
import dev.ondt.zulix.ui.components.EnterMark
import dev.ondt.zulix.ui.components.PillField
import dev.ondt.zulix.ui.feed.EmojiChoices
import dev.ondt.zulix.ui.feed.EmojiNameKeyboard
import dev.ondt.zulix.ui.feed.EmojiView

/** An emoji being found for a message, or several one after another. */
@Stable
internal class EmojiFinding(private val picking: EmojiPicking) {
    val field = TextFieldState()

    /** Which of what's typed finds Enter takes. */
    val mark by derivedStateOf { EnterMark(if (field.text.isBlank()) EnterMark.NONE else 0) }

    /** Those the message has got from here, when there can be several. */
    val picks = mutableStateListOf<Emoji>()

    private var deletedAt = 0L
    private var pickedAt = 0L

    /** An Enter right after a pick was for that. */
    val hasJustPicked get() = SystemClock.uptimeMillis() < pickedAt + PAUSE

    /** Puts [emoji] into [message]. Returns whether that was the only one. */
    fun pick(emoji: Emoji, message: MessageText): Boolean {
        message.insertEmoji(emoji.name)
        if (picking == EmojiPicking.ONE) return true
        picks += emoji
        pickedAt = SystemClock.uptimeMillis()
        field.clearText()
        return false
    }

    /** With nothing typed, takes the last pick out again. Returns whether it has done all there is to do. */
    fun onBackspace(message: MessageText): Boolean {
        val now = SystemClock.uptimeMillis()
        // A key that is still held has only deleted the letters.
        val isHeld = now < deletedAt + PAUSE
        if (field.text.isNotEmpty() || isHeld) {
            deletedAt = now
            return field.text.isEmpty()
        }
        picks.removeLastOrNull()?.let { message.takeOutEmoji(it.name) }
        return true
    }
}

/** In milliseconds. */
private const val PAUSE = 500L

/** The field that finds an emoji, in the place of the message's text. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun EmojiFindField(
    finding: EmojiFinding,
    message: MessageText,
    realm: RealmState,
    choices: EmojiChoices,
    onEnter: () -> Unit,
    onDone: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(finding) {
        focus.requestFocus()
        keyboard?.show()
    }
    InterceptPlatformTextInput(remember(finding, message) { BackspaceInterceptor { finding.onBackspace(message) } }) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val roomForPicks = maxWidth - ROOM_FOR_LETTERS
            PillField(
                finding.field,
                stringResource(R.string.emoji_filter_label),
                stringResource(R.string.recent_clear_filter),
                isActive = true,
                Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Backspace -> finding.onBackspace(message)

                        // Held, it has picked one already.
                        Key.Enter, Key.NumPadEnter -> event.nativeKeyEvent.repeatCount > 0

                        else -> {
                            val typed = finding.field.text.toString()
                            typed.isNotBlank() && finding.mark.takeKey(event, choices.sections.value?.find(typed).orEmpty().size, true) {
                                onEnter()
                                true
                            }
                        }
                    }
                },
                EmojiNameKeyboard,
                onKeyboardAction = { onEnter() },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.emoji_back_to_message), onDone)
                    if (finding.picks.isNotEmpty()) Picks(finding.picks, realm, roomForPicks)
                }
            }
        }
    }
}

/** What was picked already, as many of the last ones as fit in [room]. */
@Composable
private fun Picks(picks: List<Emoji>, realm: RealmState, room: Dp) {
    val said = stringResource(R.string.emoji_added, picks.joinToString { it.name })
    val size = PickSize * LocalDensity.current.fontScale
    val fit = ((room + PickGap) / (size + PickPadding * 2 + PickGap)).toInt().coerceAtLeast(1)
    Row(
        Modifier.padding(end = 4.dp).clearAndSetSemantics {
            contentDescription = said
            liveRegion = LiveRegionMode.Polite
        },
        Arrangement.spacedBy(PickGap),
    ) {
        for (emoji in picks.takeLast(fit)) {
            Box(
                Modifier.background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.small).padding(PickPadding),
            ) { EmojiView(emoji, realm, size) }
        }
    }
}

/** At 100% text. They grow with it, as the letters beside them do. */
private val PickSize = 22.dp
private val PickPadding = 4.dp
private val PickGap = 4.dp

/** For the arrow, the cross, and the least there is for what's typed. */
private val ROOM_FOR_LETTERS = 220.dp
