package dev.ondt.zulix.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.AccountSettings
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.session.InboxView
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.shownVisibility
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.ChannelSheet
import dev.ondt.zulix.ui.components.AppFilterChip
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.BotMark
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.MentionAndCount
import dev.ondt.zulix.ui.components.MutedRow
import dev.ondt.zulix.ui.components.NameWithState
import dev.ondt.zulix.ui.components.PlainRow
import dev.ondt.zulix.ui.components.PlainSwitch
import dev.ondt.zulix.ui.components.SheetFor
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.ViewSheet
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.channelClickable
import dev.ondt.zulix.ui.components.channelPresses
import dev.ondt.zulix.ui.components.foldLabel
import dev.ondt.zulix.ui.components.foldState
import dev.ondt.zulix.ui.components.holdable
import dev.ondt.zulix.ui.components.markReadAction
import dev.ondt.zulix.ui.components.markSize
import dev.ondt.zulix.ui.components.onHold
import dev.ondt.zulix.ui.components.rowContainer
import dev.ondt.zulix.ui.components.rowIconColor
import dev.ondt.zulix.ui.components.rowNameColor
import dev.ondt.zulix.ui.components.shownVisibility
import dev.ondt.zulix.ui.components.tapRipple
import dev.ondt.zulix.ui.feed.rememberRealmWithoutChannels
import dev.ondt.zulix.ui.feed.rememberWhileSame
import dev.ondt.zulix.ui.toScreen

// Everything unread, by channel. Its rows are flat and as wide as the screen, unlike the groups of the other lists.

/** The Inbox's top bar: how much is unread, and with filters, how much of it shows. */
@Composable
internal fun InboxTopBar(state: HomeUiState?, onBack: (() -> Unit)?, viewModel: HomeViewModel = hiltViewModel()) {
    val found by viewModel.foundInbox.collectAsStateWithLifecycle()
    val inbox = found?.inbox ?: state?.inbox
    val view = state?.inboxView ?: InboxView()
    val count = listOf(viewModel.inboxFilter.text.isNotEmpty(), view.mentions, view.followed).count { it }
    FilterTopBar(
        viewModel.inboxFilter,
        stringResource(HomeView.INBOX.title),
        stringResource(R.string.inbox_filter),
        count,
        onBack,
        onView = { viewModel.isInboxViewOpen = true },
        below = when {
            inbox == null || state == null -> "" // keeps its line, so that the title stays in place
            state.inboxTotal == 0 -> stringResource(R.string.inbox_nothing_unread)
            count > 0 -> stringResource(R.string.inbox_showing, inbox.unread, state.inboxTotal)
            else -> pluralStringResource(R.plurals.inbox_summary, inbox.size, inbox.unread, inbox.size)
        },
    )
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
    indent: InboxIndentViewModel = hiltViewModel(),
) {
    val isIndented by indent.isOn.collectAsStateWithLifecycle()
    val found by viewModel.foundInbox.collectAsStateWithLifecycle()
    val view = found?.view ?: state.inboxView
    val inbox = found?.inbox ?: state.inbox
    val filter = viewModel.inboxFilter
    val menuFor = rememberSaveable { mutableStateOf<Int?>(null) }
    val held = rememberHeld()
    SheetFor(menuFor) { id, onDismiss -> ChannelSheet(id, state.realm, onNavigate, onDismiss, ChannelTaps.views - lists.taps.inbox) }
    val reader = countReader()
    SheetFor(held) { open, onDismiss -> ConversationSheet(open, state.realm, onNavigate, onDismiss) }
    if (viewModel.isInboxViewOpen) InboxViewSheet(state, lists, viewModel) { viewModel.isInboxViewOpen = false }
    Column(Modifier.fillMaxSize().nestedScroll(rememberStripScroll(filter, listState))) {
        InboxFilterStrip(state.inboxView, viewModel)
        if (inbox.isEmpty && found == null && !view.isNarrowed) {
            InboxEmpty(onOpenView)
            return@Column
        }
        val current by rememberUpdatedState(state)
        val realm = rememberRealmWithoutChannels(state.realm)
        // The same one again for as long as it can be, or every row would be composed again.
        val rows = remember(realm, lists, isIndented, reader, onNavigate) {
            InboxRows(
                realm,
                lists,
                isIndented,
                reader,
                onHold = { row ->
                    val conversation = row.conversation
                    held.value = HeldConversation(conversation, current.realm.unreads.newest[conversation])
                },
                onMenu = { menuFor.value = it.channel.id },
                onNavigate,
            )
        }
        FilteredColumn(
            view to found?.query,
            filter,
            Modifier.weight(1f).fillMaxWidth().imePadding(),
            listState,
            listPadding,
        ) {
            if (inbox.isEmpty) item(key = "empty", contentType = "empty") { NothingFiltered(nothingText(view, found?.query)) }
            // What's found by its name shows wherever it is.
            inboxRows(inbox, rows, if (found == null) lists.folded else emptySet(), canFold = found == null)
            found?.let {
                leftOut(R.string.left_out_by_filters, it.byFilters, rows)
                leftOut(R.string.left_out_by_view, it.byView, rows)
            }
            if (found == null && state.inboxHidesMuted) {
                item(key = "hidden", contentType = "hidden") {
                    HiddenByView(stringResource(R.string.hides_muted), { viewModel.isInboxViewOpen = true }, animatedRow())
                }
            }
        }
    }
}

