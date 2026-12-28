package dev.ondt.zulix.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.content.LocalContentEnvironment

/**
 * What the web app's top bar says beside a view's title (message_view_header.ts, filter.ts get_description), with the page of the
 * help center it links to.
 */
enum class ViewAbout(@param:StringRes val description: Int, val help: String, val link: String) {
    INBOX(R.string.inbox_about, "/help/inbox", "/#inbox"),
    RECENT(R.string.recent_about, "/help/recent-conversations", "/#recent"),
    COMBINED(R.string.combined_feed_about, "/help/combined-feed", "/#feed"),
    MENTIONS(R.string.mentions_about, "/help/view-your-mentions", "/#narrow/is/mentioned"),
    STARRED(R.string.starred_about, "/help/star-a-message#view-your-starred-messages", "/#narrow/is/starred"),
    REACTIONS(R.string.reactions_about, "/help/emoji-reactions", "/#narrow/has/reaction/sender/me"),
}

/**
 * The [title] of a view in a top bar, which [content] draws with the modifier it gets. As with every title there, a tap opens
 * what's about it, and holding it copies its link. Without an [about] it does nothing.
 */
@Composable
internal fun ViewTitle(title: String, about: ViewAbout?, content: @Composable (Modifier) -> Unit) {
    if (about == null) return content(Modifier)
    var isOpen by rememberSaveable(about) { mutableStateOf(false) }
    val link = absoluteUrl(about.link)
    content(Modifier.barTitle(stringResource(R.string.view_about), { link }) { isOpen = true })
    if (!isOpen) return
    // The bar's title has a text style of its own.
    CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.bodyLarge) {
        ViewAboutSheet(title, about) { isOpen = false }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ViewAboutSheet(title: String, about: ViewAbout, onDismiss: () -> Unit) =
    AppBottomSheet(onDismiss, rememberFullSheetState(), title) {
        val open = LocalContentEnvironment.current.onOpenLink
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            SheetTitle(
                AnnotatedString(title),
                below = { Box(Modifier.padding(top = 4.dp)) { Text(stringResource(about.description)) } },
            )
            Group {
                GroupRow(stringResource(R.string.learn_more), icon = R.drawable.ic_symbol_open_in_new, onClick = { open(about.help) })
            }
        }
    }
