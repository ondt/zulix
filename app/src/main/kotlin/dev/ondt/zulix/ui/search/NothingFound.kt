package dev.ondt.zulix.ui.search

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.IsKind
import dev.ondt.zulix.core.model.Search
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.search.TypedTerm
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.EmptyState

/**
 * Says that nothing was found, and why where that can be told (the web app's narrow_banner.ts).
 * [onSearchPublic] looks in the public channels you aren't in too, where the server only looked
 * through what reached you.
 */
@Composable
internal fun NothingFound(search: Search, realm: RealmState, onSearchPublic: () -> Unit) {
    val mayMissHistory = search.mayMissHistory(realm.selfUserId)
    val twice = search.impossible
    val single = (search.terms.singleOrNull() as? SearchTerm.Is)?.takeIf { !it.isNegated }?.kind?.nothing
    val excluded = search.terms.filterIsInstance<SearchTerm.Words>().filter { !it.isNegated }
        .flatMap { it.text.lowercase().split(' ') }.filter { it in realm.stopWords }.distinct()
    val title = when {
        single != null -> single
        mayMissHistory && twice == null -> R.string.search_nothing_in_history
        else -> R.string.search_nothing
    }
    EmptyState(
        R.drawable.ic_symbol_search,
        stringResource(title),
        text = when {
            twice != null -> stringResource(twice)
            excluded.isNotEmpty() -> stringResource(R.string.search_common_words, excluded.joinToString(", "))
            else -> null
        },
        action = if (mayMissHistory && twice == null) stringResource(R.string.search_public_channels) else null,
        onAction = onSearchPublic,
    )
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

/** Says what's wrong with a [term] that means nothing. */
@Composable
internal fun NotUnderstood(term: TypedTerm) {
    val operand = term.operand
    val text = when {
        operand.isBlank() -> stringResource(R.string.search_bad_unfinished, term.text)

        else -> when (term.operator) {
            "channel" -> stringResource(R.string.search_bad_channel, operand)
            "dm", "dm-including", "sender", "mentions" -> stringResource(R.string.search_bad_person, operand)
            "date" -> stringResource(R.string.search_bad_date, operand)
            "id", "near", "with" -> stringResource(R.string.search_bad_message, operand)
            "has" -> stringResource(R.string.search_bad_value, term.text, "has:link, has:image, has:attachment, has:reaction")
            "channels" -> stringResource(R.string.search_bad_value, term.text, "channels:public, channels:web-public, channels:archived")
            "in" -> stringResource(R.string.search_bad_value, term.text, "in:home, in:all")
            else -> stringResource(R.string.search_bad_value, term.text, IsKind.entries.joinToString(", ") { "is:${it.operand}" })
        }
    }
    EmptyState(R.drawable.ic_exclamation_circle, stringResource(R.string.search_bad), text = text)
}
