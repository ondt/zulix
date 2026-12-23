package dev.ondt.zulix.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.theme.ZulixTheme

/** A top bar that is a [PillField], with the screen's own color as its [background] unless told otherwise. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FieldTopBar(
    start: @Composable RowScope.() -> Unit = {},
    hasStart: Boolean = false,
    background: Color = ZulixTheme.colors.background,
    field: @Composable RowScope.() -> Unit,
) = Row(
    Modifier.fillMaxWidth().background(background).windowInsetsPadding(TopAppBarDefaults.windowInsets)
        .heightIn(min = TopAppBarDefaults.TopAppBarExpandedHeight)
        .padding(start = if (hasStart) 4.dp else GroupMargin, end = GroupMargin, top = 4.dp, bottom = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    start()
    field()
}

/**
 * Material's search bar: a 56dp pill that searches, or finds something in the list below it. While it
 * [isActive] it's a step lighter. Once it has text, a cross that clears it is at its end, in place of [end].
 */
@Composable
fun PillField(
    state: TextFieldState,
    hint: String,
    clearLabel: String,
    isActive: Boolean,
    modifier: Modifier = Modifier,
    imeAction: ImeAction = ImeAction.Done,
    onKeyboardAction: KeyboardActionHandler? = null,
    container: Color = if (isActive) ZulixTheme.colors.searchFieldActive else ZulixTheme.colors.searchField,
    activeContainer: Color = ZulixTheme.colors.searchFieldActive,
    end: (@Composable () -> Unit)? = null,
    start: @Composable () -> Unit,
) {
    val colors = ZulixTheme.colors
    val quiet = colors.text.copy(alpha = 0.7f)
    TextField(
        state,
        modifier,
        placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge) },
        leadingIcon = start,
        trailingIcon = if (state.text.isEmpty()) {
            end
        } else {
            { AppIconButton(R.drawable.ic_symbol_close, clearLabel, { state.clearText() }, iconSize = 24.dp) }
        },
        textStyle = MaterialTheme.typography.bodyLarge,
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = KeyboardOptions(imeAction = imeAction),
        onKeyboardAction = onKeyboardAction,
        shape = CircleShape,
        // With large text the field grows, and keeps the text off its edges.
        contentPadding = PaddingValues(vertical = 8.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = activeContainer,
            unfocusedContainerColor = container,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            focusedPlaceholderColor = quiet,
            unfocusedPlaceholderColor = quiet,
            focusedLeadingIconColor = colors.text,
            unfocusedLeadingIconColor = quiet,
            focusedTrailingIconColor = colors.text,
            unfocusedTrailingIconColor = colors.text,
        ),
    )
}
