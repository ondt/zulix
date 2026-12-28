package dev.ondt.zulix.ui.channelsettings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.canSeeSettings
import dev.ondt.zulix.core.session.canSubscribeOthers
import dev.ondt.zulix.core.session.canUnsubscribe
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.FormAction
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.NAME
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.RequestErrorBanner
import dev.ondt.zulix.ui.components.ServerContentView
import dev.ondt.zulix.ui.components.channelInText
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.members.AddPeopleList
import dev.ondt.zulix.ui.members.Member
import dev.ondt.zulix.ui.members.MembersPage
import dev.ondt.zulix.ui.person.LeaveChannelDialog

/** Who is subscribed to a channel (the web app's stream_members.hbs). */
@Composable
fun ChannelSubscribersScreen(
    channelId: Int,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: ChannelSubscribersViewModel =
        hiltViewModel<ChannelSubscribersViewModel, ChannelSubscribersViewModel.Factory> { it.create(channelId) },
) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val subscribers by viewModel.subscribers.collectAsStateWithLifecycle()
    val channel = realm.channel(channelId)
    if (channel == null || !realm.canSeeSettings(channel)) {
        // You can't see it anymore, such as after leaving it.
        LaunchedEffect(Unit) { onBack() }
        return
    }
    var leavingId by rememberSaveable { mutableStateOf<Int?>(null) }
    // The same for everyone but you and your bots, so it isn't worked out in each row.
    val canUnsubscribe = remember(channel, realm.users, realm.selfGroupIds) {
        { member: Member -> member is Member.Person && realm.canUnsubscribe(member.user, channel) }
    }
    MembersPage(
        stringResource(R.string.channel_subscribers_of, NAME),
        subscribers,
        realm,
        count = { pluralStringResource(R.plurals.channel_subscribers, it, it) },
        filterHint = stringResource(R.string.channel_filter_subscribers),
        onBack,
        canUnsubscribe,
        onRemove = { leavingId = (it as? Member.Person)?.user?.id },
        isRemoving = { (it as? Member.Person)?.user?.id in viewModel.leaving },
        titleNames = listOf(channelInText(channel)),
        add = if (!channel.isArchived && realm.canSubscribeOthers(channel)) stringResource(R.string.channel_add_subscribers) else null,
        onAdd = { onNavigate(Screen.AddSubscribers(channelId)) },
    ) { ServerContentView(viewModel.loading, Modifier.fillMaxSize(), stringResource(R.string.channel_subscribers_failed)) {} }
    leavingId?.let(realm.users::get)?.let { user ->
        LeaveChannelDialog(channel, user, realm, { leavingId = null }) { viewModel.unsubscribe(channel, user) }
    }
}

/** Picks people, groups and other channels to subscribe to a channel. */
@Composable
fun AddSubscribersScreen(
    channelId: Int,
    onClose: () -> Unit,
    viewModel: AddSubscribersViewModel = hiltViewModel<AddSubscribersViewModel, AddSubscribersViewModel.Factory> { it.create(channelId) },
) {
    val adding = viewModel.adding
    LaunchedEffect(adding.isDone) {
        if (!adding.isDone) return@LaunchedEffect
        if (viewModel.lacksPeople) adding.reset() else onClose()
    }
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val channel = realm.channel(channelId)
    if (channel == null || channel.isArchived || !realm.canSubscribeOthers(channel)) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val choices by viewModel.choices.collectAsStateWithLifecycle()
    val present by viewModel.present.collectAsStateWithLifecycle()
    val people = viewModel.people
    val focusManager = LocalFocusManager.current
    val isBusy = adding.isRunning || (adding.isDone && !viewModel.lacksPeople)
    Scaffold(
        topBar = {
            PageTopBar(stringResource(R.string.channel_add_subscribers), onClose, isForm = true) {
                FormAction(
                    stringResource(R.string.channel_add_subscribers_action),
                    {
                        focusManager.clearFocus()
                        viewModel.subscribe()
                    },
                    enabled = !isBusy,
                    isBusy = isBusy,
                )
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().imePadding()) {
            AddPeopleList(
                people,
                realm,
                choices,
                stringResource(R.string.new_channel_add),
                { count ->
                    when {
                        people.added.isEmpty() -> null
                        people.alreadyIn == 0 -> stringResource(R.string.invite_chosen, count)
                        else -> stringResource(R.string.channel_chosen_and_subscribed, count, people.alreadyIn)
                    }
                },
                viewModel::add,
                viewModel::retry,
                Modifier.weight(1f),
                present = present,
            ) {
                // More of them than the server would tell.
                val isTooMany = (people.people?.size ?: 0) > realm.newChannelRules.maxTold
                Group {
                    GroupSwitch(
                        stringResource(R.string.channel_tell_new_subscribers),
                        viewModel.tells && !isTooMany,
                        { viewModel.tells = it },
                        isEnabled = !isBusy && !isTooMany,
                    )
                }
            }
            val error = when {
                viewModel.lacksPeople && people.added.isEmpty() -> stringResource(R.string.channel_add_nobody)
                viewModel.lacksPeople -> stringResource(R.string.channel_add_all_there)
                else -> adding.error?.let { errorMessage(it) }
            }
            if (error != null) RequestErrorBanner(error)
        }
    }
}
