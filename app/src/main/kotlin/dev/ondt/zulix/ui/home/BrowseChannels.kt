package dev.ondt.zulix.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canCreateChannels
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.ChannelSheet
import dev.ondt.zulix.ui.channel.ChannelSheetViewModel
import dev.ondt.zulix.ui.channel.ForBar
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.AppMenu
import dev.ondt.zulix.ui.components.ChannelPresses
import dev.ondt.zulix.ui.components.ChoiceMenu
import dev.ondt.zulix.ui.components.ConnectionNotice
import dev.ondt.zulix.ui.components.EmptyMessage
import dev.ondt.zulix.ui.components.EnterMark
import dev.ondt.zulix.ui.components.FieldTopBar
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.NoticeMargin
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.PillField
import dev.ondt.zulix.ui.components.SheetFor
import dev.ondt.zulix.ui.components.ShowMarked
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.emptyItem
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.components.noticeRoomOnceShown
import dev.ondt.zulix.ui.components.pickFrom
import dev.ondt.zulix.ui.components.pillFieldColor
import dev.ondt.zulix.ui.components.rememberEnterMark
import dev.ondt.zulix.ui.components.rememberHeldName
import dev.ondt.zulix.ui.components.takesEnter
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.newconversation.matches
import dev.ondt.zulix.ui.newconversation.matching
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

// The channels you aren't subscribed to, from the web app's list of all channels (stream_settings_ui.ts). Typing also finds
// yours and the archived ones, which otherwise are elsewhere: in the Channels tab and in ArchivedChannels.kt.

@HiltViewModel(assistedFactory = BrowseChannelsViewModel.Factory::class)
class BrowseChannelsViewModel @AssistedInject constructor(
    @Assisted screen: Screen.BrowseChannels,
    shown: ShownLogin,
    private val settings: TabFilterSettings,
    channelTaps: ChannelTapSettings,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(screen: Screen.BrowseChannels): BrowseChannelsViewModel
    }

    private val login = shown.get()
    val realm: StateFlow<RealmState?> = login.session.state
    val status: StateFlow<ConnectionStatus> = login.session.status
    val taps: StateFlow<ChannelTaps?> = channelTaps.taps

    /** While you're editing it, the field is in the top bar's place. It stays there as long as it has text. */
    val filter = ListFilter()

    /** Null for a moment at startup. */
    val view: StateFlow<BrowseView?> = settings.browse(login.account, viewModelScope)

    /** All the list has had since it was opened, so that one you've just subscribed to stays where it is. */
    private val listed = LinkedHashSet<Int>()

    /** What each is sorted by, as it was at first: a new subscriber, such as you, moves nothing. */
    private val ranks = HashMap<Int, Int>()
    private var rankedBy: BrowseSort? = null

    init {
        if (screen.text.isNotEmpty()) {
            filter.field.setTextAndPlaceCursorAtEnd(screen.text)
            filter.isEditing = true
        }
    }

    fun change(change: (BrowseView) -> BrowseView) = settings.changeBrowse(login.account, change)

    internal fun channels(realm: RealmState, sort: BrowseSort): BrowsedChannels {
        listed += realm.otherChannels.keys
        if (sort != rankedBy) ranks.clear()
        rankedBy = sort
        val byName = compareBy(String.CASE_INSENSITIVE_ORDER, Channel::name)
        val order = when (sort) {
            BrowseSort.NAME -> byName
            BrowseSort.SUBSCRIBERS -> compareByDescending<Channel> { rank(it.id, it.subscriberCount) }.then(byName)
            BrowseSort.TRAFFIC -> compareByDescending<Channel> { rank(it.id, it.weeklyTraffic) }.then(byName)
        }
        val (archived, others) = (realm.otherChannels.values + realm.channels.values).sortedWith(order).partition { it.isArchived }
        val (open, yours) = others.partition { it.id in listed }
        return BrowsedChannels(open, yours, archived)
    }

    // Unknown is less than none.
    private fun rank(channelId: Int, count: Int?) = ranks.getOrPut(channelId) { count ?: -1 }
}

/** The channels you weren't subscribed to when the screen opened ([open]), [yours] and the [archived] ones, all in the list's order. */
internal class BrowsedChannels(val open: List<Channel>, val yours: List<Channel>, val archived: List<Channel>) {
    private val sections by lazy {
        listOf(FoundSection.OPEN to open, FoundSection.YOURS to yours, FoundSection.ARCHIVED to archived)
            .map { (section, channels) -> Triple(section, channels.choices { name }, channels.choices { "$name $description" }) }
    }

