package dev.ondt.zulix.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.FieldTopBar
import dev.ondt.zulix.ui.components.PillField

/** Finding something in a list by its name. A view model holds it, so the text outlives the screen's leaving. */
@Stable
class Finding {
    /** Its text isn't kept on the phone, as in the web app. */
    val field = TextFieldState()

    /** Whether the field has the focus. */
    var isFieldFocused by mutableStateOf(false)

    /** From the tap into the field until it's left: the top bar and the list are then about finding by name. */
    val isFinding by derivedStateOf { isFieldFocused || field.text.isNotEmpty() }
}

/**
 * The top bar of a list you find things in: a field with [hint], which filters the list under it as
 * you type, and in it View if there's an [onView]. A tap into it makes room for finding: its arrow, or
 * back, leaves that and clears the text. Return, or closing the keyboard, only leaves the field: the text goes on filtering.
 */
@Composable
internal fun FindTopBar(finding: Finding, hint: String, onBack: (() -> Unit)?, onView: (() -> Unit)? = null) {
    val focusManager = LocalFocusManager.current
    val isFinding = finding.isFinding
    val leave = {
        finding.field.clearText()
        focusManager.clearFocus()
    }
    BackHandler(isFinding, leave)
    OnKeyboardClosed({ finding.isFieldFocused }, focusManager::clearFocus)
    DisposableEffect(finding) { onDispose { finding.isFieldFocused = false } }
    val hasBack = onBack != null && !isFinding
    FieldTopBar(
        start = { if (hasBack) AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.back), onBack) },
        hasStart = hasBack,
    ) {
        PillField(
            finding.field,
            hint,
            stringResource(R.string.recent_clear_filter),
            isFinding,
            Modifier.weight(1f).onFocusChanged { finding.isFieldFocused = it.isFocused },
            onKeyboardAction = { focusManager.clearFocus() },
            end = onView?.let { open ->
                {
                    AppIconButton(
                        R.drawable.ic_symbol_tune,
                        stringResource(R.string.recent_view),
                        {
                            focusManager.clearFocus()
                            open()
                        },
                    )
                }
            },
        ) {
            if (isFinding) {
                AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.filter_leave), leave)
            } else {
                AppIcon(R.drawable.ic_symbol_filter_alt)
            }
        }
    }
}
