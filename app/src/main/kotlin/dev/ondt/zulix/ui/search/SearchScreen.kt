package dev.ondt.zulix.ui.search

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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
import dev.ondt.zulix.core.search.parseSearch
import dev.ondt.zulix.core.search.toText
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.FieldTopBar
import dev.ondt.zulix.ui.feed.FeedScreen
import dev.ondt.zulix.ui.feed.FoundFeed
import dev.ondt.zulix.ui.home.LocalTabReselected
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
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
 * Message search. Under the field is a row of ways to narrow the search, and while you type, suggestions how to go on
 * in its place. Below it is what the text finds, or with nothing typed what you last searched for. As a tab it has no
 * [onBack], and the arrow in the field only leaves the field.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchContent(
    screen: Screen.Search,
    viewModel: SearchViewModel,
    onNavigate: (Screen) -> Unit,
    onBack: (() -> Unit)?,
    looks: SearchLookViewModel = hiltViewModel(),
) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val recent by viewModel.recent.collectAsStateWithLifecycle()
    val startLook by looks.start.collectAsStateWithLifecycle()
    val resultsLook by looks.results.collectAsStateWithLifecycle()
    val words = rememberTextFieldState(remember(screen) { screen.search?.toText(realm).orEmpty() })
    // Removing the chip widens the search to every message, and it stays that way.
    var scope by rememberSaveable(stateSaver = ScopeSaver) { mutableStateOf(screen.scope) }
    var way by rememberSaveable { mutableStateOf<NarrowWay?>(null) }

    /** What the picker's choice takes the place of, as typed: something that means nothing. */
    var replaced by rememberSaveable { mutableStateOf<String?>(null) }
    var isFocused by remember { mutableStateOf(false) }
    // With a hardware keyboard the field gets the focus right back, so what's searched for says you're done typing.
    var submitted by remember { mutableStateOf<String?>(null) }
    val text = words.text.toString()
    val isTyping = isFocused && text != submitted
    val hasText = text.isNotBlank()
    val isActive = isFocused || text.isNotEmpty()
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
    fun search(text: String, within: Narrow?) {
        words.setTextAndPlaceCursorAtEnd(text)
        scope = within
        submit()
    }

    fun narrow(added: List<SearchTerm>, instead: String?) = search(words.text.toString().with(added, instead, realm), scope)

    val isFeed = hasText && viewModel.problem == null && resultsLook == SearchResults.FEED
    // The top is one with the bar at the top of the feed.
    val background by animateColorAsState(
        if (isFeed) ZulixTheme.colors.feedTopBar else ZulixTheme.colors.background,
        MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "search background",
    )
    val snackbar = remember { SnackbarHostState() }
    val coroutines = rememberCoroutineScope()
    val resources = LocalResources.current
    Column(Modifier.fillMaxSize().background(background)) {
        FieldTopBar(background = background) {
            SearchField(
                words,
                isActive,
                onSubmit = ::submit,
                Modifier.weight(1f).focusRequester(focus).onFocusChanged {
                    if (it.isFocused && !isFocused) submitted = null
                    isFocused = it.isFocused
                },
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
        Box(Modifier.fillMaxSize().consumeWindowInsets(TopAppBarDefaults.windowInsets).imePadding()) {
            Column(Modifier.fillMaxSize()) {
                val suggestions = rememberSuggestions(text.takeIf { hasText && isTyping }, scope, realm, viewModel)
                if (!suggestions.isNullOrEmpty() && hasText && isTyping) {
                    SuggestionChips(suggestions, text, scope, realm, onPick = { suggestion ->
                        val within = scope?.toSearch(realm.selfUserId)?.terms.orEmpty()
                        // A larger group takes the place of the conversation the search is in.
                        val isWithin = suggestion.terms.take(within.size) == within
                        if (!isWithin) scope = null
                        val rest = if (isWithin) suggestion.copy(terms = suggestion.terms.drop(within.size)) else suggestion
                        words.setTextAndPlaceCursorAtEnd(rest.toText(realm) + if (rest.open == null) " " else "")
                    })
                } else {
                    // At the start of ROWS the ways to narrow are among the rows.
                    val hasFilters = hasText || startLook == SearchStart.CHIPS
                    if (hasFilters || scope != null) {
                        FilterChips(scope, realm, hasFilters, onRemoveScope = { scope = null }, onChoose = { way = it })
                    }
                }
                if (hasText) {
                    Results(
                        viewModel,
                        realm,
                        resultsLook,
                        isTyping,
                        onNavigate,
                        onKeep = { viewModel.keep(words.text.toString(), scope) },
                        onSearch = { search(it.toText(realm), null) },
                        onReplace = { wrong, right -> narrow(listOf(right), wrong) },
                        onChoose = { wrong, chosen ->
                            replaced = wrong
                            way = chosen
                        },
                        Modifier.weight(1f),
                    )
                } else {
                    StartPage(
                        startLook,
                        recent,
                        scope,
                        realm,
                        onSearch = { search(it.search.toText(realm), it.scope) },
                        onForget = { viewModel.forget(listOf(it)) },
                        onClear = { cleared ->
                            val before = recent
                            viewModel.forget(cleared)
                            coroutines.launch {
                                val result = snackbar.showSnackbar(
                                    resources.getString(R.string.search_recent_cleared),
                                    resources.getString(R.string.undo),
                                    duration = SnackbarDuration.Long,
                                )
                                if (result == SnackbarResult.ActionPerformed) viewModel.restore(before)
                            }
                        },
                        onNarrow = { way = it },
                        Modifier.weight(1f),
                    )
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        }
    }
    way?.let { chosen ->
        val close = {
            way = null
            replaced = null
        }
        NarrowPicker(
            chosen,
            scope,
            realm,
            viewModel,
            onPick = {
                narrow(it, replaced)
                close()
            },
            onDismiss = close,
        )
    }
}

/**
 * This text with [added] terms. They take the place of what's [instead], as typed, and of those there's only one of: a
 * message has one channel, topic and sender, and one day to open at.
 */
private fun String.with(added: List<SearchTerm>, instead: String?, realm: RealmState): String {
    val operators = added.filter { !it.isNegated }.mapTo(HashSet()) { it.operator }
    if ("channel" in operators) operators += listOf("topic", "channels")
    operators.retainAll(setOf("channel", "channels", "topic", "sender", "dm", "date"))
    val kept = parseSearch(this, realm).terms.filter { it.text != instead && !(it.operator in operators && !it.isNegated) }
    val more = added.filter { term -> kept.none { it.term == term } }
    return (kept.map { it.text } + more.map { it.toText(realm) }).joinToString(" ")
}

/** What the text finds. Each search is a feed of its own, which stays while you're in one of its conversations. */
@Composable
private fun Results(
    viewModel: SearchViewModel,
    realm: RealmState,
    look: SearchResults,
    isTyping: Boolean,
    onNavigate: (Screen) -> Unit,
    onKeep: () -> Unit,
    onSearch: (Search) -> Unit,
    onReplace: (wrong: String, right: SearchTerm) -> Unit,
    onChoose: (wrong: String, NarrowWay) -> Unit,
    modifier: Modifier,
) = Box(modifier.fillMaxSize()) {
    viewModel.problem?.let { wrong ->
        return@Box WrongTerm(wrong, realm, { onReplace(wrong.text, it) }, { onChoose(wrong.text, it) })
    }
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
    val search by rememberUpdatedState(onSearch)
    val found = remember(results, isTyping, look) {
        FoundFeed(
            isReading = !isTyping,
            onOpened = { keep() },
            look,
            onSearchIn = { conversation -> search(results.search.within(conversation, viewModel.realm.value?.selfUserId ?: 0)) },
        ) { realm ->
            NothingFound(
                results.search,
                realm,
                onSearchPublic = { search(results.search.inPublicChannels()) },
                onRemoveFilters = { search(Search(results.search.terms.filterIsInstance<SearchTerm.Words>())) },
            )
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

/** The same search in only one conversation. */
private fun Search.within(conversation: Conversation, selfUserId: Int): Search {
    val place = Narrow.InConversation(conversation).toSearch(selfUserId).terms
    val operators = setOf("channel", "topic", "dm", "dm-including", "channels")
    return Search.of(place + terms.filter { it.operator !in operators || it.isNegated })
}

/** Keeps the view models of one search in its own [viewModelStore], made as those of the screen are. */
private class ResultsOwner(override val viewModelStore: ViewModelStore, parent: HasDefaultViewModelProviderFactory) :
    ViewModelStoreOwner,
    HasDefaultViewModelProviderFactory by parent

private val ScopeSaver = Saver<Narrow?, String>(
    save = { scope -> scope?.let { Json.encodeToString(it) }.orEmpty() },
    restore = { saved -> if (saved.isEmpty()) null else Json.decodeFromString<Narrow>(saved) },
)
