package dev.ondt.zulix.ui.home

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.topicLink
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.search.toLink
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.LocalHere
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.channel.HomeShortcuts
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.HalfOpenSheet
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.rememberCopy
import dev.ondt.zulix.ui.components.rememberHalfSheetState
import dev.ondt.zulix.ui.components.rememberSheetLeaver
import dev.ondt.zulix.ui.components.rememberStepCloser
import dev.ondt.zulix.ui.feed.GroupPeopleSheet
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.LocalOwnSheets
import dev.ondt.zulix.ui.toScreen
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject

/** A conversation that was held. A topic's link still leads to it after a move if it has a [messageId] of the topic, whichever. */
@Serializable
internal data class HeldConversation(val conversation: Conversation, val messageId: Long?)

private val HeldSaver = Saver<HeldConversation?, String>({ held -> held?.let(Json::encodeToString) }, Json::decodeFromString)

/** The conversation whose sheet is open. */
@Composable
internal fun rememberHeld(): MutableState<HeldConversation?> = rememberSaveable(stateSaver = HeldSaver) { mutableStateOf(null) }

/** What TalkBack calls holding a conversation. */
@get:StringRes
internal val Conversation.menuLabel get() = when (this) {
    is Conversation.Topic -> R.string.recent_topic_menu
    is Conversation.Direct -> R.string.direct_menu
}

/** What a long press on a conversation opens, in a list or on its bar in a feed: a topic's sheet or a direct conversation's. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationSheet(
    held: HeldConversation,
    realm: RealmState,
    onNavigate: (Screen) -> Unit,
    onDismiss: () -> Unit,
    viewModel: ConversationSheetViewModel = hiltViewModel(),
) = when (val conversation = held.conversation) {
    is Conversation.Direct -> DirectSheet(conversation, realm, onNavigate, onDismiss, viewModel)

    is Conversation.Topic -> TopicSheet(
        conversation,
        realm,
        viewModel.link(conversation, held.messageId),
        rememberHalfSheetState(),
        viewModel::setVisibility,
        onMarkRead = { viewModel.markRead(conversation) },
        onNavigate,
        onDismiss,
    )
}

/**
 * What can be done with a direct conversation. The web app has no menu for one: it marks it as read from its count, and
 * offers the rest elsewhere. Who it's with is a step inside the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DirectSheet(
    conversation: Conversation.Direct,
    realm: RealmState,
    onNavigate: (Screen) -> Unit,
    onDismiss: () -> Unit,
    viewModel: ConversationSheetViewModel = hiltViewModel(),
) = HalfOpenSheet(onDismiss) {
    val leave = rememberStepCloser()
    val copy = rememberCopy(R.string.link_copied)
    val isGroup = conversation.otherUserIds.size > 1
    // As it opened. The rows below would move as you go to touch them.
    val hasUnread = remember(conversation) { realm.unreads.count(conversation) > 0 }
    val canAdd = remember(conversation) { viewModel.canAddToHomeScreen() }
    var showsPeople by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 4.dp)) {
        SheetTitle { modifier ->
            val style = MaterialTheme.typography.titleLarge
            ConversationPath(conversation, realm, modifier, maxLines = Int.MAX_VALUE, style, names = conversationName(conversation, realm))
        }
        Group {
            OpenConversationRow(conversation, onNavigate)
            if (hasUnread) {
                GroupRow(
                    stringResource(R.string.mark_all_read),
                    onClick = { leave { viewModel.markRead(conversation) } },
                    icon = R.drawable.ic_symbol_mark_chat_read,
                )
            }
            GroupRow(
                stringResource(if (isGroup) R.string.group_people else R.string.person_open_short),
                onClick = { showsPeople = true },
                icon = if (isGroup) R.drawable.ic_symbol_group else R.drawable.ic_symbol_person,
            )
            GroupRow(
                stringResource(R.string.copy_link_to_conversation),
                onClick = {
                    viewModel.link(conversation)?.let(copy)
                    leave {}
                },
                icon = R.drawable.ic_symbol_link,
            )
            if (canAdd) {
                GroupRow(
                    stringResource(R.string.add_to_home_screen),
                    onClick = { leave { viewModel.addToHomeScreen(conversation) } },
                    icon = R.drawable.ic_symbol_add_to_home_screen,
                )
            }
        }
    }
    if (showsPeople) {
        val back = { showsPeople = false }
        if (isGroup) {
            GroupPeopleSheet(conversation, realm, viewModel.presence, back)
        } else {
            LocalOwnSheets.current(HasSheet.Person(conversation.recipientIds(realm.selfUserId).single(), conversation), back)
        }
    }
}

/** Leads to the [conversation] a sheet is about, unless that's already on screen. */
@Composable
internal fun OpenConversationRow(conversation: Conversation, onNavigate: (Screen) -> Unit) {
    val goTo = rememberSheetLeaver()
    val here = LocalHere.current
    // As it opened, or the row would go before the sheet does.
    val isElsewhere = remember(conversation) { here() != conversation }
    if (isElsewhere) {
        GroupRow(
            stringResource(R.string.action_open_conversation),
            onClick = { goTo { onNavigate(conversation.toScreen()) } },
            icon = R.drawable.ic_symbol_forum,
        )
    }
}

/** What the sheet does to a conversation, wherever it opens. It may be closed by the time the server answers. */
@HiltViewModel
internal class ConversationSheetViewModel @Inject constructor(
    shown: ShownLogin,
    private val unseenFailures: UnseenFailures,
    private val homeShortcuts: HomeShortcuts,
) : ViewModel() {
    private val login = shown.get()
    private val session = login.session

    val presence: StateFlow<Presence?> = session.presence

    fun markRead(conversation: Conversation) = session.markConversationRead(conversation)

    /** After a refusal the icon goes back to what it was. */
    fun setVisibility(topic: Conversation.Topic, visibility: TopicVisibility) {
        val request = unseenFailures.request(viewModelScope, session, R.string.unseen_topic_visibility)
        request.close()
        request.start { session.setTopicVisibility(topic, visibility) }
    }

    fun link(conversation: Conversation, messageId: Long? = null): String? {
        val realm = session.state.value ?: return null
        val url = login.account.realmUrl
        return when (conversation) {
            is Conversation.Direct -> Narrow.InConversation(conversation).toLink(url, realm)

            is Conversation.Topic ->
                topicLink(url, conversation.channelId, realm.channel(conversation.channelId)?.name, conversation.topic, messageId)
        }
    }

    fun canAddToHomeScreen() = homeShortcuts.canAdd()

    fun addToHomeScreen(conversation: Conversation) {
        viewModelScope.launch { homeShortcuts.add(conversation) }
    }
}
