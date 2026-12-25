package dev.ondt.zulix.ui.channel

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.search.toLink
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canRead
import dev.ondt.zulix.core.session.canRejoin
import dev.ondt.zulix.core.session.isLostWithoutYou
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.ArchivedMark
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.ConfirmDialog
import dev.ondt.zulix.ui.components.PlainRow
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.rememberCopy
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetCloser
import dev.ondt.zulix.ui.home.ChannelAction
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The web app's channel menu (left_sidebar_stream_actions_popover.hbs), from a long press on a channel in a list. A
 * channel you aren't subscribed to or that's archived has only what makes sense for it. [tapOpens] is the view that a
 * tap on the channel opens already, so it's left out here, as there.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChannelSheet(
    channelId: Int,
    realm: RealmState,
    onNavigate: (Screen) -> Unit,
    onDismiss: () -> Unit,
    tapOpens: ChannelAction? = null,
    viewModel: ChannelSheetViewModel = hiltViewModel(),
) {
    val channel = realm.channel(channelId)
    if (channel == null) {
        // You can't see it anymore.
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    AppBottomSheet(onDismiss, rememberFullSheetState()) {
        SheetTitle(
            AnnotatedString(channel.name),
            start = { ChannelIcon(channel, size = 24.dp) },
            end = if (channel.isArchived) ({ ArchivedMark(MaterialTheme.typography.titleLarge) }) else null,
        )
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
            ChannelActions(channel, realm, tapOpens, viewModel, onNavigate)
        }
    }
}

/** What can be done with a channel. The most used first, as with large text the last ones may be out of sight. */
internal enum class ChannelDeed(@StringRes val label: Int, @DrawableRes val icon: Int) {
    /** What the channels you aren't in are listed for. */
    SUBSCRIBE(R.string.channels_subscribe, R.drawable.ic_symbol_add_circle),
    MARK_READ(R.string.mark_all_read, R.drawable.ic_symbol_mark_chat_read),
    FEED(R.string.channel_feed, R.drawable.ic_symbol_format_align_left),
    TOPICS(R.string.channel_topic_list, R.drawable.ic_symbol_topic),
    MUTE(R.string.channel_mute, R.drawable.ic_mute),
    UNMUTE(R.string.channel_unmute, R.drawable.ic_unmute),
    PIN(R.string.channel_pin, R.drawable.ic_symbol_keep),
    UNPIN(R.string.channel_unpin, R.drawable.ic_symbol_keep_off),
    INFO(R.string.channel_info, R.drawable.ic_symbol_info),
    COPY_LINK(R.string.copy_link_to_channel, R.drawable.ic_symbol_link),
    COLOR(R.string.channel_change_color, R.drawable.ic_symbol_colorize),
    ADD_TO_HOME_SCREEN(R.string.add_to_home_screen, R.drawable.ic_symbol_add_to_home_screen),

    /** Rarely wanted, and a slip would be a nuisance, so it isn't where [MARK_READ] is. */
    MARK_UNREAD(R.string.mark_all_unread, R.drawable.ic_symbol_mark_chat_unread),
    UNSUBSCRIBE(R.string.channel_unsubscribe, R.drawable.ic_symbol_cancel),
}

/** Those that make sense for [channel] and that you may do. */
private fun RealmState.deedsWith(
    channel: Channel,
    hasUnread: Boolean,
    canAddToHomeScreen: Boolean,
    tapOpens: ChannelAction?,
): Set<ChannelDeed> {
    val isSubscribed = channel.id in channels
    val isYours = isSubscribed && !channel.isArchived
    val canRead = canRead(channel)
    // One with only the general chat has neither, as in the web app.
    val hasViews = canRead && !channel.isGeneralChatOnly
    return ChannelDeed.entries.filterTo(LinkedHashSet()) {
        when (it) {
            ChannelDeed.SUBSCRIBE -> !isSubscribed && !channel.isArchived && canRead

            // The server keeps no unread messages in channels you aren't subscribed to.
            ChannelDeed.MARK_READ -> isSubscribed && hasUnread

            ChannelDeed.FEED -> hasViews && tapOpens != ChannelAction.FEED

            ChannelDeed.TOPICS -> hasViews && tapOpens != ChannelAction.TOPICS

            ChannelDeed.MUTE -> isYours && !channel.isMuted

            ChannelDeed.UNMUTE -> isYours && channel.isMuted

            ChannelDeed.PIN -> isYours && !channel.isPinned

            ChannelDeed.UNPIN -> isYours && channel.isPinned

            ChannelDeed.INFO, ChannelDeed.COPY_LINK -> true

            ChannelDeed.COLOR, ChannelDeed.UNSUBSCRIBE -> isYours

            ChannelDeed.ADD_TO_HOME_SCREEN -> isYours && canAddToHomeScreen

            ChannelDeed.MARK_UNREAD -> isYours && !hasUnread
        }
    }
}

