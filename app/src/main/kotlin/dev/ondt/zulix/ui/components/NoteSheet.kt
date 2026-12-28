package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp

/** What a small note opens: what it means, and in [rows] what can be done about it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NoteSheet(
    title: String,
    about: @Composable () -> Unit,
    onDismiss: () -> Unit,
    /** With what closes the sheet first, and what leaves it for a screen. */
    rows: (@Composable ColumnScope.(close: (then: () -> Unit) -> Unit, leave: (navigate: () -> Unit) -> Unit) -> Unit)?,
) = AppBottomSheet(onDismiss, rememberFullSheetState(), title) {
    val close = rememberSheetCloser()
    val leave = rememberSheetLeaver()
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        SheetTitle(AnnotatedString(title), below = { Box(Modifier.padding(top = 4.dp)) { about() } })
        if (rows != null) Group { rows(close, leave) }
    }
}
