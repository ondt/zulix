package dev.ondt.zulix.ui.channel

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.ChannelNotification
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.search.toLink
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canRead
import dev.ondt.zulix.core.session.canRejoin
import dev.ondt.zulix.core.session.canSeeSettings
import dev.ondt.zulix.core.session.isLostWithoutYou
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.WithWidth
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ButtonPadding
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.HalfOpenSheet
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.NAME
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.channelInText
import dev.ondt.zulix.ui.components.connectedButtonColors
import dev.ondt.zulix.ui.components.rememberCopyLink
import dev.ondt.zulix.ui.components.rememberSheetLeaver
import dev.ondt.zulix.ui.components.rememberStepCloser
import dev.ondt.zulix.ui.home.ChannelAction
import dev.ondt.zulix.ui.settings.ChannelNotificationsSheet
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * A channel's info and what can be done with it (the web app's left_sidebar_stream_actions_popover.hbs), from a long press on
 * it in a list and from its name in a top bar. A channel you aren't subscribed to or that's archived has only what makes sense
 * for it. [views] are those it offers to open: not the one a tap in the list opens already, nor any beside the switch between them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChannelSheet(
    channelId: Int,
    realm: RealmState,
    onNavigate: (Screen) -> Unit,
    onDismiss: () -> Unit,
    views: Set<ChannelAction> = ChannelAction.entries.toSet(),
    viewModel: ChannelSheetViewModel = hiltViewModel(),
) {
    val channel = realm.channel(channelId)
    if (channel == null) {
        // You can't see it anymore.
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    HalfOpenSheet(onDismiss) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            ChannelTitle(channel)
            ChannelSummary(channel)
            ChannelActions(channel, realm, views, viewModel, onNavigate)
            ChannelFacts(channel, realm)
        }
    }
}

/** What can be done with a channel, besides the buttons above. The most used first, as the last ones are out of sight at first. */
internal enum class ChannelDeed(@StringRes val label: Int, @DrawableRes val icon: Int) {
    MARK_READ(R.string.mark_all_read, R.drawable.ic_symbol_mark_chat_read),
    FEED(R.string.channel_feed, R.drawable.ic_symbol_format_align_left),
    TOPICS(R.string.channel_topic_list, R.drawable.ic_symbol_topic),
    SUBSCRIBERS(R.string.new_channel_subscribers, R.drawable.ic_symbol_group),
    NOTIFICATIONS(R.string.channel_notifications, R.drawable.ic_symbol_notifications),
    SETTINGS(R.string.channel_settings, R.drawable.ic_symbol_settings),
    COPY_LINK(R.string.copy_link_to_channel, R.drawable.ic_symbol_link),
    COLOR(R.string.channel_change_color, R.drawable.ic_symbol_colorize),
    ADD_TO_HOME_SCREEN(R.string.add_to_home_screen, R.drawable.ic_symbol_add_to_home_screen),

    /** Rarely wanted, and a slip would be a nuisance, so it isn't where [MARK_READ] is. */
    MARK_UNREAD(R.string.mark_all_unread, R.drawable.ic_symbol_mark_chat_unread),
    UNSUBSCRIBE(R.string.channel_unsubscribe, R.drawable.ic_symbol_cancel),
}

/** Those that lead further. */
private val ChannelDeed.end: (@Composable () -> Unit)?
    get() = when (this) {
        ChannelDeed.SUBSCRIBERS, ChannelDeed.NOTIFICATIONS, ChannelDeed.SETTINGS -> ({ AppIcon(R.drawable.ic_symbol_chevron_right) })
        else -> null
    }

/** What a channel's sheet has: [isYours] for mute and pin, [canSubscribe] for that, and the rows below. */
private class Offer(val isYours: Boolean, val canSubscribe: Boolean, val deeds: List<ChannelDeed>)

