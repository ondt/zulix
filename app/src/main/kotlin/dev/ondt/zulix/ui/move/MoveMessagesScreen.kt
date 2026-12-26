package dev.ondt.zulix.ui.move

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.input.then
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.MovePartlyAllowedException
import dev.ondt.zulix.core.api.PropagateMode
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.MoveCheck
import dev.ondt.zulix.core.session.MoveProblem
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.TopicPlace
import dev.ondt.zulix.core.session.canMoveOutOf
import dev.ondt.zulix.core.session.canMoveWithin
import dev.ondt.zulix.core.session.canSubscribeOthers
import dev.ondt.zulix.ui.BuiltInParts
import dev.ondt.zulix.ui.LocalPlace
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.RestOfTopics
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.ChannelField
import dev.ondt.zulix.ui.components.ChannelPicker
import dev.ondt.zulix.ui.components.CheckGroup
import dev.ondt.zulix.ui.components.ConfirmDialog
import dev.ondt.zulix.ui.components.EnterIcon
import dev.ondt.zulix.ui.components.EnterMark
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupChoice
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.JoinedFields
import dev.ondt.zulix.ui.components.MenuGroup
import dev.ondt.zulix.ui.components.NameWithState
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.RequestButton
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.RequestErrorBanner
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.TopicCheckOutput
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.pickFrom
import dev.ondt.zulix.ui.components.rememberTopicLimit
import dev.ondt.zulix.ui.components.shownVisibility
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.components.withTopicCheck
import dev.ondt.zulix.ui.compose.composeTarget
import dev.ondt.zulix.ui.compose.suggestTopics
import dev.ondt.zulix.ui.feed.LoadingMore
import dev.ondt.zulix.ui.home.ConversationPath
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.opensHeld
import dev.ondt.zulix.ui.rememberPartsOfPlace

/**
 * Moves messages to another topic or channel, as the web app's dialog (stream_popover.ts
 * build_move_topic_to_stream_popover, move_topic_to_stream.hbs). It closes once the server has
 * moved them, and the feed under it then says where to ([TellMoves]) or follows them.
 */
@Composable
fun MoveMessagesScreen(
    screen: Screen.MoveMessages,
    onClose: () -> Unit,
    viewModel: MoveMessagesViewModel = hiltViewModel<MoveMessagesViewModel, MoveMessagesViewModel.Factory> { it.create(screen) },
) {
    LaunchedEffect(viewModel.moving.isDone) { if (viewModel.moving.isDone) onClose() }
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val check = viewModel.check(realm)
    val gone = viewModel.gone
    val isBusy = viewModel.moving.isRunning || viewModel.moving.isDone
    val isWhole = screen.message == null
    MoveScaffold(
        title = when {
            screen.isRename -> R.string.topic_rename
            isWhole -> R.string.topic_move
            else -> R.string.move_title
        },
        action = if (screen.isRename) R.string.file_rename else R.string.action_move_short,
        canConfirm = check.canMove && viewModel.mode != null && gone == null,
        isBusy = isBusy,
        error = when {
            gone is Gone.Deleted -> AnnotatedString(stringResource(R.string.move_deleted))

            gone is Gone.Moved -> stringResource(R.string.move_moved_already, composeTarget(gone.to, realm)).withTopicCheck(gone.to.topic)

            // A dialog asks about that one.
            viewModel.partly != null -> null

            else -> (viewModel.moving.error?.let { errorMessage(it) } ?: refusal(realm, viewModel.from, viewModel.form.channelId))
                ?.let(::AnnotatedString)
        },
        onConfirm = viewModel::confirm,
        onClose = onClose,
    ) {
        Origin(viewModel.from, realm, isRename = screen.isRename) {
            // The other numbers are in the rows of the choice.
            if (isWhole) MessageCount(PropagateMode.ALL, viewModel.place, MaterialTheme.typography.bodyMedium)
        }
        val channelProblem = if (check.problem == MoveProblem.CHANNEL_TIME_UP) stringResource(R.string.move_channel_time_up) else null
        val unsubscribed = viewModel.unsubscribed?.takeIf { it.channelId == viewModel.form.channelId }
        var choosesChannel by rememberSaveable { mutableStateOf(false) }
        if (choosesChannel) {
            ChannelPicker(viewModel.targets(realm), { viewModel.form.channelId = it.id }) { choosesChannel = false }
        }
        val channelField = @Composable { shape: Shape ->
            ChannelField(
                stringResource(R.string.move_channel),
                realm.channel(viewModel.form.channelId),
                isEnabled = !check.isChannelFixed && !isBusy,
                onOpen = { choosesChannel = true },
                shape,
                channelProblem,
            )
        }
        Column(FormMargin, Arrangement.spacedBy(4.dp)) {
            if (!screen.isRename) Label(R.string.move_to)
            JoinedFields(
                *(if (screen.isRename) emptyArray() else arrayOf(channelField)),
                { shape ->
                    TopicField(
                        stringResource(if (screen.isRename) R.string.move_new_name else R.string.move_topic),
                        viewModel.form.topic,
                        viewModel.from.topic,
                        check,
                        isEnabled = !isBusy,
                        viewModel.topicNames,
                        viewModel.restOfTopics,
                        realm,
                        shape,
                        startsInUse = screen.isRename,
                    )
                },
                isSplitAfter = { channelProblem != null },
            )
        }
        Column {
            if (!isWhole) WhichMessages(viewModel.mode, viewModel.place, isEnabled = !isBusy, viewModel::choose)
            Heading(if (screen.isRename) R.string.move_announce_rename else R.string.move_announce)
            val form = viewModel.form
            CheckGroup(
                listOf(
                    stringResource(R.string.move_old_topic) to form.notifyOldTopic,
                    stringResource(R.string.move_new_topic) to form.notifyNewTopic,
                ),
                { index, isOn -> if (index == 0) form.notifyOldTopic = isOn else form.notifyNewTopic = isOn },
                FormMargin,
                isEnabled = !isBusy,
            )
        }
        // The server is asked for them, so they come late. Last, they move nothing.
        unsubscribed?.let { people ->
            Box(FormMargin.padding(top = 4.dp)) {
                UnsubscribedWarning(people, realm, viewModel.subscribing) { viewModel.subscribe(people) }
            }
        }
    }
    viewModel.partly?.let { PartlyDialog(it, viewModel::confirmPartly, onDismiss = viewModel.moving::reset) }
}

