package dev.ondt.zulix.ui.channel

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.ColorScheme
import dev.ondt.zulix.data.LocalDebugOptions
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ConfirmDialog
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.channelSymbol
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberStepBack
import dev.ondt.zulix.ui.theme.Lab
import dev.ondt.zulix.ui.theme.Oklch
import dev.ondt.zulix.ui.theme.ZulixTheme

/**
 * How any other color is picked.
 *
 * TODO: Only one of these will stay. Then this enum and its row on the debug page (DebugVariants.kt) go, with the pickers in
 *  ColorPickers.kt for the others and what only they need.
 */
enum class ChannelColorPicker {
    /** Hue and lightness in a field, saturation on a slider. */
    FIELD,

    /** A slider for each of the three. */
    SLIDERS,

    /** What sRGB has of one hue, and a slider for that. */
    ONE_HUE,

    /** What sRGB has of one lightness, and a slider for that. */
    ONE_LIGHTNESS,
}

/**
 * Any color for a channel. Unlike the swatches, it counts only once it's saved, as every step of a drag would be another request.
 * [color] is kept by the step before, so that it's still there after going back. [subscribed] are the channels it should differ from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CustomColorSheet(
    channel: Channel,
    subscribed: Collection<Channel>,
    color: PickedColor,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val title = stringResource(R.string.channel_custom_color)
    var typesHex by rememberSaveable { mutableStateOf(false) }
    AppBottomSheet(onDismiss, rememberFullSheetState(), title) {
        val back = rememberStepBack()
        // The button is higher than the title's line, and the sheet would cut its outline off.
        SheetTitle(AnnotatedString(title), Modifier.padding(top = 4.dp), end = { HexButton(color) { typesHex = true } })
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                .padding(start = SheetMargin, top = 4.dp, end = SheetMargin, bottom = if (isTextLarge) 16.dp else 12.dp),
        ) {
            Previews(channel, color)
            Box(Modifier.padding(top = 16.dp)) {
                when (LocalDebugOptions.current.channelColorPicker) {
                    ChannelColorPicker.FIELD -> FieldPicker(color)

                    ChannelColorPicker.SLIDERS -> SlidersPicker(color)

                    ChannelColorPicker.ONE_HUE -> SlicePicker(color)

                    ChannelColorPicker.ONE_LIGHTNESS -> PlanePicker(
                        color,
                        remember(subscribed, channel.id) { subscribed.othersThan(channel) },
                    )
                }
            }
            // 24 dp below the track: the slider's handle reaches 6 dp further, and the button's touch area is 4 dp higher than it.
            val save = {
                onSave("#${color.hex.lowercase()}")
                back()
            }
            MainButton(stringResource(R.string.save), save, Modifier.padding(top = if (isTextLarge) 18.dp else 14.dp).fillMaxWidth())
        }
        if (typesHex) {
            HexDialog(color.hex, { typesHex = false }) {
                color.set(it)
                typesHex = false
            }
        }
    }
}

/** Large text makes the button higher than its touch area, and leaves little room beside each other. */
private val isTextLarge @Composable get() = LocalDensity.current.fontScale > 1.3f

/** Another channel you're subscribed to, with the place of its color in OKLab. */
internal class OtherChannel(val channel: Channel, val lab: Lab)

private fun Collection<Channel>.othersThan(channel: Channel): List<OtherChannel> =
    filter { it.id != channel.id && !it.isArchived }.sortedBy { it.name.lowercase() }.mapNotNull { other ->
        hexColor(other.color)?.let { OtherChannel(other, Oklch.lab(it)) }
    }

