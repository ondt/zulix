package dev.ondt.zulix.ui.components

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable

/** A text field for what the server has. It follows whatever others change there, unless you have typed in it. */
@Stable
class FollowingField(saved: Saved?) {
    /** The text, with what the server had when that was last put in the field. */
    @Serializable
    class Saved(val text: String, val from: String)

    val state = TextFieldState(saved?.text.orEmpty())
    private var from by mutableStateOf(saved?.from)
    val isChanged get() = from != null && state.text.toString() != from

    fun follow(value: String) {
        if (isChanged || value == from) return
        from = value
        state.setTextAndPlaceCursorAtEnd(value)
    }

    fun save() = from?.let { Saved(state.text.toString(), it) }
}
