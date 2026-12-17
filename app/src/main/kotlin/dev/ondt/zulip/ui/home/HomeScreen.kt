package dev.ondt.zulip.ui.home

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulip.R
import dev.ondt.zulip.core.model.Channel
import dev.ondt.zulip.core.model.Conversation
import dev.ondt.zulip.core.model.Narrow
import dev.ondt.zulip.core.session.ConnectionStatus
import dev.ondt.zulip.core.session.RealmState
import dev.ondt.zulip.ui.Screen
import dev.ondt.zulip.ui.Times
import dev.ondt.zulip.ui.absoluteUrl
import dev.ondt.zulip.ui.components.AppIcon
import dev.ondt.zulip.ui.components.AppIconButton
import dev.ondt.zulip.ui.components.Avatar
import dev.ondt.zulip.ui.components.ChannelIcon
import dev.ondt.zulip.ui.components.EmptyState
import dev.ondt.zulip.ui.components.UnreadBadge
import dev.ondt.zulip.ui.components.errorMessage
import dev.ondt.zulip.ui.toScreen
import dev.ondt.zulip.ui.theme.ZulipTheme
import dev.ondt.zulip.ui.use24HourTime

enum class HomeTab(@param:StringRes val title: Int, @param:DrawableRes val icon: Int) {
    INBOX(R.string.tab_inbox, R.drawable.ic_inbox),
    RECENT(R.string.tab_recent, R.drawable.ic_recent),
    CHANNELS(R.string.tab_channels, R.drawable.ic_hashtag),
    DIRECT(R.string.tab_direct, R.drawable.ic_users),
}

