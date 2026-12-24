package dev.ondt.zulix.ui.compose

import android.content.res.Resources
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.DateTimePicker
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.SmallSpinner
import dev.ondt.zulix.ui.components.TimeChoice
import dev.ondt.zulix.ui.components.TooSoon
import dev.ondt.zulix.ui.components.currentMinute
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetCloser
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.feed.isTooSoon
import dev.ondt.zulix.ui.feed.rememberSuggestions
import dev.ondt.zulix.ui.feed.suggestionLabel
import dev.ondt.zulix.ui.home.loadingSemantics
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime

/** When to send a message, while that's being chosen, and what the server says to it. It's about the text there was when it was made. */
@Stable
class ScheduleForm(private val request: ServerRequest, private val schedule: suspend (Instant) -> Unit) {
    /** Its sheet shows. A time that's known already needs none, unless the server refuses it. */
    var isOpen by mutableStateOf(false)

    /** What the last request asked for, to show its progress there. */
    var asked by mutableStateOf<Instant?>(null)
        private set

    /** A time of your own. */
    val own = TimeChoice()

    val isRunning get() = request.isRunning
    val isDone get() = request.isDone
    val error get() = request.error

    fun schedule(at: Instant) {
        if (isRunning || isDone) return
        asked = at
        request.start { schedule.invoke(at) }
    }

    /** Its text isn't in the box any more. If a request that's running fails, that's told elsewhere. */
    fun close() {
        isOpen = false
        request.close()
    }
}

/**
 * Asks when to send the message, as the web app's popover (compose_send_menu_popover.ts open_schedule_message_menu). It
 * closes once the server has the message. [last] is the time chosen last.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScheduleSheet(form: ScheduleForm, last: Instant?, onDismiss: () -> Unit) {
    val now = currentMinute()
    val use24Hour = LocalContentEnvironment.current.use24HourTime
    val suggestions = rememberSuggestions(now)
    val again = remember(last, suggestions) {
        last?.takeIf { !isTooSoon(it, now) && suggestions.none { suggested -> suggested.at == it } }
    }
    AppBottomSheet(onDismiss, rememberFullSheetState(), title = stringResource(R.string.schedule_title)) {
        val close = rememberSheetCloser()
        LaunchedEffect(form.isDone) { if (form.isDone) close {} }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            SheetTitle(stringResource(R.string.schedule_title))
            form.error?.let {
                RequestError(
                    stringResource(R.string.schedule_failed, errorMessage(it)),
                    Modifier.padding(horizontal = SheetMargin).padding(bottom = 8.dp),
                )
            }
            if (again != null) {
                Group {
                    TimeRow(
                        form,
                        R.drawable.ic_symbol_history,
                        LocalResources.current.scheduledTime(again, use24Hour),
                        again,
                        now,
                        stringResource(R.string.schedule_last),
                    )
                }
            }
            Group {
                for (suggested in suggestions) {
                    TimeRow(form, R.drawable.ic_symbol_calendar_today, suggestionLabel(suggested.day, suggested.at), suggested.at, now)
                }
                val isRunning = form.isRunning && form.asked != again && suggestions.none { it.at == form.asked }
                GroupRow(
                    stringResource(R.string.schedule_own),
                    icon = R.drawable.ic_symbol_edit_calendar,
                    onClick = { form.own.step = TimeChoice.Step.DATE },
                    isEnabled = !form.isRunning && !form.isDone,
                    end = { if (isRunning) SmallSpinner(Modifier.loadingSemantics()) else AppIcon(R.drawable.ic_symbol_chevron_right) },
                )
            }
        }
    }
    // As the web app, starts at an hour from now.
    DateTimePicker(form.own, { ZonedDateTime.now().plusHours(1) }, TooSoon.POSTPONED, stringResource(R.string.tool_schedule)) {
        form.schedule(it.toInstant())
    }
}

@Composable
private fun TimeRow(form: ScheduleForm, @DrawableRes icon: Int, label: String, at: Instant, now: Instant, summary: String? = null) =
    GroupRow(
        label,
        icon = icon,
        summary = summary,
        onClick = { form.schedule(at) },
        isEnabled = !form.isRunning && !form.isDone && !isTooSoon(at, now),
        end = if (form.isRunning && form.asked == at) ({ SmallSpinner(Modifier.loadingSemantics()) }) else null,
    )

/** When a message is sent: "Tomorrow, 09:00", "Mon, 09:00" within a week, or "Dec 29, 08:30", with "tomorrow" [inSentence]. */
internal fun Resources.scheduledTime(at: Instant, use24Hour: Boolean, inSentence: Boolean = false): String {
    val today = LocalDate.now()
    val day = Times.day(at)
    val name = when {
        day == today -> getString(if (inSentence) R.string.schedule_today_in_sentence else R.string.schedule_today)
        day == today.plusDays(1) -> getString(if (inSentence) R.string.schedule_tomorrow_in_sentence else R.string.schedule_tomorrow)
        day > today && day < today.plusDays(7) -> Times.weekday(day)
        else -> Times.shortDate(day, today)
    }
    return getString(R.string.schedule_day_and_time, name, Times.time(at, use24Hour))
}
