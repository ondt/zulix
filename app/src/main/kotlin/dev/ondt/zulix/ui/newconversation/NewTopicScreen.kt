package dev.ondt.zulix.ui.newconversation

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.GifApi
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.TopicProblem
import dev.ondt.zulix.core.session.canCreateTopics
import dev.ondt.zulix.core.session.canPostIn
import dev.ondt.zulix.core.session.topicProblem
import dev.ondt.zulix.core.session.topicToSend
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.BuiltInParts
import dev.ondt.zulix.ui.LocalBuiltInParts
import dev.ondt.zulix.ui.LocalPlace
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.collectWithoutUnreads
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ChannelField
import dev.ondt.zulix.ui.components.ChannelPicker
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.JoinedFields
import dev.ondt.zulix.ui.components.LocalKeyboardTurn
import dev.ondt.zulix.ui.components.NameWithState
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.UnfinishedForms
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.putBack
import dev.ondt.zulix.ui.components.shownVisibility
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.compose.BoxBelow
import dev.ondt.zulix.ui.compose.BoxPage
import dev.ondt.zulix.ui.compose.ChosenTopic
import dev.ondt.zulix.ui.compose.ChosenTopicField
import dev.ondt.zulix.ui.compose.ComposeBox
import dev.ondt.zulix.ui.compose.ComposeSettings
import dev.ondt.zulix.ui.compose.NoPostingNotice
import dev.ondt.zulix.ui.compose.SendToForm
import dev.ondt.zulix.ui.compose.SendToForms
import dev.ondt.zulix.ui.compose.SendToSheet
import dev.ondt.zulix.ui.compose.isListed
import dev.ondt.zulix.ui.compose.isShortWindow
import dev.ondt.zulix.ui.compose.marked
import dev.ondt.zulix.ui.compose.obstacle
import dev.ondt.zulix.ui.compose.offerBack
import dev.ondt.zulix.ui.compose.rememberBoxOpening
import dev.ondt.zulix.ui.compose.scheduledTime
import dev.ondt.zulix.ui.compose.text
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.feed.ConversationTitle
import dev.ondt.zulix.ui.feed.FeedEffect
import dev.ondt.zulix.ui.feed.FeedWriting
import dev.ondt.zulix.ui.feed.LoadingMore
import dev.ondt.zulix.ui.feed.composePlaceholder
import dev.ondt.zulix.ui.feed.writingNotices
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.rememberHold
import dev.ondt.zulix.ui.rememberPartsOfPlace
import dev.ondt.zulix.ui.rememberSlices
import dev.ondt.zulix.ui.scheduled.tell
import dev.ondt.zulix.ui.sliced
import dev.ondt.zulix.ui.theme.ThemeChoices
import dev.ondt.zulix.ui.toScreen
import kotlinx.coroutines.channels.Channel.Factory.BUFFERED
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel as EffectChannel

