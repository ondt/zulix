package dev.ondt.zulix.ui.feed

import android.content.res.Resources
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.SuggestedTime
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.DateTimePicker
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.SmallSpinner
import dev.ondt.zulix.ui.components.TimeChoice
import dev.ondt.zulix.ui.components.TooSoon
import dev.ondt.zulix.ui.components.UnfinishedForms
import dev.ondt.zulix.ui.components.currentMinute
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.putBack
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.home.loadingSemantics
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** What you've filled in to be reminded of [message]. */
@Stable
class ReminderForm(val message: Message, val request: ServerRequest, forms: UnfinishedForms.OfAccount) {
    val note = TextFieldState()
    private val unfinished = forms.open("reminder ${message.id}") { listOf(note.text.toString()).takeIf { note.text.isNotBlank() } }

    init {
        unfinished.before?.let { (text) -> note.putBack(text) }
    }

    /** What the last request asked for, to show its progress there. */
    var asked by mutableStateOf<Instant?>(null)
        private set

    /** A time of your own. */
    val own = TimeChoice()

    fun schedule(at: Instant, viewModel: FeedViewModel) {
        if (request.isRunning || request.isDone) return
        asked = at
        request.start {
            viewModel.remind(message, at, note.text.trim().toString())
            unfinished.done()
        }
    }

    fun close() {
        request.close()
        unfinished.leave()
    }
}

/**
 * Asks when to be reminded of a message, with a note, as the web app's popover
 * (compose_send_menu_popover.ts open_schedule_message_menu, schedule_message_popover.hbs). It
 * closes once the server has the reminder, which the server sends. If the server refuses, because
 * the message is gone for example, it stays with what the server says, and so does your note. That's also there when the
 * sheet for the same message opens again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemindSheet(form: ReminderForm, maxNoteLength: Int, viewModel: FeedViewModel, onDismiss: () -> Unit) {
    fun close() {
        form.close()
        onDismiss()
    }

    val sheet = rememberFullSheetState()
    LaunchedEffect(form.request.isDone) {
        if (form.request.isDone) {
            sheet.hide()
            close()
        }
    }
    val now = currentMinute()
    AppBottomSheet(::close, sheet, title = stringResource(R.string.remind_title)) {
        val noteLength = form.note.text.trim().let { Character.codePointCount(it, 0, it.length) }
        val canSchedule = noteLength <= maxNoteLength && !form.request.isRunning && !form.request.isDone
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 4.dp)) {
            SheetTitle(stringResource(R.string.remind_title))
            Note(form, tooLongBy = noteLength - maxNoteLength)
            form.request.error?.let {
                RequestError(
                    stringResource(R.string.remind_failed, errorMessage(it)),
                    Modifier.padding(horizontal = SheetMargin).padding(bottom = 8.dp),
                )
            }
            val suggestions = rememberSuggestions(now)
            Group {
                for (suggested in suggestions) {
                    TimeRow(
                        suggestionLabel(suggested.day, suggested.at),
                        R.drawable.ic_symbol_calendar_today,
                        canSchedule && !isTooSoon(suggested.at, now),
                        isRunning = form.request.isRunning && form.asked == suggested.at,
                    ) { form.schedule(suggested.at, viewModel) }
                }
                val isCustomRunning = form.request.isRunning && suggestions.none { it.at == form.asked }
                CustomTimeRow(canSchedule, isCustomRunning) { form.own.step = TimeChoice.Step.DATE }
            }
        }
    }
    // As the web app, starts at an hour from now.
    DateTimePicker(form.own, { ZonedDateTime.now().plusHours(1) }, TooSoon.REFUSED, stringResource(R.string.remind_ok)) {
        form.schedule(it.toInstant(), viewModel)
    }
}

@Composable
private fun Note(form: ReminderForm, tooLongBy: Int) = FormField(
    form.note,
    stringResource(R.string.remind_note),
    Modifier.fillMaxWidth().padding(horizontal = SheetMargin).padding(bottom = 12.dp),
    readOnly = form.request.isRunning,
    isError = tooLongBy > 0,
    supportingText = if (tooLongBy > 0) {
        { Text(pluralStringResource(R.plurals.message_too_long, tooLongBy, tooLongBy)) }
    } else {
        null
    },
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
    lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 5),
)

/**
 * The same all day, as those below would move if one went. One whose time comes while they show can't be chosen any
 * more ([isTooSoon]).
 */
@Composable
internal fun rememberSuggestions(now: Instant): List<SuggestedTime> {
    val here = now.atZone(ZoneId.systemDefault())
    return remember(here.toLocalDate()) { SuggestedTime.at(here) }
}

internal fun isTooSoon(at: Instant, now: Instant) = at <= now + SuggestedTime.MINIMUM_DELAY

@Composable
internal fun suggestionLabel(day: SuggestedTime.Day, at: Instant): String {
    val label = when (day) {
        SuggestedTime.Day.TODAY -> R.string.remind_today
        SuggestedTime.Day.TOMORROW -> R.string.remind_tomorrow
        SuggestedTime.Day.MONDAY -> R.string.remind_monday
    }
    return stringResource(label, Times.time(at, LocalContentEnvironment.current.use24HourTime))
}

/** A time or a day to choose. While [isRunning] the server is asked for it. */
@Composable
internal fun TimeRow(
    label: String,
    @DrawableRes icon: Int?,
    isEnabled: Boolean,
    isRunning: Boolean,
    summary: String? = null,
    onClick: () -> Unit,
) = GroupRow(
    label,
    icon = icon,
    summary = summary,
    onClick = onClick,
    isEnabled = isEnabled,
    end = if (isRunning) ({ SmallSpinner(Modifier.loadingSemantics()) }) else null,
)

/** Leads to choosing a time of your own. */
@Composable
internal fun CustomTimeRow(isEnabled: Boolean, isRunning: Boolean, onClick: () -> Unit) = GroupRow(
    stringResource(R.string.custom_time),
    icon = R.drawable.ic_symbol_edit_calendar,
    onClick = onClick,
    isEnabled = isEnabled,
    end = { if (isRunning) SmallSpinner(Modifier.loadingSemantics()) else AppIcon(R.drawable.ic_symbol_chevron_right) },
)

/** "Dec 4, 2026 at 16:00", as the web app's get_full_datetime (timerender.ts). */
internal fun Resources.fullDateTime(at: Instant, use24Hour: Boolean): String =
    getString(R.string.date_at_time, Times.recentDate(Times.day(at), withYear = true), Times.time(at, use24Hour))

@Composable
internal fun fullDateTime(at: Instant): String = LocalResources.current.fullDateTime(at, LocalContentEnvironment.current.use24HourTime)