/** Why the messages can't go to [channelId], if that changed while the form was open. The fields say it of the time limits. */
@Composable
private fun refusal(realm: RealmState, from: Conversation.Topic, channelId: Int): String? {
    val source = realm.channel(from.channelId)
    val isAllowed = source != null &&
        (realm.canMoveOutOf(source) || (channelId == from.channelId && realm.canMoveWithin(source)))
    return when {
        source?.isArchived == true -> stringResource(R.string.channel_archived)
        !isAllowed -> stringResource(R.string.move_not_allowed)
        else -> null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoveScaffold(
    @StringRes title: Int,
    @StringRes action: Int,
    canConfirm: Boolean,
    isBusy: Boolean,
    error: AnnotatedString?,
    onConfirm: () -> Unit,
    onClose: () -> Unit,
    content: @Composable () -> Unit,
) {
    val parts = rememberPartsOfPlace()
    Scaffold(
        topBar = {
            PageTopBar(stringResource(title), onClose, isForm = true) {
                // In the bar, so that the keyboard never covers it.
                RequestButton(stringResource(action), isBusy, onConfirm, enabled = canConfirm)
            }
        },
    ) { padding ->
        BuiltInParts(parts) {
            Column(
                Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().imePadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).widthIn(max = 640.dp).fillMaxWidth()
                        .padding(vertical = 12.dp),
                    Arrangement.spacedBy(12.dp),
                ) { content() }
                if (error != null) RequestErrorBanner(error)
            }
        }
    }
}

private val FormMargin = Modifier.padding(horizontal = 16.dp)

/** What's below it, in small letters as a field's own label. */
@Composable
private fun Label(@StringRes text: Int) = Text(
    stringResource(text),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.bodySmall,
)

/** As a [GroupHeading], but in line with the fields. */
@Composable
private fun Heading(@StringRes text: Int) = Text(
    stringResource(text),
    FormMargin.padding(vertical = 8.dp).semantics { heading() },
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.titleSmall,
)

/** Where the messages are now. A new name moves them nowhere, so then it's just the topic. */
@Composable
private fun Origin(from: Conversation.Topic, realm: RealmState, isRename: Boolean, count: @Composable () -> Unit) = Column(
    FormMargin.opensHeld(HasSheet.Talk(from)).semantics(mergeDescendants = true) {},
    Arrangement.spacedBy(4.dp),
) {
    Label(if (isRename) R.string.move_topic else R.string.move_from)
    ConversationPath(from, realm, maxLines = Int.MAX_VALUE)
    count()
}

