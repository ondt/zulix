package dev.ondt.zulix.ui.invite

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.InvitationFailedException
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.InviteTerms
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.doGuestsSeeEveryone
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.InviteWay
import dev.ondt.zulix.ui.UnseenFailures
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Instant
import kotlin.time.toJavaDuration

/** The page that invites by email or creates a link, with which its form ends. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel(assistedFactory = InviteViewModel.Factory::class)
class InviteViewModel @AssistedInject constructor(
    @Assisted private val way: InviteWay,
    shown: ShownLogin,
    private val forms: InviteForms,
    failures: UnseenFailures,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(way: InviteWay): InviteViewModel
    }

    class Link(val url: String, val role: Int, val expiresAt: Instant?, val message: String)

    private val login = shown.get()
    private val session = login.session
    val realm: StateFlow<RealmState?> = session.state
    val form = forms.of(login.account, way.name)
    val sending = failures.request(
        viewModelScope,
        session,
        if (way == InviteWay.EMAIL) R.string.unseen_invite else R.string.unseen_invite_link,
    )

    /** How many invitations were sent, once that's done. */
    var sentCount by mutableStateOf<Int?>(null)
        private set

    /** The last one created. */
    var link by mutableStateOf<Link?>(null)
        private set

    /** You wanted to send it with a custom expiry that makes no sense. */
    var wasExpiryWrong by mutableStateOf(false)
        private set

    /** What was in the field instead of an address when you wanted to send it: maybe nothing. */
    var wrongText by mutableStateOf<String?>(null)
        private set

    /** How the last try failed for some of the addresses. */
    var failure by mutableStateOf<InvitationFailedException?>(null)
        private set

    /** How many were invited in the last try, though others were refused. */
    var othersSent by mutableIntStateOf(0)
        private set

    private val subscribers = mutableStateMapOf<Int, List<Int>>()

    init {
        viewModelScope.launch {
            val channels = realm.filterNotNull().flatMapLatest { realm -> snapshotFlow { channelsOfGuests(realm) } }.distinctUntilChanged()
            channels.collectLatest { ids ->
                for (id in ids - subscribers.keys) {
                    try {
                        subscribers[id] = session.api.subscribers(id)
                    } catch (_: IOException) {
                    } catch (_: ZulipException) {
                    }
                }
            }
        }
    }

    private fun channelsOfGuests(realm: RealmState): Set<Int> = if (form.role(realm) != User.ROLE_GUEST ||
        realm.doGuestsSeeEveryone
    ) {
        emptySet()
    } else {
        form.channels(realm).mapTo(HashSet()) { it.id }
    }

    /** How many people the guests will see (invite.ts get_guest_visible_users_count). Null until that's known. */
    fun visibleToGuests(realm: RealmState): Int? {
        val people = channelsOfGuests(realm).map { subscribers[it] ?: return null }.flatMapTo(HashSet()) { it }
        return people.count { realm.users[it]?.isBot == false }
    }

    /** Whether leaving would lose something. What a link was already made from isn't lost. */
    val hasWork get() = form.hasWork && link?.message != form.message.text.toString()

    /** False if something is missing, which then shows. */

    fun send(): Boolean {
        val realm = realm.value ?: return true
        if (way == InviteWay.EMAIL) form.finish(isDone = true)
        val rest = form.typed.text.trim().toString()
        val isReady = way == InviteWay.LINK || (form.invitees.isNotEmpty() && rest.isEmpty())
        wrongText = rest.takeUnless { isReady }
        wasExpiryWrong = form.isExpiryWrong
        if (!isReady || wasExpiryWrong) return false
        sending.reset()
        val terms = form.terms(realm)
        when (way) {
            InviteWay.EMAIL -> invite(terms)

            InviteWay.LINK -> sending.start {
                val message = form.message.text.toString()
                val expiresAt = terms.expiresIn?.let { Instant.now() + it.toJavaDuration() }
                link = Link(session.api.createInviteLink(terms), terms.role, expiresAt, message)
            }
        }
        return true
    }

    private fun invite(terms: InviteTerms) {
        val invitees = form.invitees
        failure = null
        form.forgetReasons()
        sending.start {
            try {
                session.api.invite(invitees, terms, form.notifiesYou)
            } catch (e: InvitationFailedException) {
                form.refuse(e)
                othersSent = if (e.isPartlySent) invitees.size - form.invitees.size else 0
                failure = e
                throw e
            }
            forms.drop(form)
            sentCount = invitees.size
        }
    }

    override fun onCleared() {
        // If it fails after this, it's all still there when the form opens again.
        if (!sending.isRunning) forms.drop(form)
    }
}

/** For the form's other pages. */
@HiltViewModel(assistedFactory = InvitePageViewModel.Factory::class)
class InvitePageViewModel @AssistedInject constructor(@Assisted way: InviteWay, shown: ShownLogin, forms: InviteForms) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(way: InviteWay): InvitePageViewModel
    }

    private val login = shown.get()
    val realm: StateFlow<RealmState?> = login.session.state
    val form = forms.of(login.account, way.name)
}
