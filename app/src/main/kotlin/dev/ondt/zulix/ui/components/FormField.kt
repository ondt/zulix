package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TextFieldLabelPosition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R

/**
 * A field of a form: Material's text field in its newer look, a rounded fill without a line, with the label in it.
 * One with something to show while it's empty and not in use sets [keepsLabelSmall], as the label is in that place otherwise.
 * Only one of a list, where the others say what it is, has no [label].
 */
@Composable
fun FormField(
    state: TextFieldState,
    label: String?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    keepsLabelSmall: Boolean = false,
    placeholder: @Composable (() -> Unit)? = null,
    prefix: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    inputTransformation: InputTransformation? = null,
    outputTransformation: OutputTransformation? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    onKeyboardAction: KeyboardActionHandler? = null,
    lineLimits: TextFieldLineLimits = TextFieldLineLimits.SingleLine,
    shape: Shape = TextFieldDefaults.roundedShape,
) = TextField(
    state,
    modifier,
    enabled,
    readOnly,
    labelPosition = TextFieldLabelPosition.Inside(isAlwaysMinimized = keepsLabelSmall),
    label = label?.let { { Text(it) } },
    placeholder = placeholder,
    trailingIcon = trailingIcon,
    prefix = prefix,
    supportingText = supportingText,
    isError = isError,
    inputTransformation = inputTransformation,
    outputTransformation = outputTransformation,
    keyboardOptions = keyboardOptions,
    onKeyboardAction = onKeyboardAction,
    lineLimits = lineLimits,
    shape = shape,
    colors = formFieldColors(),
)

/** A [FormField] for a password or a key, with a button that shows what's typed. It's hidden again when the screen opens anew. */
@Composable
fun SecretField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    keyboardOptions: KeyboardOptions,
    onKeyboardAction: KeyboardActionHandler,
    shape: Shape = TextFieldDefaults.roundedShape,
) {
    var isShown by remember { mutableStateOf(false) }
    SecureTextField(
        state,
        modifier,
        label = { Text(label) },
        trailingIcon = {
            AppIconButton(
                if (isShown) R.drawable.ic_symbol_visibility_off else R.drawable.ic_symbol_visibility,
                stringResource(if (isShown) R.string.secret_hide else R.string.secret_show),
                { isShown = !isShown },
            )
        },
        supportingText = supportingText,
        isError = isError,
        textObfuscationMode = if (isShown) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        keyboardOptions = keyboardOptions,
        onKeyboardAction = onKeyboardAction,
        shape = shape,
        colors = formFieldColors(),
    )
}

/** Between two fields of [JoinedFields] with something between them. */
private val SplitGap = 16.dp

/**
 * Two or three related [fields] as one block, Material's connected text fields, for which the library has nothing of its
 * own. Each field gets the shape of its place. Where [isSplitAfter] says that something stands below a field, such as an
 * error, that field and the next are apart until it's gone. The fields themselves stay composed, so the one in use keeps
 * its focus.
 */
@Composable
fun JoinedFields(
    vararg fields: @Composable (Shape) -> Unit,
    modifier: Modifier = Modifier,
    isSplitAfter: (index: Int) -> Boolean = { false },
) = Column(modifier) {
    fields.forEachIndexed { index, field ->
        val joinsAbove = index > 0 && !isSplitAfter(index - 1)
        val joinsBelow = index < fields.lastIndex && !isSplitAfter(index)
        if (index > 0) Spacer(Modifier.height(if (joinsAbove) ListItemDefaults.SegmentedGap else SplitGap))
        field(stackedShape(joinsAbove, joinsBelow))
    }
}

/** A field's own shape, with the small corners of a segmented list's rows on the sides where it joins another. */
@Composable
private fun stackedShape(joinsAbove: Boolean, joinsBelow: Boolean): Shape {
    val outer = TextFieldDefaults.roundedShape as CornerBasedShape
    val inner = groupShapes().shape as CornerBasedShape
    val top = if (joinsAbove) inner else outer
    val bottom = if (joinsBelow) inner else outer
    return outer.copy(top.topStart, top.topEnd, bottom.bottomEnd, bottom.bottomStart)
}

/** The same for two beside each other. */
@Composable
internal fun joinedShape(joinsStart: Boolean, joinsEnd: Boolean): Shape {
    val outer = TextFieldDefaults.roundedShape as CornerBasedShape
    val inner = groupShapes().shape as CornerBasedShape
    val start = if (joinsStart) inner else outer
    val end = if (joinsEnd) inner else outer
    return outer.copy(start.topStart, end.topEnd, end.bottomEnd, start.bottomStart)
}

/** Whether a form is in a dialog, whose color is the one that fields have elsewhere. */
internal val LocalIsInDialog = compositionLocalOf { false }

/**
 * Material's fill, surfaceContainer, is hard to see on a dark page and can't be told from a sheet, so it's that of a
 * [PillField]. A dialog has that color itself, on dark, or that of a field in use, on light.
 */
@Composable
internal fun formFieldColors(): TextFieldColors {
    val colors = TextFieldDefaults.tonalColors()
    val isInDialog = LocalIsInDialog.current
    val fill = if (isInDialog) MaterialTheme.colorScheme.surfaceContainerHighest else pillFieldColor(isActive = false)
    val focused = if (isInDialog) fill else pillFieldColor(isActive = true)
    return colors.copy(
        focusedContainerColor = focused,
        unfocusedContainerColor = fill,
        errorContainerColor = focused,
        disabledContainerColor = fill.copy(alpha = colors.disabledContainerColor.alpha),
    )
}

/** For text that wraps in its field, but has no line breaks: a typed one is dropped, and pasted ones become spaces. */
val OneParagraph = InputTransformation {
    val breaks = asCharSequence().indices.filter { charAt(it) == '\n' }
    if (breaks.isEmpty()) return@InputTransformation
    if (changes.changeCount == 1 && changes.getRange(0).length == 1) return@InputTransformation revertAllChanges()
    for (at in breaks) replace(at, at + 1, " ")
}

/** Takes no more than [most] Unicode code points, which is how the server counts. */
@Composable
fun rememberLengthLimit(most: Int) = remember(most) {
    InputTransformation { if (Character.codePointCount(asCharSequence(), 0, length) > most) revertAllChanges() }
}
