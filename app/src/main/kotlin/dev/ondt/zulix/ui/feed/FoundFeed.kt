package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Search
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.WhileAwake
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.search.SearchResults
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.delay
import java.io.IOException
import kotlin.time.Duration.Companion.seconds

/**
 * Makes a feed the results of a search, inside the search screen: without a top bar or a text box,
 * and a tap on a message opens it in its conversation.
 */
@Immutable
data class FoundFeed(
    /** False while you're still typing the search, when what comes and goes isn't read. */
    val isReading: Boolean,
    /** You opened one of the messages. */
    val onOpened: () -> Unit,
    val look: SearchResults,
    /** Given what tells the message at the start of the list, or null where the results open by themselves. */
    val onPlace: (() -> Long?) -> Unit,
    /** The message that cards were left at, which are to show only once they're loaded down to it. */
    val leftAt: Long?,
    /** Searches for the same only in this conversation. */
    val onSearchIn: (Conversation) -> Unit,
    /** Searches for something else in place of this. */
    val onSearch: (Search) -> Unit,
    /** Shown when nothing was found. */
    val empty: @Composable (RealmState) -> Unit,
)

/** This topic's name with what a search found in it marked, as in the messages. */
@Composable
internal fun AnnotatedString.withMatches(matches: List<IntRange>): AnnotatedString {
    if (matches.isEmpty()) return this
    val style = SpanStyle(background = ZulixTheme.colors.foundWord)
    return buildAnnotatedString {
        append(this@withMatches)
        for (match in matches) if (match.last < this@withMatches.length) addStyle(style, match.first, match.last + 1)
    }
}

/** Room above the results for the line that says they're loading, so that nothing moves when it goes. */
internal val FoundLineHeight = 4.dp

@Composable
internal fun FoundLoading() {
    val loading = stringResource(R.string.loading)
    WhileAwake { LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = loading }) }
}

/** The first results didn't come. Without a connection the search goes on by itself once it's back. */
@Composable
internal fun FoundFailed(error: Throwable, status: ConnectionStatus, onRetry: () -> Unit) {
    // For the first few seconds nothing knows yet whether it's the phone's connection or the server.
    var isKnown by remember(error) { mutableStateOf(false) }
    LaunchedEffect(error) {
        delay(5.seconds)
        isKnown = true
    }
    when {
        error is IOException && status == ConnectionStatus.WAITING_FOR_NETWORK -> EmptyState(
            R.drawable.ic_symbol_cloud_off,
            stringResource(R.string.search_offline),
            text = stringResource(R.string.search_offline_summary),
        )

        error is IOException && status == ConnectionStatus.LIVE && !isKnown -> FoundLoading()

        error is IOException -> EmptyState(
            R.drawable.ic_symbol_cloud_off,
            stringResource(R.string.search_unreachable),
            text = stringResource(R.string.search_offline_summary),
            action = stringResource(R.string.retry),
            onAction = onRetry,
        )

        else -> EmptyState(
            R.drawable.ic_symbol_error,
            errorMessage(error),
            action = stringResource(R.string.retry),
            onAction = onRetry,
        )
    }
}