/** The name of the topic to move to, with the channel's topics that fit it below. */
@Composable
private fun TopicField(
    label: String,
    typed: TextFieldState,
    original: String,
    check: MoveCheck,
    isEnabled: Boolean,
    topics: List<String>,
    rest: RestOfTopics?,
    realm: RealmState,
    shape: Shape,
    /** Whether the keyboard opens with the form, as there's nothing else to do in it. */
    startsInUse: Boolean,
) {
    val canType = isEnabled && !check.isTopicFixed
    // While it can't be changed it shows what the messages get, and what you typed is back after that.
    val fixed = remember(check.to.topic) { TextFieldState(check.to.topic) }
    val state = if (check.isTopicFixed) fixed else typed
    val focus = remember { FocusRequester() }
    var isFocused by remember { mutableStateOf(false) }
    var isOpening by rememberSaveable { mutableStateOf(startsInUse) }
    val place = LocalPlace.current
    LaunchedEffect(Unit) {
        place?.untilShown()
        if (isOpening) focus.requestFocus()
        isOpening = false
    }
    // The text you didn't type but picked, or that was there already, asks for no suggestions.
    var settled by rememberSaveable { mutableStateOf(original) }
    val text = state.text.toString()
    val mustExist = check.problem == MoveProblem.NEW_TOPIC
    val problem = when (check.problem) {
        MoveProblem.NEW_TOPIC -> stringResource(R.string.move_no_new_topic)
        MoveProblem.TOPIC_TIME_UP -> stringResource(R.string.move_topic_time_up)
        MoveProblem.CHANNEL_TIME_UP, null -> null
    }
    val isChoosing = isFocused && canType && (mustExist || (text != settled && text.isNotBlank()))
    val suggestions = remember(topics, text, isChoosing, realm.emptyTopicName) {
        if (isChoosing) realm.suggestTopics(topics, text) else emptyList()
    }
    val focusManager = LocalFocusManager.current
    // Without the keyboard and the suggestions, all that's left to choose shows.
    val finish = { focusManager.clearFocus() }
    val pick = { topic: String ->
        settled = topic
        typed.setTextAndPlaceCursorAtEnd(topic)
        finish()
    }
    // What's typed is the name, also if another only starts with it. The arrow keys can still mark one.
    val mark = remember(text, mustExist) { EnterMark(if (mustExist) 0 else EnterMark.NONE) }
    val bringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(suggestions.isNotEmpty()) { if (suggestions.isNotEmpty()) bringIntoView.bringIntoView() }

    Column(Modifier.bringIntoViewRequester(bringIntoView)) {
        FormField(
            state,
            label,
            Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { isFocused = it.isFocused }
                .onPreviewKeyEvent {
                    when {
                        it.key == Key.Tab -> false

                        mark.takeKey(it, suggestions.size) { mark.pickFrom(suggestions, pick) } -> true

                        // In a field of several lines, it would be a line break.
                        it.key == Key.Enter || it.key == Key.NumPadEnter -> {
                            if (it.type == KeyEventType.KeyDown) finish()
                            true
                        }

                        else -> false
                    }
                },
            enabled = canType,
            // An empty topic has a name too.
            keepsLabelSmall = true,
            placeholder = {
                when {
                    !check.allowsGeneralChat -> Unit
                    isFocused -> Text(stringResource(R.string.move_topic_hint, realm.emptyTopicName))
                    else -> Text(realm.emptyTopicName, fontStyle = FontStyle.Italic)
                }
            },
            trailingIcon = if (canType && text.isNotEmpty()) {
                {
                    AppIconButton(R.drawable.ic_symbol_close, stringResource(R.string.move_topic_clear), {
                        typed.clearText()
                        focus.requestFocus()
                    })
                }
            } else {
                null
            },
            supportingText = { TopicNote(check.merges, problem) },
            isError = problem != null,
            inputTransformation = OneParagraph.then(rememberTopicLimit(realm)),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            onKeyboardAction = { if (!mark.pickFrom(suggestions, pick)) finish() },
            outputTransformation = TopicCheckOutput,
            lineLimits = TextFieldLineLimits.MultiLine(),
            shape = shape,
        )
        if (suggestions.isNotEmpty()) {
            Box(Modifier.padding(top = 8.dp).heightIn(max = 220.dp)) {
                MenuGroup(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    suggestions.forEachIndexed { index, topic ->
                        DropdownMenuItem(
                            onClick = { pick(topic) },
                            modifier = Modifier.opensHeld(HasSheet.Talk(Conversation.Topic(check.to.channelId, topic))),
                            text = {
                                NameWithState(
                                    topicNameText(topic, realm),
                                    shownVisibility(Conversation.Topic(check.to.channelId, topic), realm),
                                    maxLines = Int.MAX_VALUE,
                                    fontStyle = if (topic.isEmpty()) FontStyle.Italic else null,
                                )
                            },
                            shape = MenuDefaults.itemShape(index, suggestions.size).shape,
                            colors = with(MaterialTheme.colorScheme) {
                                if (index == mark.index) {
                                    MenuDefaults.itemColors().copy(textColor = onPrimaryContainer, containerColor = primaryContainer)
                                } else {
                                    MenuDefaults.itemColors()
                                }
                            },
                            trailingContent = if (index == mark.index) ({ EnterIcon() }) else null,
                        )
                    }
                }
            }
        }
        if (isChoosing && rest != null) LoadingMore(rest.text)
    }
}

