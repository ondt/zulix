package dev.ondt.zulix.ui.home

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.store.LinkedConversation
import dev.ondt.zulix.core.store.LinkedConversations
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetLeaver
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.rememberHold
import dev.ondt.zulix.ui.toMessage
import dev.ondt.zulix.ui.toScreen

/**
 * The topics that a topic links to and that link to it, as in the web app's left_sidebar_topic_links_popover.hbs. A tap opens
 * one at the message that's linked, or that has the link.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LinkedConversationsSheet(links: LinkedConversations, realm: RealmState, onNavigate: (Screen) -> Unit, onDismiss: () -> Unit) {
    val title = stringResource(R.string.topic_linked_conversations)
    AppBottomSheet(onDismiss, rememberFullSheetState(), title) {
        val goTo = rememberSheetLeaver()
        val open = { linked: LinkedConversation ->
            goTo { onNavigate(linked.messageId?.let(linked.topic::toMessage) ?: linked.topic.toScreen()) }
        }
        SheetTitle(AnnotatedString(title), below = { Text(stringResource(R.string.topic_links_saved_only)) })
        LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(bottom = 4.dp)) {
            section(R.string.topic_links_to, links.linksTo, realm, open)
            section(R.string.topic_linked_from, links.linkedFrom, realm, open)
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
    item { GroupHeading(stringResource(heading)) }
    groupItems(topics) { linked, shapes ->
        GroupRow(onClick = {
            onOpen(linked)
        }, hold = rememberHold(HasSheet.Talk(linked.topic)), shapes = shapes) { ConversationPath(linked.topic, realm) }
    }
}
