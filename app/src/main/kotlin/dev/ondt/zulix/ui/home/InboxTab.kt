package dev.ondt.zulix.ui.home

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.session.InboxView
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.MUTED
import dev.ondt.zulix.ui.channel.Mark
import dev.ondt.zulix.ui.channel.description
import dev.ondt.zulix.ui.channel.iconSize
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.ChannelSquare
import dev.ondt.zulix.ui.components.FieldTopBar
import dev.ondt.zulix.ui.components.PillField
import dev.ondt.zulix.ui.components.SwitchRow
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.ViewSheet
import dev.ondt.zulix.ui.components.channelClickable
import dev.ondt.zulix.ui.components.controlLabel
import dev.ondt.zulix.ui.components.foldLabel
import dev.ondt.zulix.ui.components.foldState
import dev.ondt.zulix.ui.components.rememberNotYet
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.mainButtonColors
import dev.ondt.zulix.ui.toScreen

// Everything unread, by channel. Its rows are flat and as wide as the screen, unlike the groups of the other lists.

/**
 * The Inbox's top bar: how much is unread under what's chosen, and View ([InboxViewSheet]). While
 * finding something by its name, the field for that is in its place; its arrow, or back, leaves it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InboxTopBar(state: HomeUiState?, listState: LazyListState, onBack: (() -> Unit)?, viewModel: HomeViewModel = hiltViewModel()) {
    if (viewModel.isFindingInInbox) return InboxFindBar(viewModel)
    val colors = ZulixTheme.colors
    val isScrolled by remember(listState) { derivedStateOf { listState.canScrollBackward } }
    val container by animateColorAsState(
        if (isScrolled) colors.navigation else colors.background,
        MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "top bar",
    )
    Row(
        // Material's bar, but it grows with large text, which has two lines here.
        Modifier.fillMaxWidth().drawBehind { drawRect(container) }.windowInsetsPadding(TopAppBarDefaults.windowInsets)
            .heightIn(min = TopAppBarDefaults.TopAppBarExpandedHeight).padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.back), onBack, iconSize = 24.dp)
        Column(Modifier.weight(1f).padding(start = if (onBack == null) 12.dp else 4.dp)) {
            Text(
                stringResource(HomeView.INBOX.title),
                Modifier.semantics { heading() },
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                style = MaterialTheme.typography.titleMedium,
            )
            if (state != null) {
                val inbox = state.inbox
                Text(
                    if (inbox.isEmpty) {
                        stringResource(R.string.inbox_nothing_unread)
                    } else {
                        pluralStringResource(R.plurals.inbox_summary, inbox.size, inbox.unread, inbox.size)
                    },
                    color = colors.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        if (state != null) {
            AppIconButton(
                R.drawable.ic_symbol_tune,
                stringResource(R.string.recent_view),
                { viewModel.isInboxViewOpen = true },
                iconSize = 24.dp,
            )
        }
    }
}

@Composable
private fun InboxFindBar(viewModel: HomeViewModel) {
    val focusManager = LocalFocusManager.current
    val focus = remember { FocusRequester() }
    val leave = {
        viewModel.inboxField.clearText()
        focusManager.clearFocus()
        viewModel.isFindingInInbox = false
    }
    BackHandler(onBack = leave)
    // Not when coming back to it with something found already.
    LaunchedEffect(focus) { if (viewModel.inboxField.text.isEmpty()) focus.requestFocus() }
    FieldTopBar {
        PillField(
            viewModel.inboxField,
            stringResource(R.string.inbox_find),
            stringResource(R.string.recent_clear_filter),
            isActive = true,
            Modifier.weight(1f).focusRequester(focus),
        ) { AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.recent_stop_finding), leave, iconSize = 24.dp) }
    }
}

@Composable
internal fun InboxTab(
    state: HomeUiState,
    lists: ChannelListState,
    listState: LazyListState,
    listPadding: PaddingValues,
    onNavigate: (Screen) -> Unit,
    onOpenView: (HomeView) -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val found by viewModel.foundInbox.collectAsStateWithLifecycle()
    val inbox = found?.inbox ?: state.inbox
    // Each text's from the top, and the whole list where it was left.
    val foundState = rememberSaveable(found?.query, saver = LazyListState.Saver) { LazyListState() }
    // What's found shows wherever it is.
    val folded = if (found == null) lists.folded else emptySet()
    if (viewModel.isInboxViewOpen) InboxViewSheet(state, lists, viewModel) { viewModel.isInboxViewOpen = false }
    if (inbox.isEmpty) {
        Column(Modifier.fillMaxSize().imePadding()) {
            if (state.inboxView.isNarrowed || found != null) InboxChips(state.inboxView, viewModel)
            InboxEmpty(state.inboxView, isFinding = found != null, onShowAll = {
                viewModel.changeInboxView { it.copy(mentions = false, followed = false) }
            }, onOpenView)
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize().imePadding(), if (found == null) listState else foundState, listPadding) {
        item(key = "chips", contentType = "chips") { InboxChips(state.inboxView, viewModel) }
        if (inbox.direct.isNotEmpty()) {
            val isFolded = DIRECT_KEY in folded
            item(key = DIRECT_KEY, contentType = "channel") {
                InboxDirectHeader(
                    inbox.direct,
                    isFolded,
                    Modifier.animateItem(),
                    onFold = { lists.onFold(setOf(DIRECT_KEY), !isFolded) },
                    onMarkRead = { viewModel.markRead(inbox.direct) },
                )
            }
            items(if (isFolded) emptyList() else inbox.direct, key = { "c" + it.conversation.key() }, contentType = { "row" }) { row ->
                InboxRow(row, state.realm, Modifier.animateItem(), { viewModel.markRead(listOf(row)) }) {
                    onNavigate(row.conversation.toScreen())
                }
            }
        }
        for ((section, channels) in inbox.sections) {
            if (inbox.direct.isNotEmpty() || inbox.sections.size > 1) {
                item(key = "section$section", contentType = "section") { SectionTitle(sectionName(section), Modifier.animateItem()) }
            }
            for (channel in channels) {
                val key = channel.foldKey
                val isFolded = key in folded
                val topics = if (isFolded) emptyList() else channel.topics
                item(key = key, contentType = "channel") {
                    InboxChannelHeader(
                        channel,
                        lists.touches.inbox,
                        isFolded,
                        Modifier.animateItem(),
                        onFold = { lists.onFold(setOf(key), !isFolded) },
                        onMarkRead = { viewModel.markRead(channel.topics) },
                        onNavigate,
                    )
                }
                items(topics, key = { "c" + it.conversation.key() }, contentType = { "row" }) { row ->
                    InboxRow(row, state.realm, Modifier.animateItem(), { viewModel.markRead(listOf(row)) }) {
                        onNavigate(row.conversation.toScreen())
                    }
                }
            }
        }
    }
}

/** Under the title, scrolling with the list. Both on, only topics you follow with a mention of you are left. */
@Composable
private fun InboxChips(view: InboxView, viewModel: HomeViewModel) = FlowRow(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    InboxChip(R.string.mentions, R.drawable.ic_symbol_alternate_email, view.mentions) {
        viewModel.changeInboxView { it.copy(mentions = !it.mentions) }
    }
    InboxChip(R.string.recent_followed, R.drawable.ic_follow, view.followed) {
        viewModel.changeInboxView { it.copy(followed = !it.followed) }
    }
}