/** What's to know about the name, below its field. The line keeps its room, so that nothing moves while you type. */
@Composable
private fun TopicNote(exists: Boolean, problem: String?) = Box {
    val merges = stringResource(R.string.move_merges)
    Text(merges, Modifier.alpha(0f).clearAndSetSemantics {})
    when {
        problem != null -> RequestError(problem)
        exists -> Text(merges, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

/** A name wraps in its field, but has no line breaks: a typed one is dropped, and pasted ones become spaces. */
private val OneParagraph = InputTransformation {
    val breaks = asCharSequence().indices.filter { charAt(it) == '\n' }
    if (breaks.isEmpty()) return@InputTransformation
    if (changes.changeCount == 1 && changes.getRange(0).length == 1) return@InputTransformation revertAllChanges()
    for (at in breaks) replace(at, at + 1, " ")
}

@Composable
private fun WhichMessages(selected: PropagateMode?, place: TopicPlace?, isEnabled: Boolean, onChoose: (PropagateMode) -> Unit) = Column {
    Heading(R.string.action_move_short)
    Group(Modifier.selectableGroup(), sideMargin = 16.dp) {
        for (mode in PropagateMode.entries) {
            val label = when (mode) {
                PropagateMode.ONE -> R.string.move_one
                PropagateMode.LATER -> R.string.move_later
                PropagateMode.ALL -> R.string.move_all
            }
            GroupChoice(
                stringResource(label),
                mode == selected,
                { onChoose(mode) },
                below = if (mode == PropagateMode.ONE) null else ({ MessageCount(mode, place) }),
                isEnabled = isEnabled,
            )
        }
    }
}

/** How many messages that would move. Until they're counted, only the line's room. */
@Composable
private fun MessageCount(mode: PropagateMode, place: TopicPlace?, style: TextStyle = LocalTextStyle.current) = Text(
    place?.count(mode)?.let {
        pluralStringResource(if (place.isExact(mode)) R.plurals.move_count else R.plurals.move_count_at_least, it, it)
    }.orEmpty(),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = style,
)

/** Offers to subscribe the [people]. */
@Composable
private fun UnsubscribedWarning(people: Unsubscribed, realm: RealmState, request: ServerRequest, onSubscribe: () -> Unit) {
    val channel = realm.channel(people.channelId) ?: return
    val isFew = people.userIds.size <= FEW
    val names = people.userIds.map(realm::userName).sortedWith(String.CASE_INSENSITIVE_ORDER).joinToString()
    val canSubscribe = realm.canSubscribeOthers(channel)
    Card(Modifier.fillMaxWidth()) {
        // A text button has empty space of its own around its label.
        val bottom = if (canSubscribe) 4.dp else 16.dp
        Row(Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = bottom), Arrangement.spacedBy(12.dp)) {
            AppIcon(R.drawable.ic_symbol_error, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                Text(
                    when {
                        people.mode == PropagateMode.ONE -> stringResource(R.string.move_sender_not_subscribed, names, channel.name)
                        isFew -> stringResource(R.string.move_participants_not_subscribed, names, channel.name)
                        else -> people.userIds.size.let { pluralStringResource(R.plurals.move_many_not_subscribed, it, it, channel.name) }
                    },
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium,
                )
                request.error?.let {
                    RequestError(
                        stringResource(R.string.move_subscribe_failed, errorMessage(it)),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (canSubscribe) {
                    RequestButton(
                        stringResource(if (isFew) R.string.move_subscribe_few else R.string.move_subscribe_all),
                        request.isRunning,
                        onSubscribe,
                        Modifier.align(Alignment.End),
                    )
                }
            }
        }
    }
}

/** Asks whether to move the messages that aren't too old, as the web app's handle_message_move_failure_due_to_time_limit. */
@Composable
private fun PartlyDialog(partly: MovePartlyAllowedException, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val left = partly.total - partly.allowed
    ConfirmDialog(
        stringResource(R.string.move_partly_title),
        stringResource(R.string.action_move_short),
        onConfirm,
        onDismiss,
    ) {
        Text(stringResource(R.string.move_partly_text))
        Text(
            pluralStringResource(R.plurals.move_partly_allowed, partly.allowed, partly.allowed) + " " +
                pluralStringResource(R.plurals.move_partly_left, left, left),
        )
    }
}

/** The web app names up to this many people who aren't subscribed. */
private const val FEW = 5
