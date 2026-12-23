package dev.ondt.zulix.ui.components

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import dev.ondt.zulix.R

/** What pressing something does that's drawn already but doesn't work yet: it says so. */
@Composable
fun rememberNotYet(): () -> Unit {
    val context = LocalContext.current
    return remember(context) { { Toast.makeText(context, R.string.not_yet, Toast.LENGTH_SHORT).show() } }
}
