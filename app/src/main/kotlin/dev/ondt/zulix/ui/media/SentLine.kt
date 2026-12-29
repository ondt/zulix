package dev.ondt.zulix.ui.media

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.recent.RelativeTime
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.theme.OnPicture
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Who sent the image or video shown and how long ago, under the viewer's title. The time is always whole: a
 * long name is cut instead. With a large font the time has a line of its own. [sentAt] is in seconds
 * since 1970, null for one without a message.
 */
@Composable
internal fun SentLine(sender: String, sentAt: Long?) {
    val style = MaterialTheme.typography.bodySmall.copy(color = OnPicture.quietText)
    // Written and read within one measuring, so it's no state.
    val nameLayout = remember { arrayOfNulls<TextLayoutResult>(1) }
    val name = @Composable { modifier: Modifier ->
        Text(sender, modifier, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis, onTextLayout = { nameLayout[0] = it })
    }
    if (sentAt == null) return name(Modifier)
    val (ago, isDate) = sentAgo(Instant.ofEpochSecond(sentAt))
    // Behind the name it goes on in the same line, so "an hour ago", but a month keeps its capital.
    val inLine = if (isDate) ago else ago.replaceFirstChar(Char::lowercase)
    // Smaller rather than cut, should even the whole width be too little.
    val time = @Composable { text: String ->
        BasicText(
            text,
            style = style,
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = 6.sp, maxFontSize = style.fontSize, stepSize = 0.5.sp),
        )
    }
    val whole = Modifier.clearAndSetSemantics { contentDescription = "$sender, $inLine" }
    if (isStacked()) {
        Column(whole) {
            name(Modifier)
            time(ago)
        }
    } else {
        Row(whole) {
            name(Modifier.weight(1f, fill = false).asWideAsLine { nameLayout[0] })
            time(", $inLine")
        }
    }
}

/** A text that's cut takes all the width it's offered. This leaves it only what its line takes, up to the end of the dots. */
private fun Modifier.asWideAsLine(textLayout: () -> TextLayoutResult?) = layout { measurable, constraints ->
    val text = measurable.measure(constraints)
    val line = textLayout()?.takeIf { it.isLineEllipsized(0) }
    if (line == null) {
        layout(text.width, text.height) { text.place(0, 0) }
    } else {
        // A name written from right to left stands at the other end.
        val left = floor(line.getLineLeft(0)).toInt().coerceIn(0, text.width)
        val right = ceil(line.getLineRight(0)).toInt().coerceIn(left, text.width)
        layout(right - left, text.height) { text.place(-left, 0) }
    }
}

/** How high the viewer's bar is for its title and, if it [hasSender], [SentLine]: more than usual with a large font. */
@Composable
internal fun titleBarHeight(hasSender: Boolean): Dp {
    val type = MaterialTheme.typography
    val under = if (!hasSender) {
        0
    } else if (isStacked()) {
        2
    } else {
        1
    }
    val lines = with(LocalDensity.current) { type.titleLarge.lineHeight.toDp() + type.bodySmall.lineHeight.toDp() * under }
    return maxOf(TopAppBarDefaults.TopAppBarExpandedHeight, lines + 8.dp)
}

@Composable
private fun isStacked() = LocalDensity.current.fontScale > 1.15f

/**
 * "5 min ago" within a day, as the web app has it in its recent conversations, then "Yesterday at
 * 14:32", then "Dec 4 at 14:32", with the year if it isn't this one. Stays right while it's shown.
 * With it, whether it starts with a date rather than with words.
 */
@Composable
private fun sentAgo(sentAt: Instant): Pair<String, Boolean> {
    var now by remember(sentAt) { mutableStateOf(Instant.now()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(sentAt, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = Instant.now()
                // Until it's another whole minute old.
                delay(60_000 - Duration.between(sentAt, now).toMillis().mod(60_000L))
            }
        }
    }
    val zone = ZoneId.systemDefault()
    val ago = RelativeTime.of(sentAt, now, zone)

    // In English like the words around it, whatever the phone's language.
    fun format(pattern: String) = DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH).format(sentAt.atZone(zone))
    val date = when (ago) {
        RelativeTime.Yesterday -> stringResource(R.string.yesterday)

        is RelativeTime.Days, is RelativeTime.Date -> format(
            if (sentAt.atZone(zone).year == now.atZone(zone).year) "MMM d" else "MMM d, yyyy",
        )

        else -> return relativeTime(ago) to false
    }
    val time = format(if (LocalContentEnvironment.current.use24HourTime) "HH:mm" else "h:mm a")
    return stringResource(R.string.date_at_time, date, time) to (ago != RelativeTime.Yesterday)
}

/** In the words of the web app. */
@Composable
private fun relativeTime(time: RelativeTime): String = when (time) {
    RelativeTime.JustNow -> stringResource(R.string.recent_just_now)
    is RelativeTime.Minutes -> stringResource(R.string.recent_minutes_ago, time.minutes)
    RelativeTime.AnHour -> stringResource(R.string.recent_an_hour_ago)
    is RelativeTime.Hours -> stringResource(R.string.recent_hours_ago, time.hours)
    RelativeTime.Yesterday -> stringResource(R.string.recent_yesterday)
    is RelativeTime.Days -> stringResource(R.string.recent_days_ago, time.days)
    is RelativeTime.Date -> Times.recentDate(time.date, time.withYear)
}