/** What all rows of the Inbox need. */
private class InboxRows(
    val realm: RealmState,
    val lists: ChannelListState,
    val isIndented: Boolean,
    val reader: CountReader,
    val onHold: (ConversationRow) -> Unit,
    val onMenu: (InboxChannel) -> Unit,
    val onNavigate: (Screen) -> Unit,
)

/** What's typed finds these too, but they aren't shown otherwise. */
private fun LazyListScope.leftOut(heading: Int, inbox: InboxList, rows: InboxRows) {
    if (inbox.isEmpty) return
    item(key = "left out $heading", contentType = "section") { SectionTitle(stringResource(heading, inbox.size), animatedRow()) }
    inboxRows(inbox, rows, folded = emptySet(), canFold = false, part = "$heading ", hasSections = false)
}

/** [part] sets the headings of a channel that's in several parts of the list apart. */
private fun LazyListScope.inboxRows(
    inbox: InboxList,
    rows: InboxRows,
    folded: Set<String>,
    canFold: Boolean,
    part: String = "",
    hasSections: Boolean = true,
) {
    fun conversations(shown: List<ConversationRow>) = items(shown, key = { "c" + it.conversation.key() }, contentType = { "row" }) { next ->
        val row = rememberWhileSame(next) { it }
        InboxRow(row, rows.realm, rows.isIndented, animatedRow(), { rows.reader.read(row.conversation) }, { rows.onHold(row) }) {
            rows.onNavigate(row.conversation.toScreen(isFromList = true))
        }
    }

    fun heading(key: String, shown: List<ConversationRow>, unread: Int, name: @Composable () -> String) =
        item(key = key, contentType = "section") {
            val isFolded = key in folded
            SectionHeading(
                name(),
                isFolded,
                canFold,
                unread,
                hasMention = shown.any { it.hasMention },
                mentionsOnlyMuted = shown.none { it.hasMention && !it.isMuted },
                mutedUnread = shown.filter { it.isMuted }.sumOf { it.unread },
                animatedRow(),
            ) { rows.lists.onFold(setOf(key), !isFolded) }
        }
    if (inbox.direct.isNotEmpty()) {
        if (hasSections) {
            heading(
                DIRECT_KEY,
                inbox.direct,
                inbox.direct.filterNot {
                    it.isMuted
                }.sumOf { it.unread },
            ) { stringResource(R.string.section_direct) }
        }
        if (DIRECT_KEY !in folded) conversations(inbox.direct)
    }
    for ((section, channels) in inbox.sections) {
        if (hasSections) {
            // Only what's muted doesn't count, as in the list of channels.
            val unread = channels.filterNot { it.countsOnlyMuted }.sumOf { channel -> channel.counted.sumOf { it.unread } }
            heading(section.foldKey, channels.flatMap { it.topics }, unread) { sectionName(section) }
        }
        if (section.foldKey in folded) continue
        for (next in channels) {
            val key = next.foldKey
            val isFolded = key in folded
            item(key = part + key, contentType = "channel") {
                val channel = rememberWhileSame(next) { it }
                InboxChannelHeader(
                    channel,
                    rows.lists.taps.inbox,
                    isFolded,
                    animatedRow(),
                    onFold = { rows.lists.onFold(setOf(key), !isFolded) },
                    onMarkRead = { rows.reader.read(channel.channel, channel.counted.map { it.conversation }) },
                    onMenu = { rows.onMenu(channel) },
                    rows.onNavigate,
                )
            }
            conversations(if (isFolded) emptyList() else next.topics)
        }
    }
}

