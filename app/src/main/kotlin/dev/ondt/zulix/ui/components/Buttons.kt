package dev.ondt.zulix.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.ui.WhileAwake
import dev.ondt.zulix.ui.home.loadingSemantics

// Material's buttons in their newest variant, with corners that tighten while they're pressed.

/**
 * The main button of a screen or sheet, in Material's primary. The violet of the floating button (primaryContainer) has less than
 * the 3:1 against a sheet or a field that Material asks of a filled button.
 * While [isBusy] with what it asked the server, it shows that and can't be pressed again. One that [isLarge] is Material's medium size.
 */
@Composable
fun MainButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isBusy: Boolean = false,
    @DrawableRes icon: Int? = null,
    isLarge: Boolean = false,
) {
    val height = if (isLarge) ButtonDefaults.MediumContainerHeight else ButtonDefaults.MinHeight
    Button(
        onClick,
        if (isLarge) ButtonDefaults.shapesFor(height) else ButtonDefaults.shapes(),
        modifier.heightIn(min = height),
        enabled && !isBusy,
        contentPadding = if (isLarge) ButtonDefaults.contentPaddingFor(height, icon != null) else ButtonDefaults.ContentPadding,
    ) {
        if (icon != null) {
            AppIcon(icon, size = if (isLarge) ButtonDefaults.iconSizeFor(height) else ButtonDefaults.IconSize)
            Spacer(Modifier.width(if (isLarge) ButtonDefaults.iconSpacingFor(height) else ButtonDefaults.IconSpacing))
        }
        ProvideTextStyle(if (isLarge) ButtonDefaults.textStyleFor(height) else LocalTextStyle.current) {
            BusyLabel(text, isBusy, LocalContentColor.current)
        }
    }
}

/** The main action of a form, at the end of its [PageTopBar], where the keyboard never covers it. */
@Composable
fun FormAction(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    isBusy: Boolean = false,
    /** How far the groups and fields below it are from the edge on a narrow screen. The button ends there too. */
    margin: Dp = GroupMargin,
) = MainButton(text, onClick, Modifier.padding(start = 8.dp, end = margin - TopBarEnd), enabled, isBusy)

/** What Material's top bar leaves free after its last action. */
private val TopBarEnd = 4.dp

/** A text button. [color] is the error color for what deletes something. */
@Composable
fun TextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = MaterialTheme.colorScheme.primary,
) = TextButton(onClick, ButtonDefaults.shapes(), modifier, enabled, ButtonDefaults.textButtonColors(contentColor = color)) { Text(text) }

/** How far a [TextAction]'s label is from its edge, to move it by where the label should be in line with other text. */
val TextActionInset: Dp
    @Composable get() = ButtonDefaults.contentPaddingFor(ButtonDefaults.MinHeight).calculateStartPadding(LocalLayoutDirection.current)

/** A text button that sends a request. While [isBusy], it shows that and can't be pressed again. */
@Composable
fun RequestButton(
    text: String,
    isBusy: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = MaterialTheme.colorScheme.primary,
) = TextButton(
    onClick,
    ButtonDefaults.shapes(),
    modifier,
    enabled && !isBusy,
    ButtonDefaults.textButtonColors(contentColor = color),
) { BusyLabel(text, isBusy, color) }

/** What any other kind of button that sends a request has on it. The button has to be disabled while [isBusy], and keeps its width. */
@Composable
fun BusyLabel(text: String, isBusy: Boolean, color: Color = MaterialTheme.colorScheme.primary) = Box(contentAlignment = Alignment.Center) {
    Text(text, if (isBusy) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier)
    if (isBusy) SmallSpinner(Modifier.loadingSemantics(), color)
}

/** A spinner in a line of text or in a button. */
@Composable
fun SmallSpinner(modifier: Modifier = Modifier, color: Color = ProgressIndicatorDefaults.circularColor) =
    WhileAwake { CircularProgressIndicator(modifier.size(20.dp), color, strokeWidth = 2.dp) }
