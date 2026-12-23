package dev.ondt.zulix.ui.search

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.RecentSearch
import dev.ondt.zulix.data.RecentSearches
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.FieldTopBar
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.PillField
import dev.ondt.zulix.ui.components.rememberNotYet
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.home.LocalTabReselected
import dev.ondt.zulix.ui.home.annotatedStringResource
import dev.ondt.zulix.ui.home.nameStyle
import dev.ondt.zulix.ui.home.searchDirectNames
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import javax.inject.Inject

/*
 * Search is for all messages, or for one conversation or channel, which its menu opens it with as a
 * removable chip. The magnifying glass always means that, and the funnel (ic_filter_alt) "narrow the
 * list you're on": fields such as Recent's "Find a conversation" have the funnel.
 */

/** The entry of a conversation's or channel's menu that searches only there. None for the other feeds. */
@Composable
fun SearchHereItem(here: Narrow, onClick: () -> Unit) {
    val text = when (here) {
        is Narrow.InChannel -> R.string.search_this_channel

        is Narrow.InConversation -> when (here.conversation) {
            is Conversation.Topic -> R.string.search_this_topic
            is Conversation.Direct -> R.string.search_this_conversation
        }

        else -> return
    }
    DropdownMenuItem(
        text = { Text(stringResource(text)) },
        leadingIcon = { AppIcon(R.drawable.ic_symbol_search, tint = ZulixTheme.colors.menuIcon) },
        onClick = onClick,
    )
}

@HiltViewModel
class SearchViewModel @Inject constructor(sessions: SessionManager, private val recentSearches: RecentSearches) : ViewModel() {
    private val login = sessions.requireLogin()
    val realm = login.session.state
    val recent = recentSearches.of(login.account).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun forget(search: RecentSearch) {
        viewModelScope.launch { recentSearches.remove(login.account, search) }
    }
}

/** Search as a screen of its own: from More, or from a conversation's or channel's menu, which look only there ([scope]). */
@Composable
fun SearchScreen(scope: Narrow?, onBack: () -> Unit, viewModel: SearchViewModel = hiltViewModel()) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val recent by viewModel.recent.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize().background(ZulixTheme.colors.background).windowInsetsPadding(SideInsets)) {
        SearchContent(scope, realm, recent, viewModel::forget, onBack)
    }
}

/** Search as a tab. */
@Composable
fun SearchTab(viewModel: SearchViewModel = hiltViewModel()) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val recent by viewModel.recent.collectAsStateWithLifecycle()
    SearchContent(null, realm, recent, viewModel::forget, onBack = null)
}

private val SideInsets @Composable get() = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)

/**
 * Message search, for now without results: what you type is kept but nothing is searched yet. The
 * real search goes in under the field, where the empty state is, and then tells [RecentSearches].
 *
 * With nothing typed it offers what you last searched for, and ways to narrow the search. As a tab it
 * has no [onBack], and the arrow in the field only leaves the field.
 */
@Composable
fun SearchContent(
    initialScope: Narrow?,
    realm: RealmState?,
    recent: List<RecentSearch>,
    onForget: (RecentSearch) -> Unit,
    onBack: (() -> Unit)?,
) {
    val words = rememberTextFieldState()
    // Removing the chip widens the search to every message, and it stays that way.
    var scope by rememberSaveable(stateSaver = ScopeSaver) { mutableStateOf(initialScope) }
    var isFocused by remember { mutableStateOf(false) }
    val isActive = isFocused || words.text.isNotEmpty()
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val leave = {
        words.clearText()
        focusManager.clearFocus()
    }
    BackHandler(onBack == null && isActive, leave)
    // From a conversation's menu you came to type.
    var isOpening by rememberSaveable { mutableStateOf(initialScope != null) }
    LaunchedEffect(Unit) {
        if (isOpening) focus.requestFocus()
        isOpening = false
    }
    val reselected = LocalTabReselected.current
    LaunchedEffect(reselected) { reselected?.collect { focus.requestFocus() } }

    Column(Modifier.fillMaxSize()) {
        FieldTopBar {
            PillField(
                words,
                stringResource(R.string.search_messages),
                stringResource(R.string.search_clear),
                isActive,
                Modifier.weight(1f).focusRequester(focus).onFocusChanged { isFocused = it.isFocused },
                ImeAction.Search,
                // Nothing to search with yet: the keyboard only goes away.
                onKeyboardAction = { focusManager.clearFocus() },
            ) {
                when {
                    onBack != null -> AppIconButton(
                        R.drawable.ic_symbol_arrow_back,
                        stringResource(R.string.back),
                        onBack,
                        iconSize = 24.dp,
                    )

                    isActive -> AppIconButton(
                        R.drawable.ic_symbol_arrow_back,
                        stringResource(R.string.search_leave),
                        leave,
                        iconSize = 24.dp,
                    )

                    else -> AppIcon(R.drawable.ic_symbol_search, size = 24.dp)
                }
            }
        }
        Column(Modifier.fillMaxSize().imePadding()) {
            scope?.let { if (realm != null) ScopeChip(it, realm, Modifier.padding(horizontal = GroupMargin)) { scope = null } }
            if (words.text.isNotEmpty()) {
                EmptyState(R.drawable.ic_symbol_search, stringResource(R.string.search_coming_soon), Modifier.weight(1f))
            } else {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
                    if (recent.isNotEmpty() && realm != null) {
                        Recent(recent, realm, onForget) {
                            words.setTextAndPlaceCursorAtEnd(it.words)
                            scope = it.scope
                            focusManager.clearFocus()
                        }
                    }
                    NarrowBy(isScoped = scope != null)
                }
            }
        }
    }
}

