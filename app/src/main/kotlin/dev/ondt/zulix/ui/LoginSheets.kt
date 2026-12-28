package dev.ondt.zulix.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.ui.channel.ChannelSheet
import dev.ondt.zulix.ui.feed.UserGroupSheet
import dev.ondt.zulix.ui.home.ConversationSheet
import dev.ondt.zulix.ui.home.FolderSheet
import dev.ondt.zulix.ui.home.HeldConversation
import dev.ondt.zulix.ui.invite.InviteSheet
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.OpenCard
import dev.ondt.zulix.ui.person.OwnSheets
import dev.ondt.zulix.ui.person.PersonCardSheet
import dev.ondt.zulix.ui.person.PersonCardViewModel
import dev.ondt.zulix.ui.search.SearchHelpSheet

/**
 * The sheets of what [login] has. Their view models find it as the login of the view model store they're composed with. [here]
 * is the conversation on screen, if any, and [realm] needs no unread messages.
 */
@Composable
internal fun rememberOwnSheets(
    login: SessionState.LoggedIn,
    realm: () -> RealmState?,
    people: PersonCardViewModel,
    here: @Composable () -> () -> Conversation?,
    onNavigate: (Screen) -> Unit,
): OwnSheets = remember(login) {
    { shown, onDismiss ->
        when (shown) {
            is HasSheet.Person -> realm()?.let {
                val card = remember(shown) { OpenCard(login, shown.userId, shown.conversation) }
                PersonCardSheet(card, it, here(), people, onNavigate, onDismiss)
            }

            is HasSheet.Group -> realm()?.let {
                UserGroupSheet(shown.groupId, shown.conversation, it, login.session.presence, onNavigate, onDismiss)
            }

            // These go by what's unread.
            is HasSheet.InChannel -> login.session.state.collectAsStateWithLifecycle().value?.let {
                ChannelSheet(shown.channelId, it, onNavigate, onDismiss)
            }

            is HasSheet.Folder -> login.session.state.collectAsStateWithLifecycle().value?.let {
                FolderSheet(shown.folderId, it, onDismiss)
            }

            is HasSheet.Talk -> login.session.state.collectAsStateWithLifecycle().value?.let {
                ConversationSheet(HeldConversation(shown.conversation, messageId = null), it, onNavigate, onDismiss)
            }

            HasSheet.Inviting -> realm()?.let { InviteSheet(it, onNavigate, onDismiss) }

            HasSheet.SearchOperators -> realm()?.let { SearchHelpSheet(it, onDismiss) }
        }
    }
}