@Composable
private fun InboxChip(@StringRes label: Int, icon: Int, isOn: Boolean, onClick: () -> Unit) {
    val colors = ZulixTheme.colors
    FilterChip(
        isOn,
        onClick,
        label = { Text(stringResource(label), Modifier.padding(vertical = 4.dp), maxLines = 1, style = controlLabel) },
        leadingIcon = { AppIcon(if (isOn) R.drawable.ic_symbol_check else icon, size = iconSize) },
        shape = RoundedCornerShape(8.dp),
        colors = FilterChipDefaults.filterChipColors(
            labelColor = colors.text,
            iconColor = colors.text,
            selectedContainerColor = colors.selected,
            selectedLabelColor = colors.onSelected,
            selectedLeadingIconColor = colors.onSelected,
        ),
        border = if (isOn) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    )
}

/** What the Inbox shows besides its chips. Finding and folding close the sheet, so that you see what they did. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InboxViewSheet(state: HomeUiState, lists: ChannelListState, viewModel: HomeViewModel, onDismiss: () -> Unit) {
    val notYet = rememberNotYet()
    ViewSheet(onDismiss, onReset = null) {
        SheetAction(R.string.inbox_find, R.drawable.ic_filter_alt, isPage = true) {
            onDismiss()
            viewModel.isFindingInInbox = true
        }
        SwitchRow(R.string.inbox_show_muted, state.inboxView.showsMuted, { on -> viewModel.changeInboxView { it.copy(showsMuted = on) } })
        // TODO: Change web_inbox_show_channel_folders, the Inbox's own setting, once the lists follow it.
        SwitchRow(R.string.inbox_group_by_folder, state.realm.settings.showChannelFolders, { notYet() })
        val channels = state.inbox.channels.map { it.foldKey }.toSet()
        if (channels.isNotEmpty()) {
            val isFolded = lists.folded.containsAll(channels)
            SheetAction(
                if (isFolded) R.string.inbox_expand_all else R.string.inbox_collapse_all,
                if (isFolded) R.drawable.ic_symbol_unfold_more else R.drawable.ic_symbol_unfold_less,
            ) {
                lists.onFold(channels, !isFolded)
                onDismiss()
            }
        }
    }
}

@Composable
private fun SheetAction(@StringRes text: Int, icon: Int, isPage: Boolean = false, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    AppIcon(icon, size = 24.dp, tint = ZulixTheme.colors.textMuted)
    Text(stringResource(text), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    if (isPage) AppIcon(R.drawable.ic_symbol_chevron_right, size = 24.dp, tint = ZulixTheme.colors.textMuted)
}

/**
 * Nothing unread, or nothing that the chips or the text in the field leave. The web app's empty Inbox
 * (inbox_no_unreads.hbs) has the same ways out as links.
 */
