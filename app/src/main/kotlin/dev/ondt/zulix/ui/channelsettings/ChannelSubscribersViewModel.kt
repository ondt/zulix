package dev.ondt.zulix.ui.channelsettings

import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.home.HomeStates
import dev.ondt.zulix.ui.members.Added
import dev.ondt.zulix.ui.members.AddedPeople
import dev.ondt.zulix.ui.members.Member
import dev.ondt.zulix.ui.members.members
import dev.ondt.zulix.ui.newconversation.Choice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Who is subscribed to a channel, and taking them out of it. */
@HiltViewModel(assistedFactory = ChannelSubscribersViewModel.Factory::class)
class ChannelSubscribersViewModel @AssistedInject constructor(
    @Assisted private val channelId: Int,
    shown: ShownLogin,
    private val unseenFailures: UnseenFailures,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(channelId: Int): ChannelSubscribersViewModel
    }

    private val session = shown.get().session
    val realm: StateFlow<RealmState?> = session.state

    /** Null until the server has told. */
    val subscribers: StateFlow<List<Choice<Member>>?> = combine(
        session.subscribersOf(channelId),
        session.state.filterNotNull().distinctUntilChanged { old, new -> old.users === new.users },
    ) { ids, realm -> ids?.let { realm.members(it, isYouFirst = true) } }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** How asking for them goes. */
    internal val loading = ServerContent(viewModelScope, session.status) { session.findSubscribersOf(channelId) }

    /** Whom the server is asked to unsubscribe, until it has answered. */
    var leaving by mutableStateOf<Set<Int>>(emptySet())
        private set

    init {
        loading.start()
        // Events may be missing since the connection was lost.
        viewModelScope.launch {
            session.status.map { it == ConnectionStatus.LIVE }.distinctUntilChanged().drop(1).filter { it }.collect { loading.load() }
        }
    }

    /** The list changes once the server says so in an event, so only a failure has to be told. */
    fun unsubscribe(channel: Channel, user: User) {
        if (user.id in leaving) return
        leaving += user.id
        val request = unseenFailures.request(viewModelScope, session, R.string.unseen_unsubscribe)
        request.close()
        request.start {
            try {
                if (user.id == realm.value?.selfUserId) {
                    session.unsubscribeFrom(channel.id, channel.name)
                } else {
                    session.api.unsubscribe(channel.name, user.id)
                }
            } finally {
                leaving -= user.id
            }
        }
    }
}

/** Picks whom to subscribe to a channel. */
@HiltViewModel(assistedFactory = AddSubscribersViewModel.Factory::class)
class AddSubscribersViewModel @AssistedInject constructor(
    @Assisted private val channelId: Int,
    saved: SavedStateHandle,
    shown: ShownLogin,
    failures: UnseenFailures,
    states: HomeStates,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(channelId: Int): AddSubscribersViewModel
    }

    private val login = shown.get()
    private val session = login.session
    val realm: StateFlow<RealmState?> = session.state
    val choices = states.picker(login)
    private val before = saved.get<Bundle>(PICKED)?.getString(PICKED)?.let { Json.decodeFromString<Picked>(it) }
    val people = AddedPeople(login.account.userId, emptyList(), before?.people)

    /** Who is subscribed already, as far as that's known. */
    val present: StateFlow<Set<Int>> =
        session.subscribersOf(channelId).map { it.orEmpty() }.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    var tells by mutableStateOf(before?.tells ?: true)

    val adding = failures.request(viewModelScope, session, R.string.unseen_subscribe_others)

    /** What was picked when it came to nobody new. */
    private var addedNobody by mutableStateOf<Pair<List<Added>, Set<Int>>?>(null)
    val lacksPeople get() = addedNobody == people.added to people.removed

    init {
        saved.setSavedStateProvider(PICKED) { Bundle().apply { putString(PICKED, Json.encodeToString(Picked(people.save(), tells))) } }
        people.loadAgain(login)
        viewModelScope.launch { people.follow(realm, present) }
        // Usually known from the page before. If it can't be found out, the server leaves out who is subscribed already.
        ServerContent(viewModelScope, session.status) { session.findSubscribersOf(channelId) }.start()
    }

    fun add(added: Added) = people.add(added, login)

    fun retry(channel: Added.OfChannel) = people.load(channel, login)

    fun subscribe() {
        adding.reset()
        addedNobody = null
        adding.start {
            people.loadAll(session.api)
            val realm = realm.value ?: return@start
            val channel = realm.channel(channelId) ?: return@start
            val ids = withContext(Dispatchers.Default) { people.people(realm, present.value).map { it.user.id } }
            if (ids.isEmpty()) {
                addedNobody = people.added to people.removed
            } else {
                session.api.subscribe(channel.name, ids, tells && ids.size <= realm.newChannelRules.maxTold)
            }
        }
    }

    @Serializable
    private class Picked(val people: AddedPeople.Saved, val tells: Boolean)

    private companion object {
        const val PICKED = "picked"
    }
}
