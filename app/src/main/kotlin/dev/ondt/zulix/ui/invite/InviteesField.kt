package dev.ondt.zulix.ui.invite

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TextFieldLabelPosition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Invitee
import dev.ondt.zulix.core.model.InviteeText
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.BackspaceInterceptor
import dev.ondt.zulix.ui.components.FieldPillCross
import dev.ondt.zulix.ui.components.FieldPillFill
import dev.ondt.zulix.ui.components.FieldPillGap
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.fieldPillHeight
import dev.ondt.zulix.ui.components.formFieldColors

/** Material's text field with the finished addresses as pills, and what's still typed after them. [problems] are the lines below it, then the [note]. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun InviteesField(
    form: InviteForm,
    problems: List<String>,
    note: String?,
    isEnabled: Boolean,
    focus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val colors = formFieldColors()
    val lineLimits = TextFieldLineLimits.SingleLine
    val pasted = remember(form) { PastedList() }
    LaunchedEffect(form) {
        snapshotFlow { form.typed.text.toString() }.collect { text ->
            val isPasted = pasted.isList
            pasted.isList = false
            if (text.isNotEmpty()) form.marked = null
            if (text.any(InviteeText::isSeparator)) {
                form.finish(isPasted)
            } else if (text.endsWith(' ')) {
                form.finish(isDone = false)
            }
        }
    }
    val material = TextFieldDefaults.decorator(
        form.typed,
        isEnabled,
        lineLimits,
        outputTransformation = null,
        interactions,
        labelPosition = TextFieldLabelPosition.Inside(isAlwaysMinimized = form.invitees.isNotEmpty()),
        label = { Text(stringResource(R.string.invite_emails)) },
        supportingText = if (problems.isEmpty() && note == null) {
            null
        } else {
            {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (problem in problems) RequestError(problem)
                    if (note != null) Text(note, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        isError = problems.isNotEmpty(),
        colors = colors,
        container = {
            TextFieldDefaults.Container(
                isEnabled,
                isError = problems.isNotEmpty(),
                interactions,
                colors = colors,
                shape = TextFieldDefaults.roundedShape,
            )
        },
    )
    InterceptPlatformTextInput(remember(form) { BackspaceInterceptor(form::onBackspace) }) {
        BasicTextField(
            form.typed,
            modifier.focusRequester(focus)
                .onFocusChanged {
                    if (it.isFocused) return@onFocusChanged
                    form.finish(isDone = true)
                    form.marked = null
                }
                .onPreviewKeyEvent { it.key == Key.Backspace && it.type == KeyEventType.KeyDown && form.onBackspace() },
            isEnabled,
            inputTransformation = pasted,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
            onKeyboardAction = { closeKeyboard -> if (form.typed.text.isBlank()) closeKeyboard() else form.finish(isDone = true) },
            lineLimits = lineLimits,
            // The mark stands for the cursor.
            cursorBrush = SolidColor(if (form.marked == null) MaterialTheme.colorScheme.primary else Color.Transparent),
            interactionSource = interactions,
            decorator = { text ->
                material.Decoration { PillsAndText(form, isEnabled, { focus.requestFocus() }, text) }
            },
        )
    }
}

/** Notes when a list comes in one piece, whose last address is then finished too. Typed characters come one by one, however fast. */
@OptIn(ExperimentalFoundationApi::class)
private class PastedList : InputTransformation {
    var isList = false

    override fun TextFieldBuffer.transformInput() {
        for (index in 0 until changes.changeCount) {
            val added = changes.getRange(index)
            if (added.length > 1 && asCharSequence().substring(added.min, added.max).any(InviteeText::isSeparator)) isList = true
        }
    }
}

/**
 * In as many lines as it takes. The text goes on after the last pill, or on a line of its own if there's too little room for it.
 * It's here with no pills too: a text field that's composed anew at another place while it has the focus shows no cursor.
 */
@Composable
private fun PillsAndText(form: InviteForm, isEnabled: Boolean, onFocus: () -> Unit, text: @Composable () -> Unit) {
    val line = fieldPillHeight + FieldPillGap
    val style = MaterialTheme.typography.bodyLarge
    val measurer = rememberTextMeasurer()
    val typed = measurer.measure(form.typed.text.toString(), style, softWrap = false, maxLines = 1).size.width
    val room = with(LocalDensity.current) { maxOf(typed + 12.dp.roundToPx(), 64.dp.roundToPx()) }
    Layout(
        {
            form.invitees.forEachIndexed { index, invitee ->
                Pill(
                    invitee,
                    form.reasonAgainst(invitee),
                    isMarked = index == form.marked,
                    isEnabled,
                    onMark = {
                        onFocus()
                        form.marked = index
                    },
                    onRemove = { form.remove(invitee) },
                    Modifier.height(line),
                )
            }
            Box(if (form.invitees.isEmpty()) Modifier else Modifier.height(line), Alignment.CenterStart) { text() }
        },
    ) { parts, constraints ->
        val width = constraints.maxWidth
        val height = line.roundToPx()
        var x = 0
        var y = 0
        val pills = parts.dropLast(1).map { part ->
            val pill = part.measure(constraints.copy(minWidth = 0, minHeight = 0))
            if (x > 0 && x + pill.width > width) {
                x = 0
                y += height
            }
            Triple(pill, x, y).also { x += pill.width }
        }
        if (x > 0 && x + room > width) {
            x = 0
            y += height
        }
        val field = parts.last().measure(constraints.copy(minWidth = width - x, maxWidth = width - x, minHeight = 0))
        layout(width, if (pills.isEmpty()) field.height else y + height) {
            for ((pill, left, top) in pills) pill.placeRelative(left, top)
            field.placeRelative(x, y)
        }
    }
}

@Composable
private fun Pill(
    invitee: Invitee,
    reason: String?,
    isMarked: Boolean,
    isEnabled: Boolean,
    onMark: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier,
) {
    val color = MaterialTheme.colorScheme.onPrimaryContainer
    val said = listOfNotNull(invitee.name.ifEmpty { null }, invitee.address, reason).joinToString(", ")
    Box(modifier) {
        FieldPillFill(isMarked)
        Row(
            Modifier.fillMaxHeight().clickable(remember { MutableInteractionSource() }, indication = null, isEnabled, onClick = onMark)
                .semantics {
                    contentDescription = said
                    selected = isMarked
                    // Backspace marks it while the focus stays in the text.
                    if (isMarked) liveRegion = LiveRegionMode.Polite
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Red is hard to see on the pill's fill.
            if (reason != null) AppIcon(R.drawable.ic_symbol_error, Modifier.padding(start = 8.dp), 18.dp, color)
            Text(
                if (invitee.name.isEmpty()) invitee.address else "${invitee.name} <${invitee.address}>",
                Modifier.weight(1f, fill = false).padding(start = if (reason == null) 8.dp else 4.dp).clearAndSetSemantics {},
                color = color,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
                style = MaterialTheme.typography.bodyLarge,
            )
            FieldPillCross(invitee.address, isEnabled, onRemove)
        }
    }
}
