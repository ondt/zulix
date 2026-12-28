package dev.ondt.zulix.ui.feed

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.AppMenu
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.components.SelectionTopBar
import dev.ondt.zulix.ui.components.rememberCopy
import dev.ondt.zulix.ui.compose.composeTarget
import dev.ondt.zulix.ui.invite.rememberShare
import dev.ondt.zulix.ui.widget.rememberCopyText

/** The messages selected in a feed, for doing something with all of them. */
@Stable
class SelectedMessages {
    private var byId by mutableStateOf(emptyMap<Long, Message>())

    /** Whether messages are being selected, which ends with the last one. */
    val isOn: Boolean get() = byId.isNotEmpty()

    /** The oldest first. */
    val messages: List<Message> get() = byId.values.sortedBy { it.id }

    operator fun contains(messageId: Long) = messageId in byId

    fun toggle(message: Message) {
        byId = if (message.id in byId) byId - message.id else byId + (message.id to message)
    }

    fun clear() {
        byId = emptyMap()
    }

    /** Keeps them as they are now among the [loaded] ones, the oldest first, and lets go of those deleted or moved elsewhere. */
    fun follow(loaded: List<Message>) {
        if (!isOn || loaded.isEmpty()) return
        val now = loaded.associateBy { it.id }
        val range = loaded.first().id..loaded.last().id
        val kept = byId.values.mapNotNull { now[it.id] ?: it.takeIf { it.id !in range } }.associateBy { it.id }
        if (kept != byId) byId = kept
    }
}

/** Back ends the selection, and the messages selected are kept as they are [loaded]. */
@Composable
internal fun FollowSelection(selected: SelectedMessages, loaded: List<Message>, isOpen: Boolean) {
    if (!selected.isOn) return
    if (isOpen) BackHandler(onBack = selected::clear)
    LaunchedEffect(selected, loaded) { selected.follow(loaded) }
}

/** What to do with the selected messages, in place of the feed's top bar. Each ends the selection. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MessageSelectionBar(viewModel: FeedViewModel, realm: RealmState) {
    val selected = viewModel.selected
    val messages = selected.messages
    val textOf = rememberTextOfSeveral(realm)
    val copy = rememberCopy()
    val share = rememberShare()
    fun end(action: (List<Message>) -> Unit) = {
        action(messages)
        selected.clear()
    }
    // The color of the bar it stands in for. Material's color for more under it is the one of messages.
    SelectionTopBar(messages.size, selected::clear, containerColor = TopAppBarDefaults.topAppBarColors().containerColor) {
        AppIconButton(R.drawable.ic_symbol_format_quote, stringResource(R.string.action_quote_short), end { viewModel.writing.quote(it) })
        AppIconButton(R.drawable.ic_symbol_content_copy, stringResource(R.string.action_copy), end { copy(textOf(it)) })
        Box {
            var isOpen by remember { mutableStateOf(false) }
            AppIconButton(R.drawable.ic_symbol_more_vert, stringResource(R.string.more_options), { isOpen = true })
            val isStarred = messages.all { it.isStarred }
            AppMenu(
                isOpen,
                { isOpen = false },
                listOfNotNull(
                    MenuAction(
                        stringResource(if (isStarred) R.string.action_unstar else R.string.action_star),
                        if (isStarred) R.drawable.ic_symbol_star_selected else R.drawable.ic_symbol_star,
                        onClick = end { viewModel.setStarred(it, !isStarred) },
                    ),
                    MenuAction(
                        stringResource(R.string.selection_mark_unread),
                        R.drawable.ic_symbol_mark_chat_unread,
                        onClick = end { viewModel.markUnread(it) },
                    ).takeIf { messages.any { it.canMarkUnread(realm) } },
                    MenuAction(
                        stringResource(R.string.action_share_short),
                        R.drawable.ic_symbol_share,
                        onClick = end { share(textOf(it)) },
                    ),
                ),
            )
        }
    }
}

/** The server keeps no unread messages in channels you aren't subscribed to. */
internal fun Message.canMarkUnread(realm: RealmState): Boolean =
    isRead && ((conversation as? Conversation.Topic)?.let { it.channelId in realm.channels } ?: true)

/**
 * The text the web app copies for several messages (copy_messages.ts construct_copy_div): each with its sender, and with the
 * conversation and the date above it where that changes. For a single one, it's only its text.
 */
@Composable
private fun rememberTextOfSeveral(realm: RealmState): (List<Message>) -> String {
    val textOf = rememberCopyText(realm)
    val resources = LocalResources.current
    return remember(textOf, realm, resources) {
        { messages ->
            fun header(message: Message): String {
                val conversation = message.conversation
                val name = composeTarget(conversation, realm)
                val path = if (conversation is Conversation.Direct) "${resources.getString(R.string.recent_dm)} > $name" else name
                return "$path | ${Times.shortDate(Times.day(message.sentAt))}\n"
            }

            fun text(message: Message): String {
                val space = if (message.content.blocks.firstOrNull() is Block.Paragraph) " " else "\n"
                return "${message.senderName}:$space${textOf(message)}"
            }
            val hasSeveral = messages.any { it.conversation != messages.first().conversation }
            messages.singleOrNull()?.let(textOf) ?: messages.mapIndexed { index, message ->
                val isNew = index == 0 || messages[index - 1].conversation != message.conversation
                (if (hasSeveral && isNew) header(message) else "") + text(message)
            }.joinToString("\n\n")
        }
    }
}