/** Both on, only topics you follow with a mention of you are left. */
@Composable
private fun InboxFilterStrip(view: InboxView, viewModel: HomeViewModel) {
    val filter = viewModel.inboxFilter
    val mentions = stringResource(R.string.mentions)
    val followed = stringResource(R.string.recent_followed)
    val set = listOfNotNull(
        filter.typed(),
        SetFilter(R.drawable.ic_symbol_alternate_email, mentions) { viewModel.changeInboxView { it.copy(mentions = false) } }
            .takeIf { view.mentions },
        SetFilter(R.drawable.ic_follow, followed) { viewModel.changeInboxView { it.copy(followed = false) } }.takeIf { view.followed },
    )
    val choices = buildList<@Composable () -> Unit> {
        add {
            AppFilterChip(
                mentions,
                view.mentions,
                { viewModel.changeInboxView { it.copy(mentions = !it.mentions) } },
                icon = R.drawable.ic_symbol_alternate_email,
            )
        }
        add {
            AppFilterChip(
                followed,
                view.followed,
                { viewModel.changeInboxView { it.copy(followed = !it.followed) } },
                icon = R.drawable.ic_follow,
            )
        }
    }
    FilterStrip(filter, set, viewModel::resetInboxFilters, choices)
}

/** What the Inbox's list is. Folding closes the sheet, so that you see what it did. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InboxViewSheet(state: HomeUiState, lists: ChannelListState, viewModel: HomeViewModel, onDismiss: () -> Unit) {
    val groupsByFolder = state.realm.settings[AccountSettings.INBOX_FOLDERS] ?: true
    val reset = {
        viewModel.changeInboxView { it.copy(showsMuted = InboxView().showsMuted) }
        if (!groupsByFolder) viewModel.setInboxFolders(true)
    }
    ViewSheet(onDismiss, isDefault = state.inboxView.showsMuted == InboxView().showsMuted && groupsByFolder, reset) {
        PlainSwitch(
            stringResource(R.string.muted_topics),
            state.inboxView.showsMuted,
            { on -> viewModel.changeInboxView { it.copy(showsMuted = on) } },
        )
        state.realm.settings[AccountSettings.INBOX_FOLDERS]?.let { isOn ->
            PlainSwitch(stringResource(R.string.inbox_group_by_folder), isOn, viewModel::setInboxFolders)
        }
        val sections = state.inbox.sections
        if (sections.isNotEmpty()) {
            val channels = state.inbox.channels.map { it.foldKey }.toSet()
            val isFolded = sections.all { (section, channels) ->
                section.foldKey in lists.folded || channels.all { it.foldKey in lists.folded }
            }
            PlainRow(
                stringResource(if (isFolded) R.string.inbox_expand_all else R.string.inbox_collapse_all),
                {
                    val all = channels + sections.map { (section, _) -> section.foldKey } + DIRECT_KEY
                    lists.onFold(if (isFolded) all else channels, !isFolded)
                    onDismiss()
                },
                icon = if (isFolded) R.drawable.ic_symbol_unfold_more else R.drawable.ic_symbol_unfold_less,
            )
        }
    }
}

/** Says that the filters leave nothing. */
@Composable
private fun nothingText(view: InboxView, query: String?): String = if (query == null) {
    stringResource(
        when {
            view.mentions && view.followed -> R.string.inbox_empty_both
            view.mentions -> R.string.inbox_empty_mentions
            else -> R.string.inbox_empty_followed
        },
    )
} else {
    stringResource(
        when {
            view.mentions && view.followed -> R.string.filters_nothing_named
            view.mentions -> R.string.inbox_no_mention_named
            view.followed -> R.string.recent_no_followed_named
            else -> R.string.recent_no_unread_named
        },
        query,
    )
}

