package dev.ondt.zulix.ui.move

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.PropagateMode
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.MoveNews
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.compose.composeTarget
import dev.ondt.zulix.ui.feed.FeedViewModel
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
    LaunchedEffect(viewModel, lifecycle) {
        // Only once this feed is the screen in front, as the form may still be closing.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.moveNews.filterNotNull().collect { news ->
                if (!viewModel.take(news)) return@collect
                when (news) {
                    is MoveNews.Failed ->
                        snackbar.showSnackbar((news.error as? ZulipException)?.message ?: resources.getString(R.string.error_offline))

                    is MoveNews.Moved -> {
                        val move = news.move
                        val here = viewModel.conversation
                        if (here == move.to || (move.isWhole && here == move.from)) return@collect
                        val realm = viewModel.uiState.value?.realm ?: return@collect
                        val text = if (move.mode == PropagateMode.ONE) R.string.move_done_one else R.string.move_done
                        val result = snackbar.showSnackbar(
                            resources.getString(text, composeTarget(move.to, realm)),
                            actionLabel = resources.getString(R.string.move_done_open),
                            duration = SnackbarDuration.Long,
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            onNavigate(Screen.Feed(Narrow.InConversation(move.to), move.messageId))
                        }
                    }
                }
            }
        }
    }
}
