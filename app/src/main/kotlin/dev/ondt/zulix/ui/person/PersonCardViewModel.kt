package dev.ondt.zulix.ui.person

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.ProfileField
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.ui.content.Held
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Whose card is open, and in which [login]. */
class OpenCard(
    val login: SessionState.LoggedIn,
    val userId: Int,
    /** Where the message was that it was opened from, if it was one. */
    val conversation: Conversation?,
    val madeUp: MadeUpPerson? = null,
) {
    val session get() = login.session
}

/**
 * Someone who exists only in the app, with a card like anyone's. [user] isn't among the realm's people, so the card has
 * them and what the [fields] of their profile are with it, and asks the server nothing.
 */
class MadeUpPerson(val user: User, val fields: List<ProfileField>)

/** Which user group's people are open, and in which [login]. [conversation] as in [OpenCard]. */
class OpenGroup(val login: SessionState.LoggedIn, val groupId: Int, val conversation: Conversation?)

/** What cards do, and what a tap or a long press in a message has open, as the screen turns. */
@HiltViewModel
class PersonCardViewModel @Inject constructor() : ViewModel() {
    /** Opened over a screen. One opened from a sheet is a step in that: see [SheetPeople]. */
    var card by mutableStateOf<OpenCard?>(null)

    /** The user group whose people are shown over a screen. */
    var group by mutableStateOf<OpenGroup?>(null)

    /** What's held in a message, whose menu is open over a screen. */
    var held by mutableStateOf<Held?>(null)

    /** Mutes or unmutes who [card] is of. It shows at once, and if the server refuses, a message says so. */
    fun setMuted(card: OpenCard, isMuted: Boolean) {
        viewModelScope.launch { card.session.setUserMuted(card.userId, isMuted) }
    }
}
