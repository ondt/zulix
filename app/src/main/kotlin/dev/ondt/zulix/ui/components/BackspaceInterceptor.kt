package dev.ondt.zulix.ui.components

import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputSession

/** Tells of deleting before it happens, backwards or forwards: with no text to delete, some keyboards send no key for it. */
@OptIn(ExperimentalComposeUiApi::class)
internal class BackspaceInterceptor(private val onBackspace: () -> Boolean, private val onDelete: () -> Boolean = { false }) :
    PlatformTextInputInterceptor {
    override suspend fun interceptStartInputMethod(
        request: PlatformTextInputMethodRequest,
        nextHandler: PlatformTextInputSession,
    ): Nothing = nextHandler.startInputMethod(
        object : PlatformTextInputMethodRequest {
            override fun createInputConnection(outAttributes: EditorInfo): InputConnection =
                object : InputConnectionWrapper(request.createInputConnection(outAttributes), false) {
                    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) =
                        takes(beforeLength, afterLength) || super.deleteSurroundingText(beforeLength, afterLength)

                    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int) =
                        takes(beforeLength, afterLength) || super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)
                }
        },
    )

    private fun takes(before: Int, after: Int) = (before > 0 && onBackspace()) || (before == 0 && after > 0 && onDelete())
}