/** The channel as in a list, by the rules that each theme has for the colors of channels. */
@Composable
private fun Previews(channel: Channel, color: PickedColor) {
    val dark = stringResource(R.string.color_preview_dark)
    val light = stringResource(R.string.color_preview_light)
    // Side by side, large text would leave little of the name.
    if (isTextLarge) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Preview(channel, color, ColorScheme.DARK, dark, Modifier.fillMaxWidth())
            Preview(channel, color, ColorScheme.LIGHT, light, Modifier.fillMaxWidth())
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Preview(channel, color, ColorScheme.DARK, dark, Modifier.weight(1f))
            Preview(channel, color, ColorScheme.LIGHT, light, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Preview(channel: Channel, color: PickedColor, scheme: ColorScheme, title: String, modifier: Modifier) = ZulixTheme(scheme) {
    val shape = MaterialTheme.shapes.large
    val icon = ZulixTheme.colors.channelIconNow(color.color)
    Column(
        // The sheet may have the same color.
        modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape).clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer).semantics(mergeDescendants = true) {}
            .padding(horizontal = 16.dp, vertical = 12.dp),
        Arrangement.spacedBy(4.dp),
    ) {
        Text(title, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            AppIcon(
                channelSymbol(channel.isPrivate, channel.isWebPublic, channel.isArchived),
                size = 20.dp,
                tint = icon,
            )
            Text(
                channel.name,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        val notice = if (scheme == ColorScheme.DARK) R.string.color_lightened else R.string.color_darkened
        AdjustedNotice(stringResource(notice), color.lab.differenceTo(Oklch.lab(icon)) >= VISIBLE_DIFFERENCE)
    }
}

/** Always has its room, so that nothing moves in a drag. TalkBack reads it as part of the preview, but doesn't announce it. */
@Composable
private fun AdjustedNotice(text: String, isShown: Boolean) {
    val alpha by animateFloatAsState(if (isShown) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec())
    Text(
        text,
        Modifier.graphicsLayer { this.alpha = alpha }.then(if (isShown) Modifier else Modifier.clearAndSetSemantics {}),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
    )
}

/**
 * In OKLab. Two areas beside each other look different from about 0.02 on. An icon has thin lines and the color it's compared with is
 * further away, so it takes twice that.
 */
private const val VISIBLE_DIFFERENCE = 0.04f

/** Shows the hex code, and leads to where it's typed. */
@Composable
private fun HexButton(color: PickedColor, onClick: () -> Unit) {
    val height = ButtonDefaults.ExtraSmallContainerHeight
    val label = stringResource(R.string.color_hex)
    OutlinedButton(
        onClick,
        ButtonDefaults.shapesFor(height),
        Modifier.heightIn(min = height).semantics {
            contentDescription = label
            stateDescription = "#${color.hex}"
        },
        contentPadding = ButtonDefaults.contentPaddingFor(height),
    ) {
        // Digits of one width, or the button would change its own in a drag.
        AppIcon(R.drawable.ic_symbol_edit, Modifier.padding(end = 6.dp), size = 16.dp)
        Text("#${color.hex}", style = ButtonDefaults.textStyleFor(height).copy(fontFeatureSettings = "tnum"))
    }
}

@Composable
private fun HexDialog(first: String, onDismiss: () -> Unit, onDone: (Color) -> Unit) {
    val field = rememberTextFieldState(first)
    var wasWrong by rememberSaveable { mutableStateOf(false) }
    val isWrong = wasWrong && hexColor(field.text.toString()) == null
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val done = { hexColor(field.text.toString())?.let(onDone) ?: run { wasWrong = true } }
    val wrong = stringResource(R.string.color_hex_wrong)
    val label = stringResource(R.string.color_hex)
    ConfirmDialog(label, stringResource(R.string.remind_ok), done, onDismiss) {
        FormField(
            field,
            null,
            Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = label },
            prefix = { Text("#") },
            supportingText = if (isWrong) ({ Text(wrong) }) else null,
            isError = isWrong,
            inputTransformation = HexOnly,
            keyboardOptions = KeyboardOptions(
                KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Done,
            ),
            onKeyboardAction = { done() },
        )
    }
}

/** The luminance from which black has more contrast on a color than white. */
internal const val MID_LUMINANCE = 0.179f

/** With or without the #. Null for what isn't six digits. */
internal fun hexColor(hex: String): Color? =
    hex.removePrefix("#").takeIf { it.length == 6 }?.toIntOrNull(16)?.let { Color(0xFF000000 or it.toLong()) }

/** Also takes one that's pasted with its #. */
private val HexOnly = InputTransformation {
    val typed = asCharSequence().toString()
    val digits = typed.filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }.uppercase()
    when {
        digits.length > 6 -> revertAllChanges()
        digits != typed -> replace(0, length, digits)
    }
}
