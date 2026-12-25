package dev.ondt.zulix.ui.organizations

import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.scopes.ActivityRetainedScoped
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.AppScope
import dev.ondt.zulix.data.DraftStores
import dev.ondt.zulix.data.OrganizationList
import dev.ondt.zulix.data.Organizations
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.ui.LeftScreens
import dev.ondt.zulix.ui.home.AfterSwitch
import dev.ondt.zulix.ui.home.Opening
import dev.ondt.zulix.ui.home.OpeningSettings
import dev.ondt.zulix.ui.home.StartOn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What to tell after another organization has opened. */
sealed interface SwitchNote {
    /** Something from outside the app opened [here], and [back] was open before. */
    data class Opened(val here: AccountKey, val back: AccountKey) : SwitchNote

    data class LoggedOut(val organization: String) : SwitchNote
}

@ActivityRetainedScoped
class SwitchNotes @Inject constructor() {
    private val _note = MutableStateFlow<SwitchNote?>(null)
    val note: StateFlow<SwitchNote?> = _note.asStateFlow()

    fun tell(note: SwitchNote) {
        _note.value = note
    }

    /** Only if it's still [note], or whatever it is. */
    fun drop(note: SwitchNote? = _note.value) {
        _note.compareAndSet(note, null)
    }
}

@HiltViewModel
class OrganizationsViewModel @Inject constructor(
    organizations: Organizations,
    private val sessions: SessionManager,
    private val drafts: DraftStores,
    private val notes: SwitchNotes,
    private val opening: OpeningSettings,
    @param:AppScope private val appScope: CoroutineScope,
) : ViewModel() {
    val list: StateFlow<OrganizationList?> = organizations.list
    val note: StateFlow<SwitchNote?> = notes.note

    fun dropNote(note: SwitchNote) = notes.drop(note)

    /** Whether the account that opens next is one you switch to, which [Opening.afterSwitch] is for. */
    private var isSwitching = false

    /** Back to an account, where you left it. */
    fun open(key: AccountKey) {
        notes.drop()
        isSwitching = false
        viewModelScope.launch { sessions.open(key) }
    }

    /** Opens an account chosen among all. */
    fun switchTo(key: AccountKey) {
        open(key)
        isSwitching = true
    }

    /** Whether [newStart] knows what was chosen. */
    val isReady: StateFlow<Boolean> =
        opening.choice.map { it != null }.stateIn(viewModelScope, SharingStarted.Eagerly, opening.choice.value != null)

    /**
     * Asked once as [account] opens after another, or as the app starts ([isFirst]): where it starts over, or null if it's to be
     * as you left it, or as usual without any screens.
     */
    fun newStart(account: AccountKey, hasScreens: Boolean, isFirst: Boolean): NewStart? {
        val choice = opening.choice.value ?: Opening()
        val returns = choice.start == StartOn.LastScreens
        if (isFirst) return if (returns) lastScreens(account, isFirst = true) else null
        if (!isSwitching) return null
        isSwitching = false
        return when {
            choice.afterSwitch == AfterSwitch.SAME_TAB -> NewStart(opening.latestTab)
            choice.afterSwitch == AfterSwitch.START && !returns -> NewStart(null)
            hasScreens -> null
            else -> lastScreens(account, isFirst = false)
        }
    }

    /** From an earlier run of the app. You switch organizations on More, so that isn't where you left one, unless something was open above it. */
    private fun lastScreens(account: AccountKey, isFirst: Boolean): NewStart {
        val tab = opening.lastTab(account)
        val left = opening.lastScreens(account)
        return NewStart(tab?.view, left, isOnMore = tab?.isOnMore == true && (isFirst || (left?.screens?.size ?: 0) > 1))
    }

    /** For a later run of the app. */
    fun keepScreens(account: AccountKey, screens: LeftScreens) = opening.onScreens(account, screens)

    /** Logging out deletes them. */
    suspend fun draftCount(key: AccountKey): Int = drafts.count(key)

    fun logOut(account: Account) {
        val key = account.key
        val note = list.value?.takeIf { it.open == key && it.hasSeveral }?.let { SwitchNote.LoggedOut(it.nameOf(account)) }
        notes.drop()
        // Another one opens, if there is one.
        isSwitching = note != null
        // The screen goes before the server knows.
        appScope.launch { sessions.logOut(key) { note?.let(notes::tell) } }
    }
}

/** For the screens of one organization. */
@Stable
class OrganizationsUi(
    val list: OrganizationList,
    /** Whose screens these are. Another one can be open already while they're still there. */
    private val shown: AccountKey?,
    /** Opens the sheet with all of them. */
    val openList: () -> Unit,
    /** Goes back to one, where you left it. */
    val open: (AccountKey) -> Unit,
    val logOut: (Account) -> Unit,
) {
    val account: Account? get() = list.find(shown)

    /** What it's called where there are others, or null. */
    val name: String? get() = account?.takeIf { list.hasSeveral }?.let(list::nameOf)
}

/** Null in a bubble, which stays in its own. */
val LocalOrganizations = compositionLocalOf<OrganizationsUi?> { null }
