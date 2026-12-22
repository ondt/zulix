package dev.ondt.zulix.ui.home

import android.content.ClipData
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetState
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.recent.FolderFilter
import dev.ondt.zulix.core.recent.RecentConversation
import dev.ondt.zulix.core.recent.RecentFilters
import dev.ondt.zulix.core.recent.RecentSortBy
import dev.ondt.zulix.core.recent.RecentView
import dev.ondt.zulix.core.recent.RelativeTime
import dev.ondt.zulix.core.recent.directNames
import dev.ondt.zulix.core.recent.folderChoices
import dev.ondt.zulix.core.recent.hasFolders
import dev.ondt.zulix.core.recent.participants
import dev.ondt.zulix.core.session.PresenceStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.debug.StartContentShown
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.PresenceDot
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.foldState
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.content.InlineText
import dev.ondt.zulix.ui.feed.directNamesWithStatus
import dev.ondt.zulix.ui.feed.namesWithStatus
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.filledButtonColors
import dev.ondt.zulix.ui.toScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

// The web app's recent conversations view (recent_view_ui.ts and its templates), on a phone: the
// same views, filters, sorts and data, each row on two lines instead of the table's one.

// region Top bar

/**
 * Opens and closes the rows with the filters. While they're closed, a dot says that some filter
 * isn't at its default, and TalkBack hears which.
 */
@Composable
fun RecentFiltersButton(viewModel: RecentViewModel = hiltViewModel()) {
    val areOpen by viewModel.areFiltersOpen.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val set = state?.let { setFilters(it.filters, it.realm) }.orEmpty()
    val description =
        if (set.isEmpty()) stringResource(R.string.recent_filters) else stringResource(R.string.recent_filters_set, set.joinToString())
    IconButton(viewModel::toggleFilters, Modifier.foldState(isFolded = !areOpen)) {
        BadgedBox(badge = { if (!areOpen && set.isNotEmpty()) Badge(containerColor = ZulixTheme.colors.brandText) }) {
            AppIcon(R.drawable.ic_filter_alt, contentDescription = description)
        }
    }
}

/** The names of the filters that aren't at their defaults, in the order of [Controls]. */
@Composable
private fun setFilters(filters: RecentFilters, realm: RealmState): List<String> {
    val default = RecentFilters()
    return listOfNotNull(
        if (filters.view != default.view) stringResource(filters.view.label) else null,
        if (filters.folder != default.folder) folderName(filters.folder, realm) else null,
        if (filters.includeDms) stringResource(R.string.recent_include_dms) else null,
        if (filters.unread) stringResource(R.string.recent_unread) else null,
        if (filters.participated) stringResource(R.string.recent_participated) else null,
    )
}

/** The sort menu at the end of the top bar: the web app sorts by its table's headers. */
@Composable
fun RecentSortMenu(viewModel: RecentViewModel = hiltViewModel()) {
    val sort by viewModel.sort.collectAsStateWithLifecycle()
    var isOpen by remember { mutableStateOf(false) }
    Box {
        AppIconButton(R.drawable.ic_more_vertical, stringResource(R.string.more_options), { isOpen = true })
        DropdownMenu(isOpen, { isOpen = false }) {
            Text(
                stringResource(R.string.recent_sort_by),
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                style = MaterialTheme.typography.titleSmall,
                color = ZulixTheme.colors.sectionHeading,
            )
            for ((column, label) in listOf(
                RecentSortBy.TIME to R.string.recent_sort_time,
                RecentSortBy.CHANNEL to R.string.recent_sort_channel,
                RecentSortBy.CONVERSATION to R.string.recent_sort_conversation,
                RecentSortBy.UNREAD to R.string.recent_sort_unread,
            )) {
                val isCurrent = sort.by == column
                // The arrow shows the direction it sorts in now, or will when chosen, as the web app's headers do.
                val down = column in sort.descending
                DropdownMenuItem(
                    text = { Text(stringResource(label), fontWeight = if (isCurrent) FontWeight.SemiBold else null) },
                    leadingIcon = {
                        Box(Modifier.size(20.dp)) { if (isCurrent) AppIcon(R.drawable.ic_check, size = 20.dp) }
                    },
                    trailingIcon = {
                        AppIcon(
                            R.drawable.ic_sort_arrow_down,
                            if (down) Modifier else Modifier.rotate(180f),
                            18.dp,
                            ZulixTheme.colors.textMuted.copy(alpha = if (isCurrent) 1f else 0.5f),
                            stringResource(if (down) R.string.recent_sort_descending else R.string.recent_sort_ascending),
                        )
                    },
                    onClick = { viewModel.chooseSort(column) },
                )
            }
        }
    }
}

