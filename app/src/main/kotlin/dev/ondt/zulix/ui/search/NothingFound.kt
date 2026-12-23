package dev.ondt.zulix.ui.search

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.IsKind
import dev.ondt.zulix.core.model.Search
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.EmptyState

/**
 * Says that nothing was found, and why where that can be told (the web app's narrow_banner.ts).
 * [onSearchPublic] looks in the public channels you aren't in too, where the server only looked
 * through what reached you. [onRemoveFilters] leaves only the words, if there are both.
 */
@Composable
internal fun NothingFound(search: Search, realm: RealmState, onSearchPublic: () -> Unit, onRemoveFilters: () -> Unit) {
    val twice = search.impossible
    val words = search.terms.filterIsInstance<SearchTerm.Words>().filter { !it.isNegated }.flatMap { it.text.lowercase().split(' ') }
    val excluded = words.filter { it in realm.stopWords }.distinct()
    // Only common words find nothing anywhere.
    val mayMissHistory =
        twice == null && (words.isEmpty() || !realm.stopWords.containsAll(words)) && search.mayMissHistory(realm.selfUserId)
    val hasBoth = search.hasWords && search.terms.any { it !is SearchTerm.Words }
    val single = (search.terms.singleOrNull() as? SearchTerm.Is)?.takeIf { !it.isNegated }?.kind?.nothing
    Column(Modifier.fillMaxSize().semantics { liveRegion = LiveRegionMode.Polite }) {
        EmptyState(
            R.drawable.ic_symbol_search,
            stringResource(single ?: R.string.search_nothing),
            text = when {
                twice != null -> stringResource(twice)
                excluded.isNotEmpty() -> stringResource(R.string.search_common_words, excluded.joinToString(", "))
                mayMissHistory -> stringResource(R.string.search_nothing_in_history)
                else -> null
            },
            action = when {
                mayMissHistory -> stringResource(R.string.search_public_channels)
                hasBoth -> stringResource(R.string.search_remove_filters)
                else -> null
            },
            onAction = if (mayMissHistory) onSearchPublic else onRemoveFilters,
            secondAction = if (mayMissHistory && hasBoth) stringResource(R.string.search_remove_filters) else null,
            onSecondAction = onRemoveFilters,
        )
    }
}

/** What no message can fit: a message has one channel, topic and sender. */
private val Search.impossible: Int?
    @StringRes get() {
        val wanted = terms.filter { !it.isNegated }
        return when {
            wanted.count { it is SearchTerm.InChannel } > 1 -> R.string.search_two_channels
            wanted.count { it is SearchTerm.Topic } > 1 -> R.string.search_two_topics
            wanted.count { it is SearchTerm.Sender } > 1 -> R.string.search_two_senders
            else -> null
        }
    }

private val IsKind.nothing: Int?
    @StringRes get() = when (this) {
        IsKind.STARRED -> R.string.search_nothing_starred
        IsKind.MENTIONED -> R.string.search_nothing_mentioned
        IsKind.DM -> R.string.search_nothing_direct
        IsKind.UNREAD -> R.string.search_nothing_unread
        IsKind.FOLLOWED -> R.string.search_nothing_followed
        IsKind.MUTED -> R.string.search_nothing_muted
        IsKind.RESOLVED -> R.string.search_nothing_resolved
        IsKind.ALERTED -> null
    }
