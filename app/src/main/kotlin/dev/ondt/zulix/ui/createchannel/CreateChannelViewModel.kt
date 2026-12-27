package dev.ondt.zulix.ui.createchannel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.ChannelKind
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.home.HomeStates
import dev.ondt.zulix.ui.members.Added
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

/** The form's first page, which it ends with. */
@HiltViewModel
class CreateChannelViewModel @Inject constructor(shown: ShownLogin, private val forms: NewChannelForms, failures: UnseenFailures) :
    ViewModel() {
    class Created(val id: Int, val name: String, val canOpen: Boolean)

    private val login = shown.get()
    private val session = login.session
    val realm: StateFlow<RealmState?> = session.state
    val form = forms.of(login.account)
    private val subscribers = form.subscribers
    val creating = failures.request(viewModelScope, session, R.string.unseen_new_channel)

    var created by mutableStateOf<Created?>(null)
        private set

    /** You wanted to create it without a name. */
    var wasNameMissing by mutableStateOf(false)
        private set

    /** What the server says is another channel's name, which may be one you don't know of. */
    private var refusedName by mutableStateOf<String?>(null)
    val isNameRefused get() = refusedName != null && refusedName.equals(form.name.text.trim().toString(), ignoreCase = true)

    /** What was added when you wanted to create it for nobody. */
    private var addedNobody by mutableStateOf<Pair<List<Added>, Set<Int>>?>(null)
    val lacksSubscribers get() = addedNobody == subscribers.added to subscribers.removed

    /** How many people would be subscribed, if that's to be confirmed. */
    var asksAbout by mutableStateOf<Int?>(null)
        private set

    init {
        // Not saved with the rest, once Android has stopped the app in between.
        subscribers.loadAgain(login)
        viewModelScope.launch { subscribers.follow(realm) }
    }

    fun hasName(): Boolean = form.name.text.isNotBlank().also { wasNameMissing = !it }

    fun create() = create(isConfirmed = false)

    fun confirmMany() {
        asksAbout = null
        create(isConfirmed = true)
    }

    fun forgetMany() {
        asksAbout = null
    }

    private fun create(isConfirmed: Boolean) {
        creating.reset()
        addedNobody = null
        creating.start {
            subscribers.loadAll(session.api)
            val realm = session.state.value ?: return@start
            val ids = withContext(Dispatchers.Default) { subscribers.people(realm).map { it.user.id } }
            when {
                ids.isEmpty() -> addedNobody = subscribers.added to subscribers.removed
                ids.size >= MANY && !isConfirmed -> asksAbout = ids.size
                else -> send(realm, ids)
            }
        }
    }

    private suspend fun send(realm: RealmState, ids: List<Int>) {
        val channel = form.channel(realm, ids)
        val id = try {
            session.api.createChannel(channel)
        } catch (e: ZulipException) {
            if (e.code == ZulipException.CHANNEL_ALREADY_EXISTS) refusedName = channel.name
            throw e
        }
        forms.drop(form)
        // Its event comes at about the same time. A private channel without you may stay hidden.
        val comes = channel.kind != ChannelKind.PRIVATE || realm.selfUserId in ids
        withTimeoutOrNull(if (comes) 5.seconds else 1.seconds) { session.state.first { it?.channel(id) != null } }
        created = Created(id, channel.name, canOpen = session.state.value?.channel(id) != null)
    }

    override fun onCleared() {
        // If it fails after this, it's all still there when the form opens again.
        if (!creating.isRunning) forms.drop(form)
    }

    private companion object {
        /** From how many subscribers on the web app asks first. */
        const val MANY = 50
    }
}

/** For the page with the subscribers. */
@HiltViewModel
class NewChannelSubscribersViewModel @Inject constructor(shown: ShownLogin, forms: NewChannelForms, states: HomeStates) : ViewModel() {
    private val login = shown.get()
    val realm: StateFlow<RealmState?> = login.session.state
    val form = forms.of(login.account)

    /** Everyone and every channel, worked out ahead. */
    val choices = states.picker(login)

    init {
        viewModelScope.launch { form.subscribers.follow(realm) }
    }

    fun add(added: Added) = form.subscribers.add(added, login)

    fun retry(channel: Added.OfChannel) = form.subscribers.load(channel, login)
}