private val ScopeSaver = Saver<Narrow?, String>(
    save = { scope -> scope?.let { Json.encodeToString(it) }.orEmpty() },
    restore = { saved -> if (saved.isEmpty()) null else Json.decodeFromString<Narrow>(saved) },
)

@Composable
private fun Recent(recent: List<RecentSearch>, realm: RealmState, onForget: (RecentSearch) -> Unit, onSearch: (RecentSearch) -> Unit) {
    GroupHeading(stringResource(R.string.search_recent))
    Group {
        for (search in recent) {
            val name =
                search.scope?.let { stringResource(R.string.search_recent_scoped, scopeName(it, realm), search.words) } ?: search.words
            GroupRow(
                name,
                icon = R.drawable.ic_symbol_history,
                onClick = { onSearch(search) },
                buttons = {
                    AppIconButton(
                        R.drawable.ic_symbol_close,
                        stringResource(R.string.search_recent_remove, name),
                        { onForget(search) },
                        tint = ZulixTheme.colors.textMuted,
                    )
                },
            )
        }
    }
}

/** "in general", "in general › topic" or "with Alice", as the chip has it. */
@Composable
private fun scopeName(scope: Narrow, realm: RealmState): String {
    val conversation = (scope as? Narrow.InConversation)?.conversation
    if (conversation is Conversation.Direct) {
        if (conversation.otherUserIds.isEmpty()) return stringResource(R.string.search_with_yourself)
        return stringResource(R.string.search_with, searchDirectNames(conversation, realm).text)
    }
    val channelId = (conversation as? Conversation.Topic)?.channelId ?: (scope as? Narrow.InChannel)?.channelId
    val channel = realm.channels[channelId]?.name ?: stringResource(R.string.unknown_channel)
    val place = if (conversation is Conversation.Topic) channel + " › " + topicNameText(conversation.topic, realm).text else channel
    return stringResource(R.string.search_in) + " " + place
}

/** Ways to narrow a search, as the web app's search suggestions offer. TODO: They come with the results. */
@Composable
private fun NarrowBy(isScoped: Boolean) {
    val notYet = rememberNotYet()
    GroupHeading(stringResource(R.string.search_narrow_by))
    Group {
        GroupRow(stringResource(R.string.search_person), icon = R.drawable.ic_symbol_person, onClick = notYet)
        if (!isScoped) GroupRow(stringResource(R.string.search_channel_or_topic), icon = R.drawable.ic_symbol_tag, onClick = notYet)
        GroupRow(stringResource(R.string.search_has), icon = R.drawable.ic_symbol_attach_file, onClick = notYet)
        GroupRow(stringResource(R.string.search_date), icon = R.drawable.ic_symbol_calendar_today, onClick = notYet)
    }
}

/** "in #general › topic", "in #general" or "with Alice": tapping it, or its cross, searches everything instead. */
@Composable
private fun ScopeChip(scope: Narrow, realm: RealmState, modifier: Modifier, onRemove: () -> Unit) {
    val colors = ZulixTheme.colors
    val label = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp)
    InputChip(
        selected = true,
        onClick = onRemove,
        modifier = modifier.widthIn(max = 600.dp),
        label = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val conversation = (scope as? Narrow.InConversation)?.conversation
                val channelId = (conversation as? Conversation.Topic)?.channelId ?: (scope as? Narrow.InChannel)?.channelId
                if (conversation is Conversation.Direct) {
                    Text(
                        if (conversation.otherUserIds.isEmpty()) {
                            AnnotatedString(stringResource(R.string.search_with_yourself))
                        } else {
                            annotatedStringResource(R.string.search_with, searchDirectNames(conversation, realm))
                        },
                        style = label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else if (channelId != null) {
                    val channel = realm.channels[channelId]
                    Text(stringResource(R.string.search_in), style = label, color = colors.textMuted)
                    ChannelIcon(channel, Modifier.padding(start = 4.dp, end = 2.dp), size = 14.dp)
                    Text(
                        channel?.name ?: stringResource(R.string.unknown_channel),
                        Modifier.weight(1f, fill = false),
                        style = label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (conversation is Conversation.Topic) {
                        AppIcon(R.drawable.ic_chevron_right, Modifier.padding(horizontal = 2.dp), size = 14.dp, tint = colors.textMuted)
                        Text(
                            topicNameText(conversation.topic, realm),
                            Modifier.weight(1f, fill = false),
                            style = label,
                            fontStyle = conversation.nameStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        trailingIcon = {
            AppIcon(
                R.drawable.ic_close,
                size = InputChipDefaults.IconSize,
                contentDescription = stringResource(R.string.search_remove_scope),
            )
        },
        colors = InputChipDefaults.inputChipColors(
            selectedContainerColor = colors.inputPill,
            selectedLabelColor = colors.text,
            selectedTrailingIconColor = colors.text,
        ),
    )
}