@Composable
private fun InboxEmpty(view: InboxView, isFinding: Boolean, onShowAll: () -> Unit, onOpenView: (HomeView) -> Unit) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
) {
    AppIcon(if (isFinding) R.drawable.ic_filter_alt else R.drawable.ic_symbol_inbox, size = 48.dp, tint = ZulixTheme.colors.brandText)
    Text(
        stringResource(
            when {
                isFinding -> R.string.inbox_none_found
                view.mentions && view.followed -> R.string.inbox_empty_both
                view.mentions -> R.string.inbox_empty_mentions
                view.followed -> R.string.inbox_empty_followed
                else -> R.string.inbox_empty_title
            },
        ),
        style = MaterialTheme.typography.titleMedium,
        textAlign = TextAlign.Center,
    )
    if (view.isNarrowed) {
        Button(onShowAll, Modifier.padding(top = 8.dp), colors = mainButtonColors()) { Text(stringResource(R.string.inbox_show_all)) }
    } else if (!isFinding) {
        Text(stringResource(R.string.inbox_empty_text), color = ZulixTheme.colors.textMuted, textAlign = TextAlign.Center)
    }
    if (!isFinding) TextButton({ onOpenView(HomeView.RECENT) }) { Text(stringResource(R.string.inbox_view_recent)) }
}

private const val DIRECT_KEY = "direct"

/** What a channel is called among what's folded, and in the list. */
private val InboxChannel.foldKey get() = "channel${channel.id}"

/** Heads the direct conversations as a channel's name does its topics. It has nothing to open, so any tap folds them. */
@Composable
private fun InboxDirectHeader(
    rows: List<ConversationRow>,
    isFolded: Boolean,
    modifier: Modifier,
    onFold: () -> Unit,
    onMarkRead: () -> Unit,
) = InboxHeader(
    stringResource(R.string.section_direct),
    modifier.foldState(isFolded).clickable(onClickLabel = foldLabel(isFolded), onClick = onFold),
    icon = { AppIcon(R.drawable.ic_symbol_group, size = 24.dp, tint = ZulixTheme.colors.textMuted) },
    arrow = { FoldArrow(isFolded, onFold = null) },
) {
    if (rows.any { it.hasMention }) Mark(R.drawable.ic_symbol_alternate_email, R.string.mentioned)
    InboxCount(rows.sumOf { it.unread }, ZulixTheme.colors.background, onMarkRead)
}

@Composable
private fun InboxChannelHeader(
    item: InboxChannel,
    touch: ChannelTouch,
    isFolded: Boolean,
    modifier: Modifier,
    onFold: () -> Unit,
    onMarkRead: () -> Unit,
    onNavigate: (Screen) -> Unit,
) = InboxHeader(
    item.channel.name,
    modifier.channelClickable(item.channel.id, onNavigate, touch, item.channel.isGeneralChatOnly, isFolded, onFold),
    icon = { ChannelSquare(item.channel, 28.dp) },
    arrow = {
        val foldsByTap = touch.tap == ChannelAction.FOLD && !item.channel.isGeneralChatOnly
        FoldArrow(isFolded, onFold.takeUnless { foldsByTap }, isSpoken = !touch.folds || item.channel.isGeneralChatOnly)
    },
    isMuted = item.channel.isMuted,
) {
    // Its topics that are unmuted or followed show even while muted ones don't.
    // TODO: Make the mark tappable, opening the channel's mute setting as on desktop. Parked until
    // muting and following are worked on as a feature.
    if (item.channel.isMuted) Mark(TopicVisibility.MUTED.symbol, TopicVisibility.MUTED.description)
    if (item.hasMention) Mark(R.drawable.ic_symbol_alternate_email, R.string.mentioned)
    InboxCount(item.unread, ZulixTheme.colors.background, onMarkRead)
}

