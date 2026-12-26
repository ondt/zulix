package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.ChannelsKind
import dev.ondt.zulix.core.model.IsKind
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.Search
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.TextAction

/**
 * Above the oldest message there is, in place of [LoadingMore]. The Combined feed says more, as in the web app
 * (message_feed_errors.hbs combined-feed-notice): there can be older ones in channels you weren't in.
 */
@Composable
internal fun OldestNote(narrow: Narrow, realm: RealmState, onNavigate: (Screen) -> Unit) {
    if (narrow != Narrow.CombinedFeed) return QuietLine(oldestText(narrow, realm))
    val isGuest = realm.users[realm.selfUserId]?.isGuest == true
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        QuietLine(oldestText(narrow, realm))
        TextAction(stringResource(if (isGuest) R.string.oldest_combined_public_guest else R.string.oldest_combined_public), {
            onNavigate(Screen.Search(search = Search(listOf(SearchTerm.Channels(ChannelsKind.PUBLIC)))))
        })
    }
}

/** That there's nothing older, but only as far as [narrow] can tell. */
@Composable
internal fun oldestText(narrow: Narrow, realm: RealmState): String = when (narrow) {
    is Narrow.InConversation, is Narrow.InChannel -> stringResource(R.string.oldest)
    Narrow.CombinedFeed -> stringResource(R.string.oldest_combined)
    Narrow.AllDirect -> stringResource(R.string.oldest_direct)
    Narrow.Mentions -> stringResource(R.string.oldest_mentions)
    Narrow.Reactions -> stringResource(R.string.oldest_reactions)
    Narrow.Starred -> stringResource(R.string.oldest_starred)
    is Narrow.SentBy -> stringResource(R.string.oldest_in_history)
    is Narrow.Search -> stringResource(if (narrow.search.coversAll) R.string.oldest_results else R.string.oldest_in_history)
}

/** Whether nothing you may read is left out. Searches find only what reached you, unless they're in a channel (filter.ts may_have_incomplete_message_history). */
private val Search.coversAll
    get() = terms.any {
        !it.isNegated && when (it) {
            is SearchTerm.InChannel, is SearchTerm.Channels, is SearchTerm.Dm, is SearchTerm.DmIncluding, is SearchTerm.Mentions -> true
            is SearchTerm.Is -> it.kind != IsKind.RESOLVED
            else -> false
        }
    }
