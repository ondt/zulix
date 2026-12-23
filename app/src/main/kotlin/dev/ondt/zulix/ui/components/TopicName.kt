package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.RESOLVED_TOPIC_PREFIX
import dev.ondt.zulix.core.session.RealmState

/**
 * A resolved topic's name starts with "✔ ". Wherever Zulix draws a topic's name, that character has a
 * font of its own (tools/generate-check-font.py), in which it looks like Zulip's check icon. The text
 * stays the topic's name, so it's copied, edited and read out as before.
 */
private val ResolvedCheckFont = FontFamily(Font(R.font.resolved_check))

/** For the check alone. Without a [color] it has the text's. */
fun checkStyle(color: Color = Color.Unspecified) =
    SpanStyle(color, fontWeight = FontWeight.Normal, fontStyle = FontStyle.Normal, fontFamily = ResolvedCheckFont)

/** The text with [topic]'s check drawn as the icon: the text is its name, or a sentence with that in it. */
fun AnnotatedString.withTopicCheck(topic: String?, color: Color = Color.Unspecified): AnnotatedString {
    val check = if (topic?.startsWith(RESOLVED_TOPIC_PREFIX) == true) text.indexOf(topic) else -1
    if (check < 0) return this
    return buildAnnotatedString {
        append(this@withTopicCheck)
        addStyle(checkStyle(color), check, check + 1)
    }
}

fun String.withTopicCheck(topic: String?, color: Color = Color.Unspecified) = AnnotatedString(this).withTopicCheck(topic, color)

/** A topic's name on its own, such as in a list or a title, with the check quieter than the name. */
@Composable
fun topicNameText(topic: String, realm: RealmState): AnnotatedString {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    return remember(topic, realm.emptyTopicName, color) { realm.topicName(topic).withTopicCheck(topic, color) }
}

/** For a text field with a topic's name in it. */
val TopicCheckOutput = OutputTransformation {
    if (asCharSequence().startsWith(RESOLVED_TOPIC_PREFIX)) addStyle(checkStyle(), 0, 1)
}

/** [TopicCheckOutput] for the text fields that take a value. */
val TopicCheckTransformation = VisualTransformation {
    TransformedText(if (it.startsWith(RESOLVED_TOPIC_PREFIX)) it.text.withTopicCheck(it.text) else it, OffsetMapping.Identity)
}

/** A snackbar's text with a topic's name in it, for [TopicSnackbarHost]. */
class TopicSnackbar(val text: AnnotatedString, override val actionLabel: String, override val duration: SnackbarDuration) :
    SnackbarVisuals {
    override val message get() = text.text
    override val withDismissAction get() = false
}

/** Material's host, which only draws plain text, with [TopicSnackbar]s drawn as they are. */
@Composable
fun TopicSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) = SnackbarHost(state, modifier) { data ->
    when (val visuals = data.visuals) {
        is TopicSnackbar -> Snackbar(
            Modifier.padding(12.dp),
            action = {
                TextButton(data::performAction, colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor)) {
                    Text(visuals.actionLabel)
                }
            },
        ) { Text(visuals.text) }

        else -> Snackbar(data)
    }
}
