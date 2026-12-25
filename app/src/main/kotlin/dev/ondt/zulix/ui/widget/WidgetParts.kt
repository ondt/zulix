package dev.ondt.zulix.ui.widget

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.hintText
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.content.InterelementSpace
import dev.ondt.zulix.ui.content.leavesLongPress
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.messageTextStyle

/**
 * The web app's widget colors (app_variables.css "Poll Widget" and "TODO Widget", widgets.css),
 * at the reference commit.
 */
@Immutable
internal class WidgetColors(
    /** --color-poll-vote: the count, and the add buttons' text. */
    val vote: Color,
    /** --color-border-poll-vote. */
    val voteBorder: Color,
    /**
     * The count box of the option you voted for. Deliberately not desktop's:
     * this teal tint marks your vote clearly in both themes, where desktop's
     * .current-user-vote grey is faint on light and nearly invisible on dark. Keep it when
     * bringing widgets in line with desktop.
     */
    val yourVote: Color,
    /** --color-background-widget-button. */
    val button: Color,
    /** --color-poll-names. */
    val names: Color,
    /** --color-border-todo-checkbox. */
    val checkboxBorder: Color,
    /** --color-background-todo-checkbox-checked. */
    val checkboxChecked: Color,
    /** button.add-task and button.poll-option: the same green in both themes. */
    val add: Color,
    val addBorder: Color,
    /** Their :disabled look. */
    val addDisabled: Color,
    val addDisabledBackground: Color,
    /** --color-message-action-visible: the pencil. */
    val action: Color,
    /** The fields: 1px hsl(0 0% 80%), blue once focused, on --color-background-widget-input. */
    val fieldBorder: Color,
    val fieldFocus: Color,
    val field: Color,
    /** --color-border-zulip-button: around cancel and save. */
    val squareBorder: Color,
)

private val Light = WidgetColors(
    vote = Color.hsl(156f, 0.41f, 0.40f),
    voteBorder = Color.hsl(156f, 0.28f, 0.70f),
    yourVote = Color.hsl(156f, 0.10f, 0.90f, 0.9f),
    button = Color.White,
    names = Color.hsl(0f, 0f, 0.45f),
    checkboxBorder = Color.hsl(156f, 0.28f, 0.70f),
    checkboxChecked = Color.hsl(156f, 0.41f, 0.40f),
    add = Color.hsl(156f, 0.41f, 0.40f),
    addBorder = Color.hsl(156f, 0.28f, 0.70f),
    addDisabled = Color.hsl(0f, 0.03f, 0.52f),
    addDisabledBackground = Color.hsl(0f, 0f, 0.93f),
    action = Color.hsl(216f, 0.43f, 0.20f, 0.5f),
    fieldBorder = Color.hsl(0f, 0f, 0.80f),
    fieldFocus = Color.hsl(206f, 0.80f, 0.62f, 0.8f),
    field = Color.White,
    squareBorder = Color.hsl(0f, 0f, 0.80f),
)

private val Dark = WidgetColors(
    vote = Color.hsl(185f, 0.35f, 0.65f),
    voteBorder = Color.hsl(185f, 0.35f, 0.35f),
    // The web app keeps its light grey here, which on the dark theme turns the count almost
    // unreadable. Its dark theme's own pressed color, --color-background-poll-vote-focus,
    // says the same thing and keeps the count legible.
    yourVote = Color.hsl(185f, 0.40f, 0.35f, 0.55f),
    button = Color.Black.copy(alpha = 0.2f),
    names = Color.hsl(236f, 0.15f, 0.70f),
    // color-mix(in oklch, hsl(185deg 40% 45%) 70%, transparent)
    checkboxBorder = Color.hsl(185f, 0.40f, 0.45f, 0.7f),
    checkboxChecked = Color.hsl(185f, 0.40f, 0.45f),
    add = Color.hsl(156f, 0.41f, 0.40f),
    addBorder = Color.hsl(156f, 0.28f, 0.70f),
    addDisabled = Color.hsl(0f, 0.03f, 0.52f),
    addDisabledBackground = Color.Black.copy(alpha = 0.2f),
    action = Color.hsl(217f, 0.41f, 0.90f, 0.5f),
    fieldBorder = Color.hsl(0f, 0f, 0.80f),
    fieldFocus = Color.hsl(206f, 0.80f, 0.62f, 0.8f),
    field = Color.hsl(225f, 0.06f, 0.10f),
    squareBorder = Color.Black.copy(alpha = 0.6f),
)

