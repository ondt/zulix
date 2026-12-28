package dev.ondt.zulix.ui.search

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Search
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.TextWithNames
import dev.ondt.zulix.ui.components.verticalScrollBehindGestureBar
import dev.ondt.zulix.ui.theme.ZulixTheme

/** What's below the chips while nothing is typed: what you last searched for, the ways to narrow the search with what each has, and help. */
@Composable
internal fun StartPage(
    /** Null until read. */
    recent: List<Search>?,
    /** Where the search looks already. */
    scope: List<SearchTerm>,
    realm: RealmState,
    onSearch: (Search) -> Unit,
    onForget: (Search) -> Unit,
    onClear: (List<Search>) -> Unit,
    onNarrow: (NarrowWay) -> Unit,
    modifier: Modifier = Modifier,
) = Column(modifier.verticalScrollBehindGestureBar(rememberScrollState())) {
    // They come above the rest, which would go down for them.
    if (recent == null) return@Column
    val (here, others) = remember(recent, scope) {
        if (scope.isEmpty()) {
            emptyList<Search>() to recent
        } else {
            recent.partition {
                it.terms.size > scope.size && it.terms.containsAll(scope)
            }
        }
    }
    // The heading says where the first ones looked.
    Recent(R.string.search_recent_here, here, scope, realm, onSearch, onForget, onClear)
    Recent(R.string.search_recent, others, emptyList(), realm, onSearch, onForget, onClear)
    NarrowBy(onNarrow)
    var showsHelp by rememberSaveable { mutableStateOf(false) }
    Group {
        GroupRow(stringResource(R.string.filter_help), icon = R.drawable.ic_symbol_question_mark, onClick = { showsHelp = true })
    }
    if (showsHelp) SearchHelpSheet(realm) { showsHelp = false }
}

/** How many recent searches show at first above the ways to narrow. */
private const val FEW = 4

@Composable
private fun Recent(
    @StringRes heading: Int,
    recent: List<Search>,
    scope: List<SearchTerm>,
    realm: RealmState,
    onSearch: (Search) -> Unit,
    onForget: (Search) -> Unit,
    onClear: (List<Search>) -> Unit,
) {
    if (recent.isEmpty()) return
    var showsAll by rememberSaveable { mutableStateOf(false) }
    var isAsking by rememberSaveable { mutableStateOf(false) }
    GroupHeading(stringResource(heading)) {
        TextAction(stringResource(R.string.search_recent_clear), { isAsking = true })
    }
    if (isAsking) {
        QuestionDialog(
            Question.CLEAR_RECENT_SEARCHES,
            stringResource(R.string.search_recent_clear_title),
            stringResource(R.string.search_recent_clear),
            onConfirm = {
                isAsking = false
                onClear(recent)
            },
            onDismiss = { isAsking = false },
        )
    }
    // A row that says there's one more would take as much room as that one.
    val shown = if (showsAll || recent.size <= FEW + 1) recent else recent.take(FEW)
    Group {
        for (search in shown) RecentRow(search, scope, realm, { onSearch(search) }, { onForget(search) })
        if (shown.size < recent.size) {
            GroupRow(
                stringResource(R.string.search_show_more, recent.size - shown.size),
                icon = R.drawable.ic_symbol_keyboard_arrow_down,
                color = MaterialTheme.colorScheme.primary,
                onClick = { showsAll = true },
            )
        }
    }
}

@Composable
private fun RecentRow(search: Search, scope: List<SearchTerm>, realm: RealmState, onSearch: () -> Unit, onForget: () -> Unit) {
    val resources = LocalResources.current
    // The heading says where those looked.
    val follow = ZulixTheme.differences.topicsFollowChannel
    val words = remember(search, scope, realm, resources, follow) { (search.terms - scope.toSet()).inWords(resources, realm, follow) }
    GroupRow(
        Modifier.heightIn(min = 56.dp),
        onClick = onSearch,
        lead = { SearchIcon(words.main, realm) },
        below = words.rest?.let { { TextWithNames(AnnotatedString(it), words.restNames, Modifier.padding(bottom = 6.dp)) } },
        buttons = {
            AppIconButton(R.drawable.ic_symbol_close, stringResource(R.string.search_recent_remove, words.whole), onForget)
        },
    ) {
        TextWithNames(
            AnnotatedString(words.title),
            words.titleNames,
            Modifier.padding(top = 6.dp, bottom = if (words.rest == null) 6.dp else 0.dp),
        )
    }
}

/** Ways to narrow a search, as the web app's search suggestions offer. */
@Composable
private fun NarrowBy(onChoose: (NarrowWay) -> Unit) {
    GroupHeading(stringResource(R.string.search_narrow_by))
    Group {
        for (way in NarrowWay.entries) {
            val summary = when (way) {
                NarrowWay.PERSON -> R.string.search_person_summary
                NarrowWay.CHANNEL -> R.string.search_channel_summary
                NarrowWay.HAS -> R.string.search_has_summary
                NarrowWay.DATE -> R.string.search_date_summary
                NarrowWay.MORE -> R.string.search_more_summary
            }
            GroupRow(stringResource(way.label), icon = way.icon, summary = stringResource(summary), onClick = { onChoose(way) })
        }
    }
}
