package dev.ondt.zulix.ui.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.PillField
import dev.ondt.zulix.ui.components.SteadyColumn
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.formWidth
import kotlinx.coroutines.flow.drop

/** A page of Settings that's a long list. Other text in the [filter] starts it from the top. */
@Composable
internal fun ListPage(
    title: String,
    onBack: () -> Unit,
    filter: TextFieldState? = null,
    /** It belongs to a form, so it's no wider than that and starts as far below the title. */
    isOfForm: Boolean = false,
    content: LazyListScope.() -> Unit,
) {
    val list = rememberLazyListState()
    if (filter != null) {
        LaunchedEffect(filter, list) { snapshotFlow { filter.text.toString() }.drop(1).collect { list.scrollToItem(0) } }
    }
    Scaffold(topBar = { PageTopBar(title, onBack) }) { padding ->
        val bars = padding.behindGestureBar()
        SteadyColumn(
            Modifier.padding(bars).fillMaxSize().imePadding().then(if (isOfForm) Modifier.formWidth() else Modifier),
            list,
            PaddingValues(top = if (isOfForm) 12.dp else 4.dp, bottom = padding.bottomBehind(bars) + 4.dp),
            content = content,
        )
    }
}

/** How long a list is before it gets a filter. */
internal const val FILTERED_FROM = 8

/** The [filter] of a list, above it. */
@Composable
internal fun ListFilterField(filter: TextFieldState, hint: String) {
    var isFocused by remember { mutableStateOf(false) }
    PillField(
        filter,
        hint,
        stringResource(R.string.recent_clear_filter),
        isActive = isFocused || filter.text.isNotEmpty(),
        Modifier.fillMaxWidth().padding(start = GroupMargin, end = GroupMargin, bottom = GroupMargin)
            .onFocusChanged { isFocused = it.isFocused },
    ) { AppIcon(R.drawable.ic_symbol_filter_alt) }
}
