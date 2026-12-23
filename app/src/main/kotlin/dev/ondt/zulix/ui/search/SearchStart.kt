package dev.ondt.zulix.ui.search

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.toSearch
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.RecentSearch
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupRow

/** What's below the field while nothing is typed: what you last searched for, and in [SearchStart.ROWS] ways to narrow the search. */
@Composable
internal fun StartPage(
    look: SearchStart,
    recent: List<RecentSearch>,
    scope: Narrow?,
    realm: RealmState,
    onSearch: (RecentSearch) -> Unit,
    onForget: (RecentSearch) -> Unit,
    onClear: (List<RecentSearch>) -> Unit,
    onNarrow: (NarrowWay) -> Unit,
    modifier: Modifier = Modifier,
) = Column(modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()) {
    val (here, others) = remember(recent, scope) {
        if (scope == null) emptyList<RecentSearch>() to recent else recent.partition { it.scope == scope }
    }
    val most = if (look == SearchStart.ROWS) FEW else Int.MAX_VALUE
    // The heading says where the first ones looked.
    Recent(R.string.search_recent_here, here, showsScope = false, most, realm, onSearch, onForget, onClear)
    Recent(R.string.search_recent, others, showsScope = true, most, realm, onSearch, onForget, onClear)
    if (look == SearchStart.ROWS) NarrowBy(scope, onNarrow)
}

/** How many recent searches show at first above the ways to narrow. */
private const val FEW = 4

@Composable
private fun Recent(
    @StringRes heading: Int,
    recent: List<RecentSearch>,
    showsScope: Boolean,
    most: Int,
    realm: RealmState,
    onSearch: (RecentSearch) -> Unit,
    onForget: (RecentSearch) -> Unit,
    onClear: (List<RecentSearch>) -> Unit,
) {
    if (recent.isEmpty()) return
    var showsAll by rememberSaveable { mutableStateOf(false) }
    GroupHeading(stringResource(heading)) {
        TextButton({ onClear(recent) }) { Text(stringResource(R.string.search_recent_clear), style = MaterialTheme.typography.labelLarge) }
    }
    // A row that says there's one more would take as much room as that one.
    val shown = if (showsAll || recent.size <= most + 1) recent else recent.take(most)
    Group {
        for (search in shown) RecentRow(search, showsScope, realm, { onSearch(search) }, { onForget(search) })
        if (shown.size < recent.size) {
            GroupRow(
                stringResource(R.string.search_show_more, recent.size - shown.size),
                icon = R.drawable.ic_chevron_down,
                color = MaterialTheme.colorScheme.primary,
                onClick = { showsAll = true },
            )
        }
    }
}

@Composable
private fun RecentRow(search: RecentSearch, showsScope: Boolean, realm: RealmState, onSearch: () -> Unit, onForget: () -> Unit) {
    val resources = LocalResources.current
    val words = remember(search, showsScope, realm, resources) {
        val within = if (showsScope) search.scope?.toSearch(realm.selfUserId)?.terms.orEmpty() else emptyList()
        (within + search.search.terms).inWords(resources, realm)
    }
    GroupRow(
        words.title,
        Modifier.heightIn(min = 56.dp),
        summary = words.rest,
        lead = { SearchIcon(words.main, realm) },
        onClick = onSearch,
        buttons = {
            AppIconButton(R.drawable.ic_symbol_close, stringResource(R.string.search_recent_remove, words.whole), onForget)
        },
    )
}

/** Ways to narrow a search, as the web app's search suggestions offer. */
@Composable
private fun NarrowBy(scope: Narrow?, onChoose: (NarrowWay) -> Unit) {
    GroupHeading(stringResource(R.string.search_narrow_by))
    Group {
        for (way in NarrowWay.within(scope)) {
            val (name, summary, icon) = when (way) {
                NarrowWay.PERSON -> Triple(R.string.search_person, R.string.search_person_summary, R.drawable.ic_symbol_person)
                NarrowWay.CHANNEL -> Triple(R.string.search_channel_or_topic, null, R.drawable.ic_symbol_tag)
                NarrowWay.HAS -> Triple(R.string.search_has_summary, null, R.drawable.ic_symbol_attach_file)
                NarrowWay.DATE -> Triple(R.string.search_date, null, R.drawable.ic_symbol_calendar_today)
                NarrowWay.MORE -> Triple(R.string.search_more, R.string.search_more_summary, R.drawable.ic_symbol_tune)
            }
            GroupRow(stringResource(name), icon = icon, summary = summary?.let { stringResource(it) }, onClick = { onChoose(way) })
        }
    }
}