// endregion

// region List

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecentList(
    listPadding: PaddingValues,
    snackbar: SnackbarHostState,
    onNavigate: (Screen) -> Unit,
    viewModel: RecentViewModel = hiltViewModel(),
) {
    val resources = LocalResources.current
    var menuFor by remember { mutableStateOf<Conversation?>(null) }
    val sheet = rememberModalBottomSheetState()
    LaunchedEffect(viewModel) {
        viewModel.failures.collect { error ->
            // The menu stays open after a choice, and would cover the snackbar.
            launch {
                sheet.hide()
                menuFor = null
            }
            launch { snackbar.showSnackbar(resources.errorMessage(error)) }
        }
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val ui = state ?: return
    StartContentShown()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val now by produceState(Instant.now()) {
        // Desktop redraws its times every minute or so; so does this.
        while (true) {
            delay(30_000)
            value = Instant.now()
        }
    }
    // Presence is only asked for while direct messages are shown.
    val presence = if (ui.filters.includeDms) viewModel.presence.collectAsStateWithLifecycle(null).value else null
    val zone = remember { ZoneId.systemDefault() }
    val areFiltersOpen by viewModel.areFiltersOpen.collectAsStateWithLifecycle()
    val listState = rememberTabListState()
    LaunchedEffect(viewModel, listState) {
        viewModel.areFiltersOpen.drop(1).collect { if (it) listState.animateScrollToItem(0) }
    }
    val motion = MaterialTheme.motionScheme
    LazyColumn(Modifier.fillMaxSize(), listState, listPadding) {
        item(key = "controls", contentType = "controls") {
            // Never without a height: the list would take the first row for its top, and open the filters out of view.
            Box(Modifier.fillMaxWidth().heightIn(min = 1.dp)) {
                AnimatedVisibility(
                    areFiltersOpen,
                    enter = expandVertically(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
                    exit = shrinkVertically(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
                ) { Controls(ui, query, viewModel) }
            }
        }
        if (ui.rows.isEmpty()) {
            item(key = "empty", contentType = "empty") {
                // Not EmptyState, which scrolls by itself: the list scrolls here.
                Column(Modifier.fillMaxWidth().padding(32.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                    AppIcon(R.drawable.ic_recent, size = 40.dp, tint = ZulixTheme.colors.icon)
                    Text(
                        stringResource(if (ui.hasAny) R.string.recent_no_matches else R.string.recent_empty),
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center,
                    )
                    if (ui.hasAny && (ui.filters != RecentFilters() || query.isNotEmpty())) {
                        Button(viewModel::resetFilters, Modifier.padding(top = 8.dp), colors = filledButtonColors()) {
                            Text(stringResource(R.string.recent_reset_filters))
                        }
                    }
                }
            }
        }
        itemsIndexed(ui.rows, key = { _, row -> "c" + row.conversation.key() }, contentType = { _, _ -> "row" }) { index, row ->
            RecentRow(
                row, ui.realm, RelativeTime.of(row.lastMessage.sentAt, now, zone),
                showUnreadBar = !ui.filters.unread, divider = index > 0, Modifier.animateItem(),
                presenceOf = { presence?.of(it) },
                onClick = { onNavigate(row.conversation.toScreen()) },
                onMarkRead = { viewModel.markRead(row.conversation) },
                onMenu = { menuFor = row.conversation },
            )
        }
    }
    val menuRow = ui.rows.find { it.conversation == menuFor }
    if (menuRow != null) TopicSheet(menuRow, ui.realm, viewModel, sheet) { menuFor = null }
}

// endregion

// region Controls

/**
 * Three rows that scroll with the list while [RecentFiltersButton] has them open: the view and the folder, the web app's three filters,
 * then its "Filter topics" field. 16dp side margins; 12dp above, between and below the rows.
 * A chip row scrolls sideways when it doesn't fit, with the 16dp at both of its ends, rather
 * than squeezing its chips. The chips are drawn 32dp tall without Material's 48dp layout
 * padding; touches near them still reach them, as Compose widens small touch targets to 48dp.
 */
@Composable
private fun Controls(ui: RecentUiState, query: String, viewModel: RecentViewModel) =
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Column(Modifier.fillMaxWidth().padding(vertical = ControlsGap), verticalArrangement = Arrangement.spacedBy(ControlsGap)) {
            ChipRow {
                ViewChip(ui.filters.view, viewModel::setView)
                if (ui.realm.hasFolders) FolderChip(ui.filters.folder, ui.realm, viewModel::setFolder)
            }
            ChipRow {
                Toggle(R.string.recent_include_dms, ui.filters.includeDms, viewModel::setIncludeDms)
                Toggle(R.string.recent_unread, ui.filters.unread, viewModel::setUnread)
                Toggle(R.string.recent_participated, ui.filters.participated, viewModel::setParticipated)
            }
            FilterField(query, viewModel::setQuery, Modifier.padding(horizontal = 16.dp))
        }
    }

private val ControlsGap = 12.dp

@Composable
private fun ChipRow(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
    content = content,
)

/** Material's 14sp chip label, in Zulix's SemiBold: the three filters fit a 360dp screen at the normal font size. */
private val chipLabel @Composable get() = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp)

@Composable
private fun Toggle(label: Int, selected: Boolean, onChange: (Boolean) -> Unit) = FilterChip(
    selected,
    { onChange(!selected) },
    { Text(stringResource(label), style = chipLabel) },
    leadingIcon = if (selected) {
        { AppIcon(R.drawable.ic_check, size = FilterChipDefaults.IconSize) }
    } else {
        null
    },
    colors = chipColors(),
)

/** Selected, a filter is in the web app's selected filter colors, brand text on a subtle brand fill. */
@Composable
private fun chipColors() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = ZulixTheme.colors.brandSubtle,
    labelColor = ZulixTheme.colors.textMuted,
    selectedLabelColor = ZulixTheme.colors.brandSubtleText,
    iconColor = ZulixTheme.colors.textMuted,
    selectedLeadingIconColor = ZulixTheme.colors.brandSubtleText,
    selectedTrailingIconColor = ZulixTheme.colors.brandSubtleText,
)

@Composable
private fun ViewChip(view: RecentView, onChoose: (RecentView) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            false,
            { isOpen = true },
            { Text(stringResource(view.label), style = chipLabel) },
            trailingIcon = { AppIcon(R.drawable.ic_chevron_down, size = FilterChipDefaults.IconSize) },
            colors = chipColors(),
        )
        DropdownMenu(isOpen, { isOpen = false }) {
            // In the web app's order, the current one in bold.
            for (option in RecentView.entries) {
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(stringResource(option.label), fontWeight = if (option == view) FontWeight.SemiBold else null)
                            Text(
                                stringResource(option.description),
                                style = MaterialTheme.typography.bodySmall,
                                color = ZulixTheme.colors.textMuted,
                            )
                        }
                    },
                    onClick = {
                        isOpen = false
                        onChoose(option)
                    },
                )
            }
        }
    }
}