    /** What has all the [words] in its name, the best first, and then what has them in its description. */
    fun find(words: List<String>): List<Pair<FoundSection, List<Channel>>> = sections.map { (section, names, texts) ->
        section to (names.matching(words) + texts.filter { it.matches(words) }).map { it.value }.distinctBy { it.id }
    }.filter { (_, found) -> found.isNotEmpty() }

    private fun List<Channel>.choices(text: Channel.() -> String) = map { Choice(it, it.text().folded()) }
}

internal enum class FoundSection(val title: Int) {
    OPEN(R.string.channels_not_subscribed),
    YOURS(R.string.channels_subscribed),
    ARCHIVED(R.string.channels_archived),
}

/** What the screen shows: what's [found] for the [query], or without one [all] that you aren't subscribed to. */
private class Browsed(val query: String, val all: BrowsedChannels, val found: List<Pair<FoundSection, List<Channel>>>) {
    val rows = found.flatMap { (_, channels) -> channels }

    /** How many headings are above the row at [index] of [rows]. */
    fun headingsBefore(index: Int): Int {
        var first = 0
        return 1 + found.count { (_, channels) ->
            first += channels.size
            first <= index
        }
    }
}

@Composable
fun BrowseChannelsScreen(
    screen: Screen.BrowseChannels,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: BrowseChannelsViewModel = hiltViewModel<BrowseChannelsViewModel, BrowseChannelsViewModel.Factory> { it.create(screen) },
) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val saved by viewModel.view.collectAsStateWithLifecycle()
    val taps by viewModel.taps.collectAsStateWithLifecycle()
    val view = saved ?: BrowseView()
    val menuFor = rememberSaveable { mutableStateOf<Int?>(null) }
    val focusManager = LocalFocusManager.current
    val open = { to: Screen ->
        focusManager.clearFocus()
        onNavigate(to)
    }
    val query = viewModel.filter.text
    val known = realm
    val all = remember(known?.channels, known?.otherChannels, view.sort) { known?.let { viewModel.channels(it, view.sort) } }
    val browsed = remember(all, query) {
        all?.let { Browsed(query, it, found = if (query.isEmpty()) emptyList() else it.find(filterWords(query))) }
    }
    val mark = rememberEnterMark(query)
    val presses = @Composable { channel: Channel ->
        browsePresses(channel, known, taps ?: ChannelTaps(), open) { menuFor.value = channel.id }
    }
    Scaffold(
        topBar = {
            val found = browsed?.rows.orEmpty()
            val marked = found.getOrNull(mark.index)?.let { presses(it) }
            BrowseBar(viewModel.filter, found, mark, { marked?.onClick?.invoke() }) {
                BrowseTitleBar(known, view, all, onBack, open, viewModel)
            }
        },
    ) { padding ->
        val bars = padding.behindGestureBar()
        val bottom = padding.bottomBehind(bars)
        Box(Modifier.padding(bars).consumeWindowInsets(bars).fillMaxSize()) {
            if (known != null && saved != null && browsed != null) {
                BrowseList(browsed, known, view, mark, bottom + noticeRoomOnceShown(status), open, presses, viewModel)
            }
            ConnectionNotice(
                status,
                Modifier.align(Alignment.BottomCenter)
                    .padding(start = NoticeMargin, end = NoticeMargin, bottom = bottom + NoticeMargin),
            )
        }
    }
    known?.let { SheetFor(menuFor) { id, onDismiss -> ChannelSheet(id, it, open, onDismiss, ChannelTaps.views) } }
}

/**
 * The [title], or the field in its place, whose Enter takes the marked one of the channels [found]. The arrow and going back
 * empty the field, closing the keyboard only ends it if there's nothing in it.
 */
