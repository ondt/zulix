package dev.ondt.zulix.ui.search

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.IsKind
import dev.ondt.zulix.core.model.Search
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.LocalDebugOptions
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.NAME
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.TextActionInset
import dev.ondt.zulix.ui.components.TextWithNames
import dev.ondt.zulix.ui.components.channelInText
import dev.ondt.zulix.ui.components.verticalScrollBehindGestureBar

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
    onWiden: (List<SearchTerm>) -> Unit,
    modifier: Modifier = Modifier,
) = Column(modifier.verticalScrollBehindGestureBar(rememberScrollState())) {
    // They come above the rest, which would go down for them.
    if (recent == null) return@Column
    scope.wider(realm)?.let { wider ->
        Group {
            GroupRow(
                onClick = { onWiden(wider) },
                lead = { AppIcon(R.drawable.ic_symbol_search) },
            ) {
                val channel = (wider.single() as? SearchTerm.InChannel)?.let { realm.channel(it.channelId) }
                if (channel == null) {
                    Text(stringResource(R.string.search_all_direct))
                } else {
                    TextWithNames(AnnotatedString(stringResource(R.string.search_in_channel, NAME)), listOf(channelInText(channel)))
                }
            }
        }
    }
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
    Recent(R.string.search_recent_here, here, scope, realm, onSearch, onForget, onClear, isLast = others.isEmpty())
    Recent(R.string.search_recent, others, emptyList(), realm, onSearch, onForget, onClear)
    NarrowBy(onNarrow)
    var showsHelp by rememberSaveable { mutableStateOf(false) }
    Group {
        GroupRow(stringResource(R.string.filter_help), icon = R.drawable.ic_symbol_question_mark, onClick = { showsHelp = true })
    }
    if (showsHelp) SearchHelpSheet(realm) { showsHelp = false }
}

/**
 * What else you may want to search from a conversation: all of its channel, or all direct messages (search_suggestion.ts
 * suggestions_for_empty_search_query). Null for anything but a conversation.
 */
private fun List<SearchTerm>.wider(realm: RealmState): List<SearchTerm>? {
    val first = firstOrNull()
    return when {
        size == 2 && first is SearchTerm.InChannel && last() is SearchTerm.Topic ->
            listOf(first).takeIf { realm.channel(first.channelId) != null }

        size == 1 && first is SearchTerm.Dm -> listOf(SearchTerm.Is(IsKind.DM))

        else -> null
    }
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
    isLast: Boolean = true,
) {
    if (recent.isEmpty()) return
    var showsAll by rememberSaveable { mutableStateOf(false) }
    var isAsking by rememberSaveable { mutableStateOf(false) }
    // This room above is the button's too, which is higher than the heading.
    GroupHeading(stringResource(heading), Modifier.padding(top = GroupMargin)) {
        HeadingAction(stringResource(R.string.search_recent_clear)) { isAsking = true }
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
    val look = LocalDebugOptions.current.recentSearchesLook
    Group(bottomMargin = if (isLast) GroupMargin else 0.dp) {
        for (search in shown) {
            key(search) { RecentRow(search, scope, realm, look, { onSearch(search) }, { onForget(search) }) }
        }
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

/**
 * A text button at the end of a [GroupHeading] that doesn't make it higher. All 48 dp for a finger are above the rows below: 12 of
 * them are over the heading.
 */
@Composable
private fun HeadingAction(text: String, onClick: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    val touch = Modifier.layout { measurable, constraints ->
        val content = measurable.measure(constraints.copy(minHeight = 48.dp.roundToPx(), maxHeight = Constraints.Infinity))
        val height = 36.dp.roundToPx()
        layout(content.width, height) { content.place(0, height - content.height) }
    }
    Box(
        touch.clickable(interactions, indication = null, role = Role.Button, onClick = onClick).semantics { contentDescription = text },
        Alignment.BottomCenter,
    ) {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            // It shows the presses of the whole area, which is the one that has the focus and what TalkBack reads.
            TextButton(
                onClick,
                ButtonDefaults.shapes(),
                Modifier.focusProperties { canFocus = false }.clearAndSetSemantics {}.heightIn(min = 36.dp),
                contentPadding = PaddingValues(horizontal = TextActionInset),
                interactionSource = interactions,
            ) { Text(text) }
        }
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