/** The fields and the message of a new topic, which starts with that message. They're kept when you go back. */
@Stable
@HiltViewModel(assistedFactory = NewTopicViewModel.Factory::class)
class NewTopicViewModel @AssistedInject constructor(
    /** The one it was opened in, if any. Another can be chosen here. */
    @Assisted private val firstChannelId: Int?,
    shown: ShownLogin,
    settings: ComposeSettings,
    private val sendToForms: SendToForms,
    gifs: GifApi,
    themes: ThemeChoices,
    unseenFailures: UnseenFailures,
    unfinished: UnfinishedForms,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(channelId: Int?): NewTopicViewModel
    }

    private val login = shown.get()
    val realm = login.session.state
    private val forms = unfinished.of(login.account)
    private val form = forms.open("new topic $firstChannelId") { filledIn() }
    internal val chosen = ChosenTopic(login.session, viewModelScope, firstChannelId, topic = "")

    private val _effects = EffectChannel<FeedEffect>(BUFFERED)
    val effects = _effects.receiveAsFlow()

    val writing = FeedWriting(
        login,
        settings,
        sendToForms,
        forms,
        gifs,
        themes,
        viewModelScope,
        home = { null },
        messages = { emptyList() },
        isKnownEmpty = { false },
        showsSent = { false },
        edit = { null },
        edited = { null },
        saved = form.before?.get(2)?.ifEmpty { null },
        newRequest = { unseenFailures.request(viewModelScope, login.session, it) },
        tell = {
            if (it is FeedEffect.Sent) form.done()
            _effects.trySend(it)
        },
    )

    /** The channel's list is open. */
    var choosesChannel by mutableStateOf(false)

    /** Asks where to go on writing instead. */
    var sendTo by mutableStateOf<SendToForm?>(null)
        private set
    private var goesTo: Conversation? = null

    /** What was in the fields as you wanted to send the message, but couldn't. */
    private var tried by mutableStateOf<Pair<Int?, String>?>(null)
    private fun inFields() = chosen.channelId to chosen.topic.text.toString()

    /** Whether to say what's missing, and not only what's wrong. */
    val isTried: Boolean get() = tried == inFields()

    init {
        form.before?.let { (channel, topic) ->
            chosen.channelId = channel.toIntOrNull()
            chosen.topic.putBack(topic)
        }
        when (val now = writing.to) {
            // The draft was moved while this was closed.
            is Conversation.Topic -> if (now.channelId != chosen.channelId ||
                !now.topic.equals(typedTopic(), ignoreCase = true)
            ) {
                fillIn(now)
            }

            // It goes to someone now, so it isn't a topic's any more.
            is Conversation.Direct -> writing.startNew()

            null -> Unit
        }
        if (!writing.isOpen) writing.aim(null)
        viewModelScope.launch {
            realm.filterNotNull().collectLatest { realm ->
                // With its name, as topics that differ only in case are equal.
                snapshotFlow { chosen.target(realm)?.let { it to it.topic } }.collect { writing.aim(it?.first) }
            }
        }
        viewModelScope.launch {
            login.drafts.topicMoves.collect { move -> if (realm.value?.let(chosen::target) == move.from) fillIn(move.to) }
        }
    }

    /** Where the cursor is, also after the screen turned. With a topic filled in, it starts in the message. */
    internal var inUse = if (chosen.topic.text.isBlank()) Field.TOPIC else Field.MESSAGE

    /** Without a channel, choosing one comes first. */
    private var startsWithChannel = chosen.channelId == null && chosen.topic.text.isBlank() && writing.text.field.text.isBlank()

    fun takeStartsWithChannel(): Boolean = startsWithChannel.also { startsWithChannel = false }

    private fun typedTopic() = topicToSend(chosen.topic.text.toString())

    private fun fillIn(topic: Conversation.Topic) {
        chosen.channelId = topic.channelId
        chosen.topic.putBack(topic.topic)
    }

    private fun filledIn(): List<String>? {
        val topic = chosen.topic.text.toString()
        if (topic.isBlank() && writing.text.field.text.isBlank()) return null
        return listOf(chosen.channelId?.toString().orEmpty(), topic, writing.save().orEmpty())
    }

    /** The message can't be sent as long as there's something wrong with the topic. */
    fun onIncomplete() {
        tried = inFields()
    }

    /** What's written goes along to [conversation], which opens next. */
    fun leaveFor(conversation: Conversation) {
        writing.handOver(conversation)
        form.done()
    }

    fun chooseElsewhere() {
        sendTo?.close()
        sendTo = sendToForms.create(
            login,
            viewModelScope,
            forms,
            "send to from new topic",
            channelId = chosen.channelId,
            topic = chosen.topic.text.toString(),
        ) { goesTo = it }
    }

    /** Where to go once the sheet has closed, or null if nothing was chosen. */
    fun closeSendTo(): Conversation? {
        sendTo = null
        return goesTo.also { goesTo = null }
    }

    /** Everything here was used. */
    fun onDone() = form.done()

    override fun onCleared() {
        form.leave()
        writing.setOnScreen(false)
    }
}

/** What has the keyboard. */
internal enum class Field { TOPIC, MESSAGE }

