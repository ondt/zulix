package dev.ondt.zulix.ui.search

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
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
import dev.ondt.zulix.core.search.toText
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.FieldTopBar
import dev.ondt.zulix.ui.feed.FeedScreen
import dev.ondt.zulix.ui.feed.FoundFeed
import dev.ondt.zulix.ui.home.LocalTabReselected
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
    // A search from a conversation or a channel starts with its operators.
    val scope = remember(screen, realm.selfUserId) { screen.scope?.toSearch(realm.selfUserId)?.terms.orEmpty() }
    val field = rememberSearchFieldState(remember { screen.search ?: Search(scope) }, realm)
    var way by rememberSaveable { mutableStateOf<NarrowWay?>(null) }

    /** What the picker's choice takes the place of, as typed: something that means nothing. */
    var replaced by rememberSaveable { mutableStateOf<String?>(null) }
    var isFocused by remember { mutableStateOf(false) }
    // With a hardware keyboard the field gets the focus right back, so what's searched for says you're done typing.
    var submitted by remember { mutableStateOf<Pair<List<SearchTerm>, String>?>(null) }
    val (pills, text) = field.pills to field.text
    val isTyping = isFocused && pills to text != submitted
    // Where a search looks is no search yet.
    val hasSearch = text.isNotBlank() || (pills.isNotEmpty() && !(pills == scope && isTyping))
    val isActive = isFocused || !field.isEmpty
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val leave = {
        field.clear()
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

    LaunchedEffect(viewModel, field) { snapshotFlow { field.text }.collect { field.finish(realm, isDone = false) } }
    val shown = Shown(pills, text, isTyping).takeIf { hasSearch }
    LaunchedEffect(viewModel, shown) {
        if (isTyping && text.isNotBlank()) delay(TYPING_PAUSE)
        viewModel.run(shown?.pills.orEmpty(), shown?.text.orEmpty(), isTyping)
    }

    fun submit() {
        field.finish(realm, isDone = true)
        focusManager.clearFocus()
        keyboard?.hide()
        submitted = field.pills to field.text
        viewModel.keep(field.pills, field.text)
    }

    /** Searches for this, as asked rather than while typing. */
    fun search(search: Search) {
        field.set(search, realm)
        submit()
    }

    /** Adds [terms], in place of what's [instead] in the text, if anything. */
    fun narrow(terms: List<SearchTerm>, instead: String?) {
        field.finish(realm, isDone = true)
        val (words, added) = terms.partition { it.isPlainWords }
        val word = words.joinToString(" ") { it.toText(realm) }
        val rest = if (instead == null) field.text else field.text.replaceFirst(instead, word)
        field.set(field.pills.with(added), rest.trim())
        submit()
    }

    val isFeed = hasSearch && viewModel.problem == null && resultsLook == SearchResults.FEED
    // The top is one with the bar at the top of the feed.
    val background by animateColorAsState(
        if (isFeed) ZulixTheme.colors.feedTopBar else ZulixTheme.colors.background,
        MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "search background",
    )
    val snackbar = remember { SnackbarHostState() }
    val coroutines = rememberCoroutineScope()
    val resources = LocalResources.current

    fun offerUndo(@StringRes what: Int, undo: () -> Unit) {
        coroutines.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result =
                snackbar.showSnackbar(resources.getString(what), resources.getString(R.string.undo), duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) undo()
        }
    }
    LaunchedEffect(field.isEmpty) {
        // Undo would replace the search started since.
        if (!field.isEmpty) snackbar.currentSnackbarData?.dismiss()
    }
    val problem = viewModel.problem?.takeIf { hasSearch }
    Column(Modifier.fillMaxSize().background(background)) {
        FieldTopBar(background = background) {
            SearchField(
                field,
                realm,
                problem,
                isActive,
                focus,
                onFocusChange = {
                    if (it && !isFocused) submitted = null
                    isFocused = it
                },
                onSubmit = ::submit,
                onClear = {
                    val (oldPills, oldText) = field.pills to field.text
                    field.clear()
                    offerUndo(R.string.search_cleared) { field.set(oldPills, oldText) }
                },
                Modifier.weight(1f),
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
                val suggestions = rememberSuggestions(pills, text.takeIf { isTyping }, realm, viewModel)
                if (problem != null) {
                    WrongTerm(problem, realm)
                    RepairChips(problem, realm, { narrow(listOf(it), problem.text) }, {
                        replaced = problem.text
                        way = it
                    })
                } else if (!suggestions.isNullOrEmpty() && text.isNotBlank() && isTyping) {
                    SuggestionChips(suggestions, pills, text, realm, onPick = { suggestion ->
                        val (words, newPills) = suggestion.terms.partition { it.isPlainWords }
                        val open = suggestion.open?.let { "${if (it.isNegated) "-" else ""}${it.operator}:" }
                        val newText = (words.map { "${it.toText(realm)} " } + listOfNotNull(open)).joinToString("")
                        field.set(newPills, newText)
                    })
                } else if (hasSearch || startLook == SearchStart.CHIPS) {
                    // At the start of ROWS the ways to narrow are among the rows.
                    FilterChips(onChoose = { way = it })
                }
                if (hasSearch) {
                    Results(
                        viewModel,
                        resultsLook,
                        isTyping,
                        onNavigate,
                        onKeep = { viewModel.keep(field.pills, field.text) },
                        onSearch = ::search,
                        Modifier.weight(1f),
                    )
                } else {
                    StartPage(
                        startLook,
                        recent,
                        scope = pills,
                        realm,
                        onSearch = ::search,
                        onForget = { viewModel.forget(listOf(it)) },
                        onClear = { cleared ->
                            val before = recent
                            viewModel.forget(cleared)
                            offerUndo(R.string.search_recent_cleared) { viewModel.restore(before) }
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

/** What to search for, and whether it's still being typed. */
private data class Shown(val pills: List<SearchTerm>, val text: String, val isTyping: Boolean) {
    /** What was searched for stays out of logs and crash reports. */
    override fun toString() = "Shown"
}

private val PLACES = setOf("channel", "channels", "topic")
private val DIRECT = setOf("dm", "dm-including")

/**
 * These terms with [added] ones, which take the place of those that can't be true at the same time: a message has one
 * channel, topic and sender, a search opens at one day, and direct messages are in no channel.
 */
private fun List<SearchTerm>.with(added: List<SearchTerm>): List<SearchTerm> {
    val operators = added.filter { !it.isNegated }.mapTo(HashSet()) { it.operator }
    val replaced = buildSet {
        if ("channel" in operators) addAll(PLACES + DIRECT)
        if (operators.any { it in DIRECT }) addAll(PLACES + DIRECT)
        if ("sender" in operators) add("sender")
        if ("date" in operators) addAll(listOf("date", "near"))
    }
    val kinds = added.mapNotNull { (it as? SearchTerm.Is)?.kind }
    val kept = filter { term -> (term.isNegated || term.operator !in replaced) && (term as? SearchTerm.Is)?.kind !in kinds }
    return kept + added
}

/** What the text finds. Each search is a feed of its own, which stays while you're in one of its conversations. */
@Composable
private fun Results(
    viewModel: SearchViewModel,
    look: SearchResults,
    isTyping: Boolean,
    onNavigate: (Screen) -> Unit,
    onKeep: () -> Unit,
    onSearch: (Search) -> Unit,
    modifier: Modifier,
) = Box(modifier.fillMaxSize()) {
    if (viewModel.problem != null) return@Box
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