@Composable
fun HomeScreen(realmName: String, onNavigate: (Screen) -> Unit, viewModel: HomeViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val error by viewModel.connectionError.collectAsStateWithLifecycle()
    HomeContent(realmName, state, status, error, onNavigate)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeContent(
    realmName: String, state: HomeUiState?, status: ConnectionStatus, error: Throwable?,
    onNavigate: (Screen) -> Unit, initialTab: HomeTab? = null,
) {
    var chosenTab by rememberSaveable { mutableStateOf(initialTab) }
    // Until you pick a tab, open the home view from your Zulip settings.
    val tab = chosenTab ?: if (state?.realm?.settings?.homeView?.startsWith("recent") == true) HomeTab.RECENT else HomeTab.INBOX
    val tabStates = rememberSaveableStateHolder()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(tab.title))
                        Text(state?.realm?.realmName?.ifEmpty { null } ?: realmName,
                            style = MaterialTheme.typography.bodySmall, color = ZulipTheme.colors.textMuted,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                actions = { HomeActions(state?.mentions ?: 0, onNavigate) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ZulipTheme.colors.navigation))
        },
        bottomBar = { HomeNavigation(tab, state) { chosenTab = it } },
        floatingActionButton = {
            if (state != null) {
                FloatingActionButton(
                    onClick = { onNavigate(Screen.NewConversation()) },
                    containerColor = ZulipTheme.colors.sendButton,
                    contentColor = ZulipTheme.colors.unreadBadgeText,
                ) { AppIcon(R.drawable.ic_edit, size = 22.dp, contentDescription = stringResource(R.string.new_message)) }
            }
        },
        containerColor = ZulipTheme.colors.background,
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            ConnectionBanner(status)
            if (state == null) {
                FirstConnection(realmName, error)
            } else {
                tabStates.SaveableStateProvider(tab) {
                    when (tab) {
                        HomeTab.INBOX -> InboxTab(state, onNavigate)
                        HomeTab.RECENT -> ConversationList(state.recent, state.realm, R.string.recent_empty, onNavigate)
                        HomeTab.CHANNELS -> ChannelsTab(state.channels, onNavigate)
                        HomeTab.DIRECT -> ConversationList(state.direct, state.realm, R.string.direct_empty, onNavigate)
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeActions(mentions: Int, onNavigate: (Screen) -> Unit) {
    IconButton({ onNavigate(Screen.Feed(Narrow.Mentions)) }) {
        BadgedBox(badge = {
            if (mentions > 0) Badge(containerColor = ZulipTheme.colors.unreadBadge,
                contentColor = ZulipTheme.colors.unreadBadgeText) { Text("$mentions") }
        }) { AppIcon(R.drawable.ic_at_sign, contentDescription = stringResource(R.string.mentions)) }
    }
    Box {
        var isOpen by remember { mutableStateOf(false) }
        AppIconButton(R.drawable.ic_more_vertical, stringResource(R.string.more_options), { isOpen = true })
        DropdownMenu(isOpen, { isOpen = false }) {
            @Composable
            fun item(@StringRes text: Int, @DrawableRes icon: Int, screen: Screen) = DropdownMenuItem(
                text = { Text(stringResource(text)) },
                leadingIcon = { AppIcon(icon) },
                onClick = { isOpen = false; onNavigate(screen) })
            item(R.string.combined_feed, R.drawable.ic_all_messages, Screen.Feed(Narrow.CombinedFeed))
            item(R.string.starred, R.drawable.ic_star, Screen.Feed(Narrow.Starred))
            item(R.string.settings, R.drawable.ic_gear, Screen.Settings)
        }
    }
}

@Composable
private fun HomeNavigation(selected: HomeTab, state: HomeUiState?, onSelect: (HomeTab) -> Unit) {
    NavigationBar(containerColor = ZulipTheme.colors.navigation) {
        HomeTab.entries.forEach { tab ->
            val unread = when (tab) {
                HomeTab.INBOX -> state?.inbox?.unread ?: 0
                HomeTab.DIRECT -> state?.inbox?.direct?.sumOf { it.unread } ?: 0
                else -> 0
            }
            NavigationBarItem(
                selected = tab == selected,
                onClick = { onSelect(tab) },
                icon = {
                    BadgedBox(badge = {
                        if (unread > 0) Badge(containerColor = ZulipTheme.colors.unreadBadge,
                            contentColor = ZulipTheme.colors.unreadBadgeText) { Text(if (unread > 999) "999+" else "$unread") }
                    }) { AppIcon(tab.icon, size = 22.dp) }
                },
                label = { Text(stringResource(tab.title)) })
        }
    }
}

@Composable
fun ConnectionBanner(status: ConnectionStatus) {
    if (status != ConnectionStatus.RECONNECTING) return
    Row(
        Modifier.fillMaxWidth().background(ZulipTheme.colors.composeArea).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
        Text(stringResource(R.string.reconnecting), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun FirstConnection(realmName: String, error: Throwable?) = Column(
    Modifier.fillMaxSize().padding(32.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    CircularProgressIndicator()
    Text(if (error == null) stringResource(R.string.connecting, realmName) else errorMessage(error),
        color = ZulipTheme.colors.textMuted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
}

private val ListPadding = PaddingValues(bottom = 88.dp) // room for the floating button

// region Inbox

@Composable
private fun InboxTab(state: HomeUiState, onNavigate: (Screen) -> Unit) {
    val inbox = state.inbox
    if (inbox.isEmpty) {
        EmptyState(R.drawable.ic_inbox, stringResource(R.string.inbox_empty_title),
            text = stringResource(R.string.inbox_empty_text))
        return
    }
    var collapsed by rememberSaveable { mutableStateOf(emptySet<Int>()) }
    LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(), ListPadding) {
        if (inbox.direct.isNotEmpty()) {
            item(key = "direct", contentType = "section") { SectionTitle(stringResource(R.string.section_direct)) }
            items(inbox.direct, key = { "c" + it.conversation.key() }, contentType = { "row" }) { row ->
                InboxRow(row, state.realm, Modifier.animateItem()) { onNavigate(row.conversation.toScreen()) }
            }
        }
        for ((section, channels) in inbox.sections) {
            if (inbox.direct.isNotEmpty() || inbox.sections.size > 1) {
                item(key = "section$section", contentType = "section") { SectionTitle(sectionName(section)) }
            }
            for (channel in channels) {
                val id = channel.channel.id
                val isCollapsed = id in collapsed
                item(key = "channel$id", contentType = "channel") {
                    InboxChannelHeader(channel, isCollapsed, Modifier.animateItem(),
                        onToggle = { collapsed = if (isCollapsed) collapsed - id else collapsed + id },
                        onOpen = { onNavigate(Screen.ChannelTopics(id)) })
                }
                if (!isCollapsed) {
                    items(channel.topics, key = { "c" + it.conversation.key() }, contentType = { "row" }) { row ->
                        InboxRow(row, state.realm, Modifier.animateItem()) { onNavigate(row.conversation.toScreen()) }
                    }
                }
            }
        }
    }
}

internal fun Conversation.key() = when (this) {
    is Conversation.Topic -> "$channelId:${topic.lowercase()}"
    is Conversation.Direct -> "dm" + otherUserIds.joinToString(",")
}

@Composable
internal fun SectionTitle(text: String) = Text(
    text, Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 6.dp).semantics { heading() },
    style = MaterialTheme.typography.titleSmall, color = ZulipTheme.colors.sectionHeading)

@Composable
private fun sectionName(section: ChannelSection) = when (section) {
    ChannelSection.Pinned -> stringResource(R.string.section_pinned)
    is ChannelSection.Folder -> section.name
    is ChannelSection.Rest -> stringResource(if (section.hasOthers) R.string.section_other else R.string.section_channels)
}

/** The web app's recipient bar: the channel's color is how you recognize it. */
@Composable
private fun InboxChannelHeader(
    item: InboxChannel, isCollapsed: Boolean, modifier: Modifier, onToggle: () -> Unit, onOpen: () -> Unit,
) = Row(
    modifier.fillMaxWidth().background(ZulipTheme.colors.recipientBar(item.channel.color))
        .clickable(onClick = onOpen).heightIn(min = 44.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    AppIconButton(R.drawable.ic_heading_triangle_right,
        stringResource(if (isCollapsed) R.string.expand else R.string.collapse, item.channel.name), onToggle,
        Modifier.size(44.dp).rotate(if (isCollapsed) 0f else 90f), tint = ZulipTheme.colors.textMuted)
    ChannelIcon(item.channel)
    Spacer(Modifier.width(6.dp))
    Text(item.channel.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
    UnreadBadge(item.unread, Modifier.padding(horizontal = 16.dp))
}

@Composable
private fun InboxRow(row: ConversationRow, realm: RealmState, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.background(ZulipTheme.colors.row).clickable(onClick = onClick)) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(34.dp)) { if (row.conversation is Conversation.Direct) DirectAvatar(row.conversation, realm, 26) }
        Text(conversationName(row.conversation, realm), Modifier.weight(1f).padding(end = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyLarge)
        RowMarks(row)
        UnreadBadge(row.unread)
    }
    HorizontalDivider(Modifier.padding(start = 50.dp), color = ZulipTheme.colors.divider)
}

@Composable
private fun RowMarks(row: ConversationRow) {
    if (row.hasMention) AppIcon(R.drawable.ic_at_sign, Modifier.padding(horizontal = 4.dp), 16.dp,
        ZulipTheme.colors.icon, stringResource(R.string.mentioned))
    if (row.isFollowed) AppIcon(R.drawable.ic_follow, Modifier.padding(horizontal = 4.dp), 16.dp,
        ZulipTheme.colors.icon, stringResource(R.string.followed))
}

// endregion

// region Recent and direct

@Composable
private fun ConversationList(
    rows: List<ConversationRow>, realm: RealmState, @StringRes emptyText: Int, onNavigate: (Screen) -> Unit,
) {
    if (rows.isEmpty()) return EmptyState(R.drawable.ic_recent, stringResource(emptyText))
    LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(), ListPadding) {
        items(rows, key = { it.conversation.key() }) { row ->
            ConversationListItem(row, realm, Modifier.animateItem()) { onNavigate(row.conversation.toScreen()) }
        }
    }
}

@Composable
internal fun ConversationListItem(
    row: ConversationRow, realm: RealmState, modifier: Modifier = Modifier,
    showChannel: Boolean = true, onClick: () -> Unit,
) {
    val colors = ZulipTheme.colors
    val conversation = row.conversation
    Column(modifier.background(colors.row).clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).alpha(if (row.isMuted) 0.6f else 1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            when (conversation) {
                is Conversation.Direct -> DirectAvatar(conversation, realm, 40)
                is Conversation.Topic -> Avatar(
                    row.lastMessage?.senderAvatarUrl?.let { absoluteUrl(it) }, 40.dp)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (conversation is Conversation.Topic && showChannel) ChannelLabel(realm.channels[conversation.channelId])
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(conversationName(conversation, realm), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (row.unread > 0) FontWeight.SemiBold else FontWeight.Normal)
                    row.lastMessageAt?.let {
                        Text(Times.listStamp(it, use24HourTime(realm.settings)), Modifier.padding(start = 8.dp),
                            style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(row.lastMessage?.let { message ->
                        val sender = if (message.senderId == realm.selfUserId) stringResource(R.string.you) else message.senderName
                        stringResource(R.string.message_preview, sender, message.content.plainText.replace('\n', ' '))
                    }.orEmpty(), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium, color = colors.textMuted)
                    RowMarks(row)
                    UnreadBadge(row.unread, isQuiet = row.isMuted)
                }
            }
        }
        HorizontalDivider(Modifier.padding(start = 68.dp), color = colors.divider)
    }
}

@Composable
internal fun ChannelLabel(channel: Channel?) = Row(verticalAlignment = Alignment.CenterVertically) {
    ChannelIcon(channel, size = 14.dp)
    Text(channel?.name ?: stringResource(R.string.unknown_channel), Modifier.padding(start = 4.dp), maxLines = 1,
        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = ZulipTheme.colors.textMuted)
}

@Composable
internal fun conversationName(conversation: Conversation, realm: RealmState): String = when (conversation) {
    is Conversation.Topic -> realm.topicName(conversation.topic)
    is Conversation.Direct ->
        if (conversation.otherUserIds.isEmpty()) stringResource(R.string.notes_to_self) else realm.directName(conversation)
}

@Composable
internal fun DirectAvatar(conversation: Conversation.Direct, realm: RealmState, size: Int) {
    if (conversation.otherUserIds.size > 1) {
        Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
            AppIcon(R.drawable.ic_triple_users, size = (size * 0.7f).dp, tint = ZulipTheme.colors.icon)
        }
    } else {
        val userId = conversation.otherUserIds.firstOrNull() ?: realm.selfUserId
        Avatar(realm.users[userId]?.avatarUrl?.let { absoluteUrl(it) }, size.dp)
    }
}

// endregion

// region Channels

@Composable
private fun ChannelsTab(groups: List<ChannelGroup>, onNavigate: (Screen) -> Unit) {
    if (groups.isEmpty()) return EmptyState(R.drawable.ic_hashtag, stringResource(R.string.channels_empty))
    var expanded by rememberSaveable { mutableStateOf(emptySet<Int>()) }
    LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(), ListPadding) {
        groups.forEachIndexed { index, group ->
            if (groups.size > 1) {
                item(key = "section$index", contentType = "section") { SectionTitle(sectionName(group.section)) }
            }
            val shown = if (index in expanded) group.active + group.inactive else group.active
            items(shown, key = { it.channel.id }, contentType = { "channel" }) { row ->
                ChannelListItem(row, Modifier.animateItem()) { onNavigate(Screen.ChannelTopics(row.channel.id)) }
            }
            if (group.inactive.isNotEmpty() && index !in expanded) {
                item(key = "inactive$index", contentType = "more") {
                    Text(pluralStringResource(R.plurals.inactive_channels, group.inactive.size, group.inactive.size),
                        Modifier.fillMaxWidth().clickable { expanded = expanded + index }.padding(start = 50.dp, top = 12.dp, bottom = 12.dp),
                        color = ZulipTheme.colors.icon)
                }
            }
        }
    }
}

@Composable
private fun ChannelListItem(row: ChannelRow, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.background(ZulipTheme.colors.row).clickable(onClick = onClick)) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(horizontal = 16.dp).alpha(if (row.channel.isMuted) 0.6f else 1f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChannelIcon(row.channel, size = 20.dp)
        Text(row.channel.name, Modifier.weight(1f).padding(start = 14.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (row.unread > 0 && !row.channel.isMuted) FontWeight.SemiBold else FontWeight.Normal)
        if (row.hasMention) AppIcon(R.drawable.ic_at_sign, Modifier.padding(horizontal = 4.dp), 16.dp, ZulipTheme.colors.icon)
        if (row.channel.isMuted) AppIcon(R.drawable.ic_mute, Modifier.padding(horizontal = 4.dp), 16.dp,
            contentDescription = stringResource(R.string.muted))
        UnreadBadge(row.unread, isQuiet = row.channel.isMuted)
    }
    HorizontalDivider(Modifier.padding(start = 50.dp), color = ZulipTheme.colors.divider)
}

// endregion
