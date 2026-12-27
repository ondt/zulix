package dev.ondt.zulix.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.theme.ZulixTheme

/** A top bar that is a [PillField]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FieldTopBar(
    modifier: Modifier = Modifier,
    start: @Composable RowScope.() -> Unit = {},
    hasStart: Boolean = false,
    field: @Composable RowScope.() -> Unit,
) = Row(
    modifier.fillMaxWidth().windowInsetsPadding(TopAppBarDefaults.windowInsets)
        .heightIn(min = TopAppBarDefaults.TopAppBarExpandedHeight)
        .padding(start = if (hasStart) 4.dp else GroupMargin, end = GroupMargin, top = 4.dp, bottom = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    start()
    field()
}

/** Moves an icon's touch area so that the icon is as far from a field's ends as in Material's search bar. */
val PillIconInset = 4.dp

/** The color of a [PillField], and of the other fields that look like it. */
@Composable
@ReadOnlyComposable
fun pillFieldColor(isActive: Boolean) = with(ZulixTheme.colors) { if (isActive) fieldInUse else fieldAtRest }

/** Those of Material's search bar, for a text field: a plain fill, without the line of Material's filled field under it. */
@Composable
fun pillFieldColors(isActive: Boolean = false): TextFieldColors {
    val colors = MaterialTheme.colorScheme
    return TextFieldDefaults.colors(
        focusedContainerColor = pillFieldColor(true),
        unfocusedContainerColor = pillFieldColor(isActive),
        errorContainerColor = pillFieldColor(true),
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
        errorIndicatorColor = Color.Transparent,
        focusedPlaceholderColor = colors.onSurfaceVariant,
        unfocusedPlaceholderColor = colors.onSurfaceVariant,
        focusedLeadingIconColor = colors.onSurface,
        unfocusedLeadingIconColor = colors.onSurfaceVariant,
    )
}

/**
 * Material's search bar: a 56dp pill that searches, or finds something in the list below it. While it
 * [isActive] it's brighter. Once it has text, a cross that clears it is at its end.
 *
 * Not SearchBarDefaults.InputField: that one always has the keyboard's Search key, and belongs to a bar that
 * expands over the screen, while this one filters what's under it.
 */
@Composable
fun PillField(
    state: TextFieldState,
    hint: String,
    clearLabel: String,
    isActive: Boolean,
    modifier: Modifier = Modifier,
    keyboardOptions: KeyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
    onKeyboardAction: KeyboardActionHandler? = null,
    inputTransformation: InputTransformation? = null,
    start: @Composable () -> Unit,
) {
    TextField(
        state,
        modifier,
        placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge) },
        leadingIcon = { Box(Modifier.padding(start = PillIconInset)) { start() } },
        trailingIcon = if (state.text.isEmpty()) {
            null
        } else {
            {
                AppIconButton(
                    R.drawable.ic_symbol_close,
                    clearLabel,
                    { state.clearText() },
                    Modifier.padding(end = PillIconInset),
                )
            }
        },
        textStyle = MaterialTheme.typography.bodyLarge,
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = keyboardOptions,
        onKeyboardAction = onKeyboardAction,
        inputTransformation = inputTransformation,
        shape = CircleShape,
        // With large text the field grows, and keeps the text off its edges.
        contentPadding = PaddingValues(vertical = 8.dp),
        colors = pillFieldColors(isActive),
    )
}

/** A [PillField] that filters the list below it as you type. It has another [icon] where what it finds is added to that list. */
@Composable
fun FilterField(
    state: TextFieldState,
    hint: String,
    modifier: Modifier = Modifier,
    keyboardOptions: KeyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
    onKeyboardAction: KeyboardActionHandler? = null,
    @DrawableRes icon: Int = R.drawable.ic_symbol_filter_alt,
    inputTransformation: InputTransformation? = null,
) = PillField(
    state,
    hint,
    stringResource(R.string.recent_clear_filter),
    isActive = state.text.isNotEmpty(),
    modifier.fillMaxWidth(),
    keyboardOptions,
    onKeyboardAction,
    inputTransformation,
) { AppIcon(icon) }