/** The arrow is right after the name; the end is for the count and what goes with it. */
@Composable
private fun InboxHeader(
    name: String,
    modifier: Modifier,
    icon: @Composable () -> Unit,
    arrow: @Composable () -> Unit,
    isMuted: Boolean = false,
    end: @Composable RowScope.() -> Unit,
) = Row(
    modifier.fillMaxWidth().heightIn(min = InboxRowHeight).padding(horizontal = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val dimmed = if (isMuted) Modifier.alpha(MUTED) else Modifier
    Box(dimmed.width(InboxTextStart - 16.dp).padding(end = InboxLeadGap), contentAlignment = Alignment.Center) { icon() }
    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
        Text(
            name,
            dimmed.weight(1f, fill = false).padding(vertical = InboxRowPadding).semantics { heading() },
            color = ZulixTheme.colors.textStrong,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyLarge,
        )
        arrow()
    }
    InboxEnd(dimmed, end)
}

/**
 * Points down while folded and up otherwise. A tap on it folds whatever a tap on the row does, or it's only
 * a picture without [onFold]. [isSpoken]: as a button of its own, where the row doesn't offer it to TalkBack.
 */
@Composable
private fun FoldArrow(isFolded: Boolean, onFold: (() -> Unit)?, isSpoken: Boolean = false) {
    val turn by animateFloatAsState(if (isFolded) 0f else 180f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "fold")
    val label = foldLabel(isFolded)
    val touch = if (onFold == null) {
        Modifier
    } else {
        Modifier.size(InboxRowHeight).then(if (isSpoken) Modifier.foldState(isFolded) else Modifier.clearAndSetSemantics {})
            .clickable(null, indication = null, onClickLabel = label, role = Role.Button, onClick = onFold)
    }
    Box(touch.padding(start = 6.dp), contentAlignment = Alignment.CenterStart) {
        AppIcon(
            R.drawable.ic_symbol_keyboard_arrow_down,
            Modifier.graphicsLayer { rotationZ = turn },
            iconSize,
            ZulixTheme.colors.textMuted,
            label.takeIf { isSpoken },
        )
    }
}

@Composable
private fun InboxRow(row: ConversationRow, realm: RealmState, modifier: Modifier, onMarkRead: () -> Unit, onClick: () -> Unit) {
    val colors = ZulixTheme.colors
    Row(
        modifier.fillMaxWidth().background(colors.row).lineBelow(colors.background).clickable(onClick = onClick)
            .then(if (row.isMuted) Modifier.alpha(MUTED) else Modifier)
            .heightIn(min = InboxRowHeight).padding(horizontal = 16.dp, vertical = InboxRowPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(InboxTextStart - 16.dp)) {
            if (row.conversation is Conversation.Direct) {
                DirectAvatar(row.conversation, realm, 28)
            }
        }
        val (name, statusEmoji) = conversationNameWithStatus(row.conversation, realm)
        Text(
            name,
            Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyLarge,
            fontStyle = row.conversation.nameStyle,
            inlineContent = statusEmoji,
        )
        InboxEnd {
            // TODO: Make the mark tappable, opening the topic's visibility menu as on desktop. Parked until
            // muting and following are worked on as a feature.
            val visibility = if (row.isMuted) TopicVisibility.MUTED else row.visibility
            if (visibility != TopicVisibility.INHERIT) Mark(visibility.symbol, visibility.description)
            if (row.hasMention) Mark(R.drawable.ic_symbol_alternate_email, R.string.mentioned)
            InboxCount(row.unread, colors.row, onMarkRead)
        }
    }
}

@Composable
private fun InboxEnd(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    Row(modifier.padding(start = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically, content)

/** On [background]. A tap marks what it counts as read, as in the web app. */
@Composable
private fun InboxCount(count: Int, background: Color, onMarkRead: () -> Unit) = UnreadCount(
    count,
    ZulixTheme.colors.badgeOn(background),
    Modifier.clickable(onClickLabel = stringResource(R.string.recent_mark_read), role = Role.Button, onClick = onMarkRead),
)

private fun Modifier.lineBelow(color: Color) = drawBehind {
    val height = 1.dp.toPx()
    drawRect(color, Offset(0f, size.height - height), Size(size.width, height))
}

/** Where all names start: after the margin, 28 dp for a picture or a channel's icon, and [InboxLeadGap]. */
private val InboxTextStart = 58.dp

private val InboxLeadGap = 14.dp

/** Headings and rows alike, unless a name wraps: Material's smallest target for a finger. */
private val InboxRowHeight = 48.dp

private val InboxRowPadding = 5.dp
