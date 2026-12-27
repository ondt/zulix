package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.WhileShown

/**
 * Asks before something is done. [isDestructive]: it deletes something or logs you out, so its button is red.
 * [text] scrolls, which Material's dialog doesn't do by itself, so with a large font it isn't cut off.
 */
@Composable
fun ConfirmDialog(
    title: String,
    action: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    isDestructive: Boolean = false,
    /** While the server does it. */
    isBusy: Boolean = false,
    /** Whether it can be confirmed yet. */
    isEnabled: Boolean = true,
    /** Null where there's nothing to choose. */
    dismiss: String? = stringResource(R.string.cancel),
    /** Those that the [title] names, as in [TextWithChannels]. */
    titleChannels: List<NamedChannel> = emptyList(),
    properties: DialogProperties = DialogProperties(),
    /** Under the text, and always in sight. */
    below: (@Composable () -> Unit)? = null,
    text: (@Composable ColumnScope.() -> Unit)? = null,
) = WhileShown {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { TextWithChannels(AnnotatedString(title), titleChannels) },
        text = if (text == null && below == null) {
            null
        } else {
            {
                CompositionLocalProvider(LocalIsInDialog provides true) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        text?.let {
                            Column(
                                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                                Arrangement.spacedBy(12.dp),
                                content = it,
                            )
                        }
                        below?.invoke()
                    }
                }
            }
        },
        confirmButton = {
            val color = if (isDestructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            RequestButton(action, isBusy, onConfirm, enabled = isEnabled, color = color)
        },
        dismissButton = dismiss?.let { { TextAction(it, onDismiss, enabled = !isBusy) } },
        properties = properties,
    )
}
