package dev.ondt.zulix.ui.widget

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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

/**
 * A bot's buttons, as the web app's zform (zform.ts, widgets/zform_choices.hbs): the heading in
 * semibold, then each choice as a button with its short name, its long name next to it. Tapping
 * one sends its reply to the conversation, mentioning the bot in a channel ([Choice.replyContent]).
 * Without [onChoose], it only shows.
 */
@Composable
internal fun ChoiceView(form: ChoiceForm, onChoose: ((Choice) -> Unit)?) {
    if (form == ChoiceForm.EMPTY) return
    val colors = widgetColors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (form.heading.isNotEmpty()) Text(form.heading, fontWeight = FontWeight.SemiBold, color = ZulixTheme.colors.textStrong)
        val label = stringResource(R.string.zform_send_reply)
        form.choices.forEach { choice ->
            Row(Modifier.padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(WidgetGap),
                verticalAlignment = Alignment.CenterVertically) {
                val shape = RoundedCornerShape(4.dp)
                Box(
                    Modifier
                        .defaultMinSize(minWidth = 36.dp, minHeight = 32.dp)
                        .clip(shape)
                        .background(colors.choiceButton, shape)
                        .border(1.dp, colors.choiceBorder, shape)
                        .then(if (onChoose == null) Modifier else Modifier.widgetClickable(label, Role.Button) { onChoose(choice) })
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(choice.shortName, fontWeight = FontWeight.Bold, color = colors.choice)
                }
                Text(choice.longName, Modifier.weight(1f, fill = false))
            }
        }
    }
}
