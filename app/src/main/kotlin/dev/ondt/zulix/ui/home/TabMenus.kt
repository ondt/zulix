package dev.ondt.zulix.ui.home

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.UnreadPart
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppMenu
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.channelPresses
import dev.ondt.zulix.ui.drafts.DeleteAllDraftsDialog
import dev.ondt.zulix.ui.drafts.deleteAllDraftsAction
import dev.ondt.zulix.ui.feed.UnstarAllDialog

// What holding a tab opens, or the row in More of a view that isn't a tab. It has only what takes longer in the view itself.

/** Whether [tabActions] has any for it. */
internal val HomeView.hasMenu get() = this in WithMenu

private val WithMenu = setOf(
    HomeView.INBOX,
    HomeView.RECENT,
    HomeView.CHANNELS,
    HomeView.DIRECT,
    HomeView.COMBINED_FEED,
    HomeView.STARRED,
    HomeView.DRAFTS,
)

/** The menu of [view]. It stays as it is while it closes, whatever the chosen action changed. */
@Composable
internal fun TabMenu(
    view: HomeView,
    isOpen: Boolean,
    onDismiss: () -> Unit,
    isAbove: Boolean,
    actions: @Composable (HomeView) -> List<MenuAction>,
) {
    val now = actions(view)
    val shown = remember(view) { arrayOf(now) }
    if (isOpen) shown[0] = now
    AppMenu(isOpen, onDismiss, shown[0], isAbove, staysClear = true)
}

/** What the menu of [view] offers. [show] opens it, which holding alone doesn't. */
@Composable
internal fun tabActions(view: HomeView, viewModel: HomeViewModel, show: () -> Unit, onNavigate: (Screen) -> Unit): List<MenuAction> {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val realm = state?.realm

    @Composable
    fun ask(@StringRes label: Int, @DrawableRes icon: Int, question: Question, isEnabled: Boolean) =
        MenuAction(stringResource(label), icon, isEnabled) { viewModel.asked = question }

    return when (view) {
        HomeView.INBOX -> listOf(
            followedOnly(state?.inboxView?.followed, show) { on -> viewModel.changeInboxView { it.copy(followed = on) } },
            ask(
                R.string.inbox_mark_all_read,
                R.drawable.ic_symbol_mark_chat_read,
                Question.MARK_ALL_READ,
                realm?.unreads?.ids?.isNotEmpty() == true,
            ),
        ) + partsToRead(realm) { viewModel.asked = it.question }

        HomeView.RECENT -> recentActions(show)

        HomeView.CHANNELS -> channelsUnreadOnly(show) + channelActions(viewModel, state, onNavigate)

        HomeView.DIRECT -> directUnreadOnly(show) + ask(
            R.string.mark_all_dms_read,
            R.drawable.ic_symbol_mark_chat_read,
            Question.MARK_DIRECT_MESSAGES_READ,
            realm?.mayHaveUnread(Narrow.AllDirect) == true,
        )

        HomeView.COMBINED_FEED -> listOf(
            ask(
                R.string.mark_all_read,
                R.drawable.ic_symbol_mark_chat_read,
                Question.MARK_COMBINED_FEED_READ,
                realm?.mayHaveUnread(Narrow.CombinedFeed) == true,
            ),
        ) + partsToRead(realm) { viewModel.asked = it.question }

        HomeView.STARRED ->
            listOf(ask(R.string.unstar_all, R.drawable.ic_symbol_star, Question.UNSTAR_ALL, realm?.starred?.isNotEmpty() == true))

        HomeView.DRAFTS -> {
            val drafts by viewModel.draftCount.collectAsStateWithLifecycle()
            listOf(deleteAllDraftsAction(isEnabled = drafts > 0) { viewModel.asked = Question.DELETE_ALL_DRAFTS })
        }

        else -> emptyList()
    }
}

