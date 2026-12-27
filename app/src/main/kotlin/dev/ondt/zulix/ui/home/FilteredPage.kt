package dev.ondt.zulix.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.ui.components.EmptyAwareColumn
import dev.ondt.zulix.ui.components.NameInText
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.formWidth
import dev.ondt.zulix.ui.rememberSlices
import dev.ondt.zulix.ui.sliced

/** A long list with the filter button in its top bar. The [title] has a place for each of the [titleNames]. */
@Composable
internal fun FilteredPage(
    filter: ListFilter,
    title: String,
    hint: String,
    onBack: () -> Unit,
    titleNames: List<NameInText> = emptyList(),
    /** In place of the list, such as while it loads. */
    instead: (@Composable () -> Unit)? = null,
    /** Before the filter button. */
    action: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val list = rememberLazyListState()
    LaunchedEffect(filter, list) {
        var before = filter.text
        snapshotFlow { filter.text }.collect {
            if (it != before) list.scrollToItem(0)
            before = it
        }
    }
    val count = if (filter.text.isEmpty()) 0 else 1
    Scaffold(
        topBar = {
            FilterTopBar(filter, title, hint, count, onBack, onView = null, titleNames = titleNames, firstAction = action)
        },
    ) { padding ->
        val bars = padding.behindGestureBar()
        val scroll = rememberStripScroll(filter, list)
        Column(Modifier.padding(bars).consumeWindowInsets(bars).fillMaxSize().imePadding().nestedScroll(scroll).formWidth()) {
            FilterStrip(filter, listOfNotNull(filter.typed().takeUnless { filter.isEditing }), { filter.field.clearText() }, emptyList())
            if (instead != null) return@Column instead()
            EmptyAwareColumn(
                Modifier.fillMaxSize().sliced(rememberSlices(list)),
                list,
                // A title with a name may take two lines, which reach further down in the bar.
                PaddingValues(top = if (titleNames.isEmpty()) 4.dp else 12.dp, bottom = padding.bottomBehind(bars) + 4.dp),
                content = content,
            )
        }
    }
}
