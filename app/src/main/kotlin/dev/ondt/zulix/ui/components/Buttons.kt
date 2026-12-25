package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.ui.WhileAwake
import dev.ondt.zulix.ui.home.loadingSemantics

// Material's buttons in their newest variant, with corners that tighten while they're pressed.

/**
 * The main button of a screen or sheet. Material fills it with primary, which is a text color here, light on the
 * dark theme, so it has the floating button's violet instead.
 * While [isBusy] with what it asked the server, it shows that and can't be pressed again.
 */
@Composable
fun MainButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, isBusy: Boolean = false) = Button(
    onClick,
    ButtonDefaults.shapes(),
    modifier,
    enabled && !isBusy,
    ButtonDefaults.buttonColors(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer),
) { BusyLabel(text, isBusy, LocalContentColor.current) }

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

/** What any other kind of button that sends a request has on it. The button has to be disabled while [isBusy]. */
@Composable
fun BusyLabel(text: String, isBusy: Boolean, color: Color = MaterialTheme.colorScheme.primary) =
    if (isBusy) SmallSpinner(Modifier.loadingSemantics(), color) else Text(text)

/** A spinner in a line of text or in a button. */
@Composable
fun SmallSpinner(modifier: Modifier = Modifier, color: Color = ProgressIndicatorDefaults.circularColor) =
    WhileAwake { CircularProgressIndicator(modifier.size(20.dp), color, strokeWidth = 2.dp) }
