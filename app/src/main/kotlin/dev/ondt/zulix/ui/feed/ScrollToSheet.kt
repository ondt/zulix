package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.getSelectedDate
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.theme.ZulixTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Where the feed may scroll to: one of [days], the oldest message, or a day of your own. */
@Stable
class ScrollForm(
    val days: List<LocalDate>,
    /** The day it was opened from. */
    val tapped: LocalDate,
    val request: ServerRequest,
) {
    /** What was chosen last, to show its progress there. Null for the oldest message. */
    var asked by mutableStateOf<LocalDate?>(null)
        private set

    var isPicking by mutableStateOf(false)

    fun go(day: LocalDate?, viewModel: FeedViewModel) {
        if (request.isRunning || request.isDone) return
        asked = day
        request.start { viewModel.scrollTo(day, this) }
    }
}

/**
 * Asks which day to scroll to, as the web app's popover (scroll_to_time_popover.hbs). It closes
 * once the place is found, which takes the server where the messages aren't saved.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScrollToSheet(form: ScrollForm, viewModel: FeedViewModel, onDismiss: () -> Unit) {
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
    val isIdle = !form.request.isRunning && !form.request.isDone
    AppBottomSheet(::close, sheet) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(
                stringResource(R.string.scroll_to),
                Modifier.padding(horizontal = SidePadding).padding(bottom = 8.dp).semantics { heading() },
                color = ZulixTheme.colors.textStrong,
                style = MaterialTheme.typography.titleMedium,
            )
            form.request.error?.let {
                RequestError(errorMessage(it), Modifier.padding(horizontal = SidePadding).padding(bottom = 8.dp))
            }
            HorizontalDivider(color = ZulixTheme.colors.divider)
            for (day in listOf(null) + form.days) {
                Choice(
                    day?.let { Times.longDate(it) } ?: stringResource(R.string.scroll_to_oldest),
                    isIdle,
                    isRunning = form.request.isRunning && form.asked == day,
                ) { form.go(day, viewModel) }
            }
            HorizontalDivider(color = ZulixTheme.colors.divider)
            val isOwnRunning = form.request.isRunning && form.asked.let { it != null && it !in form.days }
            Choice(stringResource(R.string.scroll_to_pick), isIdle, isOwnRunning) { form.isPicking = true }
        }
    }
    if (form.isPicking) PickDay(form) { form.go(it, viewModel) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickDay(form: ScrollForm, onPick: (LocalDate) -> Unit) {
    val today = remember { LocalDate.now() }
    val state = rememberDatePickerState(
        initialSelectedDate = form.tapped,
        yearRange = FIRST_YEAR..today.year,
        // The calendar doesn't fit on a phone held sideways.
        initialDisplayMode = if (windowHeight() < CalendarHeight) DisplayMode.Input else DisplayMode.Picker,
        selectableDates = remember(today) {
            object : SelectableDates {
                // Midnight in UTC.
                override fun isSelectableDate(utcTimeMillis: Long) =
                    Instant.ofEpochMilli(utcTimeMillis).atOffset(ZoneOffset.UTC).toLocalDate() <= today
                override fun isSelectableYear(year: Int) = year <= today.year
            }
        },
    )
    val day = state.getSelectedDate()
    DatePickerDialog(
        onDismissRequest = { form.isPicking = false },
        confirmButton = {
            TextButton({
                form.isPicking = false
                day?.let(onPick)
            }, enabled = day != null) { Text(stringResource(R.string.scroll_to_go)) }
        },
        dismissButton = { TextButton({ form.isPicking = false }) { Text(stringResource(R.string.cancel)) } },
    ) { DatePicker(state, Modifier.verticalScroll(rememberScrollState())) }
}

/** Zulip began in 2012, but imported messages can be older. */
private const val FIRST_YEAR = 2000

private val SidePadding = 20.dp
