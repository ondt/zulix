package dev.ondt.zulix.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.MenuAction

/** What the menu of a held [tab] offers for that tab. [show] switches to it, which holding alone doesn't. */
@Composable
internal fun tabActions(tab: HomeView, viewModel: HomeViewModel, show: () -> Unit, onNavigate: (Screen) -> Unit): List<MenuAction> =
    when (tab) {
        HomeView.INBOX -> {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            listOf(
                MenuAction(
                    stringResource(R.string.inbox_mark_all_read),
                    R.drawable.ic_symbol_mark_chat_read,
                    isEnabled = state?.realm?.unreads?.ids?.isNotEmpty() == true,
                ) { viewModel.asksToMarkAllRead = true },
            )
        }

        HomeView.RECENT -> listOf(unreadOnlyAction(show))

        HomeView.DIRECT -> listOf(
            MenuAction(stringResource(R.string.new_direct_message), R.drawable.ic_symbol_edit_square) {
                onNavigate(Screen.NewConversation(isDirect = true))
            },
        )

        else -> emptyList()
    }

/** Unlike a switch in a menu, it closes the menu, as the list that it changes comes with it. */
@Composable
private fun unreadOnlyAction(show: () -> Unit, viewModel: RecentViewModel = hiltViewModel()): MenuAction {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isOn = state?.filters?.unread == true
    val end = @Composable { AppIcon(R.drawable.ic_symbol_check, contentDescription = stringResource(R.string.on)) }
    return MenuAction(
        stringResource(R.string.recent_unread_only),
        R.drawable.ic_symbol_mark_chat_unread,
        isEnabled = state != null,
        end = end.takeIf { isOn },
    ) {
        viewModel.setUnread(!isOn)
        show()
    }
}
