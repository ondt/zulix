package dev.ondt.zulix.ui.newconversation

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.MorphSpot
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.AppMenu
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.menuColor
import dev.ondt.zulix.ui.components.onHold
import dev.ondt.zulix.ui.morphSpot
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class ComposeMenuViewModel @Inject constructor(shown: ShownLogin) : ViewModel() {
    private val login = shown.get()

    /** How many drafts there are. */
    val drafts: StateFlow<Int> = login.drafts.drafts.map { it.listed.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), login.drafts.drafts.value.listed.size)

    /** Whether a topic can start in the channel with [channelId], or in any without one. */
    fun canStartTopic(channelId: Int?): Boolean {
        val realm = login.session.state.value ?: return false
        val channels = if (channelId == null) realm.channels.values else listOfNotNull(realm.channel(channelId))
        return channels.any(realm::isForNewTopic)
    }
}

/**
 * Gives the [button] that starts a message a menu when it's held. New screens grow out of [spot], which is the button's, as
 * after a tap. In a channel, a new topic is for the one with [channelId].
 */
@Composable
internal fun WithComposeMenu(
    spot: MorphSpot,
    onNavigate: (Screen) -> Unit,
    channelId: Int? = null,
    button: @Composable (Modifier) -> Unit,
) = Box {
    var isOpen by remember { mutableStateOf(false) }
    // Nothing of the menu is there before the first hold.
    var wasOpened by remember { mutableStateOf(false) }
    val open = {
        wasOpened = true
        isOpen = true
    }
    val label = stringResource(R.string.more_options)
    button(
        Modifier.morphSpot(spot).onHold(onHold = open).semantics {
            onLongClick(label) {
                open()
                true
            }
        },
    )
    if (wasOpened) ComposeMenu(isOpen, { isOpen = false }, channelId, { spot.open { onNavigate(it) } }, onNavigate)
}

@Composable
private fun ComposeMenu(
    isOpen: Boolean,
    onDismiss: () -> Unit,
    channelId: Int?,
    onGrow: (Screen) -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: ComposeMenuViewModel = hiltViewModel(),
) {
    val drafts by viewModel.drafts.collectAsStateWithLifecycle()
    val canStartTopic = remember(isOpen, channelId) { viewModel.canStartTopic(channelId) }
    AppMenu(
        isOpen,
        onDismiss,
        listOf(
            MenuAction(stringResource(R.string.new_topic), R.drawable.ic_symbol_topic, canStartTopic) {
                onGrow(Screen.NewTopic(channelId))
            },
            MenuAction(stringResource(R.string.new_direct_message), R.drawable.ic_symbol_group) {
                onGrow(Screen.NewConversation(isDirect = true))
            },
            MenuAction(
                stringResource(R.string.drafts),
                R.drawable.ic_symbol_edit_note,
                isEnabled = drafts > 0,
                end = { UnreadCount(drafts, background = menuColor, description = R.plurals.draft_count) },
            ) { onNavigate(Screen.Drafts()) },
        ),
        isAbove = true,
    )
}
