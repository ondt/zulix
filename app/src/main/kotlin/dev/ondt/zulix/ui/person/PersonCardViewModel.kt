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
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.data.DraftStore
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Whose card is open, and in the login of which [session]. */
class OpenCard(
    val session: ZulipSession,
    val userId: Int,
    /** Where the message was that it was opened from, if it was one. */
    val conversation: Conversation?,
    val madeUp: MadeUpPerson? = null,
)

/**
 * Someone who exists only in the app, with a card like anyone's. [user] isn't among the realm's people, so the card has
 * them and what the [fields] of their profile are with it, and asks the server nothing.
 */
class MadeUpPerson(val user: User, val fields: List<ProfileField>)

/** Keeps the open card as the screen turns. */
@HiltViewModel
class PersonCardViewModel @Inject constructor(private val drafts: DraftStore) : ViewModel() {
    var card by mutableStateOf<OpenCard?>(null)

    /** Whether you're asked if you really want to mute them. */
    var asksToMute by mutableStateOf(false)

    fun close() {
        asksToMute = false
        card = null
    }

    /** Mutes or unmutes who the open card is of. It shows at once, and if the server refuses, a message says so. */
    fun setMuted(isMuted: Boolean) {
        val card = card ?: return
        viewModelScope.launch { card.session.setUserMuted(card.userId, isMuted) }
    }

    /** Opens the keyboard in [conversation], with [mention] added to what you're writing there. Show it next, unless it shows already. */
    fun writeIn(conversation: Conversation, mention: String = "") = drafts.writeIn(conversation, mention)
}