/** A row for each thing to do, and the steps and the question they lead to. */
@Composable
private fun ChannelActions(
    channel: Channel,
    realm: RealmState,
    tapOpens: ChannelAction?,
    viewModel: ChannelSheetViewModel,
    onNavigate: (Screen) -> Unit,
) {
    // The sheet goes first: what's done to a channel may move its row, which you'd miss behind the sheet.
    val close = rememberSheetCloser()
    val copy = rememberCopy(R.string.link_copied)
    val id = channel.id
    // As it opened. The rows below would move as you go to touch them.
    val hasUnread = remember(id) { realm.unreads.byConversation.keys.any { (it as? Conversation.Topic)?.channelId == id } }
    val canAddToHomeScreen = remember { viewModel.canAddToHomeScreen() }
    var showsInfo by rememberSaveable { mutableStateOf(false) }
    var showsColors by rememberSaveable { mutableStateOf(false) }
    var isAsking by rememberSaveable { mutableStateOf(false) }

    fun act(deed: ChannelDeed) = when (deed) {
        ChannelDeed.SUBSCRIBE -> close { viewModel.subscribe(channel) }

        ChannelDeed.MARK_READ -> close { viewModel.markRead(id) }

        ChannelDeed.MARK_UNREAD -> close { viewModel.markUnread(id) }

        ChannelDeed.FEED -> close { onNavigate(Screen.Feed(Narrow.InChannel(id))) }

        ChannelDeed.TOPICS -> close { onNavigate(Screen.ChannelTopics(id)) }

        ChannelDeed.MUTE, ChannelDeed.UNMUTE -> close { viewModel.setMuted(id, deed == ChannelDeed.MUTE) }

        ChannelDeed.PIN, ChannelDeed.UNPIN -> close { viewModel.setPinned(id, deed == ChannelDeed.PIN) }

        ChannelDeed.INFO -> showsInfo = true

        ChannelDeed.COPY_LINK -> {
            viewModel.link(id)?.let(copy)
            close {}
        }

        ChannelDeed.COLOR -> showsColors = true

        ChannelDeed.ADD_TO_HOME_SCREEN -> close { viewModel.addToHomeScreen(channel) }

        // It asks first only where there's no way back, as the web app does.
        ChannelDeed.UNSUBSCRIBE -> if (realm.canRejoin(channel)) close { viewModel.unsubscribe(channel) } else isAsking = true
    }

    val deeds = remember(realm, channel, hasUnread, canAddToHomeScreen, tapOpens) {
        realm.deedsWith(channel, hasUnread, canAddToHomeScreen, tapOpens)
    }
    deeds.forEach { PlainRow(stringResource(it.label), { act(it) }, icon = it.icon) }

    if (showsInfo) ChannelInfoSheet(channel, realm) { showsInfo = false }
    if (showsColors) ChannelColorSheet(channel, { viewModel.setColor(id, it) }) { showsColors = false }
    if (isAsking) {
        UnsubscribeDialog(channel, realm, { isAsking = false }) {
            isAsking = false
            close { viewModel.unsubscribe(channel) }
        }
    }
}

@Composable
private fun UnsubscribeDialog(channel: Channel, realm: RealmState, onDismiss: () -> Unit, onConfirm: () -> Unit) = ConfirmDialog(
    stringResource(R.string.channel_unsubscribe_title, channel.name),
    stringResource(R.string.channel_unsubscribe),
    onConfirm,
    onDismiss,
    isDestructive = true,
) {
    Text(stringResource(R.string.channel_unsubscribe_text))
    if (realm.isLostWithoutYou(channel)) Text(stringResource(R.string.channel_unsubscribe_last_text))
}

/** What the sheet does to a channel, wherever it opens. It's closed by the time the server answers. */
@HiltViewModel
internal class ChannelSheetViewModel @Inject constructor(
    shown: ShownLogin,
    private val unseenFailures: UnseenFailures,
    private val homeShortcut: ChannelHomeShortcut,
) : ViewModel() {
    private val login = shown.get()
    private val session = login.session

    fun link(channelId: Int): String? = session.state.value?.let { Narrow.InChannel(channelId).toLink(login.account.realmUrl, it) }

    fun markRead(channelId: Int) = request(R.string.unseen_read) { session.markAllRead(Narrow.InChannel(channelId)) }

    fun markUnread(channelId: Int) = request(R.string.unseen_read) { session.markAllUnread(Narrow.InChannel(channelId)) }

    fun setMuted(channelId: Int, isMuted: Boolean) {
        viewModelScope.launch { session.setChannelMuted(channelId, isMuted) }
    }

    fun setPinned(channelId: Int, isPinned: Boolean) {
        viewModelScope.launch { session.setChannelPinned(channelId, isPinned) }
    }

    fun setColor(channelId: Int, color: String) {
        viewModelScope.launch { session.setChannelColor(channelId, color) }
    }

    /** The list shows it once the server says so in an event, as the web app does: only it knows what you get along with it. */
    fun subscribe(channel: Channel) = request(R.string.unseen_subscribe) { session.api.subscribe(channel.name) }

    fun unsubscribe(channel: Channel) = request(R.string.unseen_unsubscribe) { session.api.unsubscribe(channel.name) }

    fun canAddToHomeScreen() = homeShortcut.canAdd()

    fun addToHomeScreen(channel: Channel) {
        viewModelScope.launch { homeShortcut.add(channel) }
    }

    /** Nothing on the screen tells how it goes, so a failure is told with [failure]. */
    private fun request(failure: Int, ask: suspend () -> Unit) {
        val request = unseenFailures.request(viewModelScope, session, failure)
        request.close()
        request.start(ask)
    }
}