private val RecentView.label get() = when (this) {
    RecentView.FOLLOWED_TOPICS -> R.string.recent_view_followed
    RecentView.STANDARD -> R.string.recent_view_standard
    RecentView.ALL_TOPICS -> R.string.recent_view_all
}

private val RecentView.description get() = when (this) {
    RecentView.FOLLOWED_TOPICS -> R.string.recent_view_followed_text
    RecentView.STANDARD -> R.string.recent_view_standard_text
    RecentView.ALL_TOPICS -> R.string.recent_view_all_text
}

/**
 * Like the web app's folder button, highlighted while it filters. The web app then puts a
 * magnifier on the folder; here it's the funnel, as the magnifier only means message search.
 */
@Composable
private fun FolderChip(folder: FolderFilter, realm: RealmState, onChoose: (FolderFilter) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    val active = folder != FolderFilter.Any
    Box {
        FilterChip(
            active,
            { isOpen = true },
            {
                Text(
                    folderName(folder, realm),
                    style = chipLabel,
                    fontStyle = folder.style,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingIcon = {
                AppIcon(
                    if (active) R.drawable.ic_filter_alt else R.drawable.ic_folder_chevron,
                    size = FilterChipDefaults.IconSize,
                    contentDescription = stringResource(R.string.recent_filter_by_folder),
                )
            },
            trailingIcon = { AppIcon(R.drawable.ic_chevron_down, size = FilterChipDefaults.IconSize) },
            colors = chipColors(),
        )
        DropdownMenu(isOpen, { isOpen = false }) {
            for (option in realm.folderChoices()) {
                DropdownMenuItem(
                    text = {
                        Text(
                            folderName(option, realm),
                            fontStyle = option.style,
                            fontWeight = if (option == folder) FontWeight.SemiBold else null,
                        )
                    },
                    onClick = {
                        isOpen = false
                        onChoose(option)
                    },
                )
            }
        }
    }
}

/** The web app writes its two special choices in italics. */
private val FolderFilter.style get() = if (this is FolderFilter.Folder) null else FontStyle.Italic

@Composable
private fun folderName(folder: FolderFilter, realm: RealmState) = when (folder) {
    FolderFilter.Any -> stringResource(R.string.recent_folder_any)
    FolderFilter.Uncategorized -> stringResource(R.string.recent_folder_uncategorized)
    is FolderFilter.Folder -> realm.folders[folder.id]?.name.orEmpty()
}

/**
 * The web app's "Filter topics" field: outlined, 40dp tall with 8dp corners, the funnel at the
 * start (the web app's magnifier, but in Zulix that only means message search) and a button to
 * clear it at the end while it has text. The text isn't kept, as there.
 */
@Composable
private fun FilterField(query: String, onChange: (String) -> Unit, modifier: Modifier) {
    val colors = ZulixTheme.colors
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val style = MaterialTheme.typography.bodyLarge.copy(color = colors.text)
    val shape = RoundedCornerShape(8.dp)
    BasicTextField(
        query, onChange,
        modifier.fillMaxWidth().height(40.dp).onFocusChanged { focused = it.isFocused },
        textStyle = style, singleLine = true, cursorBrush = SolidColor(colors.text),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
        decorationBox = { field ->
            Row(
                Modifier.fillMaxSize().background(colors.filterField, shape)
                    .border(1.dp, if (focused) colors.inputFocus else colors.filterFieldBorder, shape)
                    .padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(R.drawable.ic_filter_alt, size = 18.dp, tint = colors.textMuted)
                Box(
                    Modifier.weight(1f).padding(start = 10.dp, end = if (query.isEmpty()) 12.dp else 0.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (query.isEmpty()) {
                        Text(
                            stringResource(R.string.recent_filter_topics),
                            style = style,
                            color = colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    field()
                }
                if (query.isNotEmpty()) {
                    AppIconButton(
                        R.drawable.ic_close,
                        stringResource(R.string.recent_clear_filter),
                        { onChange("") },
                        Modifier.size(40.dp),
                        tint = colors.textMuted,
                    )
                }
            }
        },
    )
}

/** Inside the field: darker than the screen on dark, white on light, as the web app's inputs. */
private val dev.ondt.zulix.ui.theme.ZulixColors.filterField: Color
    get() = if (isDark) Color.Black.copy(alpha = 0.27f) else Color.White

/** The web app's input border: the text color, faint. */
private val dev.ondt.zulix.ui.theme.ZulixColors.filterFieldBorder: Color
    get() = text.copy(alpha = if (isDark) 0.22f else 0.2f)

// endregion

// region Menu

/**
 * The web app's topic menu, from the visibility icon or a long press: the topic's visibility,
 * marking it read and copying its link. For a direct message, only marking it read.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopicSheet(row: RecentConversation, realm: RealmState, viewModel: RecentViewModel, sheet: SheetState, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    fun close(then: suspend () -> Unit = {}) {
        scope.launch {
            then()
            sheet.hide()
            onDismiss()
        }
    }
    val topic = row.conversation as? Conversation.Topic
    AppBottomSheet(onDismiss, sheet) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (topic != null) ChannelIcon(realm.channels[topic.channelId], size = 18.dp)
            Text(
                recentName(row, realm),
                Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
                fontStyle = row.conversation.nameStyle,
            )
        }
        val channel = topic?.let { realm.channels[it.channelId] }
        // The web app's switcher; Unmute only where it means something, as there. Since Zulip 7.0.
        if (topic != null && channel != null && !channel.isArchived && realm.featureLevel >= 170) {
            val choices = listOfNotNull(
                TopicVisibility.MUTED,
                TopicVisibility.INHERIT,
                TopicVisibility.UNMUTED.takeIf { channel.isMuted || row.visibility == TopicVisibility.UNMUTED },
                TopicVisibility.FOLLOWED,
            )
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                choices.forEachIndexed { index, choice ->
                    SegmentedButton(
                        row.visibility == choice,
                        { viewModel.setVisibility(topic, choice) },
                        SegmentedButtonDefaults.itemShape(index, choices.size),
                        // The web app's visibility picker draws these in --color-icon-purple (app_components.css).
                        icon = { AppIcon(choice.icon, size = 18.dp, tint = ZulixTheme.colors.menuIcon) },
                        label = { Text(stringResource(choice.label), maxLines = 1) },
                    )
                }
            }
        }
        HorizontalDivider(Modifier.padding(top = 12.dp), color = ZulixTheme.colors.divider)
        if (row.unread > 0) {
            SheetAction(R.string.recent_mark_read, R.drawable.ic_mark_as_read) {
                close { viewModel.markRead(row.conversation) }
            }
        }
        val link = viewModel.link(row)
        if (link != null) {
            SheetAction(R.string.copy_link_to_topic, R.drawable.ic_link_alt) {
                close { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, link))) }
            }
        }
    }
}

@Composable
private fun SheetAction(text: Int, icon: Int, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    AppIcon(icon, tint = ZulixTheme.colors.menuIcon)
    Text(stringResource(text), style = MaterialTheme.typography.bodyLarge)
}

internal val TopicVisibility.icon get() = when (this) {
    TopicVisibility.MUTED -> R.drawable.ic_mute
    TopicVisibility.INHERIT -> R.drawable.ic_inherit
    TopicVisibility.UNMUTED -> R.drawable.ic_unmute
    TopicVisibility.FOLLOWED -> R.drawable.ic_follow
}

private val TopicVisibility.label get() = when (this) {
    TopicVisibility.MUTED -> R.string.topic_visibility_mute
    TopicVisibility.INHERIT -> R.string.topic_visibility_default
    TopicVisibility.UNMUTED -> R.string.topic_visibility_unmute
    TopicVisibility.FOLLOWED -> R.string.topic_visibility_follow
}

// endregion

// region Words

/** The topic, or the names in a direct conversation as the web app sorts them. */
@Composable
private fun recentName(row: RecentConversation, realm: RealmState): AnnotatedString = when (val c = row.conversation) {
    is Conversation.Topic -> topicNameText(c.topic, realm)
    is Conversation.Direct -> AnnotatedString(realm.directNames(c).joinToString(", "))
}

/** [recentName] with each person's status emoji after their name, as the web app's recent conversations show them. */
@Composable
private fun recentNameWithStatus(row: RecentConversation, realm: RealmState): Pair<AnnotatedString, Map<String, InlineTextContent>> {
    val names = (row.conversation as? Conversation.Direct)
        ?.takeIf { direct -> direct.recipientIds(realm.selfUserId).any { realm.statusEmoji(it) != null } }
        ?.let { realm.directNamesWithStatus(it) }
    return if (names != null) namesWithStatus(names) else recentName(row, realm) to emptyMap()
}

@Composable
internal fun relativeTime(time: RelativeTime): String = when (time) {
    RelativeTime.JustNow -> stringResource(R.string.recent_just_now)
    is RelativeTime.Minutes -> stringResource(R.string.recent_minutes_ago, time.minutes)
    RelativeTime.AnHour -> stringResource(R.string.recent_an_hour_ago)
    is RelativeTime.Hours -> stringResource(R.string.recent_hours_ago, time.hours)
    RelativeTime.Yesterday -> stringResource(R.string.recent_yesterday)
    is RelativeTime.Days -> stringResource(R.string.recent_days_ago, time.days)
    is RelativeTime.Date -> Times.recentDate(time.date, time.withYear)
}

// endregion

// region Row

/** The last message under each row, which desktop doesn't show. One switch, so either can ship. */
private const val SHOW_PREVIEW = false

private val AvatarSize = 20.dp
private val AvatarGap = 2.dp

/** The leading icon's 15dp and a 5dp gap: where the channel's name starts, and the participants under it. */
private val TextColumn = 20.dp

/** The channel's name takes at most this share of the line, so the topic keeps the rest. */
private const val CHANNEL_SHARE = 0.36f

/** Desktop's 2px marker, in Zulix's color and a phone's thickness. */
private val UnreadBarWidth = 3.dp

/**
 * Two lines (three with [SHOW_PREVIEW]), the same height in every row, with 1dp dividers between
 * rows: on this screen only, as rows of one height read as desktop's table. Line 1: where it is
 * (the channel with its privacy icon, or desktop's presence circle, group or bot icon and "DM"),
 * a chevron, the topic or the names with the visibility icon right after them, then @ and the
 * count, whose right edge is the row's end. Line 2: who wrote in it, under the channel's name,
 * and the time at the row's end.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentRow(
    row: RecentConversation,
    realm: RealmState,
    time: RelativeTime,
    showUnreadBar: Boolean,
    divider: Boolean,
    modifier: Modifier,
    presenceOf: (User) -> PresenceStatus?,
    onClick: () -> Unit,
    onMarkRead: () -> Unit,
    onMenu: () -> Unit,
) = Column(modifier.fillMaxWidth().background(ZulixTheme.colors.row)) {
    val colors = ZulixTheme.colors
    val conversation = row.conversation
    val unread = row.unread > 0
    val haptics = LocalHapticFeedback.current
    if (divider) HorizontalDivider(thickness = 1.dp, color = colors.divider)
    val hasMenu = conversation is Conversation.Topic || unread
    Column(
        Modifier.fillMaxWidth()
            .drawBehind { if (unread && showUnreadBar) drawRect(colors.unreadMarker, size = Size(UnreadBarWidth.toPx(), size.height)) }
            .combinedClickable(
                onClick = onClick,
                onLongClickLabel = stringResource(R.string.recent_topic_menu),
                onLongClick = if (hasMenu) {
                    {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onMenu()
                    }
                } else {
                    null
                },
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(TextColumn), contentAlignment = Alignment.CenterStart) {
                Box(Modifier.size(15.dp), contentAlignment = Alignment.Center) { Where(conversation, realm, presenceOf) }
            }
            WhereAndName(row, realm, unread, onMenu, Modifier.weight(1f).padding(end = 8.dp))
            if (row.hasMention) {
                AppIcon(
                    R.drawable.ic_at_sign,
                    Modifier.padding(end = 4.dp),
                    16.dp,
                    colors.mentionMarker(),
                    stringResource(R.string.mentioned),
                )
            }
            // 18.5sp, inside the name's 22.5sp line. Compose widens its touch target to 48dp.
            if (unread) {
                UnreadCount(
                    row.unread,
                    colors.listBadge,
                    Modifier.clickable(
                        onClickLabel = stringResource(R.string.recent_mark_read),
                        role = Role.Button,
                        onClick = onMarkRead,
                    ),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier.fillMaxWidth().heightIn(min = AvatarSize).padding(start = TextColumn),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Participants(row.senders, realm, Modifier.weight(1f).padding(end = 12.dp))
            // Unread rows' times are a little brighter, as on desktop.
            Text(
                relativeTime(time),
                maxLines = 1,
                style = MaterialTheme.typography.bodySmall,
                color = if (unread) colors.text.copy(alpha = 0.75f) else colors.textMuted,
            )
        }
        if (SHOW_PREVIEW) Preview(row, realm)
    }
}

/**
 * The channel's name (or "DM"), muted, a chevron, and the topic (or the names) with the visibility
 * icon right after it. The channel takes at most [CHANNEL_SHARE] of the line and the topic the rest;
 * each is cut short with an ellipsis, and the icon never is.
 */
@Composable
private fun WhereAndName(row: RecentConversation, realm: RealmState, unread: Boolean, onMenu: () -> Unit, modifier: Modifier) {
    val colors = ZulixTheme.colors
    val conversation = row.conversation
    val style = MaterialTheme.typography.bodyLarge
    Layout(
        content = {
            val where = if (conversation is Conversation.Topic) {
                realm.channels[conversation.channelId]?.name
                    ?: stringResource(R.string.unknown_channel)
            } else {
                stringResource(R.string.recent_dm)
            }
            Text(where, maxLines = 1, overflow = TextOverflow.Ellipsis, style = style, color = colors.textMuted)
            AppIcon(R.drawable.ic_chevron_right, Modifier.padding(horizontal = 2.dp), size = 14.dp, tint = colors.recentChevron)
            Row(verticalAlignment = Alignment.CenterVertically) {
                val (name, statusEmoji) = recentNameWithStatus(row, realm)
                Text(
                    name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = style, fontStyle = conversation.nameStyle,
                    fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (unread) colors.text else colors.text.copy(alpha = 0.8f), inlineContent = statusEmoji,
                )
                val isArchived = (conversation as? Conversation.Topic)?.let { realm.channels[it.channelId] }?.isArchived == true
                if (!isArchived) VisibilityIcon(row, onMenu)
            }
        },
        modifier = modifier,
    ) { (channel, chevron, name), constraints ->
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0)
        val channelPlaceable = channel.measure(loose.copy(maxWidth = (width * CHANNEL_SHARE).toInt()))
        val chevronPlaceable = chevron.measure(loose)
        val namePlaceable = name.measure(
            loose.copy(
                maxWidth = (width - channelPlaceable.width - chevronPlaceable.width).coerceAtLeast(0),
            ),
        )
        val height = maxOf(channelPlaceable.height, chevronPlaceable.height, namePlaceable.height)
        layout(width, height) {
            var x = 0
            for (placeable in listOf(channelPlaceable, chevronPlaceable, namePlaceable)) {
                placeable.placeRelative(x, (height - placeable.height) / 2)
                x += placeable.width
            }
        }
    }
}

@Composable
private fun Where(conversation: Conversation, realm: RealmState, presenceOf: (User) -> PresenceStatus?) {
    val colors = ZulixTheme.colors
    when (conversation) {
        is Conversation.Topic -> ChannelIcon(realm.channels[conversation.channelId], size = 15.dp)

        is Conversation.Direct -> when {
            // As in the web app's recent view: the text color at 60%.
            conversation.otherUserIds.size > 1 -> AppIcon(R.drawable.ic_dm_groups_3, size = 15.dp, tint = colors.text.copy(alpha = 0.6f))

            else -> {
                val user = realm.users[conversation.otherUserIds.firstOrNull() ?: realm.selfUserId]
                if (user?.isBot == true) {
                    AppIcon(R.drawable.ic_bot, size = 15.dp, tint = colors.botIcon.copy(alpha = 0.6f))
                } else if (user != null) {
                    PresenceDot(remember(presenceOf, user) { { presenceOf(user) } }, colors.row, size = 9.dp)
                }
            }
        }
    }
}

/** Follow, unmute or mute, as desktop marks them; tapping it opens the topic menu. Nothing for the default. */
@Composable
private fun VisibilityIcon(row: RecentConversation, onMenu: () -> Unit) {
    if (row.conversation !is Conversation.Topic || row.visibility == TopicVisibility.INHERIT) return
    val description = stringResource(
        when (row.visibility) {
            TopicVisibility.FOLLOWED -> R.string.topic_followed
            TopicVisibility.UNMUTED -> R.string.topic_unmuted
            else -> R.string.topic_muted
        },
    )
    // 0.45, as desktop: the lowest that still has 3:1 contrast on both themes. Compose widens its touch target to 48dp.
    AppIcon(
        row.visibility.icon,
        Modifier.padding(start = 6.dp)
            .clickable(onClickLabel = stringResource(R.string.recent_topic_menu), role = Role.Button, onClick = onMenu)
            .semantics { contentDescription = description },
        16.dp,
        ZulixTheme.colors.visibilityMarker(),
    )
}

/**
 * Who wrote in it, most recent first: up to four pictures and "+N", or all five. A muted user is
 * desktop's user icon; nobody known at all, a people icon.
 */
@Composable
private fun Participants(senders: List<Int>, realm: RealmState, modifier: Modifier) =
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(AvatarGap), verticalAlignment = Alignment.CenterVertically) {
        val (shown, more) = participants(senders)
        val faded = ZulixTheme.colors.text.copy(alpha = 0.7f)
        if (shown.isEmpty()) {
            Box(Modifier.size(AvatarSize), contentAlignment = Alignment.Center) {
                AppIcon(R.drawable.ic_users, size = 16.dp, tint = faded)
            }
        }
        for (id in shown) {
            if (id in realm.mutedUserIds) {
                Box(Modifier.size(AvatarSize), contentAlignment = Alignment.Center) {
                    AppIcon(R.drawable.ic_user, size = 16.dp, tint = faded, contentDescription = stringResource(R.string.recent_muted_user))
                }
            } else {
                Avatar(realm.users[id]?.avatarUrl?.let { absoluteUrl(it) }, AvatarSize)
            }
        }
        if (more > 0) {
            Text(
                stringResource(R.string.recent_more_participants, more),
                Modifier.padding(start = 2.dp),
                maxLines = 1,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = ZulixTheme.colors.textMuted,
            )
        }
    }

/** "Sender: text", without the name in a one-to-one conversation when the other person wrote last. */
@Composable
private fun Preview(row: RecentConversation, realm: RealmState) {
    val message = row.lastMessage
    val conversation = row.conversation
    val fromOtherPerson = conversation is Conversation.Direct && conversation.otherUserIds == listOf(message.senderId)
    val sender = if (message.senderId == realm.selfUserId) stringResource(R.string.you) else message.senderName
    InlineText(
        if (fromOtherPerson) {
            message.content.preview
        } else {
            listOf(Inline.Text(stringResource(R.string.message_preview, sender, ""))) + message.content.preview
        },
        Modifier.padding(top = 2.dp, start = TextColumn),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.bodyMedium.copy(color = ZulixTheme.colors.textMuted),
    )
}

// endregion
