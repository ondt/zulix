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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    @param:AppScope private val appScope: CoroutineScope,
) : ViewModel() {
    val list: StateFlow<OrganizationList?> = organizations.list
    val note: StateFlow<SwitchNote?> = notes.note

    fun dropNote(note: SwitchNote) = notes.drop(note)

    fun open(key: AccountKey) {
        notes.drop()
        viewModelScope.launch { sessions.open(key) }
    }

    /** Logging out deletes them. */
    suspend fun draftCount(key: AccountKey): Int = drafts.count(key)

    fun logOut(account: Account) {
        val key = account.key
        val note = list.value?.takeIf { it.open == key && it.hasSeveral }?.let { SwitchNote.LoggedOut(it.nameOf(account)) }
        notes.drop()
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
    val open: (AccountKey) -> Unit,
    val logOut: (Account) -> Unit,
) {
    val account: Account? get() = list.find(shown)

    /** What it's called where there are others, or null. */
    val name: String? get() = account?.takeIf { list.hasSeveral }?.let(list::nameOf)
}

/** Null in a bubble, which stays in its own. */
val LocalOrganizations = compositionLocalOf<OrganizationsUi?> { null }
