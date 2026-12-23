package dev.ondt.zulix.ui.widget

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.widget.Choice
import dev.ondt.zulix.core.widget.ChoiceForm
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.messageTextStyle
import kotlinx.coroutines.delay

/**
 * A bot's buttons, which the web app calls a zform (zform.ts, widgets/zform_choices.hbs): the
 * heading, then one row per choice, a button with its short name and the long name next to it.
 * Tapping one sends its reply to the conversation, mentioning the bot in a channel
 * ([Choice.replyContent]). Without [onChoose], it only shows.
 *
 * The behavior and layout are desktop's, but the look deliberately isn't:
 * the buttons are Material 3 tonal buttons in Zulix's colors rather than desktop's browser-default
 * grey buttons with bold blue text, which look dated there and all but vanish on dark. After a
 * tap they all rest for a moment, so a double tap doesn't send the reply twice.
 */
@Composable
internal fun ChoiceView(form: ChoiceForm, onChoose: ((Choice) -> Unit)?) {
    if (form == ChoiceForm.EMPTY) return
    var isSending by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(isSending) {
        if (isSending) {
            delay(SENDING_MILLIS)
            isSending = false
        }
    }
    val longPress = LocalWidgetLongPress.current
    val label = stringResource(R.string.zform_send_reply)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (form.heading.isNotEmpty()) Text(form.heading, fontWeight = FontWeight.SemiBold, color = ZulixTheme.colors.textStrong)
        form.choices.forEach { choice ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                ChoiceButton(choice.shortName, label, enabled = onChoose != null && !isSending, onLongPress = longPress) {
                    isSending = true
                    onChoose?.invoke(choice)
                }
                Text(choice.longName, Modifier.weight(1f, fill = false))
            }
        }
    }
}

private const val SENDING_MILLIS = 1500L

/**
 * A Material 3 filled tonal button in its extra-small size: fully rounded, 32dp tall, as tall as
 * the poll's and to-do list's buttons, in the selected chip's tint, faded while it can't be
 * tapped. Taps find it across 48dp, which Compose gives a smaller target without making the
 * row taller. Built on a surface because Material's button takes no long press, which here opens
 * the message's menu like the rest of the message.
 */
@Composable
private fun ChoiceButton(text: String, label: String, enabled: Boolean, onLongPress: (() -> Unit)?, onClick: () -> Unit) {
    val shape = ButtonDefaults.shape
    val colors = ZulixTheme.colors
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = if (enabled) 1f else 0.5f),
        contentColor = colors.textStrong.copy(alpha = if (enabled) 1f else 0.5f),
        shape = shape,
        modifier = Modifier
            .clip(shape)
            .combinedClickable(enabled = enabled, onClickLabel = label, role = Role.Button, onLongClick = onLongPress, onClick = onClick),
    ) {
        Box(
            Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 32.dp).padding(horizontal = 12.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, fontFamily = messageTextStyle.fontFamily, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
