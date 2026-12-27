package dev.ondt.zulix.ui.feed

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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppDatePicker
import dev.ondt.zulix.ui.components.FirstDay
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.rememberFullSheetState
import java.time.LocalDate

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

    val sheet = rememberFullSheetState()
    LaunchedEffect(form.request.isDone) {
        if (form.request.isDone) {
            sheet.hide()
            close()
        }
    }
    val isIdle = !form.request.isRunning && !form.request.isDone
    AppBottomSheet(::close, sheet) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 4.dp)) {
            SheetTitle(stringResource(R.string.scroll_to))
            form.request.error?.let {
                RequestError(errorMessage(it), Modifier.padding(horizontal = SheetMargin).padding(bottom = 8.dp))
            }
            Group {
                for (day in listOf(null) + form.days) {
                    TimeRow(
                        day?.let { Times.longDate(it) } ?: stringResource(R.string.scroll_to_oldest),
                        icon = null,
                        isIdle,
                        isRunning = form.request.isRunning && form.asked == day,
                    ) { form.go(day, viewModel) }
                }
                val isOwnRunning = form.request.isRunning && form.asked.let { it != null && it !in form.days }
                TimeRow(stringResource(R.string.scroll_to_pick), icon = null, isIdle, isOwnRunning) { form.isPicking = true }
            }
        }
    }
    if (form.isPicking) PickDay(form) { form.go(it, viewModel) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickDay(form: ScrollForm, onPick: (LocalDate) -> Unit) {
    val today = remember { LocalDate.now() }
    AppDatePicker(
        title = null,
        form.tapped,
        FirstDay..today,
        stringResource(R.string.scroll_to_go),
        onPick = {
            form.isPicking = false
            onPick(it)
        },
        onDismiss = { form.isPicking = false },
    )
}