/** Nothing unread. The web app's empty Inbox (inbox_no_unreads.hbs) has the same way out as a link. */
@Composable
private fun InboxEmpty(onOpenView: (HomeView) -> Unit) = EmptyState(
    R.drawable.ic_symbol_inbox,
    stringResource(R.string.inbox_empty_title),
    Modifier.imePadding(),
    text = stringResource(R.string.inbox_empty_text),
    secondAction = stringResource(R.string.inbox_view_recent),
    onSecondAction = { onOpenView(HomeView.RECENT) },
)

/** What a channel is called among what's folded, and in the list. */
private val InboxChannel.foldKey get() = "channel${channel.id}"

private const val DIRECT_KEY = "section direct"

/** The same for a section, apart from those of the list of channels, which are kept in the same place. */
private val ChannelSection.foldKey
    get() = when (this) {
        ChannelSection.Pinned -> "section pinned"
        is ChannelSection.Folder -> "section folder$id"
        is ChannelSection.Rest -> "section other"
    }

@Composable
private fun InboxChannelHeader(
    item: InboxChannel,
    tap: ChannelAction,
    isFolded: Boolean,
    modifier: Modifier,
    onFold: () -> Unit,
    onMarkRead: () -> Unit,
    onMenu: () -> Unit,
    onNavigate: (Screen) -> Unit,
) = MutedRow(item.channel.isMuted) {
    val foldsByTap = tap == ChannelAction.FOLD && !item.channel.isGeneralChatOnly
    InboxHeader(
        item.channel.name,
        // TODO: Make the icon tappable, opening the channel's mute setting as on desktop. Parked until
        // muting and following are worked on as a feature.
        item.channel.shownVisibility,
        modifier.then(if (foldsByTap) Modifier.foldState(isFolded) else Modifier)
            .channelClickable(channelPresses(item.channel, onNavigate, tap, onMenu, isFolded, onFold)).markReadAction(onMarkRead),
        icon = { ChannelIcon(item.channel, size = 22.dp) },
        // The arrow folds whatever the tap does.
        arrow = { FoldArrow(isFolded, onFold.takeUnless { foldsByTap }, onMenu, isSpoken = !foldsByTap) },
    ) {
        MentionAndCount(item.hasMention, isMuted = item.countsOnlyMuted, onlyMuted = item.mentionsOnlyMuted) {
            UnreadCount(
                item.counted.sumOf { it.unread },
                background = MaterialTheme.colorScheme.surface,
                isMuted = it,
                onMarkRead = onMarkRead,
                onHold = onMenu,
            )
        }
    }
}

/** The arrow is right after the name and the icon of its [state]; the end is for the count and what goes with it. */
@Composable
private fun InboxHeader(
    name: String,
    state: TopicVisibility?,
    modifier: Modifier,
    icon: @Composable () -> Unit,
    arrow: @Composable () -> Unit,
    end: @Composable RowScope.() -> Unit,
) = Row(
    modifier.fillMaxWidth().heightIn(min = InboxRowHeight).padding(horizontal = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Box(Modifier.width(InboxPicture), contentAlignment = Alignment.Center) { icon() }
    Spacer(Modifier.width(InboxPictureGap))
    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
        NameWithState(
            AnnotatedString(name),
            state,
            Modifier.weight(1f, fill = false).padding(vertical = InboxRowPadding).semantics { heading() },
            color = rowNameColor,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodyLarge,
        )
        arrow()
    }
    InboxEnd(end)
}

