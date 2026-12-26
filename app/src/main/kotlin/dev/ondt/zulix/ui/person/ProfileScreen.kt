package dev.ondt.zulix.ui.person

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.collectWithoutUnreads
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.PageTitle
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.barTitle
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.rememberCopy
import dev.ondt.zulix.ui.content.LocalContentEnvironment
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
    taps: ChannelTapSettings,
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
    val taps = taps.taps
    val link: String = login.account.realmUrl.trimEnd('/') + "/#user/$userId"

    /** Null until the server has told. */
    val channelIds: StateFlow<Set<Int>?> = session.channelsOfPeople.map { it[userId] }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), session.channelsOfPeople.value[userId])

    /** How asking for [channelIds] goes. */
    internal val channels =
        ServerContent(viewModelScope, status, Unit.takeIf { channelIds.value != null }) { session.findChannelsOf(userId) }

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
            session.api.unsubscribe(channel.name)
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

private enum class ProfileTab(val label: Int) {
    PROFILE(R.string.profile_tab),
    CHANNELS(R.string.profile_channels),
    GROUPS(R.string.profile_groups),
}

/**
 * Someone's full profile. It's a screen and not a step of their card, as it has three lists of its own, two of them with a
 * field above, and leads on to channels, from which back returns here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    screen: Screen.Profile,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: ProfileViewModel = hiltViewModel<ProfileViewModel, ProfileViewModel.Factory> { it.create(screen.userId) },
) {
    val realm = viewModel.realm.collectWithoutUnreads().value
    val user = realm?.users?.get(screen.userId)?.takeUnless { it.isInaccessible }
    val pager = rememberPagerState { ProfileTab.entries.size }
    val scope = rememberCoroutineScope()
    val environment = LocalContentEnvironment.current
    val copyLink = rememberCopy(R.string.link_copied)
    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        if (user != null) {
                            val opens = Modifier.barTitle(stringResource(R.string.person_open_short), { viewModel.link }) {
                                environment.onOpenPerson(user.id, null)
                            }
                            Row(opens) { PageTitle(user.name, isTab = false) }
                        }
                    },
                    navigationIcon = { AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.back), onBack) },
                    actions = {
                        if (user != null) {
                            if (user.id == realm.selfUserId) {
                                AppIconButton(
                                    R.drawable.ic_symbol_edit,
                                    stringResource(R.string.profile_edit),
                                    { onNavigate(Screen.EditProfile) },
                                )
                            }
                            AppIconButton(
                                R.drawable.ic_symbol_link,
                                stringResource(R.string.profile_copy_link),
                                { copyLink(viewModel.link) },
                            )
                        }
                    },
                )
                if (user != null) {
                    PrimaryTabRow(pager.targetPage, containerColor = MaterialTheme.colorScheme.background) {
                        ProfileTab.entries.forEach { tab ->
                            Tab(
                                pager.targetPage == tab.ordinal,
                                { scope.launch { pager.animateScrollToPage(tab.ordinal) } },
                                text = { Text(stringResource(tab.label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                // Without it the other tabs have the open one's color.
                                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        val bars = padding.behindGestureBar()
        val below = padding.bottomBehind(bars)
        val page = Modifier.padding(bars).fillMaxSize()
        if (realm == null) return@Scaffold
        if (user == null) {
            EmptyState(R.drawable.ic_symbol_person_off, stringResource(R.string.person_not_found), page)
            return@Scaffold
        }
        val presence by viewModel.presence.collectAsStateWithLifecycle(null)
        HorizontalPager(pager, page) {
            when (ProfileTab.entries[it]) {
                ProfileTab.PROFILE -> AboutPerson(user, realm, presence, viewModel, below)
                ProfileTab.CHANNELS -> ProfileChannels(user, realm, viewModel, below, onNavigate)
                ProfileTab.GROUPS -> ProfileGroups(user, realm, viewModel, below)
            }
        }
    }
}

@Composable
private fun AboutPerson(user: User, realm: RealmState, presence: Presence?, viewModel: ProfileViewModel, below: Dp) {
    val environment = LocalContentEnvironment.current
    val copy = rememberCopy()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 16.dp, bottom = below + 4.dp),
        Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            PersonHeader(user, user.avatarUrl, MaterialTheme.colorScheme.background, PROFILE_PICTURE) {
                user.shownPresence { presence?.of(user) }
            }
            if (!user.isDeleted) StatusLine(user.id, realm)
        }
        Group(Modifier.background(MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                PersonFacts(
                    user,
                    realm,
                    realm.profileFields,
                    viewModel.session,
                    presence?.of(user),
                    copy,
                    onOpen = { environment.onOpenPerson(it, null) },
                )
                if (!user.isDeleted) MoreFacts(user, copy)
            }
        }
    }
}

private val PROFILE_PICTURE = 96.dp
