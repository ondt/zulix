package dev.ondt.zulix.ui.settings

import android.content.ClipData
import android.content.ClipDescription
import android.os.PersistableBundle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.ConfirmDialog
import dev.ondt.zulix.ui.components.TextAction
import kotlinx.coroutines.launch

/** A screenshot or the list of recent apps doesn't show what's in these dialogs. */
internal val Secret = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)

/** Copies what gives access to an account. */
@Composable
internal fun rememberSecretCopy(): (String) -> Unit {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    return remember(clipboard, scope) {
        { text ->
            val clip = ClipData.newPlainText(null, text).apply {
                // Android then doesn't show it as it's copied, nor in what the keyboard suggests.
                description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
            }
            scope.launch { clipboard.setClipEntry(ClipEntry(clip)) }
        }
    }
}

/** An API [key], and the [file] with it that the web app offers for downloading, which Zulip's tools read. */
@Composable
internal fun ApiKeyDialog(title: String, key: String, file: String, note: String, onDismiss: () -> Unit) {
    val copy = rememberSecretCopy()
    ConfirmDialog(
        title,
        stringResource(R.string.login_key_copy),
        { copy(key) },
        onDismiss,
        dismiss = stringResource(R.string.close),
        properties = Secret,
    ) {
        Text(key, fontFamily = FontFamily.Monospace)
        TextAction(stringResource(R.string.login_key_copy_file), { copy(file) })
        Text(note, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