@Composable
private fun BrowseBar(filter: ListFilter, found: List<Channel>, mark: EnterMark, onPick: (Channel) -> Unit, title: @Composable () -> Unit) {
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val leave = {
        focusManager.clearFocus()
        filter.isEditing = false
        // The bar and the list together would take more than a frame's time, so the list changes in the next ones.
        if (filter.text.isNotEmpty()) {
            scope.launch {
                repeat(2) { withFrameNanos {} }
                filter.field.clearText()
            }
        }
    }
    BackHandler(filter.isEditing, leave)
    AnimatedContent(filter.isEditing, transitionSpec = { crossfade() }, label = "bar") { isEditing ->
        if (!isEditing) return@AnimatedContent title()
        val focus = remember { FocusRequester() }
        var isFocused by remember { mutableStateOf(false) }
        // Back from one of the channels found, the keyboard would cover the others.
        LaunchedEffect(focus) { if (filter.text.isEmpty()) focus.requestFocus() }
        val close = { if (filter.text.isEmpty()) leave() else focusManager.clearFocus() }
        OnKeyboardClosed({ isFocused }, close)
        FieldTopBar {
            PillField(
                filter.field,
                stringResource(R.string.channels_find),
                stringResource(R.string.recent_clear_filter),
                isActive = true,
                Modifier.weight(1f).focusRequester(focus).onFocusChanged { isFocused = it.isFocused }.takesEnter(found, mark, onPick),
                onKeyboardAction = { if (!mark.pickFrom(found, onPick)) close() },
            ) { AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.filter_leave), leave) }
        }
    }
}

