package dev.ondt.zulix.ui.components

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.SecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TextFieldLabelPosition
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * A field of a form: Material's text field in its newer look, a rounded fill without a line, with the label in it.
 * One with something to show while it's empty and not in use sets [keepsLabelSmall], as the label is in that place otherwise.
 */
@Composable
fun FormField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    keepsLabelSmall: Boolean = false,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    inputTransformation: InputTransformation? = null,
    outputTransformation: OutputTransformation? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    onKeyboardAction: KeyboardActionHandler? = null,
    lineLimits: TextFieldLineLimits = TextFieldLineLimits.SingleLine,
) = TextField(
    state,
    modifier,
    enabled,
    readOnly,
    labelPosition = TextFieldLabelPosition.Inside(isAlwaysMinimized = keepsLabelSmall),
    label = { Text(label) },
    placeholder = placeholder,
    leadingIcon = leadingIcon,
    trailingIcon = trailingIcon,
    supportingText = supportingText,
    isError = isError,
    inputTransformation = inputTransformation,
    outputTransformation = outputTransformation,
    keyboardOptions = keyboardOptions,
    onKeyboardAction = onKeyboardAction,
    lineLimits = lineLimits,
    shape = TextFieldDefaults.roundedShape,
    colors = formFieldColors(),
)

/** A [FormField] for a password or a key. */
@Composable
fun SecretField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    keyboardOptions: KeyboardOptions,
    onKeyboardAction: KeyboardActionHandler,
) = SecureTextField(
    state,
    modifier,
    label = { Text(label) },
    supportingText = supportingText,
    isError = isError,
    keyboardOptions = keyboardOptions,
    onKeyboardAction = onKeyboardAction,
    shape = TextFieldDefaults.roundedShape,
    colors = formFieldColors(),
)

/** Material's fill, surfaceContainer, is hard to see on a dark page and can't be told from a sheet, so it's that of a [PillField]. */
@Composable
private fun formFieldColors(): TextFieldColors {
    val colors = TextFieldDefaults.tonalColors()
    val fill = pillFieldColor(isActive = false)
    return colors.copy(
        focusedContainerColor = pillFieldColor(isActive = true),
        unfocusedContainerColor = fill,
        disabledContainerColor = fill.copy(alpha = colors.disabledContainerColor.alpha),
    )
}
