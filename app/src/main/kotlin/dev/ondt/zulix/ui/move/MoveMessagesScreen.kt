package dev.ondt.zulix.ui.move

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldLabelPosition
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.MovePartlyAllowedException
import dev.ondt.zulix.core.api.PropagateMode
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.MoveCheck
import dev.ondt.zulix.core.session.MoveProblem
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.TopicPlace
import dev.ondt.zulix.core.session.canSubscribeOthers
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.ChannelSquare
import dev.ondt.zulix.ui.components.ConfirmDialog
import dev.ondt.zulix.ui.components.FilterField
import dev.ondt.zulix.ui.components.MenuGroup
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.PlainCheck
import dev.ondt.zulix.ui.components.PlainChoice
import dev.ondt.zulix.ui.components.RequestButton
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.RequestErrorBanner
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.TopicCheckOutput
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.components.withTopicCheck
import dev.ondt.zulix.ui.compose.composeTarget
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.compose.suggestTopics
import dev.ondt.zulix.ui.home.nameStyle
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.newconversation.PickerRow
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.newconversation.matches
import kotlinx.coroutines.launch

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
    MoveScaffold(
        canConfirm = check.canMove && viewModel.mode != null && gone == null,
        isBusy = isBusy,
        error = when {
            gone is Gone.Deleted -> AnnotatedString(stringResource(R.string.move_deleted))

            gone is Gone.Moved -> stringResource(R.string.move_moved_already, composeTarget(gone.to, realm)).withTopicCheck(gone.to.topic)

            // A dialog asks about that one.
            viewModel.partly != null -> null

            else -> viewModel.moving.error?.let { AnnotatedString(errorMessage(it)) }
        },
        onConfirm = viewModel::confirm,
        onClose = onClose,
    ) {
        Origin(viewModel.from, realm)
        Column(FormMargin, Arrangement.spacedBy(8.dp)) {
            ChannelField(
                realm.channel(viewModel.form.channelId),
                isEnabled = !check.isChannelFixed && !isBusy,
                problem = if (check.problem == MoveProblem.CHANNEL_TIME_UP) stringResource(R.string.move_channel_time_up) else null,
                targets = { viewModel.targets(realm) },
                onPick = { viewModel.form.channelId = it.id },
            )
            viewModel.unsubscribed?.takeIf { it.channelId == viewModel.form.channelId }?.let { people ->
                UnsubscribedWarning(people, realm, viewModel.subscribing) { viewModel.subscribe(people) }
            }
        }
        Column(FormMargin, Arrangement.spacedBy(8.dp)) {
            TopicField(viewModel.form.topic, viewModel.from.topic, check, isEnabled = !isBusy, viewModel.topicNames, realm)
            if (check.merges) Warning(stringResource(R.string.move_merges))
        }
        Column {
            WhichMessages(viewModel.mode, isEnabled = !isBusy, viewModel::choose)
            MessageCount(viewModel.mode, viewModel.place)
        }
        Column {
            val form = viewModel.form
            PlainCheck(stringResource(R.string.move_notify_new), form.notifyNewTopic, { form.notifyNewTopic = it }, isEnabled = !isBusy)
            PlainCheck(stringResource(R.string.move_notify_old), form.notifyOldTopic, { form.notifyOldTopic = it }, isEnabled = !isBusy)
        }
    }
    viewModel.partly?.let { PartlyDialog(it, viewModel::confirmPartly, onDismiss = viewModel.moving::reset) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoveScaffold(
    canConfirm: Boolean,
    isBusy: Boolean,
    error: AnnotatedString?,
    onConfirm: () -> Unit,
    onClose: () -> Unit,
    content: @Composable () -> Unit,
) = Scaffold(
    topBar = {
        PageTopBar(stringResource(R.string.move_title), onClose, isForm = true) {
            // In the bar, so that the keyboard never covers it.
            RequestButton(stringResource(R.string.move_confirm), isBusy, onConfirm, enabled = canConfirm)
        }
    },
) { padding ->
    Column(
        Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (error != null) RequestErrorBanner(error)
        Column(
            Modifier.verticalScroll(rememberScrollState()).widthIn(max = 640.dp).fillMaxWidth().padding(vertical = 12.dp),
            Arrangement.spacedBy(16.dp),
        ) { content() }
    }
}

/** The rows bring margins of their own. */
private val FormMargin = Modifier.padding(horizontal = 16.dp)

/** Where the messages are now. */
@Composable
private fun Origin(from: Conversation.Topic, realm: RealmState) = Column(
    FormMargin.semantics(mergeDescendants = true) {},
    Arrangement.spacedBy(4.dp),
) {
    val channel = realm.channel(from.channelId)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Text(stringResource(R.string.move_from), color = muted, style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        ChannelSquare(channel, 28.dp, plainSize = 20.dp)
        Column {
            Text(topicNameText(from.topic, realm), fontStyle = from.nameStyle, style = MaterialTheme.typography.bodyLarge)
            Text(channel?.name ?: stringResource(R.string.unknown_channel), color = muted, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Shows the channel, and opens the list of the others on a tap. */
@Composable
private fun ChannelField(channel: Channel?, isEnabled: Boolean, problem: String?, targets: () -> List<Channel>, onPick: (Channel) -> Unit) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    val label = stringResource(R.string.move_channel)
    val name = channel?.name ?: stringResource(R.string.move_channel_choose)
    Box {
        // The look only: it's one button, which lies over it.
        OutlinedTextField(
            name,
            {},
            Modifier.fillMaxWidth().focusProperties { canFocus = false }.clearAndSetSemantics {},
            enabled = isEnabled,
            readOnly = true,
            label = { Text(label) },
            leadingIcon = channel?.let { { ChannelSquare(it, 28.dp, plainSize = 20.dp) } },
            trailingIcon = { AppIcon(R.drawable.ic_symbol_arrow_drop_down) },
            supportingText = problem?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
            singleLine = true,
        )
        Box(
            // The field begins in the middle of its label.
            Modifier.matchParentSize().padding(
                top = with(LocalDensity.current) { MaterialTheme.typography.bodySmall.lineHeight.toDp() / 2 },
            )
                .clip(OutlinedTextFieldDefaults.shape).clickable(isEnabled, role = Role.DropdownList) { isOpen = true }
                .semantics { contentDescription = listOfNotNull(label, name, problem).joinToString() },
        )
    }
    if (isOpen && isEnabled) ChannelPicker(targets(), onPick) { isOpen = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChannelPicker(channels: List<Channel>, onPick: (Channel) -> Unit, onDismiss: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    AppBottomSheet(onDismiss, sheet) {
        val field = rememberTextFieldState()
        val query = field.text.toString()
        val choices = remember(channels) { channels.map { Choice(it, it.name.folded()) } }
        val shown = remember(choices, query) { filterWords(query).let { words -> choices.filter { it.matches(words) } } }
        // As tall whatever the filter leaves, so that the field stays where it is.
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
            FilterField(
                field,
                stringResource(R.string.move_channel_filter),
                Modifier.padding(horizontal = SheetMargin).padding(bottom = 8.dp),
            )
            LazyColumn(Modifier.fillMaxSize()) {
                items(shown, key = { it.value.id }) { choice ->
                    val channel = choice.value
                    PickerRow(channel.name, {
                        onPick(channel)
                        scope.launch {
                            sheet.hide()
                            onDismiss()
                        }
                    }) { ChannelSquare(channel, 28.dp, plainSize = 20.dp) }
                }
                if (shown.isEmpty()) item { NoMatches() }
            }
        }
    }
}

/** The name of the topic to move to, with the channel's topics that fit it below. */
@Composable
private fun TopicField(
    typed: TextFieldState,
    original: String,
    check: MoveCheck,
    isEnabled: Boolean,
    topics: List<String>,
    realm: RealmState,
) {
    val label = stringResource(R.string.move_topic)
    val canType = isEnabled && !check.isTopicFixed
    // While it can't be changed it shows what the messages get, and what you typed is back after that.
    val fixed = remember(check.to.topic) { TextFieldState(check.to.topic) }
    val state = if (check.isTopicFixed) fixed else typed
    val focus = remember { FocusRequester() }
    var isFocused by remember { mutableStateOf(false) }
    // The text you didn't type but picked, or that was there already, asks for no suggestions.
    var settled by rememberSaveable { mutableStateOf(original) }
    val text = state.text.toString()
    val mustExist = check.problem == MoveProblem.NEW_TOPIC
    val problem = when (check.problem) {
        MoveProblem.NEW_TOPIC -> stringResource(R.string.move_topic_not_allowed)
        MoveProblem.TOPIC_TIME_UP -> stringResource(R.string.move_topic_time_up)
        MoveProblem.CHANNEL_TIME_UP, null -> null
    }
    val suggestions = remember(topics, text, isFocused, canType, settled, mustExist, realm.emptyTopicName) {
        if (!isFocused || !canType || (text == settled && !mustExist) || (text.isBlank() && !mustExist)) {
            emptyList()
        } else {
            realm.suggestTopics(topics, text)
        }
    }
    val bringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(suggestions.isNotEmpty()) { if (suggestions.isNotEmpty()) bringIntoView.bringIntoView() }

    Column(Modifier.bringIntoViewRequester(bringIntoView)) {
        OutlinedTextField(
            state,
            Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { isFocused = it.isFocused },
            enabled = canType,
            label = { Text(label) },
            // Else the label would be in place of the name an empty topic has.
            labelPosition = TextFieldLabelPosition.Cutout(isAlwaysMinimized = true),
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
            supportingText = problem?.let { { RequestError(it) } },
            isError = problem != null,
            inputTransformation = remember(realm.maxTopicLength) {
                InputTransformation { if (Character.codePointCount(asCharSequence(), 0, length) > realm.maxTopicLength) revertAllChanges() }
            },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            lineLimits = TextFieldLineLimits.SingleLine,
            outputTransformation = TopicCheckOutput,
        )
        if (suggestions.isNotEmpty()) {
            Box(Modifier.padding(top = 8.dp).heightIn(max = 220.dp)) {
                MenuGroup(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    suggestions.forEachIndexed { index, topic ->
                        DropdownMenuItem(
                            onClick = {
                                settled = topic
                                typed.setTextAndPlaceCursorAtEnd(topic)
                            },
                            text = { Text(topicNameText(topic, realm), fontStyle = if (topic.isEmpty()) FontStyle.Italic else null) },
                            shape = MenuDefaults.itemShape(index, suggestions.size).shape,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WhichMessages(selected: PropagateMode?, isEnabled: Boolean, onChoose: (PropagateMode) -> Unit) = Column {
    Text(
        stringResource(R.string.move_which),
        FormMargin.padding(bottom = 4.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
    )
    Column(Modifier.selectableGroup()) {
        for (mode in PropagateMode.entries) {
            val label = when (mode) {
                PropagateMode.ONE -> R.string.move_one
                PropagateMode.LATER -> R.string.move_later
                PropagateMode.ALL -> R.string.move_all
            }
            PlainChoice(stringResource(label), mode == selected, { onChoose(mode) }, isEnabled = isEnabled)
        }
    }
}

@Composable
private fun MessageCount(mode: PropagateMode?, place: TopicPlace?) {
    val text = when {
        mode == null -> stringResource(R.string.loading)

        mode == PropagateMode.ONE -> pluralStringResource(R.plurals.move_count, 1, 1)

        place == null -> ""

        else -> place.count(mode).let {
            pluralStringResource(if (place.isExact(mode)) R.plurals.move_count else R.plurals.move_count_at_least, it, it)
        }
    }
    Text(
        text,
        FormMargin.semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun UnsubscribedWarning(people: Unsubscribed, realm: RealmState, request: ServerRequest, onSubscribe: () -> Unit) {
    val channel = realm.channel(people.channelId) ?: return
    val isFew = people.userIds.size <= FEW
    val names = people.userIds.map(realm::userName).sortedWith(String.CASE_INSENSITIVE_ORDER).joinToString()
    Warning(
        when {
            people.mode == PropagateMode.ONE -> stringResource(R.string.move_sender_not_subscribed, names, channel.name)
            isFew -> stringResource(R.string.move_participants_not_subscribed, names, channel.name)
            else -> people.userIds.size.let { pluralStringResource(R.plurals.move_many_not_subscribed, it, it, channel.name) }
        },
    ) {
        request.error?.let { Problem(stringResource(R.string.move_subscribe_failed, errorMessage(it))) }
        if (realm.canSubscribeOthers(channel)) {
            RequestButton(
                stringResource(if (isFew) R.string.move_subscribe_few else R.string.move_subscribe_all),
                request.isRunning,
                onSubscribe,
                Modifier.align(Alignment.End),
            )
        }
    }
}

/** Something to know before confirming. */
@Composable
private fun Warning(text: String, content: @Composable ColumnScope.() -> Unit = {}) = Card(Modifier.fillMaxWidth()) {
    Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
        AppIcon(R.drawable.ic_symbol_error, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
            content()
        }
    }
}

/** What went wrong in a [Warning]. */
@Composable
private fun Problem(text: String) = RequestError(text, style = MaterialTheme.typography.bodySmall)

/** Asks whether to move the messages that aren't too old, as the web app's handle_message_move_failure_due_to_time_limit. */
@Composable
private fun PartlyDialog(partly: MovePartlyAllowedException, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val left = partly.total - partly.allowed
    ConfirmDialog(
        stringResource(R.string.move_partly_title),
        stringResource(R.string.move_confirm),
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
