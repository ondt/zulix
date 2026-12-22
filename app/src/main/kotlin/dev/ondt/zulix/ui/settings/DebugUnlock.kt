package dev.ondt.zulix.ui.settings

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import dev.ondt.zulix.R

/**
 * What a tap on the version number does: the seventh turns the debug page on, which puts it in the
 * settings. It works and talks like Android's own developer options (BuildNumberPreferenceController
 * in AOSP's Settings): the first two taps say nothing, each toast takes the place of the last, and
 * the count starts over whenever the page comes back on screen.
 */
@Composable
internal fun rememberDebugUnlock(isOn: () -> Boolean, turnOn: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val unlock = remember(context) { DebugUnlock(context, isOn, turnOn) }
    LifecycleStartEffect(unlock) {
        unlock.startOver()
        onStopOrDispose {}
    }
    return unlock::tap
}

private class DebugUnlock(private val context: Context, private val isOn: () -> Boolean, private val turnOn: () -> Unit) {
    /** Taps to go. 0 once this page did it, after which it stays silent, and -1 if it was on already. */
    private var countdown = 0
    private var toast: Toast? = null

    fun startOver() {
        countdown = if (isOn()) -1 else TAPS
        toast = null
    }

    fun tap() {
        if (countdown < 0) return say(context.getString(R.string.debug_already_on), Toast.LENGTH_LONG)
        if (countdown == 0) return
        countdown--
        if (countdown == 0) {
            turnOn()
            say(context.getString(R.string.debug_turned_on), Toast.LENGTH_LONG)
        } else if (countdown < TAPS - 2) {
            say(context.resources.getQuantityString(R.plurals.debug_countdown, countdown, countdown), Toast.LENGTH_SHORT)
        }
    }

    private fun say(text: String, duration: Int) {
        toast?.cancel()
        toast = Toast.makeText(context, text, duration).also { it.show() }
    }

    private companion object {
        const val TAPS = 7
    }
}
