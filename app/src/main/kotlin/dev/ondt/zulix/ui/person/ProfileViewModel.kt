package dev.ondt.zulix.ui.person

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.home.ChannelTapSettings
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Everything about a person: who they are, and which channels and groups they're in (user_profile.ts). */
@HiltViewModel(assistedFactory = ProfileViewModel.Factory::class)
class ProfileViewModel @AssistedInject constructor(
    @Assisted val userId: Int,
    shown: ShownLogin,
    channelTap: ChannelTapSettings,
    private val unseenFailures: UnseenFailures,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(userId: Int): ProfileViewModel
    }

    private val login = shown.get()
    val session = login.session
    val realm: StateFlow<RealmState?> = session.state
    val status: StateFlow<ConnectionStatus> = session.status
    val presence = session.presence
    val tap = channelTap.tap
    val link: String = login.account.realmUrl.trimEnd('/') + "/#user/$userId"

    /** Null until the server has told. */
    val channelIds: StateFlow<Set<Int>?> = session.channelsOfPeople.map { it[userId] }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), session.channelsOfPeople.value[userId])

    /** How asking for [channelIds] goes. */
    internal val channels =
        ServerContent(viewModelScope, status, Unit.takeIf { channelIds.value != null }) { session.findChannelsOf(userId) }

    /** Opens the keyboard in the message box of [conversation], with [mention] in it, the next time that's on the screen. */
    fun writeIn(conversation: Conversation, mention: String) = login.drafts.writeIn(conversation, mention)

    /** It shows at once, and if the server refuses, a message says so. */
    fun setMuted(isMuted: Boolean) {
        viewModelScope.launch { session.setUserMuted(userId, isMuted) }
    }

    /** What the server is asked to take someone out of, until it has answered. */
    var leaving by mutableStateOf<Set<Any>>(emptySet())
        private set

    fun subscribe(channel: Channel, user: User) = request(R.string.unseen_subscribe) {
        if (user.id == session.state.value?.selfUserId) {
            session.api.subscribe(channel.name)
        } else {
            session.api.subscribe(channel.name, listOf(user.id))
        }
    }

    fun unsubscribe(channel: Channel, user: User) = leave(InChannel(channel.id), R.string.unseen_unsubscribe) {
        if (user.id == session.state.value?.selfUserId) {
            session.unsubscribeFrom(channel.id, channel.name)
        } else {
            session.api.unsubscribe(channel.name, user.id)
        }
    }

    fun addTo(group: UserGroup) = request(R.string.unseen_add_to_group) { session.api.setGroupMember(group.id, userId, isMember = true) }

    fun removeFrom(group: UserGroup) = leave(InGroup(group.id), R.string.unseen_remove_from_group) {
        session.api.setGroupMember(group.id, userId, isMember = false)
    }

    data class InChannel(val id: Int)

    data class InGroup(val id: Int)

    private fun leave(what: Any, failure: Int, ask: suspend () -> Unit) {
        if (what in leaving) return
        leaving += what
        request(failure) {
            try {
                ask()
            } finally {
                leaving -= what
            }
        }
    }

    /** The lists change once the server says so in an event, so only a failure has to be told. */
    private fun request(failure: Int, ask: suspend () -> Unit) {
        val request = unseenFailures.request(viewModelScope, session, failure)
        request.close()
        request.start(ask)
    }
}
