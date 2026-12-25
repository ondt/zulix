package dev.ondt.zulix.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canRead
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.ChannelSheet
import dev.ondt.zulix.ui.channel.ChannelSheetViewModel
import dev.ondt.zulix.ui.channel.MUTED
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.ChannelPresses
import dev.ondt.zulix.ui.components.ChoiceGroup
import dev.ondt.zulix.ui.components.ChoiceMenu
import dev.ondt.zulix.ui.components.EmptyMessage
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.Mark
import dev.ondt.zulix.ui.components.MentionMark
import dev.ondt.zulix.ui.components.SteadyColumn
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.channelPresses
import dev.ondt.zulix.ui.components.foldLabel
import dev.ondt.zulix.ui.components.foldState
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.components.rememberNotYet
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import javax.inject.Inject

// The channels you're subscribed to, in their folders as in the web app's left sidebar, and those you aren't
// or that are archived, as in its list of all channels (stream_settings_ui.ts).

/** Which channels the list shows. */
enum class ChannelKind(val label: Int) {
    SUBSCRIBED(R.string.channels_subscribed),
    AVAILABLE(R.string.channels_available),
    ARCHIVED(R.string.channels_archived),
}

@HiltViewModel
class ChannelsViewModel @Inject constructor(shown: ShownLogin, private val settings: InboxSettings) : ViewModel() {
    private val account = shown.get().account

    /** "Filter channels". */
    val finding = Finding()

    var kind by mutableStateOf(ChannelKind.SUBSCRIBED)

    /** The folded sections, by their [key]. Null for a moment at startup. */
    val folded: StateFlow<Set<String>?> = settings.folded(account, viewModelScope)

    fun setFolded(section: ChannelSection, isFolded: Boolean) = settings.setFolded(account, setOf(section.key), isFolded)
}

/** Apart from the Inbox's own, which are kept in the same place. */
private val ChannelSection.key
    get() = when (this) {
        ChannelSection.Pinned -> "channels pinned"
        is ChannelSection.Folder -> "channels folder$id"
        is ChannelSection.Rest -> "channels other"
    }

@Composable
internal fun ChannelsTopBar(onBack: (() -> Unit)?, viewModel: ChannelsViewModel = hiltViewModel()) =
    FindTopBar(viewModel.finding, stringResource(R.string.channels_filter), onBack)