/** With the field below it, which moves into the bar's place when it's pressed. */
@Composable
private fun BrowseTitleBar(
    realm: RealmState?,
    view: BrowseView,
    all: BrowsedChannels?,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: BrowseChannelsViewModel,
) = Column {
    val canCreate = remember(realm) { realm?.canCreateChannels == true }
    PageTopBar(stringResource(R.string.channels_browse), onBack) {
        if (canCreate) ForBar { CreateButton(stringResource(R.string.channels_create_spoken)) { onNavigate(Screen.CreateChannel) } }
        val actions = listOfNotNull(
            MenuAction(
                stringResource(R.string.channels_group_by_folder),
                R.drawable.ic_symbol_folder,
                isChecked = view.isGrouped,
            ) { viewModel.change { it.copy(isGrouped = !it.isGrouped) } }.takeIf { all?.open.orEmpty().any { it.folderId != null } },
            MenuAction(stringResource(R.string.channels_archived_all), R.drawable.ic_symbol_inventory_2) {
                onNavigate(Screen.ArchivedChannels)
            }
                .takeIf { all?.archived.orEmpty().isNotEmpty() },
        )
        if (actions.isNotEmpty()) {
            var isOpen by remember { mutableStateOf(false) }
            Box {
                AppIconButton(R.drawable.ic_symbol_more_vert, stringResource(R.string.more_options), { isOpen = true })
                AppMenu(isOpen, { isOpen = false }, actions)
            }
        }
    }
    // Only looks like the field: what takes the text is in the top bar's place.
    Surface(
        { viewModel.filter.isEditing = true },
        Modifier.fillMaxWidth().padding(start = GroupMargin, end = GroupMargin, bottom = 8.dp),
        shape = CircleShape,
        color = pillFieldColor(isActive = false),
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Row(
            Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            Arrangement.spacedBy(16.dp),
            Alignment.CenterVertically,
        ) {
            AppIcon(R.drawable.ic_symbol_search)
            Text(
                stringResource(R.string.channels_find),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

/** In a list's top bar. TalkBack reads it as [label]. With large text it's only the icon, as the title needs the room. */
@Composable
internal fun CreateButton(label: String, text: String = stringResource(R.string.channels_create), onClick: () -> Unit) {
    if (isLargeFont()) {
        val name = rememberHeldName()
        return FilledIconButton(onClick, IconButtonDefaults.shapes(), name.hold()) {
            AppIcon(R.drawable.ic_symbol_add, contentDescription = label)
            name.Tooltip(label)
        }
    }
    MainButton(
        text,
        onClick,
        // The title ends where this begins.
        Modifier.padding(start = 8.dp).semantics { contentDescription = label },
        icon = R.drawable.ic_symbol_add,
    )
}

@Composable
private fun BrowseList(
    browsed: Browsed,
    realm: RealmState,
    view: BrowseView,
    mark: EnterMark,
    bottomPadding: Dp,
    onNavigate: (Screen) -> Unit,
    presses: @Composable (Channel) -> ChannelPresses,
    viewModel: BrowseChannelsViewModel,
    /** The same that the sheet has. */
    actions: ChannelSheetViewModel = hiltViewModel(),
) {
    val all = browsed.all
    val query = browsed.query
    val listState = rememberLazyListState()
    val joinWidth = rememberJoinWidth()
    val openIds = remember(all) { all.open.mapTo(HashSet()) { it.id } }
    val count = all.open.count { it.id !in realm.channels }
    val groups = remember(all, view.isGrouped, realm.folders) {
        if (view.isGrouped) all.open.byFolder(realm) else listOf(null to all.open)
    }
    val otherFolder = stringResource(R.string.recent_folder_uncategorized)
    val marked = browsed.rows.getOrNull(mark.index)?.id
    if (query.isNotEmpty()) ShowMarked(mark, listState, before = browsed.headingsBefore(mark.index))

    // Another one each time. Compose would change the same one in place, and with it the rows that are about to leave.
    val row = remember(browsed, realm, joinWidth, openIds, marked, presses, actions) {
        @Composable { channel: Channel, shapes: ListItemShapes ->
            BrowsedRow(
                channel,
                realm,
                shapes,
                presses(channel),
                joinWidth,
                hasJoin = channel.id in openIds,
                hasFigures = query.isEmpty(),
                isMarked = query.isNotEmpty() && channel.id == marked,
            ) { actions.subscribe(channel) }
        }
    }
    FilteredColumn(
        Triple(view.sort, view.isGrouped, query),
        viewModel.filter,
        Modifier.fillMaxSize().imePadding(),
        listState,
        PaddingValues(bottom = bottomPadding),
    ) {
        if (query.isEmpty()) {
            if (all.open.isEmpty()) {
                emptyItem { EmptyMessage(R.drawable.ic_symbol_tag, stringResource(R.string.channels_available_empty)) }
            } else {
                item(key = "heading", contentType = "sort") {
                    GroupHeading(stringResource(R.string.channels_not_subscribed_count, count), animatedRow()) {
                        SortButton(view.sort) { sort -> viewModel.change { it.copy(sort = sort) } }
                    }
                }
            }
            for ((folder, channels) in groups) {
                if (view.isGrouped) heading("folder ${folder?.id}") { folder?.name ?: otherFolder }
                channels(channels, row)
            }
            if (all.archived.isNotEmpty()) {
                groupItems(listOf("archived"), key = { it }, contentType = { it }, modifier = { animatedRow() }) { _, shapes ->
                    ArchivedRow(all.archived.size, shapes) { onNavigate(Screen.ArchivedChannels) }
                }
            }
        } else {
            if (browsed.found.isEmpty()) {
                emptyItem(isAtTop = true) { NoMatches() }
            }
            for ((section, channels) in browsed.found) {
                heading("section $section") { stringResource(section.title) }
                channels(channels, row)
            }
        }
    }
}

private fun LazyListScope.heading(key: String, text: @Composable () -> String) =
    item(key = key, contentType = "heading") { GroupHeading(text(), animatedRow()) }

private fun LazyListScope.channels(channels: List<Channel>, row: @Composable (Channel, ListItemShapes) -> Unit) =
    groupItems(channels, key = { it.id }, contentType = { "channel" }, modifier = { animatedRow() }, row = row)

/** In the folders' own order, and last those that are in none. */
private fun List<Channel>.byFolder(realm: RealmState) = groupBy { channel -> realm.folders[channel.folderId]?.takeIf { !it.isArchived } }
    .toList().sortedBy { (folder, _) -> folder?.order ?: Int.MAX_VALUE }

@Composable
private fun SortButton(sort: BrowseSort, onSort: (BrowseSort) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    val height = ButtonDefaults.ExtraSmallContainerHeight
    Box {
        TextButton(
            { isOpen = true },
            ButtonDefaults.shapes(),
            // Material's height for a small button, as it's in a line of small text.
            Modifier.heightIn(min = height),
            contentPadding = PaddingValues(start = 12.dp, end = 8.dp),
        ) {
            Text(stringResource(sort.label), maxLines = 1)
            AppIcon(R.drawable.ic_symbol_arrow_drop_down, size = ButtonDefaults.iconSizeFor(ButtonDefaults.MinHeight))
        }
        ChoiceMenu(isOpen, { isOpen = false }, BrowseSort.entries.map { it to stringResource(it.label) }, sort, onSort)
    }
}
