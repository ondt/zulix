package dev.ondt.zulix.ui.components

import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputSession

/** Tells of a backspace before it deletes: with no text to delete, some keyboards send no key for it. */
@OptIn(ExperimentalComposeUiApi::class)
internal class BackspaceInterceptor(private val onBackspace: () -> Boolean) : PlatformTextInputInterceptor {
    override suspend fun interceptStartInputMethod(
        request: PlatformTextInputMethodRequest,
        nextHandler: PlatformTextInputSession,
    ): Nothing = nextHandler.startInputMethod(
        object : PlatformTextInputMethodRequest {
            override fun createInputConnection(outAttributes: EditorInfo): InputConnection =
                object : InputConnectionWrapper(request.createInputConnection(outAttributes), false) {
                    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) =
                        (beforeLength > 0 && onBackspace()) || super.deleteSurroundingText(beforeLength, afterLength)

                    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int) =
                        (beforeLength > 0 && onBackspace()) || super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)
                }
        },
    )
}