/** Starts a topic with its first message. [onOpen] shows a conversation in place of this screen. */
@Composable
fun NewTopicScreen(
    channelId: Int?,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    onOpen: (Screen) -> Unit,
    viewModel: NewTopicViewModel = hiltViewModel<NewTopicViewModel, NewTopicViewModel.Factory> { it.create(channelId) },
) {
    val realm by viewModel.realm.collectWithoutUnreads()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val resources = LocalResources.current
    val use24Hour by rememberUpdatedState(LocalContentEnvironment.current.use24HourTime)
    val open by rememberUpdatedState(onOpen)
    val back by rememberUpdatedState(onBack)
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is FeedEffect.Sent -> open(Screen.Feed(Narrow.InConversation(effect.conversation), opensAtNewest = true))

                is FeedEffect.Scheduled -> {
                    val time = resources.scheduledTime(effect.at, use24Hour, inSentence = true)
                    val text = resources.getString(R.string.schedule_done, time)
                    if (viewModel.writing.isOpen) {
                        launch { snackbar.tell(text) }
                    } else {
                        viewModel.onDone()
                        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
                        back()
                    }
                }

                is FeedEffect.FilesRemoved -> launch { snackbar.offerBack(effect.text, effect.removed, resources) }

                is FeedEffect.ThemeAnswered -> launch { snackbar.tell(effect.answer.text(resources)) }

                is FeedEffect.Pinged -> launch { snackbar.tell(resources.getString(R.string.pinged, effect.milliseconds)) }

                is FeedEffect.Failed -> launch { snackbar.tell(resources.errorMessage(effect.error)) }

                else -> Unit
            }
        }
    }
    LifecycleResumeEffect(viewModel) {
        viewModel.writing.setOnScreen(true)
        onPauseOrDispose { viewModel.writing.setOnScreen(false) }
    }
    val openConversation = { conversation: Conversation ->
        viewModel.leaveFor(conversation)
        onOpen(conversation.toScreen())
    }
    realm?.let { now ->
        NewTopicContent(viewModel, now, snackbar, onBack, onNavigate, openConversation)
        viewModel.sendTo?.let { form ->
            SendToSheet(form, now, onDismiss = { viewModel.closeSendTo()?.let(openConversation) })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewTopicContent(
    viewModel: NewTopicViewModel,
    realm: RealmState,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    onOpen: (Conversation) -> Unit,
) {
    val chosen = viewModel.chosen
    val writing = viewModel.writing
    val channel = chosen.channelId?.let(realm::channel)?.takeIf { !it.isArchived }
    val hasTopics = channel?.isListed(realm) == true
    val topicFocus = remember { FocusRequester() }
    val messageFocus = remember { FocusRequester() }
    // The list is composed only as it's laid out.
    var isTopicThere by remember { mutableStateOf(false) }
    // Which one is to have the keyboard next.
    var next by remember { mutableStateOf<Field?>(viewModel.inUse) }
    next?.let { field ->
        val keyboard = LocalSoftwareKeyboardController.current
        val window = LocalWindowInfo.current
        val turn = LocalKeyboardTurn.current
        val place = LocalPlace.current
        LaunchedEffect(field) {
            place?.untilShown()
            if (viewModel.takeStartsWithChannel()) {
                viewModel.choosesChannel = true
                next = null
                return@LaunchedEffect
            }
            // A sheet has the keyboard until it closes.
            turn.await(window)
            if (field == Field.TOPIC && hasTopics) snapshotFlow { isTopicThere }.first { it }
            // Without either, there's only a line that says why.
            if (hasTopics || channel == null || (channel.isGeneralChatOnly && realm.canPostIn(channel))) {
                if (field == Field.TOPIC && hasTopics) topicFocus.requestFocus() else messageFocus.requestFocus()
                keyboard?.show()
            }
            next = null
        }
    }
    BoxBelow(
        isOpen = true,
        rememberBoxOpening(isOpen = true) {},
        writing.box.state.isExpanded,
        box = {
            Box(Modifier.onFocusChanged { if (it.hasFocus) viewModel.inUse = Field.MESSAGE }) {
                FirstMessage(viewModel, channel, realm, messageFocus, onNavigate) {
                    viewModel.onIncomplete()
                    if (channel == null) viewModel.choosesChannel = true else next = Field.TOPIC
                }
            }
        },
    ) {
        val parts = rememberPartsOfPlace()
        val bar = @Composable { PageTopBar(stringResource(R.string.new_topic), onBack) }
        // Between the bar and the keyboard in landscape there would be no room for a field.
        val scrollsBar = isShortWindow()
        Scaffold(
            topBar = { if (!scrollsBar) bar() },
            snackbarHost = { SnackbarHost(snackbar) },
            // The box has the navigation bar under it.
            contentWindowInsets = ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        ) { padding ->
            BuiltInParts(parts) {
                TopicAndOthers(
                    viewModel,
                    channel,
                    realm,
                    bar.takeIf { scrollsBar },
                    Modifier.padding(padding).consumeWindowInsets(padding),
                    Modifier.focusRequester(topicFocus).onFocusChanged { if (it.isFocused) viewModel.inUse = Field.TOPIC }.onPlaced {
                        isTopicThere = true
                    },
                    // At once, so that what's typed right after it goes there.
                    onEnter = { messageFocus.requestFocus() },
                    onOpen,
                )
            }
        }
    }
    if (viewModel.choosesChannel) {
        ChannelPicker(
            remember(realm.channels, realm.userGroups) {
                realm.channels.values.filter(realm::isForNewTopic).sortedBy { it.name.lowercase() }
            },
            onPick = { chosen.channelId = it.id },
        ) {
            viewModel.choosesChannel = false
            next = viewModel.inUse
        }
    }
}

/** Whether the first message of a topic can go there. The only topic of some is always there already. */
internal fun RealmState.isForNewTopic(channel: Channel) = canPostIn(channel) && (canCreateTopics(channel) || channel.isGeneralChatOnly)

@Composable
private fun FirstMessage(
    viewModel: NewTopicViewModel,
    channel: Channel?,
    realm: RealmState,
    focus: FocusRequester,
    onNavigate: (Screen) -> Unit,
    onIncomplete: () -> Unit,
) {
    val writing = viewModel.writing
    val to = writing.to
    val drafts by writing.draftCount.collectAsStateWithLifecycle()
    val open = { page: BoxPage ->
        onNavigate(
            when (page) {
                BoxPage.DRAFTS -> Screen.Drafts(to)
                BoxPage.SCHEDULED -> Screen.Scheduled
                BoxPage.HELP -> Screen.FormattingHelp
            },
        )
    }
    if (channel != null && !realm.canPostIn(channel)) {
        Box(Modifier.background(MaterialTheme.colorScheme.surface)) {
            NoPostingNotice(stringResource(R.string.cannot_post), drafts, onViewDrafts = { open(BoxPage.DRAFTS) }, onLearnMore = null)
        }
        return
    }
    val obstacle = realm.obstacle(to, writing.text.markdown, isKnownEmpty = false)
    ComposeBox(
        writing.text,
        when {
            to != null -> composePlaceholder(to, realm)
            channel != null -> AnnotatedString(stringResource(R.string.compose_placeholder, "#${channel.name}"))
            else -> AnnotatedString(stringResource(R.string.compose_placeholder_unknown))
        },
        title = { if (to == null) Text(stringResource(R.string.new_topic)) else ConversationTitle(to, realm) },
        writing.box,
        realm,
        to,
        obstacle,
        writingNotices(writing, realm, obstacle, hasOthers = false, isPartial = false, onGo = null),
        onSend = writing::send,
        onCommand = writing::runCommand,
        drafts,
        // It would come and go with every letter of the topic.
        scheduled = 0,
        open,
        onSendTo = { viewModel.chooseElsewhere() },
        isChoosing = false,
        onNotReady = {},
        onStartNew = writing::startNew.takeIf { writing.canStartNew() },
        focus = focus,
        onIncomplete = onIncomplete,
    )
}

/** The fields, and the topics that the channel has already. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TopicAndOthers(
    viewModel: NewTopicViewModel,
    channel: Channel?,
    realm: RealmState,
    /** The top bar, if it scrolls too. */
    bar: (@Composable () -> Unit)?,
    modifier: Modifier,
    topicModifier: Modifier,
    onEnter: () -> Unit,
    onOpen: (Conversation) -> Unit,
) {
    val chosen = viewModel.chosen
    val typed = chosen.topic.text.trim().toString()
    val topics = chosen.topics?.takeIf { it.channelId == channel?.id && channel.isListed(realm) }
    // A frame after the field, as both together take longer than one.
    var filter by remember { mutableStateOf(typed) }
    LaunchedEffect(typed) {
        withFrameNanos {}
        filter = typed
    }
    val found = remember(topics, filter) { topics?.names.orEmpty().matching(filterWords(filter)) }
    // What's typed so far may become the name of one that's there.
    val problem = chosen.problem(realm)?.takeIf { viewModel.isTried || (it == TopicProblem.MAY_NOT_START && found.isEmpty()) }
    // One of them has to be chosen.
    val shown = if (problem == TopicProblem.MAY_NOT_START && found.isEmpty()) topics?.names.orEmpty() else found
    // With the rows below, which show at once when a sheet closes the keyboard.
    val list = rememberLazyListState(remember { LazyLayoutCacheWindow(aheadFraction = 1f) })
    LazyColumn(modifier.fillMaxSize().sliced(rememberSlices(list, LocalBuiltInParts.current)), list) {
        if (bar != null) item(key = "bar") { bar() }
        // They scroll too: beside the keyboard in landscape there's no room for them and the topics.
        item(key = "fields") {
            JoinedFields(
                { shape ->
                    ChannelField(
                        stringResource(R.string.send_to_channel),
                        channel,
                        isEnabled = true,
                        onOpen = { viewModel.choosesChannel = true },
                        shape,
                    )
                },
                { shape ->
                    ChosenTopicField(chosen, channel, realm, topicModifier, ImeAction.Next, onEnter, isError = problem != null, shape)
                },
                modifier = Modifier.padding(horizontal = GroupMargin).padding(top = 8.dp),
            )
        }
        item(key = "note") {
            val note = when {
                problem != null -> problem.text
                channel?.isGeneralChatOnly == true -> R.string.new_topic_no_topics
                topics != null && topics.rest == null && shown.isEmpty() -> R.string.new_topic_none_yet
                else -> R.string.new_topic_existing
            }
            // Without a name, and with one that's new.
            val possible = listOf("", "new").mapNotNull { name ->
                channel?.takeIf { it.isListed(realm) }?.let { realm.topicProblem(it, name, emptyList(), isComplete = true) }
            }
            TopicNote(note, isProblem = problem != null, possible)
        }
        groupItems(shown, key = { "topic ${it.value}" }) { topic, shapes ->
            val conversation = channel?.let { Conversation.Topic(it.id, topic.value) }
            GroupRow(
                onClick = { conversation?.let(onOpen) },
                hold = rememberHold(conversation?.let(HasSheet::Talk)),
                shapes = shapes,
                lead = { AppIcon(R.drawable.ic_symbol_topic) },
            ) {
                NameWithState(
                    topicNameText(topic.value, realm).marked(filter),
                    conversation?.let { shownVisibility(it, realm) },
                    fontStyle = if (topic.value.isEmpty()) FontStyle.Italic else null,
                )
            }
        }
        topics?.rest?.let { rest -> item(key = "rest") { LoadingMore(rest.text) } }
    }
}

/** What the rows below are, or what's wrong with the topic. It's as tall with any of the [possible] problems, so that nothing moves. */
@Composable
private fun TopicNote(@StringRes note: Int, isProblem: Boolean, possible: List<TopicProblem>) =
    Box(Modifier.padding(horizontal = 16.dp + GroupMargin, vertical = 12.dp)) {
        val style = MaterialTheme.typography.titleSmall
        val texts = possible.map { stringResource(it.text) }
        for (text in texts) Text(text, Modifier.alpha(0f).clearAndSetSemantics {}, style = style)
        Text(
            stringResource(note),
            Modifier.semantics { if (isProblem) liveRegion = LiveRegionMode.Polite },
            color = with(MaterialTheme.colorScheme) { if (isProblem) error else onSurfaceVariant },
            style = style,
        )
    }