/** Asks what the menu of a held tab left to confirm. */
@Composable
internal fun TabQuestion(viewModel: HomeViewModel) {
    val question = viewModel.asked ?: return
    val realm = viewModel.uiState.collectAsStateWithLifecycle().value?.realm ?: return
    val close = { viewModel.asked = null }
    val confirm = {
        close()
        when (question) {
            Question.MARK_COMBINED_FEED_READ -> viewModel.markAllRead(Narrow.CombinedFeed)
            Question.MARK_DIRECT_MESSAGES_READ -> viewModel.markAllRead(Narrow.AllDirect)
            Question.UNSTAR_ALL -> viewModel.unstarAll()
            Question.DELETE_ALL_DRAFTS -> viewModel.deleteAllDrafts()
            Question.MARK_MUTED_READ -> viewModel.markEverythingRead(UnreadPart.MUTED)
            Question.MARK_NOT_FOLLOWED_READ -> viewModel.markEverythingRead(UnreadPart.NOT_FOLLOWED)
            else -> viewModel.markEverythingRead()
        }
    }
    when (question) {
        Question.UNSTAR_ALL -> UnstarAllDialog(confirm, close)
        Question.DELETE_ALL_DRAFTS -> DeleteAllDraftsDialog(close, confirm)
        else -> MarkAllReadDialog(realm, question, confirm, close)
    }
}

@Composable
private fun recentActions(show: () -> Unit, viewModel: RecentViewModel = hiltViewModel()): List<MenuAction> {
    val state by viewModel.state.collectAsStateWithLifecycle()
    return listOf(
        unreadOnly(state?.filters?.unread, show, viewModel::setUnread),
        followedOnly(state?.filters?.followed, show, viewModel::setFollowed),
    )
}

@Composable
private fun channelsUnreadOnly(show: () -> Unit, viewModel: ChannelsViewModel = hiltViewModel()): List<MenuAction> {
    val filters by viewModel.filters.collectAsStateWithLifecycle()
    return listOf(unreadOnly(filters?.unread, show) { on -> viewModel.change { it.copy(unread = on) } })
}

@Composable
private fun directUnreadOnly(show: () -> Unit, viewModel: DirectViewModel = hiltViewModel()): List<MenuAction> {
    val filters by viewModel.filters.collectAsStateWithLifecycle()
    return listOf(unreadOnly(filters?.unread, show) { on -> viewModel.change { it.copy(unread = on) } })
}

/** The channels last opened. A tap does the same as in the Channels tab. */
@Composable
private fun channelActions(viewModel: HomeViewModel, state: HomeUiState?, onNavigate: (Screen) -> Unit): List<MenuAction> {
    val ids by viewModel.lastChannels.collectAsStateWithLifecycle()
    val tap = viewModel.tap.collectAsStateWithLifecycle().value ?: return emptyList()
    return state?.realm?.lastChannels(ids).orEmpty().map { channel ->
        val presses = channelPresses(channel, onNavigate, tap, onMenu = {})
        MenuAction(channel, group = 1, presses.onClick)
    }
}

@Composable
private fun unreadOnly(isOn: Boolean?, show: () -> Unit, onSet: (Boolean) -> Unit) =
    filterAction(R.string.unread_only, R.drawable.ic_symbol_mark_chat_unread, isOn, show, onSet)

@Composable
private fun followedOnly(isOn: Boolean?, show: () -> Unit, onSet: (Boolean) -> Unit) =
    filterAction(R.string.followed_only, R.drawable.ic_follow, isOn, show, onSet)

/**
 * Turns a filter of the view on or off and opens it. Unlike a switch in a menu, it closes the menu, as the list that it changes
 * comes with it. [isOn] is null until that's known.
 */
@Composable
private fun filterAction(
    @StringRes label: Int,
    @DrawableRes icon: Int,
    isOn: Boolean?,
    show: () -> Unit,
    onSet: (Boolean) -> Unit,
): MenuAction {
    val check = @Composable { AppIcon(R.drawable.ic_symbol_check, contentDescription = stringResource(R.string.on)) }
    return MenuAction(stringResource(label), icon, isEnabled = isOn != null, end = check.takeIf { isOn == true }) {
        onSet(isOn != true)
        show()
    }
}
