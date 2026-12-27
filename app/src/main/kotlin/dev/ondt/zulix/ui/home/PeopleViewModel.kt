package dev.ondt.zulix.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.PeopleAround
import dev.ondt.zulix.core.session.PeopleList
import dev.ondt.zulix.core.session.PeopleSection
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.Unreads
import dev.ondt.zulix.core.session.canRead
import dev.ondt.zulix.core.session.peopleList
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.newconversation.Choice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** What the order of the people is for. Anything else that happens only changes the rows where they are. */
data class PeopleAsked(val visit: Int, val query: String, val showsOffline: Boolean)

data class ShownPeople(val asked: PeopleAsked, val list: PeopleList)

/**
 * The list of people, [from] a feed or by itself. Who comes online would move others under the finger, so while the list shows, its
 * order stays as it was when it opened. It's sorted again when you come back to its tab or tap that again, type, change what it shows,
 * or return to the app after everyone's presence got too old.
 */
@HiltViewModel(assistedFactory = PeopleViewModel.Factory::class)
class PeopleViewModel @AssistedInject constructor(
    @Assisted from: Narrow?,
    shown: ShownLogin,
    states: HomeStates,
    private val settings: TabFilterSettings,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(from: Narrow?): PeopleViewModel
    }

    private val login = shown.get()
    private val session = login.session
    private val picker = states.picker(login)

    val realm: StateFlow<RealmState?> = session.state
    val status: StateFlow<ConnectionStatus> = session.status
    val presence: StateFlow<Presence?> = session.presence
    val lastActive: StateFlow<Map<Int, Instant>> = session.lastActive
    val unreads: Flow<Unreads?> = session.state.map { it?.unreads }.distinctUntilChanged()

    val filter = ListFilter()

    /** Null for a moment at startup. */
    val view: StateFlow<PeopleView?> = settings.people(login.account, viewModelScope)

    /** Whether the View sheet is open. */
    var isViewOpen by mutableStateOf(false)

    private val around = from?.let(::PeopleAround)
    private val channelId = around?.channelId

    /** Finds out who is in the channel. */
    val finding: ServerContent<Unit>? = channelId?.let { ServerContent(viewModelScope, status) { session.findSubscribersOf(it) } }
    private val subscribers: StateFlow<Set<Int>?> =
        channelId?.let { session.subscribersOf(it).stateIn(viewModelScope, SharingStarted.Eagerly, null) } ?: MutableStateFlow(null)

    private val visit = MutableStateFlow(0)
    private val _people = MutableStateFlow<ShownPeople?>(null)

    /** Null until who is around is known, which it usually is. */
    val people: StateFlow<ShownPeople?> = _people.asStateFlow()

    /** What the list that shows was made of. */
    private class Sorted(
        val asked: PeopleAsked,
        val realm: RealmState,
        val listed: List<User>,
        val presence: Presence?,
        val writers: Set<Int>,
    )

    @Volatile
    private var sorted: Sorted? = null
    private var isLeft = true
    private var stoppedAt: TimeMark? = null

    init {
        viewModelScope.launch(Dispatchers.Default) {
            val asked = combine(
                visit,
                // The filter is made while composing, and other threads see it only once that's applied.
                snapshotFlow { filter.text }.flowOn(Dispatchers.Main),
                view.filterNotNull().map { it.showsOffline }.distinctUntilChanged(),
                ::PeopleAsked,
            )
            combine(asked, subscribers.map { it != null }.distinctUntilChanged()) { asked, _ -> asked }.collectLatest(::sort)
        }
        if (channelId != null) {
            viewModelScope.launch {
                val realm = realm.filterNotNull().first()
                if (realm.channel(channelId)?.let(realm::canRead) != true) return@launch
                finding?.start()
                // What happened while it was disconnected is unknown.
                status.drop(1).filter { it == ConnectionStatus.LIVE }.collect { if (finding?.value != null) finding.load() }
            }
        }
    }

    private suspend fun sort(asked: PeopleAsked) {
        val before = sorted
        // Only the channel's people have come. The others stay in the same order.
        if (before?.asked == asked) return show(before)
        val realm = realm.filterNotNull().first()
        val listed = picker.filterNotNull().first().people.people()
        val isUnreachable = status.value == ConnectionStatus.RECONNECTING || status.value == ConnectionStatus.WAITING_FOR_NETWORK
        val isComing = !realm.isPresenceOff && !isUnreachable && before == null
        val presence = presence.value ?: if (isComing) withTimeoutOrNull(PRESENCE_WAIT) { presence.filterNotNull().first() } else null
        show(Sorted(asked, realm, listed, presence, writers()))
    }

    private fun show(now: Sorted) {
        sorted = now
        val around = around?.copy(writers = now.writers, subscribers = subscribers.value)
        val list = now.realm.peopleList(now.listed, now.presence, around, now.asked.query, now.asked.showsOffline)
        _people.value = ShownPeople(now.asked, list)
    }

    private fun List<Choice<User>>.people() = mapNotNull { choice -> choice.value.takeIf { !it.isBot } }

    private fun writers(): Set<Int> =
        (around?.narrow as? Narrow.InConversation)?.let { session.store.senders.value[it.conversation] }.orEmpty().toSet()

    /** The list shows or is about to, maybe again from under something opened over it. */
    fun onShown() {
        if (isLeft && sorted != null) sortAgain()
        isLeft = false
    }

    /** The list was left for another tab, rather than for something opened from it. */
    fun onLeft() {
        isLeft = true
    }

    fun sortAgain() = visit.update { it + 1 }

    fun onAppStopped() {
        stoppedAt = TimeSource.Monotonic.markNow()
    }

    fun onAppStarted() {
        val away = stoppedAt?.elapsedNow() ?: return
        stoppedAt = null
        if (away < (realm.value?.presenceOfflineAfter ?: return)) return
        viewModelScope.launch {
            // Later, you may already be about to tap someone.
            withTimeoutOrNull(RETURN_WAIT) { presence.drop(1).filterNotNull().first() } ?: return@launch
            sortAgain()
        }
    }

    suspend fun findPresenceHistory() = session.findPresenceHistory()

    fun change(change: (PeopleView) -> PeopleView) = settings.changePeople(login.account, change)

    fun fold(section: PeopleSection, isFolded: Boolean) =
        change { it.copy(folded = if (isFolded) it.folded + section else it.folded - section) }

    private companion object {
        /** Without an answer by then, they are listed by name. */
        val PRESENCE_WAIT = 3.seconds
        val RETURN_WAIT = 1.seconds
    }
}
