package dev.ondt.zulix.ui.search

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.Search
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.model.toSearch
import dev.ondt.zulix.core.search.SearchSuggestion
import dev.ondt.zulix.core.search.describe
import dev.ondt.zulix.core.search.parseSearch
import dev.ondt.zulix.core.search.toText
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.RecentSearch
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.ChannelSquare
import dev.ondt.zulix.ui.components.FieldTopBar
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.GroupSquare
import dev.ondt.zulix.ui.components.PillField
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.feed.FeedScreen
import dev.ondt.zulix.ui.feed.FoundFeed
import dev.ondt.zulix.ui.home.LocalTabReselected
import dev.ondt.zulix.ui.home.annotatedStringResource
import dev.ondt.zulix.ui.home.nameStyle
import dev.ondt.zulix.ui.home.searchDirectNames
import dev.ondt.zulix.ui.newconversation.PickerRow
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.milliseconds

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

/** Search as a screen of its own: from More, a link, or a conversation's or channel's menu, which look only there. */
@Composable
fun SearchScreen(screen: Screen.Search, onBack: () -> Unit, onNavigate: (Screen) -> Unit, viewModel: SearchViewModel = hiltViewModel()) =
    Box(Modifier.fillMaxSize().background(ZulixTheme.colors.background).windowInsetsPadding(SideInsets)) {
        SearchContent(screen, viewModel, onNavigate, onBack)
    }

/** Search as a tab. */
@Composable
fun SearchTab(onNavigate: (Screen) -> Unit, viewModel: SearchViewModel = hiltViewModel()) =
    SearchContent(Screen.Search(), viewModel, onNavigate, onBack = null)

private val SideInsets @Composable get() = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)

/** Longer than between two letters, so that a word being typed isn't searched for at each of them. */
private val TYPING_PAUSE = 400.milliseconds

