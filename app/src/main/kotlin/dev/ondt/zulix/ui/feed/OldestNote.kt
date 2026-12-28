package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.ChannelsKind
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.Search
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.model.toSearch
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.TextWithLink
import dev.ondt.zulix.ui.content.LocalContentEnvironment

/**
 * Above the oldest message there is, in place of [LoadingMore]. As in the web app (message_feed_errors.hbs), it leads on to
 * the public channels where there can be older ones that never reached you: from the Combined feed to all their messages,
 * from a search to the same search in them, which [onSearch] starts. With [isLimited], older ones exist, but not in the
 * organization's plan.
 */
@Composable
internal fun OldestNote(narrow: Narrow, realm: RealmState, isLimited: Boolean, onSearch: (Search) -> Unit) {
    val search = narrow.toSearch(realm.selfUserId)
    val isGuest = realm.users[realm.selfUserId]?.isGuest == true
    val (label, wider) = when {
        narrow == Narrow.CombinedFeed ->
            (if (isGuest) R.string.oldest_combined_public_guest else R.string.oldest_combined_public) to
                Search(listOf(SearchTerm.Channels(ChannelsKind.PUBLIC)))

        search.mayMissHistory(realm.selfUserId) ->
            (if (isGuest) R.string.search_public_channels_guest else R.string.search_public_channels) to search.inPublicChannels()

        else -> return if (isLimited) LimitedNote() else QuietLine(oldestText(narrow, realm))
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (isLimited) LimitedNote() else QuietLine(oldestText(narrow, realm))
        TextAction(stringResource(label), { onSearch(wider) })
    }
}

/** That the organization's plan leaves out what's older (message_feed_errors.hbs .history-limited-box). */
@Composable
private fun LimitedNote() {
    val open = LocalContentEnvironment.current.onOpenLink
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        Alignment.CenterVertically,
    ) {
        AppIcon(R.drawable.ic_symbol_error, size = 20.dp, tint = color)
        TextWithLink(
            stringResource(R.string.history_limited),
            stringResource(R.string.history_limited_link),
            { open("/plans/") },
            Modifier.weight(1f, fill = false),
            color,
            MaterialTheme.typography.bodySmall,
        )
    }
}

/** That there's nothing older, but only as far as [narrow] can tell. */
@Composable
private fun oldestText(narrow: Narrow, realm: RealmState): String = when (narrow) {
    is Narrow.InConversation, is Narrow.InChannel -> stringResource(R.string.oldest)

    Narrow.CombinedFeed -> stringResource(R.string.oldest_combined)

    Narrow.AllDirect -> stringResource(R.string.oldest_direct)

    Narrow.Mentions -> stringResource(R.string.oldest_mentions)

    Narrow.Reactions -> stringResource(R.string.oldest_reactions)

    Narrow.Starred -> stringResource(R.string.oldest_starred)

    is Narrow.SentBy -> stringResource(R.string.oldest_in_history)

    is Narrow.Search -> stringResource(
        if (narrow.search.mayMissHistory(realm.selfUserId)) R.string.oldest_in_history else R.string.oldest_results,
    )
}
