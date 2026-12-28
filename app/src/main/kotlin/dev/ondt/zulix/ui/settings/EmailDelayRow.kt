package dev.ondt.zulix.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.AccountSettings
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.LocalIsInDialog
import dev.ondt.zulix.ui.components.NoSidePadding
import dev.ondt.zulix.ui.components.PlainChoice

/** In seconds, as the web app offers them. */
private val DELAYS = mapOf(
    120 to R.string.delay_2_minutes,
    300 to R.string.delay_5_minutes,
    600 to R.string.delay_10_minutes,
    1800 to R.string.delay_30_minutes,
    3600 to R.string.delay_1_hour,
    21_600 to R.string.delay_6_hours,
    86_400 to R.string.delay_1_day,
    604_800 to R.string.delay_1_week,
)

/** Stands for a time of your own. No delay has it, as the server takes none of 0. */
private const val CUSTOM = 0

/** The longest the server takes, a week. */
private const val MOST_MINUTES = 7 * 24 * 60

/** How long the server waits before it sends an email: one of the usual times, or any number of minutes. */
@Composable
internal fun AccountEditor.EmailDelay() {
    val setting = AccountSettings.EMAIL_DELAY
    val delay = settings[setting] ?: return
    var isChoosing by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.notify_email_delay)
    val minutes = delay / 60
    GroupRow(
        title,
        summary = DELAYS[delay]?.let { stringResource(it) } ?: pluralStringResource(R.plurals.delay_minutes, minutes, minutes),
        onClick = { isChoosing = true },
    )
    if (isChoosing) EmailDelayDialog(title, delay, { set(setting, it) }) { isChoosing = false }
}

@Composable
private fun EmailDelayDialog(title: String, delay: Int, onSave: (Int) -> Unit, onDismiss: () -> Unit) {
    var chosen by rememberSaveable { mutableIntStateOf(if (delay in DELAYS) delay else CUSTOM) }
    // In place of the list, as both don't fit above the keyboard.
    var isTyping by rememberSaveable { mutableStateOf(false) }
    val field = rememberTextFieldState((delay / 60).toString())
    val typed = field.text.toString().toIntOrNull()?.takeIf { it in 1..MOST_MINUTES }
    val wanted = if (chosen == CUSTOM) typed?.times(60) else chosen
    val isWrong = typed == null && field.text.isNotEmpty()
    fun save() {
        if (wanted == null) return
        onSave(wanted)
        onDismiss()
    }
    ChoiceDialog(title, isChanged = wanted != null && wanted != delay, { wanted?.let(onSave) }, onDismiss) {
        if (isTyping) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocus() }
            CompositionLocalProvider(LocalIsInDialog provides true) {
                FormField(
                    field,
                    stringResource(R.string.delay_custom_minutes),
                    Modifier.fillMaxWidth().focusRequester(focus),
                    supportingText = { Text(stringResource(R.string.delay_custom_range)) },
                    isError = isWrong,
                    inputTransformation = MinutesOnly,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    onKeyboardAction = { save() },
                )
            }
        } else {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                for ((seconds, name) in DELAYS) {
                    PlainChoice(stringResource(name), chosen == seconds, { chosen = seconds }, contentPadding = NoSidePadding)
                }
                val type = {
                    chosen = CUSTOM
                    isTyping = true
                }
                PlainChoice(stringResource(R.string.delay_custom), chosen == CUSTOM, type, contentPadding = NoSidePadding)
            }
        }
    }
}

private val MinutesOnly = InputTransformation {
    if (length > MOST_MINUTES.toString().length || asCharSequence().any { it !in '0'..'9' }) revertAllChanges()
}