/**
 * Message search. While you type, it suggests how to go on, above what the text finds so far. With
 * nothing typed it offers what you last searched for, and ways to narrow the search. As a tab it has
 * no [onBack], and the arrow in the field only leaves the field.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchContent(screen: Screen.Search, viewModel: SearchViewModel, onNavigate: (Screen) -> Unit, onBack: (() -> Unit)?) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val recent by viewModel.recent.collectAsStateWithLifecycle()
    val words = rememberTextFieldState(remember(screen) { screen.search?.toText(realm).orEmpty() })
    // Removing the chip widens the search to every message, and it stays that way.
    var scope by rememberSaveable(stateSaver = ScopeSaver) { mutableStateOf(screen.scope) }
    var way by rememberSaveable { mutableStateOf<NarrowWay?>(null) }
    var isFocused by remember { mutableStateOf(false) }
    // With a hardware keyboard the field gets the focus right back, so what's searched for says you're done typing.
    var submitted by remember { mutableStateOf<String?>(null) }
    val isTyping = isFocused && words.text.toString() != submitted
    val hasText = words.text.isNotBlank()
    val isActive = isFocused || words.text.isNotEmpty()
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val leave = {
        words.clearText()
        focusManager.clearFocus()
    }
    BackHandler(onBack == null && isActive, leave)
    // From a conversation's menu you came to type.
    var isOpening by rememberSaveable { mutableStateOf(screen.scope != null && screen.search == null) }
    LaunchedEffect(Unit) {
        if (isOpening) focus.requestFocus()
        isOpening = false
    }
    val reselected = LocalTabReselected.current
    LaunchedEffect(reselected) { reselected?.collect { focus.requestFocus() } }

    LaunchedEffect(viewModel) {
        val typed = snapshotFlow { words.text.toString().let { Triple(it, scope, isFocused && it != submitted) } }
        typed.collectLatest { (text, scope, isTyping) ->
            if (isTyping && text.isNotBlank()) delay(TYPING_PAUSE)
            viewModel.run(text, scope, isTyping)
        }
    }

    fun submit() {
        focusManager.clearFocus()
        keyboard?.hide()
        submitted = words.text.toString()
        if (words.text.isNotBlank()) viewModel.keep(words.text.toString(), scope)
    }

    /** Searches for this, as asked rather than while typing. */
    fun search(search: Search, within: Narrow?) {
        words.setTextAndPlaceCursorAtEnd(search.toText(realm))
        scope = within
        submit()
    }

    Column(Modifier.fillMaxSize()) {
        FieldTopBar {
            PillField(
                words,
                stringResource(R.string.search_messages),
                stringResource(R.string.search_clear),
                isActive,
                Modifier.weight(1f).focusRequester(focus).onFocusChanged {
                    if (it.isFocused && !isFocused) submitted = null
                    isFocused = it.isFocused
                },
                ImeAction.Search,
                onKeyboardAction = { submit() },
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
        // The field already left room for the status bar and a camera hole.
        Column(Modifier.fillMaxSize().consumeWindowInsets(TopAppBarDefaults.windowInsets).imePadding()) {
            scope?.let { ScopeChip(it, realm, Modifier.padding(horizontal = GroupMargin)) { scope = null } }
            if (hasText) {
                if (isTyping) {
                    Suggestions(words.text.toString(), scope, realm, viewModel, Modifier.weight(1f, fill = false)) { suggestion ->
                        val within = scope?.toSearch(realm.selfUserId)?.terms.orEmpty()
                        // A larger group takes the place of the conversation the search is in.
                        val isWithin = suggestion.terms.take(within.size) == within
                        if (!isWithin) scope = null
                        val rest = if (isWithin) suggestion.copy(terms = suggestion.terms.drop(within.size)) else suggestion
                        words.setTextAndPlaceCursorAtEnd(rest.toText(realm) + if (rest.open == null) " " else "")
                    }
                }
                Results(
                    viewModel,
                    isTyping,
                    onNavigate,
                    onKeep = { viewModel.keep(words.text.toString(), scope) },
                    onSearchPublic = { search -> search(search.inPublicChannels(), null) },
                    Modifier.weight(1f),
                )
            } else {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
                    if (recent.isNotEmpty()) Recent(recent, realm, viewModel::forget) { search(it.search, it.scope) }
                    NarrowBy(isScoped = scope != null) { way = it }
                }
            }
        }
    }
    way?.let { chosen ->
        NarrowPicker(
            chosen,
            realm,
            viewModel,
            onPick = {
                way = null
                search(Search.of(it), scope)
            },
            onDismiss = { way = null },
        )
    }
}

/** What the text finds. Each search is a feed of its own, which stays while you're in one of its conversations. */
@Composable
private fun Results(
    viewModel: SearchViewModel,
    isTyping: Boolean,
    onNavigate: (Screen) -> Unit,
    onKeep: () -> Unit,
    onSearchPublic: (Search) -> Unit,
    modifier: Modifier,
) = Box(modifier.fillMaxSize()) {
    viewModel.problem?.let { return@Box NotUnderstood(it) }
    val results = viewModel.results ?: return@Box
    val focusManager = LocalFocusManager.current
    // Scrolling the results ends the typing, and makes room for them.
    val endTyping = remember(focusManager) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) focusManager.clearFocus()
                return Offset.Zero
            }
        }
    }
    val parent = checkNotNull(LocalViewModelStoreOwner.current) as HasDefaultViewModelProviderFactory
    val owner = remember(results, parent) { ResultsOwner(results.store, parent) }
    val keep by rememberUpdatedState(onKeep)
    val searchPublic by rememberUpdatedState(onSearchPublic)
    val found = remember(results, isTyping) {
        FoundFeed(isReading = !isTyping, onOpened = { keep() }) { realm ->
            NothingFound(results.search, realm) { searchPublic(results.search) }
        }
    }
    key(results.search.hashCode()) {
        CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
            Box(Modifier.nestedScroll(endTyping)) {
                FeedScreen(results.screen, onBack = null, onNavigate, onReplace = {}, found = found)
            }
        }
    }
}

