package dev.ondt.zulix.ui.feed

import android.content.res.Resources
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.TimePickerDialogDefaults
import androidx.compose.material3.TimePickerDisplayMode
import androidx.compose.material3.getSelectedDate
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.SuggestedTime
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.home.loadingSemantics
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.textFieldColors
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** What you've filled in to be reminded of [message]. */
@Stable
class ReminderForm(val message: Message, val request: DialogRequest) {
    val note = TextFieldState()

    /** What the last request asked for, to show its progress there. */
    var asked by mutableStateOf<Instant?>(null)
        private set

    /** The step of picking a time of your own, or null while the suggestions show. */
    var picking by mutableStateOf<Picking?>(null)
    var date by mutableStateOf<LocalDate?>(null)
    var time by mutableStateOf<LocalTime?>(null)

    enum class Picking { DATE, TIME }

    fun schedule(at: Instant, viewModel: FeedViewModel) {
        if (request.isRunning || request.isDone) return
        asked = at
        request.start { viewModel.remind(message, at, note.text.trim().toString()) }
    }
}

private val SidePadding = 20.dp

/**
 * Asks when to be reminded of a message, with a note, as the web app's popover
 * (compose_send_menu_popover.ts open_schedule_message_menu, schedule_message_popover.hbs). It
 * closes once the server has the reminder, which the server sends. If the server refuses, because
 * the message is gone for example, it stays with what the server says, and so does your note.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemindSheet(form: ReminderForm, maxNoteLength: Int, viewModel: FeedViewModel, onDismiss: () -> Unit) {
    fun close() {
        form.request.close()
        onDismiss()
    }

    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    LaunchedEffect(form.request.isDone) {
        if (form.request.isDone) {
            sheet.hide()
            close()
        }
    }
    val now = currentMinute()
    AppBottomSheet(::close, sheet) {
        val noteLength = form.note.text.trim().let { Character.codePointCount(it, 0, it.length) }
        val canSchedule = noteLength <= maxNoteLength && !form.request.isRunning && !form.request.isDone
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(
                stringResource(R.string.remind_title),
                Modifier.padding(horizontal = SidePadding).padding(bottom = 8.dp).semantics { heading() },
                color = ZulixTheme.colors.textStrong,
                style = MaterialTheme.typography.titleMedium,
            )
            Note(form, tooLongBy = noteLength - maxNoteLength)
            form.request.error?.let {
                Text(
                    stringResource(R.string.remind_failed, errorMessage(it)),
                    Modifier.padding(horizontal = SidePadding).padding(bottom = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    color = ZulixTheme.colors.error,
                )
            }
            val suggestions = remember(now) { SuggestedTime.at(now.atZone(ZoneId.systemDefault())) }
            suggestions.groupBy { it.day }.forEach { (day, times) ->
                HorizontalDivider(color = ZulixTheme.colors.divider)
                times.forEach {
                    Choice(suggestionLabel(day, it.at), canSchedule, isRunning = form.request.isRunning && form.asked == it.at) {
                        form.schedule(it.at, viewModel)
                    }
                }
            }
            HorizontalDivider(color = ZulixTheme.colors.divider)
            val isCustomRunning = form.request.isRunning && suggestions.none { it.at == form.asked }
            Choice(stringResource(R.string.remind_custom), canSchedule, isCustomRunning) { form.picking = ReminderForm.Picking.DATE }
        }
    }
    when (form.picking) {
        ReminderForm.Picking.DATE -> PickDate(form, now)
        ReminderForm.Picking.TIME -> PickTime(form, now) { form.schedule(it, viewModel) }
        null -> {}
    }
}

@Composable
private fun Note(form: ReminderForm, tooLongBy: Int) = OutlinedTextField(
    form.note,
    Modifier.fillMaxWidth().padding(horizontal = SidePadding).padding(bottom = 12.dp),
    readOnly = form.request.isRunning,
    label = { Text(stringResource(R.string.remind_note)) },
    isError = tooLongBy > 0,
    supportingText = if (tooLongBy > 0) {
        { Text(pluralStringResource(R.plurals.message_too_long, tooLongBy, tooLongBy)) }
    } else {
        null
    },
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
    lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 5),
    colors = textFieldColors(),
)

@Composable
private fun suggestionLabel(day: SuggestedTime.Day, at: Instant): String {
    val label = when (day) {
        SuggestedTime.Day.TODAY -> R.string.remind_today
        SuggestedTime.Day.TOMORROW -> R.string.remind_tomorrow
        SuggestedTime.Day.MONDAY -> R.string.remind_monday
    }
    return stringResource(label, Times.time(at, LocalContentEnvironment.current.use24HourTime))
}

@Composable
private fun Choice(label: String, isEnabled: Boolean, isRunning: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(isEnabled, role = Role.Button, onClick = onClick).heightIn(min = 48.dp)
        .padding(horizontal = SidePadding, vertical = 12.dp),
    Arrangement.spacedBy(16.dp),
    Alignment.CenterVertically,
) {
    val color = ZulixTheme.colors.text
    Text(
        label,
        Modifier.weight(1f),
        color = if (isEnabled || isRunning) color else color.copy(alpha = 0.38f),
        style = MaterialTheme.typography.bodyLarge,
    )
    if (isRunning) CircularProgressIndicator(Modifier.size(20.dp).loadingSemantics(), strokeWidth = 2.dp)
}

/** As the web app, starts at an hour from now. */
private fun defaultTime(now: Instant) = now.atZone(ZoneId.systemDefault()).plusHours(1)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickDate(form: ReminderForm, now: Instant) {
    val earliest = (now + SuggestedTime.MINIMUM_DELAY).atZone(ZoneId.systemDefault()).toLocalDate()
    val state = rememberDatePickerState(
        initialSelectedDate = form.date ?: defaultTime(now).toLocalDate(),
        yearRange = earliest.year..earliest.year + 100,
        // The calendar doesn't fit on a phone held sideways.
        initialDisplayMode = if (windowHeight() < CalendarHeight) DisplayMode.Input else DisplayMode.Picker,
        selectableDates = remember(earliest) {
            object : SelectableDates {
                // Midnight in UTC.
                override fun isSelectableDate(utcTimeMillis: Long) =
                    Instant.ofEpochMilli(utcTimeMillis).atOffset(ZoneOffset.UTC).toLocalDate() >= earliest
                override fun isSelectableYear(year: Int) = year >= earliest.year
            }
        },
    )
    val date = state.getSelectedDate()
    DatePickerDialog(
        onDismissRequest = { form.picking = null },
        confirmButton = {
            TextButton({
                form.date = date
                form.picking = ReminderForm.Picking.TIME
            }, enabled = date != null) { Text(stringResource(R.string.remind_next)) }
        },
        dismissButton = { TextButton({ form.picking = null }) { Text(stringResource(R.string.cancel)) } },
    ) { DatePicker(state, Modifier.verticalScroll(rememberScrollState())) }
}