internal val widgetColors: WidgetColors @Composable get() = if (ZulixTheme.colors.isDark) Dark else Light

/**
 * The room above and below the text in the fields and the buttons beside them. The web app's
 * widget inputs and add buttons (widgets.css) are a line of text (line-height normal, 1.326em
 * in Source Sans 3, the web app's font) with 4px of padding and a 1px border above and below: 28.6px at its 14px
 * base, so 32.4dp at Zulix's 16sp. Zulix's line is 22.5sp, so 5dp here gives the same height,
 * and the box grows with the phone's font size instead of cutting the text off.
 */
private val BarPadding = 5.dp

/**
 * How tall the fields and the buttons beside them are drawn: all the same, so a bar's parts
 * line up, as the web app stretches its buttons to its inputs. Taps still find them across
 * 48dp, which Compose gives a smaller target without making the row taller.
 */
@Composable
internal fun barHeight(): Dp = with(LocalDensity.current) { LocalTextStyle.current.lineHeight.toDp() } + BarPadding * 2

/** Room between a widget's parts: the web app's 5px gaps, at 16/14 of its old 14px base. */
internal val WidgetGap = 6.dp

/**
 * How far in a poll's options and a list's tasks start, as the lists of messages do there:
 * 0.7em (rendered_markdown.css li).
 */
internal val WidgetRowInset = 11.dp

/** Above and below each option and task, half the gap between two. */
internal val WidgetRowPadding = WidgetGap / 2

/** The web app has s below the question or title; what follows it here has [WidgetRowPadding] of its own. */
private val HeaderBottom = InterelementSpace - WidgetRowPadding

/** The question or title: 1.1em, semibold (widgets.css .poll-question-header). */
@Composable
internal fun headerStyle(): TextStyle {
    val base = LocalTextStyle.current
    return base.copy(
        fontSize = base.fontSize * 1.1f,
        lineHeight = base.lineHeight * 1.1f,
        fontWeight = FontWeight.SemiBold,
        color = ZulixTheme.colors.textStrong,
    )
}

/**
 * A question or title with a pencil next to it for its author, as the web app's header area,
 * or, while editing, a field with cancel and save.
 */
@Composable
internal fun WidgetHeader(
    text: String,
    canEdit: Boolean,
    isEditing: Boolean,
    editLabel: String,
    placeholder: String,
    draft: TextFieldValue,
    onDraft: (TextFieldValue) -> Unit,
    onEdit: () -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    focus: FocusRequester,
) {
    if (isEditing) {
        // The square buttons stretch to the field's height (align-self: stretch).
        Row(Modifier.padding(bottom = HeaderBottom).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(WidgetGap)) {
            WidgetField(draft, onDraft, placeholder, Modifier.weight(1f).focusRequester(focus), ImeAction.Done, onSave)
            SquareButton(R.drawable.ic_close, stringResource(R.string.widget_cancel_edit), onCancel)
            // The web app shows save only once there's something to save.
            if (draft.text.isNotBlank()) SquareButton(R.drawable.ic_check, stringResource(R.string.widget_save), onSave)
        }
    } else if (text.isNotEmpty() || canEdit) {
        Row(Modifier.padding(bottom = HeaderBottom), verticalAlignment = Alignment.Top) {
            // Next to the pencil when it's one line; a longer one keeps the pencil by its first line, as in the web app.
            Text(
                text,
                Modifier.weight(1f, fill = false)
                    .heightIn(min = if (canEdit) 32.dp else 0.dp)
                    .wrapContentHeight(Alignment.CenterVertically),
                style = headerStyle(),
            )
            if (canEdit) {
                IconButton(onEdit, Modifier.size(32.dp).leavesLongPress()) {
                    AppIcon(R.drawable.ic_pencil, size = 16.dp, tint = widgetColors.action, contentDescription = editLabel)
                }
            }
        }
    }
}

/** The cancel and save buttons next to a field being edited (widgets.css .poll-question-check). */
@Composable
private fun SquareButton(@DrawableRes icon: Int, label: String, onClick: () -> Unit) =
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        // 30.5px wide at 14px, so 35dp, and as tall as the field (flex: 0 0 30.5px; align-self: stretch).
        OutlinedIconButton(
            onClick,
            Modifier.width(35.dp).heightIn(min = barHeight()).fillMaxHeight().leavesLongPress(),
            shape = RoundedCornerShape(4.dp),
            border = BorderStroke(1.dp, widgetColors.squareBorder),
            colors = IconButtonDefaults.outlinedIconButtonColors(widgetColors.button),
        ) {
            AppIcon(icon, size = 16.dp, tint = MaterialTheme.colorScheme.onSurface, contentDescription = label)
        }
    }

