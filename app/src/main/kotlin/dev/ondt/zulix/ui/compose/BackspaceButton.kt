package dev.ondt.zulix.ui.compose

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.AppIconButton
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/** The keyboard's backspace, for what's in the keyboard's place. Held, it goes on deleting from [message]. */
@Composable
fun BackspaceButton(message: MessageText, isEnabled: Boolean, onWritten: () -> Unit) {
    val presses = remember { MutableInteractionSource() }
    val isPressed by presses.collectIsPressedAsState()
    var isHeld by remember { mutableStateOf(false) }
    fun backspace() = message.backspace().also { onWritten() }
    val untilHeld = LocalViewConfiguration.current.longPressTimeoutMillis
    LaunchedEffect(isPressed) {
        // By now, letting go has been a click already.
        isHeld = false
        if (!isPressed) return@LaunchedEffect
        delay(untilHeld)
        isHeld = true
        var count = 0
        while (backspace()) delay(if (++count < SLOW_ONES) SLOW else FAST)
    }
    AppIconButton(
        R.drawable.ic_symbol_backspace,
        stringResource(R.string.compose_backspace),
        // Letting go after holding it is a click, too.
        { if (!isHeld) backspace() },
        enabled = isEnabled && message.field.text.isNotEmpty(),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        interactionSource = presses,
        showsName = false,
    )
}

private val SLOW = 90.milliseconds
private val FAST = 35.milliseconds
private const val SLOW_ONES = 12