/** The time on the date picked before, and then schedules the reminder, as the web app's Confirm. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickTime(form: ReminderForm, now: Instant, onPick: (Instant) -> Unit) {
    val date = form.date ?: return
    val initial = remember { form.time ?: defaultTime(now).toLocalTime() }
    val state = rememberTimePickerState(initial.hour, initial.minute, LocalContentEnvironment.current.use24HourTime)
    val hasRoomForClock = windowHeight() >= TimePickerDialogDefaults.MinHeightForTimePicker
    var showsClock by rememberSaveable { mutableStateOf(true) }
    val mode = if (showsClock && hasRoomForClock) TimePickerDisplayMode.Picker else TimePickerDisplayMode.Input
    val at = date.atTime(state.hour, state.minute).atZone(ZoneId.systemDefault()).toInstant()
    val isTooSoon = at < now + SuggestedTime.MINIMUM_DELAY
    TimePickerDialog(
        onDismissRequest = { form.picking = null },
        confirmButton = {
            TextButton({
                form.picking = null
                onPick(at)
            }, enabled = !isTooSoon) { Text(stringResource(R.string.remind_ok)) }
        },
        title = { TimePickerDialogDefaults.Title(mode) },
        modeToggleButton = if (hasRoomForClock) {
            { TimePickerDialogDefaults.DisplayModeToggle({ showsClock = !showsClock }, mode) }
        } else {
            null
        },
        dismissButton = {
            TextButton({
                form.time = LocalTime.of(state.hour, state.minute)
                form.picking = ReminderForm.Picking.DATE
            }) { Text(stringResource(R.string.back)) }
        },
    ) {
        if (mode == TimePickerDisplayMode.Picker) TimePicker(state) else TimeInput(state)
        if (isTooSoon) {
            Text(
                stringResource(R.string.remind_too_soon, SuggestedTime.MINIMUM_DELAY.toMinutes()),
                Modifier.widthIn(max = 256.dp).padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = ZulixTheme.colors.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** Material's date picker dialog with its calendar. */
private val CalendarHeight = 568.dp

@Composable
private fun windowHeight(): Dp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }

/** The time, again at each new minute, so that no suggestion stays once it's too late for it. */
@Composable
private fun currentMinute(): Instant {
    val now by produceState(Instant.now()) {
        while (true) {
            delay(60_000 - value.toEpochMilli() % 60_000)
            value = Instant.now()
        }
    }
    return now
}

/** "Dec 4, 2026 at 16:00", as the web app's get_full_datetime (timerender.ts). */
internal fun Resources.fullDateTime(at: Instant, use24Hour: Boolean): String =
    getString(R.string.date_at_time, Times.recentDate(Times.day(at), withYear = true), Times.time(at, use24Hour))

@Composable
internal fun fullDateTime(at: Instant): String = LocalResources.current.fullDateTime(at, LocalContentEnvironment.current.use24HourTime)