/**
 * A one-line field, smaller than Material's usual 56dp ones, as the web app's widget inputs are,
 * with Material's outline and focus.
 */
@Composable
internal fun WidgetField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    imeAction: ImeAction = ImeAction.Done,
    onAction: () -> Unit = {},
) {
    val interaction = remember { MutableInteractionSource() }
    val widget = widgetColors
    val colors = OutlinedTextFieldDefaults.colors(
        unfocusedBorderColor = widget.fieldBorder,
        focusedBorderColor = widget.fieldFocus,
        unfocusedContainerColor = widget.field,
        focusedContainerColor = widget.field,
        cursorColor = MaterialTheme.colorScheme.onSurface,
    )
    val style = LocalTextStyle.current.copy(color = MaterialTheme.colorScheme.onSurface)
    val longPress = LocalWidgetLongPress.current
    val currentLongPress by rememberUpdatedState(longPress)
    val requester = remember { FocusRequester() }
    var isFocused by remember { mutableStateOf(false) }
    // A height set from outside (a bar stretching it to its line) reaches the field itself.
    Box(modifier, propagateMinConstraints = true) {
        BasicTextField(
            value, onValueChange,
            Modifier
                .fillMaxWidth()
                .heightIn(min = barHeight())
                .focusRequester(requester)
                .onFocusChanged { isFocused = it.isFocused }
                .semantics { hintText = placeholder },
            textStyle = style,
            singleLine = true,
            cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = imeAction),
            keyboardActions = KeyboardActions { onAction() },
            interactionSource = interaction,
        ) { inner ->
            OutlinedTextFieldDefaults.DecorationBox(
                value = value.text, innerTextField = inner, enabled = true, singleLine = true,
                visualTransformation = VisualTransformation.None, interactionSource = interaction,
                placeholder = { Text(placeholder, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                colors = colors,
                // 6px at the sides, as --input-horizontal-padding.
                contentPadding = PaddingValues(horizontal = 7.dp, vertical = BarPadding),
                container = {
                    OutlinedTextFieldDefaults.Container(true, false, interaction, colors = colors, shape = RoundedCornerShape(4.dp))
                },
            )
        }
        // Until you're typing in it, a long press is the message's, like anywhere else on it; a tap
        // starts typing. Once you are, the field's own long press (selecting, pasting) is back.
        // It takes only touches: anything with semantics here, even empty ones, would hide the
        // field under it from TalkBack.
        if (!isFocused && longPress != null) {
            Box(
                Modifier.matchParentSize().pointerInput(requester) {
                    detectTapGestures(onLongPress = { currentLongPress?.invoke() }) { requester.requestFocus() }
                },
            )
        }
    }
}

/**
 * A tap target inside a widget, whose long press opens the message's menu as it does elsewhere
 * on the message.
 */
@Composable
internal fun Modifier.widgetClickable(label: String?, role: Role, onClick: () -> Unit): Modifier =
    clip(MaterialTheme.shapes.small).combinedClickable(
        onClickLabel = label,
        role = role,
        onLongClick = LocalWidgetLongPress.current,
        onClick = onClick,
    )

/** "Add option" and "Add task": the web app's green outlined buttons. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddButton(text: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = widgetColors
    // As tall as a field; the bar stretches it to the field beside it. Material's own minimum
    // height, which would stretch the field instead, and its 48dp layout don't apply.
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        OutlinedButton(
            onClick,
            modifier.height(barHeight()).leavesLongPress(),
            enabled = enabled,
            shape = RoundedCornerShape(4.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = colors.button,
                contentColor = colors.add,
                disabledContainerColor = colors.addDisabledBackground,
                disabledContentColor = colors.addDisabled,
            ),
            border = BorderStroke(1.dp, if (enabled) colors.addBorder else colors.addDisabled.copy(alpha = 0.5f)),
            // 14px at the sides (widgets.css button.poll-option), in the message's text, as there.
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = BarPadding),
        ) {
            Text(text, style = messageTextStyle)
        }
    }
}

/** A short note under a bar, where the web app has a tooltip on its disabled add button. */
@Composable
internal fun Hint(text: String) = Text(
    text,
    style = LocalTextStyle.current.copy(fontSize = LocalTextStyle.current.fontSize * 0.857f),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)
