package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.getSelectedDate
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.WhileShown
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Material's date picker for one of the [days], opened at [initial]. [action] is the button's name. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppDatePicker(
    title: String?,
    initial: LocalDate?,
    days: ClosedRange<LocalDate>,
    action: String,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val state = rememberDatePickerState(
        initialSelectedDate = initial,
        yearRange = days.start.year..days.endInclusive.year,
        // The calendar doesn't fit on a phone held sideways.
        initialDisplayMode = if (windowHeight() < CalendarHeight) DisplayMode.Input else DisplayMode.Picker,
        selectableDates = remember(days) {
            object : SelectableDates {
                // Midnight in UTC.
                override fun isSelectableDate(utcTimeMillis: Long) =
                    Instant.ofEpochMilli(utcTimeMillis).atOffset(ZoneOffset.UTC).toLocalDate() in days

                override fun isSelectableYear(year: Int) = year in days.start.year..days.endInclusive.year
            }
        },
    )
    val day = state.getSelectedDate()
    WhileShown {
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = { TextAction(action, { day?.let(onPick) }, enabled = day != null) },
            dismissButton = { TextAction(stringResource(R.string.cancel), onDismiss) },
        ) {
            DatePicker(
                state,
                Modifier.verticalScroll(rememberScrollState()),
                title = {
                    val place = Modifier.padding(TitlePadding)
                    if (title == null) DatePickerDefaults.DatePickerTitle(state.displayMode, place) else Text(title, place)
                },
            )
        }
    }
}

/** What the library has around its own title, and leaves out around another. */
private val TitlePadding = PaddingValues(start = 24.dp, end = 12.dp, top = 16.dp)

/** Zulip began in 2012, but imported messages can be older. */
val FirstDay: LocalDate = LocalDate.of(2000, 1, 1)

/** Material's date picker dialog with its calendar. */
private val CalendarHeight = 568.dp

@Composable
fun windowHeight(): Dp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
