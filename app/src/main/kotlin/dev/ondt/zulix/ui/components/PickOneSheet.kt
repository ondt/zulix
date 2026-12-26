package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.newconversation.matching

/** One of a long list of [all], which has [chosen] in sight at first. The filter looks in what [searched] gives for each. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PickOneSheet(
    title: String,
    hint: String,
    all: List<String>,
    chosen: String?,
    name: (String) -> String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
    searched: (String) -> String = name,
    summary: (String) -> String? = { null },
) = AppBottomSheet(onDismiss, rememberFullSheetState(), title = title) {
    val close = rememberSheetCloser()
    val filter = rememberTextFieldState()
    val query = filter.text.toString()
    val choices = remember { all.map { Choice(it, searched(it).folded()) } }
    val shown = remember(query) { choices.matching(filterWords(query)).map { it.value } }
    val mark = rememberEnterMark(query)
    val list = rememberFilteredListState(query)
    ShowMarked(mark, list)
    LaunchedEffect(Unit) { all.indexOf(chosen).takeIf { it > 0 }?.let { list.scrollToItem(it - 1) } }
    val pick = { picked: String -> close { if (picked != chosen) onPick(picked) } }
    Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
        PickField(filter, hint, shown, mark, pick, Modifier.padding(horizontal = SheetMargin).padding(bottom = 8.dp))
        LazyColumn(Modifier.fillMaxSize().selectableGroup(), list) {
            items(shown, key = { it }) { choice ->
                PlainPick(
                    name(choice),
                    choice == chosen,
                    { pick(choice) },
                    isOneOfMany = false,
                    takesEnter = choice == shown.getOrNull(mark.index),
                    summary = remember(choice) { summary(choice) },
                )
            }
            if (shown.isEmpty()) item { NoMatches() }
        }
    }
}
