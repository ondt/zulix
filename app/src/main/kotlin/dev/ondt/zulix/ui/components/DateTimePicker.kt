package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimeInputDefaults
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.TimePickerDialogDefaults
import androidx.compose.material3.TimePickerDisplayMode
import androidx.compose.material3.VibrantTimePickerDialog
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.SuggestedTime
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** What a [DateTimePicker] does with a time sooner than the web app sends something. */
enum class TooSoon {
    ALLOWED,

    /** It can't be chosen. */
    REFUSED,

    /** The earliest there is takes its place. */
    POSTPONED,
}

/** What's chosen in a [DateTimePicker], and which of its two steps is open. */
@Stable
class TimeChoice {
    enum class Step { DATE, TIME }

    /** Null while it's closed. */
    var step by mutableStateOf<Step?>(null)
    internal var date by mutableStateOf<LocalDate?>(null)
    internal var time by mutableStateOf<LocalTime?>(null)

    /** Asks for a new one, not the one chosen last. */
    fun start() {
        date = null
        time = null
        step = Step.DATE
    }
}

/**
 * Asks for a day and then for the time on it. It starts at [initial] until something is chosen. [action] is the last
 * button's name.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateTimePicker(choice: TimeChoice, initial: () -> ZonedDateTime, tooSoon: TooSoon, action: String, onPick: (ZonedDateTime) -> Unit) {
    val step = choice.step ?: return
    val zone = ZoneId.systemDefault()
    val earliest = if (tooSoon == TooSoon.ALLOWED) null else currentMinute() + SuggestedTime.MINIMUM_DELAY
    val start = remember { initial() }
    if (step == TimeChoice.Step.DATE) {
        val first = earliest?.atZone(zone)?.toLocalDate() ?: FirstDay
        AppDatePicker(
            title = null,
            choice.date ?: start.toLocalDate(),
            first..LocalDate.now().plusYears(100),
            stringResource(R.string.remind_next),
            onPick = {
                choice.date = it
                choice.step = TimeChoice.Step.TIME
            },
            onDismiss = { choice.step = null },
        )
        return
    }
    val date = choice.date ?: return
    val time = remember { choice.time ?: start.toLocalTime() }
    val state = rememberTimePickerState(time.hour, time.minute, LocalContentEnvironment.current.use24HourTime)
    val hasRoomForClock = windowHeight() >= TimePickerDialogDefaults.MinHeightForTimePicker
    var showsClock by rememberSaveable { mutableStateOf(true) }
    val mode = if (showsClock && hasRoomForClock) TimePickerDisplayMode.Picker else TimePickerDisplayMode.Input
    val at = date.atTime(state.hour, state.minute).atZone(zone)
    val isTooSoon = earliest != null && at.toInstant() < earliest
    VibrantTimePickerDialog(
        onDismissRequest = { choice.step = null },
        confirmButton = {
            TextAction(action, {
                choice.step = null
                // To the next whole minute, as the seconds don't show.
                onPick(if (isTooSoon) earliest.atZone(zone).truncatedTo(ChronoUnit.MINUTES).plusMinutes(1) else at)
            }, enabled = !isTooSoon || tooSoon == TooSoon.POSTPONED)
        },
        modeToggleButton = if (hasRoomForClock) {
            { TimePickerDialogDefaults.DisplayModeToggle({ showsClock = !showsClock }, mode) }
        } else {
            null
        },
        dismissButton = {
            TextAction(stringResource(R.string.back), {
                choice.time = LocalTime.of(state.hour, state.minute)
                choice.step = TimeChoice.Step.DATE
            })
        },
    ) {
        // The dialog is as wide as this, and without AM and PM that's too narrow for the buttons in large text.
        Column(Modifier.widthIn(min = if (isLargeFont()) 256.dp else 0.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            when (mode) {
                TimePickerDisplayMode.Picker -> TimePicker(state, TimePickerDefaults.shapes())
                else -> TimeInput(state, TimeInputDefaults.shapes())
            }
            if (isTooSoon) {
                val isRefused = tooSoon == TooSoon.REFUSED
                Text(
                    stringResource(
                        if (isRefused) R.string.remind_too_soon else R.string.schedule_too_soon,
                        SuggestedTime.MINIMUM_DELAY.toMinutes(),
                    ),
                    Modifier.widthIn(max = 256.dp).padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    color = with(MaterialTheme.colorScheme) { if (isRefused) error else onSurfaceVariant },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/** The time, again at each new minute, so that no choice stays once it's too late for it. */
@Composable
fun currentMinute(): Instant {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val now by produceState(Instant.now(), lifecycle) {
        // Off screen the phone may sleep, which a delay doesn't count.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val time = Instant.now()
                if (time.truncatedTo(ChronoUnit.MINUTES) != value.truncatedTo(ChronoUnit.MINUTES)) value = time
                delay(60_000 - time.toEpochMilli() % 60_000)
            }
        }
    }
    return now
}