@Composable
internal fun ChannelsTab(
    state: HomeUiState,
    tap: ChannelAction,
    listPadding: PaddingValues,
    onNavigate: (Screen) -> Unit,
    viewModel: ChannelsViewModel = hiltViewModel(),
    /** The same that the sheet has. */
    actions: ChannelSheetViewModel = hiltViewModel(),
) {
    val folded = viewModel.folded.collectAsStateWithLifecycle().value ?: return
    val query = viewModel.finding.field.text.toString().trim()
    val kind = viewModel.kind
    var expanded by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val listState = rememberTabListState()
    val notYet = rememberNotYet()
    var menuFor by rememberSaveable { mutableStateOf<Int?>(null) }
    val onMenu = { channel: Channel -> menuFor = channel.id }
    val focusManager = LocalFocusManager.current
    val open = { screen: Screen ->
        focusManager.clearFocus()
        onNavigate(screen)
    }
    LaunchedEffect(viewModel, listState) {
        // Other text finds other channels, the best from the top.
        snapshotFlow { viewModel.finding.field.text.toString() to viewModel.kind }.drop(1).collect { listState.scrollToItem(0) }
    }
    val groups = remember(state.channels, query) { if (query.isEmpty()) state.channels else state.channels.found(query) }
    val realm = state.realm
    val others = remember(realm.channels, realm.otherChannels, kind) {
        when (kind) {
            ChannelKind.SUBSCRIBED -> emptyList()
            ChannelKind.AVAILABLE -> realm.availableChannels()
            ChannelKind.ARCHIVED -> realm.archivedChannels()
        }
    }
    val found = remember(others, query) { if (query.isEmpty()) others else others.filter { it.name.hasWords(query) } }

    SteadyColumn(Modifier.fillMaxSize().imePadding(), listState, listPadding) {
        item(key = "kinds", contentType = "kinds") { Kinds(kind) { viewModel.kind = it } }
        if (kind == ChannelKind.SUBSCRIBED) {
            for (group in groups) {
                val key = group.section.key
                val hasHeading = state.channels.size > 1
                // What's found shows wherever it is.
                val isFolded = hasHeading && query.isEmpty() && key in folded
                if (hasHeading) {
                    item(key = key, contentType = "section") {
                        SectionHeading(group, isFolded, canFold = query.isEmpty(), animatedRow()) {
                            viewModel.setFolded(group.section, !isFolded)
                        }
                    }
                }
                if (!isFolded) {
                    channels(group, isExpanded = key in expanded, onExpand = { expanded = expanded + key }) { row, shapes ->
                        SubscribedRow(row, tap, shapes, open, onMenu)
                    }
                }
            }
        } else {
            val canCreate = kind == ChannelKind.AVAILABLE && query.isEmpty()
            // Null: the row to create one.
            groupItems(
                (if (canCreate) listOf(null) else emptyList()) + found,
                key = { it?.id ?: "create" },
                contentType = { if (it == null) "create" else "other" },
                modifier = { animatedRow() },
            ) { channel, shapes ->
                when {
                    channel == null -> CreateRow(shapes, notYet)
                    kind == ChannelKind.AVAILABLE -> AvailableRow(channel, realm, tap, shapes, open, onMenu) { actions.subscribe(channel) }
                    else -> ArchivedRow(channel, tap, shapes, open, onMenu)
                }
            }
        }
        val isEmpty = if (kind == ChannelKind.SUBSCRIBED) groups.isEmpty() else found.isEmpty()
        if (isEmpty) {
            item(key = "empty", contentType = "empty") {
                NothingHere(
                    if (query.isEmpty()) R.drawable.ic_symbol_tag else R.drawable.ic_symbol_filter_alt,
                    when {
                        query.isNotEmpty() -> R.string.channels_none_found
                        kind == ChannelKind.SUBSCRIBED -> R.string.channels_empty
                        kind == ChannelKind.AVAILABLE -> R.string.channels_available_empty
                        else -> R.string.channels_archived_empty
                    },
                )
            }
        }
    }
    menuFor?.let { ChannelSheet(it, realm, open, { menuFor = null }, ChannelTaps.views - tap) }
}

/** The rows of a section, the inactive ones behind a row that brings them. */
private fun LazyListScope.channels(
    group: ChannelGroup,
    isExpanded: Boolean,
    onExpand: () -> Unit,
    row: @Composable (ChannelRow, ListItemShapes) -> Unit,
) {
    val hidesInactive = group.inactive.isNotEmpty() && !isExpanded
    // Null: the row for the inactive ones.
    groupItems(
        if (hidesInactive) group.active + null else group.active + group.inactive,
        key = { it?.channel?.id ?: "inactive ${group.section.key}" },
        contentType = { if (it == null) "inactive" else "channel" },
        modifier = { animatedRow() },
    ) { channel, shapes ->
        if (channel == null) InactiveRow(group.inactive.size, shapes, onExpand) else row(channel, shapes)
    }
}

/** Under the top bar, scrolling with the list. With large text, a button with a menu. */
@Composable
private fun Kinds(kind: ChannelKind, onChoose: (ChannelKind) -> Unit) =
    Box(Modifier.fillMaxWidth().padding(start = GroupMargin, end = GroupMargin, bottom = 8.dp)) {
        ChoiceGroup(ChannelKind.entries.map { it to stringResource(it.label) }, kind, onChoose, ifTooWide = { KindMenu(kind, onChoose) })
    }

