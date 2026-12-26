package dev.ondt.zulix.ui.home

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.store.LinkedConversation
import dev.ondt.zulix.core.store.LinkedConversations
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.PlainRow
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.ServerContentView
import dev.ondt.zulix.ui.components.SheetHeading
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetCloser
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.rememberHold

/**
 * The topics that a topic links to and that link to it, as in the web app's left_sidebar_topic_links_popover.hbs. A tap opens
 * one at the message that's linked, or that has the link.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LinkedConversationsSheet(
    links: ServerContent<LinkedConversations>,
    realm: RealmState,
    onNavigate: (Screen) -> Unit,
    onDismiss: () -> Unit,
) {
    val title = stringResource(R.string.topic_linked_conversations)
    AppBottomSheet(onDismiss, rememberFullSheetState(), title, isReady = links.isAnswered) {
        val close = rememberSheetCloser()
        val open = { linked: LinkedConversation ->
            close { onNavigate(Screen.Feed(Narrow.InConversation(linked.topic), linked.messageId)) }
        }
        SheetTitle(AnnotatedString(title), below = { Text(stringResource(R.string.topic_links_saved_only)) })
        ServerContentView(
            links,
            Modifier.weight(1f, fill = false).fillMaxWidth(),
            stringResource(R.string.topic_links_failed),
            isCompact = true,
        ) {
            if (it.linksTo.isEmpty() && it.linkedFrom.isEmpty()) {
                Text(
                    stringResource(R.string.topic_links_none),
                    Modifier.padding(start = SheetMargin, end = SheetMargin, bottom = SheetMargin),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyColumn(contentPadding = PaddingValues(bottom = 8.dp)) {
                    section(R.string.topic_links_to, it.linksTo, realm, open)
                    section(R.string.topic_linked_from, it.linkedFrom, realm, open)
                }
            }
        }
    }
}

private fun LazyListScope.section(
    @StringRes heading: Int,
    topics: List<LinkedConversation>,
    realm: RealmState,
    onOpen: (LinkedConversation) -> Unit,
) {
    if (topics.isEmpty()) return
    item { SheetHeading(heading) }
    items(topics) { linked ->
        PlainRow({ onOpen(linked) }, hold = rememberHold(HasSheet.Talk(linked.topic))) { ConversationPath(linked.topic, realm) }
    }
}