/** Keeps the view models of one search in its own [viewModelStore], made as those of the screen are. */
private class ResultsOwner(override val viewModelStore: ViewModelStore, parent: HasDefaultViewModelProviderFactory) :
    ViewModelStoreOwner,
    HasDefaultViewModelProviderFactory by parent

/** TODO: These rows are the plainest there are, until the suggestions have a design. */
@Composable
private fun Suggestions(
    text: String,
    scope: Narrow?,
    realm: RealmState,
    viewModel: SearchViewModel,
    modifier: Modifier,
    onPick: (SearchSuggestion) -> Unit,
) {
    var suggestions by remember { mutableStateOf(emptyList<SearchSuggestion>()) }
    LaunchedEffect(text, scope) {
        viewModel.suggestions(text, scope).collect { found ->
            val typed = parseSearch(text, realm).search
            val within = scope?.toSearch(realm.selfUserId)?.terms.orEmpty()
            // What's typed already shows its results.
            suggestions = found.filter { it.open != null || it.terms != within + typed?.terms.orEmpty() }
        }
    }
    if (suggestions.isEmpty()) return
    val within = scope?.toSearch(realm.selfUserId)?.terms.orEmpty()
    LazyColumn(modifier.fillMaxWidth()) {
        items(suggestions) { suggestion ->
            val shown = if (suggestion.terms.take(within.size) == within) {
                suggestion.copy(terms = suggestion.terms.drop(within.size))
            } else {
                suggestion
            }
            PickerRow(shown.describe(realm), { onPick(suggestion) }) { SuggestionIcon(shown, realm) }
        }
    }
}

/** The channel's or the person's picture where the suggestion ends with one. */
@Composable
private fun SuggestionIcon(suggestion: SearchSuggestion, realm: RealmState) = Box(Modifier.size(28.dp), Alignment.Center) {
    val last = suggestion.terms.lastOrNull().takeIf { suggestion.open == null }
    val people = when (last) {
        is SearchTerm.Sender -> listOf(last.userId)
        is SearchTerm.Mentions -> listOf(last.userId)
        is SearchTerm.Dm -> last.userIds
        is SearchTerm.DmIncluding -> last.userIds
        else -> emptyList()
    }
    val channel = suggestion.terms.firstNotNullOfOrNull { it as? SearchTerm.InChannel }?.takeIf { it == last || last is SearchTerm.Topic }
    when {
        channel != null -> ChannelSquare(realm.channel(channel.channelId), 28.dp, plainSize = 20.dp)
        people.size == 1 -> Avatar(realm.users[people.single()]?.avatarUrl?.let { absoluteUrl(it) }, 28.dp)
        people.size > 1 -> GroupSquare(28.dp)
        else -> AppIcon(R.drawable.ic_symbol_search, size = 20.dp)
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
                search.scope?.let { stringResource(R.string.search_recent_scoped, scopeName(it, realm), search.search.toText(realm)) }
                    ?: search.search.toText(realm)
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

/** Ways to narrow a search, as the web app's search suggestions offer. */
@Composable
private fun NarrowBy(isScoped: Boolean, onChoose: (NarrowWay) -> Unit) {
    GroupHeading(stringResource(R.string.search_narrow_by))
    Group {
        GroupRow(stringResource(R.string.search_person), icon = R.drawable.ic_symbol_person, onClick = { onChoose(NarrowWay.PERSON) })
        if (!isScoped) {
            GroupRow(
                stringResource(R.string.search_channel_or_topic),
                icon = R.drawable.ic_symbol_tag,
                onClick = { onChoose(NarrowWay.CHANNEL) },
            )
        }
        GroupRow(stringResource(R.string.search_has), icon = R.drawable.ic_symbol_attach_file, onClick = { onChoose(NarrowWay.HAS) })
        GroupRow(stringResource(R.string.search_date), icon = R.drawable.ic_symbol_calendar_today, onClick = { onChoose(NarrowWay.DATE) })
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
