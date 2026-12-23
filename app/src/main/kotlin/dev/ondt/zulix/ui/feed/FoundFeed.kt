package dev.ondt.zulix.ui.feed

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.theme.ZulixTheme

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
    /** Shown when nothing was found. */
    val empty: @Composable (RealmState) -> Unit,
)

/** This topic's name with what a search found in it marked, as in the messages. */
@Composable
internal fun AnnotatedString.withMatches(matches: List<IntRange>): AnnotatedString {
    if (matches.isEmpty()) return this
    val colors = ZulixTheme.colors
    val style = SpanStyle(background = colors.alertWord, color = colors.alertWordText)
    return buildAnnotatedString {
        append(this@withMatches)
        for (match in matches) if (match.last < this@withMatches.length) addStyle(style, match.first, match.last + 1)
    }
}