@Composable
private fun KindMenu(kind: ChannelKind, onChoose: (ChannelKind) -> Unit) = Box {
    var isOpen by remember { mutableStateOf(false) }
    FilledTonalButton(
        { isOpen = true },
        ButtonDefaults.shapes(),
        colors = tonalColors(),
        contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.MinHeight, hasEndIcon = true),
    ) {
        Text(stringResource(kind.label))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        AppIcon(
            R.drawable.ic_symbol_keyboard_arrow_down,
            size = ButtonDefaults.SmallIconSize,
            contentDescription = stringResource(R.string.channels_which),
        )
    }
    ChoiceMenu(isOpen, { isOpen = false }, ChannelKind.entries.map { it to stringResource(it.label) }, kind, onChoose)
}

/** Not Material's violet, which would make the button of every row look chosen. */
@Composable
private fun tonalColors() =
    ButtonDefaults.filledTonalButtonColors(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurface)

/**
 * A section's name, and a chevron right after it: the whole line folds the section. As in the web app,
 * what's unread in it shows only while it's folded.
 */
@Composable
private fun SectionHeading(group: ChannelGroup, isFolded: Boolean, canFold: Boolean, modifier: Modifier, onFold: () -> Unit) {
    val colors = ZulixTheme.colors
    val touch = if (canFold) {
        Modifier.foldState(isFolded).clickable(onClickLabel = foldLabel(isFolded), role = Role.Button, onClick = onFold)
    } else {
        Modifier
    }
    Row(
        modifier.padding(horizontal = GroupMargin).fillMaxWidth().clip(MaterialTheme.shapes.small).then(touch)
            .heightIn(min = 48.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                sectionName(group.section),
                Modifier.weight(1f, fill = false).padding(vertical = 8.dp).semantics { heading() },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.titleSmall,
            )
            if (canFold) {
                val turn by animateFloatAsState(if (isFolded) 0f else 180f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "fold")
                AppIcon(
                    R.drawable.ic_symbol_keyboard_arrow_down,
                    Modifier.padding(start = 6.dp).graphicsLayer { rotationZ = turn },
                    18.dp,
                    MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (isFolded) {
            val rows = group.active + group.inactive
            if (rows.any { it.hasMention }) {
                MentionMark(
                    Modifier.padding(end = 8.dp),
                    onlyMuted = rows.none { it.hasMention && !it.mentionsOnlyMuted },
                )
            }
            UnreadCount(rows.filterNot { it.channel.isMuted }.sumOf { it.unread }, background = MaterialTheme.colorScheme.surface)
        }
    }
}

/** A row in a group: its icon, always as wide, then the rest. */
@Composable
private fun ChannelLine(
    shapes: ListItemShapes,
    presses: ChannelPresses,
    lead: @Composable () -> Unit,
    content: @Composable RowScope.() -> Unit,
) = GroupRow(
    onClick = presses.onClick,
    onClickLabel = presses.label,
    onLongClick = presses.onLongClick,
    onLongClickLabel = presses.longLabel,
    shapes = shapes,
    verticalAlignment = ListItemDefaults.verticalAlignment(),
    lead = { Box(Modifier.width(32.dp), contentAlignment = Alignment.Center) { lead() } },
) { Row(verticalAlignment = Alignment.CenterVertically, content = content) }

@Composable
private fun ChannelName(name: String, isUnread: Boolean, modifier: Modifier = Modifier) {
    Text(
        name,
        modifier,
        fontWeight = if (isUnread) FontWeight.Bold else FontWeight.Normal,
        maxLines = if (isLargeFont()) 2 else 1,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.bodyLarge,
    )
}

/** Of a muted one only the icon and the name are dimmed: what's unread in it stays as easy to read. */
@Composable
private fun SubscribedRow(
    row: ChannelRow,
    tap: ChannelAction,
    shapes: ListItemShapes,
    onNavigate: (Screen) -> Unit,
    onMenu: (Channel) -> Unit,
) {
    val channel = row.channel
    val dimmed = if (channel.isMuted) Modifier.alpha(MUTED) else Modifier
    ChannelLine(
        shapes,
        channelPresses(channel, onNavigate, tap, { onMenu(channel) }),
        lead = { ChannelIcon(channel, dimmed, 20.dp) },
    ) {
        Row(Modifier.weight(1f).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            ChannelName(channel.name, isUnread = row.unread > 0 && !channel.isMuted, dimmed.weight(1f, fill = false))
            if (channel.isMuted) Mark(R.drawable.ic_mute, R.string.muted, Modifier.padding(start = 6.dp))
        }
        if (row.hasMention) MentionMark(Modifier.padding(end = 8.dp), row.mentionsOnlyMuted)
        UnreadCount(row.unread)
    }
}

@Composable
private fun InactiveRow(count: Int, shapes: ListItemShapes, onExpand: () -> Unit) = ChannelLine(
    shapes,
    ChannelPresses(null, onExpand),
    lead = { AppIcon(R.drawable.ic_symbol_keyboard_arrow_down, size = 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
) {
    Text(
        pluralStringResource(R.plurals.inactive_channels, count, count),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyLarge,
    )
}

@Composable
private fun CreateRow(shapes: ListItemShapes, onCreate: () -> Unit) = ChannelLine(
    shapes,
    ChannelPresses(null, onCreate),
    lead = { AppIcon(R.drawable.ic_symbol_add_circle, tint = MaterialTheme.colorScheme.primary) },
) {
    Text(
        stringResource(R.string.channels_create),
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Medium,
        style = MaterialTheme.typography.bodyLarge,
    )
}

/** One you aren't subscribed to: how many are, what it's about, and a button to join them where you may. */
@Composable
private fun AvailableRow(
    channel: Channel,
    realm: RealmState,
    tap: ChannelAction,
    shapes: ListItemShapes,
    onNavigate: (Screen) -> Unit,
    onMenu: (Channel) -> Unit,
    onSubscribe: () -> Unit,
) {
    val isLarge = isLargeFont()
    val subscribe = @Composable {
        FilledTonalButton(
            onSubscribe,
            ButtonDefaults.shapes(),
            colors = tonalColors(),
        ) { Text(stringResource(R.string.channels_subscribe), maxLines = 1) }
    }
    val canSubscribe = remember(realm, channel) { realm.canRead(channel) }
    ChannelLine(
        shapes,
        channelPresses(channel, onNavigate, tap, { onMenu(channel) }),
        lead = { ChannelIcon(channel, size = 20.dp) },
    ) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            ChannelName(channel.name, isUnread = false)
            val subscribers = channel.subscriberCount?.let { pluralStringResource(R.plurals.channel_subscribers, it, it) }
            val description = channel.description.replace('\n', ' ').trim()
            val about = when {
                subscribers == null -> description
                description.isEmpty() -> subscribers
                else -> stringResource(R.string.channels_about, subscribers, description)
            }
            if (about.isNotEmpty()) {
                Text(
                    about,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (canSubscribe && isLarge) subscribe()
        }
        if (canSubscribe && !isLarge) {
            Spacer(Modifier.width(12.dp))
            subscribe()
        }
    }
}

@Composable
private fun ArchivedRow(
    channel: Channel,
    tap: ChannelAction,
    shapes: ListItemShapes,
    onNavigate: (Screen) -> Unit,
    onMenu: (Channel) -> Unit,
) = ChannelLine(
    shapes,
    channelPresses(channel, onNavigate, tap, { onMenu(channel) }),
    lead = { ChannelIcon(channel, size = 20.dp) },
) { ChannelName(channel.name, isUnread = false, Modifier.weight(1f)) }

/** In place of the rows of a list that has something above them. */
@Composable
internal fun NothingHere(icon: Int, text: Int) = EmptyMessage(icon, stringResource(text))
