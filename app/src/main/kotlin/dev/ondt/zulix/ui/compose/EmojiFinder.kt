package dev.ondt.zulix.ui.compose

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.EnterMark
import dev.ondt.zulix.ui.components.PillField
import dev.ondt.zulix.ui.feed.EmojiChoices
import dev.ondt.zulix.ui.feed.EmojiNameKeyboard

/** An emoji being found for a message. */
@Stable
internal class EmojiFinding {
    val field = TextFieldState()

    /** Which of what's typed finds Enter takes. */
    val mark by derivedStateOf { EnterMark(if (field.text.isBlank()) EnterMark.NONE else 0) }
}

/** The field that finds an emoji, in the place of the message's text. */
@Composable
internal fun EmojiFindField(finding: EmojiFinding, choices: EmojiChoices, onEnter: () -> Unit, onDone: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(finding) {
        focus.requestFocus()
        keyboard?.show()
    }
    PillField(
        finding.field,
        stringResource(R.string.emoji_filter_label),
        stringResource(R.string.recent_clear_filter),
        isActive = true,
        Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            // Held, Enter has picked one already.
            if (event.key == Key.Enter || event.key == Key.NumPadEnter) return@onPreviewKeyEvent event.nativeKeyEvent.repeatCount > 0
            val typed = finding.field.text.toString()
            typed.isNotBlank() && finding.mark.takeKey(event, choices.sections.value?.find(typed).orEmpty().size, true) {
                onEnter()
                true
            }
        },
        EmojiNameKeyboard,
        onKeyboardAction = { onEnter() },
    ) { AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.emoji_back_to_message), onDone) }
}
