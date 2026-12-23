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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canRead
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.MUTED
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppMenu
import dev.ondt.zulix.ui.components.ChannelSquare
import dev.ondt.zulix.ui.components.ChoiceGroup
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.channelClickable
import dev.ondt.zulix.ui.components.controlLabel
import dev.ondt.zulix.ui.components.foldLabel
import dev.ondt.zulix.ui.components.foldState
import dev.ondt.zulix.ui.components.groupItems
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
class ChannelsViewModel @Inject constructor(sessions: SessionManager, private val settings: InboxSettings) : ViewModel() {
    private val account = sessions.requireLogin().account

    /** "Find a channel". */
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
    FindTopBar(viewModel.finding, stringResource(R.string.channels_find), onBack)

@Composable
internal fun ChannelsTab(
    state: HomeUiState,
    touch: ChannelTouch,
    listPadding: PaddingValues,
    onNavigate: (Screen) -> Unit,
    viewModel: ChannelsViewModel = hiltViewModel(),
) {
    val folded = viewModel.folded.collectAsStateWithLifecycle().value ?: return
    val query = viewModel.finding.field.text.toString().trim()
    val kind = viewModel.kind
    var expanded by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val listState = rememberTabListState()
    val notYet = rememberNotYet()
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

    LazyColumn(Modifier.fillMaxSize().imePadding(), listState, listPadding) {
        item(key = "kinds", contentType = "kinds") { Kinds(kind) { viewModel.kind = it } }
        if (kind == ChannelKind.SUBSCRIBED) {
            for (group in groups) {
                val key = group.section.key
                val hasHeading = state.channels.size > 1
                // What's found shows wherever it is.
                val isFolded = hasHeading && query.isEmpty() && key in folded
                if (hasHeading) {
                    item(key = key, contentType = "section") {
                        SectionHeading(group, isFolded, canFold = query.isEmpty(), Modifier.animateItem()) {
                            viewModel.setFolded(group.section, !isFolded)
                        }
                    }
                }
                if (!isFolded) {
                    channels(group, isExpanded = key in expanded, onExpand = { expanded = expanded + key }) { row, shape ->
                        SubscribedRow(row, touch, shape, open)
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
                modifier = { Modifier.animateItem() },
            ) { channel, shapes ->
                when {
                    channel == null -> CreateRow(shapes.shape, notYet)
                    kind == ChannelKind.AVAILABLE -> AvailableRow(channel, realm, touch, shapes.shape, open, onSubscribe = notYet)
                    else -> ArchivedRow(channel, touch, shapes.shape, open)
                }
            }
        }
        val isEmpty = if (kind == ChannelKind.SUBSCRIBED) groups.isEmpty() else found.isEmpty()
        if (isEmpty) {
            item(key = "empty", contentType = "empty") {
                NothingHere(
                    if (query.isEmpty()) R.drawable.ic_symbol_tag else R.drawable.ic_filter_alt,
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
}

/** The rows of a section, the inactive ones behind a row that brings them. */
private fun LazyListScope.channels(
    group: ChannelGroup,
    isExpanded: Boolean,
    onExpand: () -> Unit,
    row: @Composable (ChannelRow, Shape) -> Unit,
) {
    val hidesInactive = group.inactive.isNotEmpty() && !isExpanded
    // Null: the row for the inactive ones.
    groupItems(
        if (hidesInactive) group.active + null else group.active + group.inactive,
        key = { it?.channel?.id ?: "inactive ${group.section.key}" },
        contentType = { if (it == null) "inactive" else "channel" },
        modifier = { Modifier.animateItem() },
    ) { channel, shapes ->
        if (channel == null) InactiveRow(group.inactive.size, shapes.shape, onExpand) else row(channel, shapes.shape)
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
        colors = tonalColors(),
        contentPadding = PaddingValues(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Text(stringResource(kind.label), style = controlLabel)
        Spacer(Modifier.width(8.dp))
        AppIcon(R.drawable.ic_symbol_keyboard_arrow_down, size = 20.dp, contentDescription = stringResource(R.string.channels_which))
    }
    AppMenu(isOpen, { isOpen = false }) {
        for (option in ChannelKind.entries) {
            DropdownMenuItem(
                text = { Text(stringResource(option.label), fontWeight = if (option == kind) FontWeight.SemiBold else null) },
                leadingIcon = { Box(Modifier.size(20.dp)) { if (option == kind) AppIcon(R.drawable.ic_symbol_check, size = 20.dp) } },
                onClick = {
                    isOpen = false
                    onChoose(option)
                },
            )
        }
    }
}

@Composable
private fun tonalColors() = ButtonDefaults.filledTonalButtonColors(ZulixTheme.colors.sheetButton, ZulixTheme.colors.text)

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
            .heightIn(min = 48.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                sectionName(group.section),
                Modifier.weight(1f, fill = false).padding(vertical = 8.dp).semantics { heading() },
                color = colors.sectionHeading,
                style = MaterialTheme.typography.titleSmall,
            )
            if (canFold) {
                val turn by animateFloatAsState(if (isFolded) 0f else 180f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "fold")
                AppIcon(
                    R.drawable.ic_symbol_keyboard_arrow_down,
                    Modifier.padding(start = 6.dp).graphicsLayer { rotationZ = turn },
                    18.dp,
                    colors.sectionHeading,
                )
            }
        }
        if (isFolded) {
            val rows = group.active + group.inactive
            if (rows.any { it.hasMention }) Mention(onlyMuted = rows.none { it.hasMention && !it.mentionsOnlyMuted })
            UnreadCount(rows.filterNot { it.channel.isMuted }.sumOf { it.unread }, colors.badgeOn(colors.background))
        }
    }
}

@Composable
private fun Mention(onlyMuted: Boolean) = AppIcon(
    R.drawable.ic_symbol_alternate_email,
    Modifier.padding(end = 8.dp),
    18.dp,
    ZulixTheme.colors.mentionMarker(onlyMuted),
    stringResource(R.string.mentioned),
)

/** A row in a group: its icon, always as wide, then the rest. */
@Composable
private fun ChannelLine(
    shape: Shape,
    touch: Modifier,
    lead: @Composable () -> Unit,
    minHeight: Int = 56,
    content: @Composable RowScope.() -> Unit,
) = Row(
    Modifier.fillMaxWidth().clip(shape).background(ZulixTheme.colors.card).then(touch)
        .heightIn(min = minHeight.dp).padding(horizontal = 12.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Box(Modifier.width(32.dp), contentAlignment = Alignment.Center) { lead() }
    Spacer(Modifier.width(12.dp))
    content()
}

@Composable
private fun ChannelName(name: String, isUnread: Boolean, modifier: Modifier = Modifier) {
    val color = ZulixTheme.colors.text
    Text(
        name,
        modifier,
        color = if (isUnread) color else color.copy(alpha = 0.85f),
        fontWeight = if (isUnread) FontWeight.Bold else FontWeight.Normal,
        maxLines = if (isLargeFont()) 2 else 1,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.bodyLarge,
    )
}

/** Of the icons right after a name, which grow with it. */
internal val noteIconSize @Composable get() = with(LocalDensity.current) { 16.sp.toDp() }

@Composable
private fun isLargeFont() = LocalDensity.current.fontScale > LARGE_FONT

/** Of a muted one only the icon and the name are dimmed: what's unread in it stays as easy to read. */
@Composable
private fun SubscribedRow(row: ChannelRow, touch: ChannelTouch, shape: Shape, onNavigate: (Screen) -> Unit) {
    val channel = row.channel
    val dimmed = if (channel.isMuted) Modifier.alpha(MUTED) else Modifier
    ChannelLine(
        shape,
        Modifier.channelClickable(channel.id, onNavigate, touch, generalChatOnly = channel.isGeneralChatOnly),
        lead = { ChannelSquare(channel, 32.dp, dimmed, plainSize = 20.dp) },
    ) {
        Row(Modifier.weight(1f).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            ChannelName(channel.name, isUnread = row.unread > 0 && !channel.isMuted, dimmed.weight(1f, fill = false))
            if (channel.isMuted) {
                AppIcon(
                    R.drawable.ic_symbol_notifications_off,
                    Modifier.padding(start = 6.dp),
                    noteIconSize,
                    ZulixTheme.colors.visibilityMarker,
                    stringResource(R.string.muted),
                )
            }
        }
        if (row.hasMention) Mention(row.mentionsOnlyMuted)
        UnreadCount(row.unread, ZulixTheme.colors.listBadge)
    }
}

@Composable
private fun InactiveRow(count: Int, shape: Shape, onExpand: () -> Unit) = ChannelLine(
    shape,
    Modifier.clickable(role = Role.Button, onClick = onExpand),
    lead = { AppIcon(R.drawable.ic_symbol_keyboard_arrow_down, size = 20.dp, tint = ZulixTheme.colors.textMuted) },
) {
    Text(
        pluralStringResource(R.plurals.inactive_channels, count, count),
        color = ZulixTheme.colors.textMuted,
        style = MaterialTheme.typography.bodyLarge,
    )
}

@Composable
private fun CreateRow(shape: Shape, onCreate: () -> Unit) = ChannelLine(
    shape,
    Modifier.clickable(role = Role.Button, onClick = onCreate),
    lead = { AppIcon(R.drawable.ic_symbol_add_circle, size = 24.dp, tint = ZulixTheme.colors.brandText) },
) {
    Text(
        stringResource(R.string.channels_create),
        color = ZulixTheme.colors.brandText,
        fontWeight = FontWeight.SemiBold,
        style = MaterialTheme.typography.bodyLarge,
    )
}

/** One you aren't subscribed to: how many are, what it's about, and a button to join them where you may. */
@Composable
private fun AvailableRow(
    channel: Channel,
    realm: RealmState,
    touch: ChannelTouch,
    shape: Shape,
    onNavigate: (Screen) -> Unit,
    onSubscribe: () -> Unit,
) {
    val isLarge = isLargeFont()
    val subscribe = @Composable {
        FilledTonalButton(
            onSubscribe,
            colors = tonalColors(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        ) { Text(stringResource(R.string.channels_subscribe), style = controlLabel, maxLines = 1) }
    }
    val canSubscribe = remember(realm, channel) { realm.canRead(channel) }
    ChannelLine(
        shape,
        Modifier.channelClickable(channel.id, onNavigate, touch, generalChatOnly = channel.isGeneralChatOnly),
        lead = { ChannelSquare(channel, 32.dp, plainSize = 20.dp) },
        minHeight = 64,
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
                    color = ZulixTheme.colors.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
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
private fun ArchivedRow(channel: Channel, touch: ChannelTouch, shape: Shape, onNavigate: (Screen) -> Unit) = ChannelLine(
    shape,
    Modifier.channelClickable(channel.id, onNavigate, touch, generalChatOnly = channel.isGeneralChatOnly),
    lead = { ChannelSquare(channel, 32.dp, plainSize = 20.dp) },
) { ChannelName(channel.name, isUnread = false, Modifier.weight(1f)) }

/** In place of the rows of a list that has something above them. */
@Composable
internal fun NothingHere(icon: Int, text: Int) = Column(
    Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 32.dp),
    Arrangement.spacedBy(8.dp),
    Alignment.CenterHorizontally,
) {
    AppIcon(icon, size = 48.dp, tint = ZulixTheme.colors.brandText)
    Text(stringResource(text), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
}