/** What makes sense for [channel] and what you may do. */
private fun RealmState.offer(channel: Channel, canAddToHomeScreen: Boolean, views: Set<ChannelAction>): Offer {
    val isSubscribed = channel.id in channels
    val isYours = isSubscribed && !channel.isArchived
    val canRead = canRead(channel)
    val hasUnread = unreads.byConversation.keys.any { (it as? Conversation.Topic)?.channelId == channel.id }
    // One with only the general chat has neither, as in the web app.
    val hasViews = canRead && !channel.isGeneralChatOnly
    val deeds = ChannelDeed.entries.filter {
        when (it) {
            // The server keeps no unread messages in channels you aren't subscribed to.
            ChannelDeed.MARK_READ -> isSubscribed && hasUnread

            ChannelDeed.FEED -> hasViews && ChannelAction.FEED in views

            ChannelDeed.TOPICS -> hasViews && ChannelAction.TOPICS in views

            ChannelDeed.SUBSCRIBERS, ChannelDeed.SETTINGS -> canSeeSettings(channel)

            ChannelDeed.NOTIFICATIONS -> isYours

            ChannelDeed.COPY_LINK -> true

            ChannelDeed.COLOR, ChannelDeed.UNSUBSCRIBE -> isYours

            ChannelDeed.ADD_TO_HOME_SCREEN -> isYours && canAddToHomeScreen

            ChannelDeed.MARK_UNREAD -> isYours && !hasUnread
        }
    }
    return Offer(isYours, canSubscribe = !isSubscribed && !channel.isArchived && canRead, deeds)
}

/** The buttons, a row for each other thing to do, and the steps and the question they lead to. */
@Composable
private fun ChannelActions(
    channel: Channel,
    realm: RealmState,
    views: Set<ChannelAction>,
    viewModel: ChannelSheetViewModel,
    onNavigate: (Screen) -> Unit,
) {
    // The sheet goes first: what's done to a channel may move its row, which you'd miss behind the sheet.
    val goTo = rememberSheetLeaver()
    val leave = rememberStepCloser()
    val copy = rememberCopyLink()
    val id = channel.id
    // Only looked up in a tap, or the rows would all be composed again with each color you try.
    val current by rememberUpdatedState(channel)
    // As it opened. The rows would move as you go to touch them.
    val offer = remember(id) { realm.offer(channel, viewModel.canAddToHomeScreen(), views) }
    var showsColors by rememberSaveable { mutableStateOf(false) }
    var showsNotifications by rememberSaveable { mutableStateOf(false) }
    var isAsking by rememberSaveable { mutableStateOf(false) }

    fun act(deed: ChannelDeed) = when (deed) {
        ChannelDeed.MARK_READ -> leave { viewModel.markRead(id) }

        ChannelDeed.MARK_UNREAD -> leave { viewModel.markUnread(id) }

        ChannelDeed.FEED -> goTo { onNavigate(Screen.Feed(Narrow.InChannel(id))) }

        ChannelDeed.TOPICS -> goTo { onNavigate(Screen.ChannelTopics(id)) }

        ChannelDeed.SUBSCRIBERS -> goTo { onNavigate(Screen.ChannelSubscribers(id)) }

        ChannelDeed.NOTIFICATIONS -> showsNotifications = true

        ChannelDeed.SETTINGS -> goTo { onNavigate(Screen.ChannelSettings(id)) }

        ChannelDeed.COPY_LINK -> {
            viewModel.link(id)?.let(copy)
            leave {}
        }

        ChannelDeed.COLOR -> showsColors = true

        ChannelDeed.ADD_TO_HOME_SCREEN -> leave { viewModel.addToHomeScreen(current) }

        ChannelDeed.UNSUBSCRIBE -> isAsking = true
    }

    val beside = Modifier.fillMaxWidth().padding(horizontal = SheetMargin)
    if (offer.isYours) {
        MuteAndPin(channel.isMuted, channel.isPinned, { viewModel.setMuted(id, it) }, { viewModel.setPinned(id, it) }, beside)
    } else if (offer.canSubscribe) {
        MainButton(
            stringResource(R.string.channels_subscribe),
            { leave { viewModel.subscribe(channel) } },
            beside,
            icon = R.drawable.ic_symbol_add_circle,
        )
    }
    // The buttons have 4 dp of their touch area below them.
    if (offer.isYours || offer.canSubscribe) Spacer(Modifier.height(8.dp))
    Group {
        offer.deeds.forEach { GroupRow(stringResource(it.label), onClick = { act(it) }, icon = it.icon, end = it.end) }
    }

    if (showsColors) {
        val picker by viewModel.colorPickers.picker.collectAsStateWithLifecycle()
        ChannelColorSheet(channel, picker, viewModel.colorPickers::set, { viewModel.setColor(id, it) }) { showsColors = false }
    }
    if (showsNotifications) {
        ChannelNotificationsSheet(id, realm, viewModel::setNotification, viewModel::resetNotifications) { showsNotifications = false }
    }
    if (isAsking) {
        UnsubscribeDialog(channel, realm, { isAsking = false }) {
            isAsking = false
            leave { viewModel.unsubscribe(channel) }
        }
    }
}