/**
 * Points down while folded and up otherwise. A tap on it folds whatever a tap on the row does, or it's only
 * a picture without [onFold]. [onHold] is what holding the row does. [isSpoken]: as a button of its own, where the row
 * doesn't offer it to TalkBack.
 */
@Composable
private fun FoldArrow(isFolded: Boolean, onFold: (() -> Unit)?, onHold: () -> Unit, isSpoken: Boolean) {
    val turn by animateFloatAsState(if (isFolded) 0f else 180f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "fold")
    val label = foldLabel(isFolded)
    val presses = remember { MutableInteractionSource() }
    val touch = if (onFold == null) {
        Modifier
    } else {
        Modifier.size(InboxRowHeight).then(if (isSpoken) Modifier.foldState(isFolded) else Modifier.clearAndSetSemantics {})
            .onHold(onHold = onHold).clickable(presses, indication = null, onClickLabel = label, role = Role.Button, onClick = onFold)
    }
    Box(touch.padding(start = 6.dp), contentAlignment = Alignment.CenterStart) {
        AppIcon(
            R.drawable.ic_symbol_keyboard_arrow_down,
            Modifier.tapRipple(presses, PaddingValues(4.dp)).graphicsLayer { rotationZ = turn },
            markSize,
            rowIconColor,
            label.takeIf { isSpoken },
        )
    }
}

@Composable
private fun InboxRow(
    row: ConversationRow,
    realm: RealmState,
    isIndented: Boolean,
    modifier: Modifier,
    onMarkRead: () -> Unit,
    onHold: () -> Unit,
    onClick: () -> Unit,
) = MutedRow(row.isMuted) {
    Row(
        modifier.fillMaxWidth().background(rowContainer()).lineBelow(MaterialTheme.colorScheme.surface)
            .holdable(stringResource(row.conversation.menuLabel), onHold, onClick = onClick).markReadAction(onMarkRead)
            .heightIn(min = InboxRowHeight).padding(horizontal = 16.dp, vertical = InboxRowPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (val conversation = row.conversation) {
            is Conversation.Direct -> {
                if (conversation.otherUserIds.size > 1) {
                    AppIcon(R.drawable.ic_symbol_group, size = InboxPicture, tint = rowIconColor)
                } else {
                    DirectAvatar(conversation, realm, InboxPicture.value.toInt())
                }
                Spacer(Modifier.width(InboxPictureGap))
            }

            is Conversation.Topic -> if (isIndented) Spacer(Modifier.width(InboxPicture + InboxPictureGap))
        }
        // TODO: Make the icon tappable, opening the topic's visibility menu as on desktop. Parked until
        // muting and following are worked on as a feature.
        val isBot = (row.conversation as? Conversation.Direct)?.otherUserIds?.singleOrNull()?.let(realm.users::get)?.isBot == true
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            NameWithState(
                conversationNameText(row.conversation, realm),
                shownVisibility(row.conversation, realm),
                Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.bodyLarge,
                fontStyle = row.conversation.nameStyle,
            )
            if (isBot) BotMark()
        }
        InboxEnd {
            MentionAndCount(row.hasMention) { UnreadCount(row.unread, isMuted = it, onMarkRead = onMarkRead, onHold = onHold) }
        }
    }
}

@Composable
private fun InboxEnd(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.padding(start = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically, content)

private fun Modifier.lineBelow(color: Color) = drawBehind {
    val height = 1.dp.toPx()
    drawRect(color, Offset(0f, size.height - height), Size(size.width, height))
}

/** Before the name of a channel or of people. Topics have none and start where the names do, or at the margin without [InboxIndent]. */
private val InboxPicture = 24.dp

private val InboxPictureGap = 8.dp

/** Headings and rows alike, unless the text is large: Material's smallest target for a finger. The topic bars of feeds are as high. */
internal val InboxRowHeight = 48.dp

private val InboxRowPadding = 5.dp
