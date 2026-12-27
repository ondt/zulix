package dev.ondt.zulix.ui.move

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.PropagateMode
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.NameSnackbar
import dev.ondt.zulix.ui.components.rememberConversationNamer
import dev.ondt.zulix.ui.feed.FeedViewModel
import dev.ondt.zulix.ui.toMessage
import kotlinx.coroutines.flow.filterNotNull

/**
 * Tells in a feed where the messages went that you just moved, with a way there, as the web app's
 * show_message_moved_toast (message_edit.ts). The web app does so only for a single message. A
 * conversation that moved as a whole takes you along instead.
 */
@Composable
fun TellMoves(viewModel: FeedViewModel, snackbar: SnackbarHostState, onNavigate: (Screen) -> Unit) {
    val lifecycle = LocalLifecycleOwner.current
    val resources = LocalResources.current
    val namer by rememberUpdatedState(rememberConversationNamer())
    LaunchedEffect(viewModel, lifecycle) {
        // Only once this feed is the screen in front, as the form may still be closing.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.moveNews.filterNotNull().collect { move ->
                if (!viewModel.take(move)) return@collect
                val here = viewModel.conversation
                if (here == move.to || (move.isWhole && here == move.from)) return@collect
                val realm = viewModel.uiState.value?.realm ?: return@collect
                val text = if (move.mode == PropagateMode.ONE) R.string.move_done_one else R.string.move_done
                val (place, names) = namer.of(move.to, realm)
                val result = snackbar.showSnackbar(
                    NameSnackbar(
                        resources.getString(text, place),
                        names,
                        actionLabel = resources.getString(R.string.move_done_open),
                        duration = SnackbarDuration.Long,
                    ),
                )
                if (result == SnackbarResult.ActionPerformed) {
                    onNavigate(move.to.toMessage(move.messageId))
                }
            }
        }
    }
}