/** Two connected buttons, each half as wide whatever it says, so that nothing moves as you press them. */
@Composable
private fun MuteAndPin(isMuted: Boolean, isPinned: Boolean, onMute: (Boolean) -> Unit, onPin: (Boolean) -> Unit, modifier: Modifier) =
    WithWidth(modifier, margins = SheetMargin * 2) { width ->
        val labels = listOf(R.string.channel_mute, R.string.channel_muted, R.string.channel_pin, R.string.channel_pinned)
            .map { stringResource(it) }
        val gap = ButtonGroupDefaults.ConnectedSpaceBetween
        val measurer = rememberTextMeasurer()
        val style = MaterialTheme.typography.labelLarge
        val widest = with(LocalDensity.current) { labels.maxOf { measurer.measure(it, style, maxLines = 1).size.width }.toDp() }
        // With very large text on a narrow screen, the icons go.
        val hasIcons = widest + ButtonPadding * 2 + ToggleButtonDefaults.IconSize + ToggleButtonDefaults.IconSpacing <= (width - gap) / 2

        @Composable
        fun RowScope.Toggle(isOn: Boolean, onChange: (Boolean) -> Unit, label: String, icon: Int, shapes: ToggleButtonShapes) =
            ToggleButton(
                isOn,
                onChange,
                Modifier.weight(1f),
                shapes = shapes,
                colors = connectedButtonColors(),
                contentPadding = PaddingValues(horizontal = ButtonPadding - 1.dp),
            ) {
                if (hasIcons) {
                    AppIcon(icon, size = ToggleButtonDefaults.IconSize)
                    Spacer(Modifier.width(ToggleButtonDefaults.IconSpacing))
                }
                Text(label, textAlign = TextAlign.Center)
            }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(gap)) {
            Toggle(
                isMuted,
                onMute,
                labels[if (isMuted) 1 else 0],
                R.drawable.ic_mute,
                ButtonGroupDefaults.connectedLeadingButtonShapes(),
            )
            Toggle(
                isPinned,
                onPin,
                labels[if (isPinned) 3 else 2],
                if (isPinned) R.drawable.ic_symbol_keep_filled else R.drawable.ic_symbol_keep,
                ButtonGroupDefaults.connectedTrailingButtonShapes(),
            )
        }
    }

/** Asks before you unsubscribe. */
@Composable
internal fun UnsubscribeDialog(channel: Channel, realm: RealmState, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val canRejoin = remember(channel.id) { realm.canRejoin(channel) }
    QuestionDialog(
        if (canRejoin) Question.LEAVE_CHANNEL else Question.LEAVE_CHANNEL_FOR_GOOD,
        stringResource(R.string.channel_unsubscribe_title, NAME),
        stringResource(R.string.channel_unsubscribe),
        onConfirm,
        onDismiss,
        isDestructive = !canRejoin,
        titleNames = listOf(channelInText(channel)),
    ) {
        Text(stringResource(if (canRejoin) R.string.channel_unsubscribe_rejoin_text else R.string.channel_unsubscribe_text))
        if (!canRejoin && realm.isLostWithoutYou(channel)) Text(stringResource(R.string.channel_unsubscribe_last_text))
    }
}

/** What the sheet does to a channel, wherever it opens. It may be closed by the time the server answers. */
@HiltViewModel
internal class ChannelSheetViewModel @Inject constructor(
    shown: ShownLogin,
    private val unseenFailures: UnseenFailures,
    private val homeShortcuts: HomeShortcuts,
    val colorPickers: ColorPickerSettings,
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

    fun setNotification(channelId: Int, kind: ChannelNotification, isOn: Boolean) {
        viewModelScope.launch { session.setChannelNotification(channelId, kind, isOn) }
    }

    fun resetNotifications(channelId: Int) {
        viewModelScope.launch { session.resetChannelNotifications(channelId) }
    }

    /** The list shows it once the server says so in an event, as the web app does: only it knows what you get along with it. */
    fun subscribe(channel: Channel) = request(R.string.unseen_subscribe) { session.api.subscribe(channel.name) }

    fun unsubscribe(channel: Channel) = request(R.string.unseen_unsubscribe) { session.unsubscribeFrom(channel.id, channel.name) }

    fun canAddToHomeScreen() = homeShortcuts.canAdd()

    fun addToHomeScreen(channel: Channel) {
        viewModelScope.launch { homeShortcuts.add(channel) }
    }

    /** Nothing on the screen tells how it goes, so a failure is told with [failure]. */
    private fun request(failure: Int, ask: suspend () -> Unit) {
        val request = unseenFailures.request(viewModelScope, session, failure)
        request.close()
        request.start(ask)
    }
}
