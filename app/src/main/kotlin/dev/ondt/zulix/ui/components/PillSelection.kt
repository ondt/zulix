package dev.ondt.zulix.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.text.TextRange

/**
 * Which of the pills before the text of a field is selected. It's the same in every field with pills: a tap selects one, and
 * so does backspace right behind the last one. The next backspace removes the selected pill, and then none is selected and
 * the cursor shows again. Typing, moving the cursor and a tap anywhere else in the field only deselect it.
 *
 * Unlike in the web app, removing one doesn't select the one before it, and typing goes on in the text.
 *
 * The files in a message work the same way, see [dev.ondt.zulix.ui.compose.selectsFile]. A tap on one also opens its menu.
 */
@Stable
internal class PillSelection(private val text: TextFieldState, private val count: () -> Int, private val onRemove: (Int) -> Unit) :
    InputTransformation {
    /** By its place, or null. */
    var selected by mutableStateOf<Int?>(null)
        private set

    fun select(index: Int) {
        selected = index
    }

    fun clear() {
        selected = null
    }

    /** False if there's text to delete instead. */
    fun onBackspace(): Boolean {
        if (removeSelected()) return true
        if (text.selection != TextRange.Zero || count() == 0) return false
        selected = count() - 1
        return true
    }

    /** Also for the key that deletes forward, which has no pills in front of it. False if none is selected. */
    fun removeSelected(): Boolean {
        val index = selected?.takeIf { it < count() } ?: return false
        selected = null
        onRemove(index)
        return true
    }

    /** Some keyboards delete from the word being typed by writing it anew, one letter shorter. */
    @OptIn(ExperimentalFoundationApi::class)
    override fun TextFieldBuffer.transformInput() {
        if (selected == null) return
        val isDeleting = originalSelection.collapsed && changes.changeCount == 1 && changes.getRange(0).collapsed
        if (isDeleting && removeSelected()) {
            revertAllChanges()
        } else if (changes.changeCount > 0 || selection != originalSelection) {
            clear()
        }
    }
}

/** For the field in [content], whose keyboard may send no key to delete. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun WithPills(pills: PillSelection, content: @Composable () -> Unit) =
    InterceptPlatformTextInput(remember(pills) { BackspaceInterceptor(pills::onBackspace, pills::removeSelected) }, content)

/** The keys of a real keyboard. Without the focus no pill is selected. */
internal fun Modifier.selectsPills(pills: PillSelection): Modifier = onFocusChanged { if (!it.isFocused) pills.clear() }.onPreviewKeyEvent {
    it.type == KeyEventType.KeyDown && when (it.key) {
        Key.Backspace -> pills.onBackspace()
        Key.Delete -> pills.removeSelected()
        else -> false
    }
}

/**
 * Tells of every tap, before what's tapped learns of it. A text field that has the focus and the cursor there already sees no
 * change in such a tap.
 */
@Composable
internal fun Modifier.beforeTap(onTap: () -> Unit): Modifier {
    val tell by rememberUpdatedState(onTap)
    return pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial)
            if (waitForUpOrCancellation(PointerEventPass.Initial) != null) tell()
        }
    }
}

/** The selected pill stands for the cursor. Without a color the field also stops its blinking, which starts anew with the cursor shown. */
@Composable
internal fun cursorBrush(isShown: Boolean, color: Color = MaterialTheme.colorScheme.primary) =
    SolidColor(if (isShown) color else Color.Unspecified)
