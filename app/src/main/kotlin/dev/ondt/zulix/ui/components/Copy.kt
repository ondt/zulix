package dev.ondt.zulix.ui.components

import android.content.ClipData
import android.os.Build
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import dev.ondt.zulix.R
import kotlinx.coroutines.launch

/** Copies a text, and says so with [message] where Android doesn't. */
@Composable
internal fun rememberCopy(@StringRes message: Int = R.string.copied): (String) -> Unit {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    return remember(clipboard, scope, context, message) {
        { text ->
            scope.launch {
                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, text)))
                if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }
}
