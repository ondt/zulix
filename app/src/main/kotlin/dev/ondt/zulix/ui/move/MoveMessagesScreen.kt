package dev.ondt.zulix.ui.move

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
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
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.compose.composeTarget
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.compose.suggestTopics
import dev.ondt.zulix.ui.home.ConnectionBanner
import dev.ondt.zulix.ui.home.loadingSemantics
import dev.ondt.zulix.ui.home.nameStyle
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.newconversation.PickerRow
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.newconversation.matches
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.textFieldColors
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
    LaunchedEffect(viewModel.isDone) { if (viewModel.isDone) onClose() }
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val check = viewModel.check(realm)
    val gone = viewModel.gone
    val isBusy = viewModel.isMoving || viewModel.isDone
    MoveScaffold(
        canConfirm = check.canMove && viewModel.mode != null && gone == null,
        isBusy = isBusy,
        error = when {
            gone is Gone.Deleted -> stringResource(R.string.move_deleted)
            gone is Gone.Moved -> stringResource(R.string.move_moved_already, composeTarget(gone.to, realm))
            else -> viewModel.error?.let { errorMessage(it) }
        },
        onConfirm = viewModel::confirm,
        onClose = onClose,
    ) {
        Origin(viewModel.from, realm)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ChannelField(
                realm.channel(viewModel.form.channelId),
                isEnabled = !check.isChannelFixed && !isBusy,
                targets = { viewModel.targets(realm) },
                onPick = { viewModel.form.channelId = it.id },
            )
            if (check.problem == MoveProblem.CHANNEL_TIME_UP) Problem(stringResource(R.string.move_channel_time_up))
            viewModel.unsubscribed?.takeIf { it.channelId == viewModel.form.channelId }?.let { people ->
                UnsubscribedWarning(people, realm, viewModel.isSubscribing, viewModel.subscribeError) { viewModel.subscribe(people) }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TopicField(viewModel.form.topic, viewModel.from.topic, check, isEnabled = !isBusy, viewModel.topicNames, realm)
            if (check.merges) Warning(stringResource(R.string.move_merges))
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            WhichMessages(viewModel.mode, isEnabled = !isBusy, viewModel::choose)
            MessageCount(viewModel.mode, viewModel.place)
        }
        Column {
            val form = viewModel.form
            Notice(R.string.move_notify_new, form.notifyNewTopic, isEnabled = !isBusy) { form.notifyNewTopic = it }
            Notice(R.string.move_notify_old, form.notifyOldTopic, isEnabled = !isBusy) { form.notifyOldTopic = it }
        }
    }
    viewModel.partly?.let { PartlyDialog(it, viewModel::confirmPartly, onDismiss = { viewModel.partly = null }) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoveScaffold(
    canConfirm: Boolean,
    isBusy: Boolean,
    error: String?,
    onConfirm: () -> Unit,
    onClose: () -> Unit,
    content: @Composable () -> Unit,
) = Scaffold(
    topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.move_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { AppIconButton(R.drawable.ic_close, stringResource(R.string.cancel), onClose) },
            actions = {
                // In the bar, so that the keyboard never covers it.
                TextButton(onConfirm, enabled = canConfirm && !isBusy) {
                    if (isBusy) {
                        CircularProgressIndicator(Modifier.size(20.dp).loadingSemantics(), strokeWidth = 2.dp)
                    } else {
                        Text(stringResource(R.string.move_confirm))
                    }
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = ZulixTheme.colors.navigation),
        )
    },
    containerColor = ZulixTheme.colors.background,
) { padding ->
    Column(
        Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Above what scrolls, so it's in view wherever you are.
        if (error != null) {
            Text(
                error,
                Modifier.fillMaxWidth().background(ZulixTheme.colors.errorBackground).padding(horizontal = 16.dp, vertical = 12.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                color = ZulixTheme.colors.error,
            )
        }
        Column(
            Modifier.verticalScroll(rememberScrollState()).widthIn(max = 640.dp).fillMaxWidth().padding(16.dp),
            Arrangement.spacedBy(20.dp),
        ) { content() }
    }
}

@Composable
private fun Label(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = ZulixTheme.colors.textMuted, style = MaterialTheme.typography.bodySmall)

/** Where the messages are now. */
@Composable
private fun Origin(from: Conversation.Topic, realm: RealmState) = Column(Modifier.semantics(mergeDescendants = true) {}) {
    val channel = realm.channel(from.channelId)
    Label(stringResource(R.string.move_from))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        ChannelIcon(channel)
        Text(channel?.name ?: stringResource(R.string.unknown_channel))
    }
    Text(realm.topicName(from.topic), color = ZulixTheme.colors.textStrong, fontStyle = from.nameStyle)
}

/** Shows the channel, and opens the list of the others on a tap. */
@Composable
private fun ChannelField(channel: Channel?, isEnabled: Boolean, targets: () -> List<Channel>, onPick: (Channel) -> Unit) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    val shape = RoundedCornerShape(4.dp)
    val alpha = if (isEnabled) 1f else DISABLED
    val outline = MaterialTheme.colorScheme.outline
    Column(
        Modifier.clip(shape).clickable(isEnabled, role = Role.DropdownList) { isOpen = true }.semantics(mergeDescendants = true) {},
        Arrangement.spacedBy(4.dp),
    ) {
        Label(stringResource(R.string.move_channel))
        Row(
            Modifier.fillMaxWidth().border(1.dp, outline.copy(alpha = outline.alpha * alpha), shape).heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (channel != null) ChannelIcon(channel)
            Text(
                channel?.name ?: stringResource(R.string.move_channel_choose),
                Modifier.weight(1f),
                color = ZulixTheme.colors.text.let { it.copy(alpha = it.alpha * alpha) },
            )
            if (isEnabled) AppIcon(R.drawable.ic_chevron_down, tint = ZulixTheme.colors.icon)
        }
    }
    if (isOpen && isEnabled) ChannelPicker(targets(), onPick) { isOpen = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChannelPicker(channels: List<Channel>, onPick: (Channel) -> Unit, onDismiss: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    AppBottomSheet(onDismiss, sheet) {
        var query by rememberSaveable { mutableStateOf("") }
        val choices = remember(channels) { channels.map { Choice(it, it.name.folded()) } }
        val shown = remember(choices, query) { filterWords(query).let { words -> choices.filter { it.matches(words) } } }
        // As tall whatever the filter leaves, so that the field stays where it is.
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
            OutlinedTextField(
                query,
                { query = it },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp),
                placeholder = { Text(stringResource(R.string.move_channel_filter)) },
                leadingIcon = { AppIcon(R.drawable.ic_filter_alt) },
                singleLine = true,
                colors = textFieldColors(),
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
                    }) { ChannelIcon(channel, size = 20.dp) }
                }
                if (shown.isEmpty()) {
                    item { Text(stringResource(R.string.no_matches), Modifier.padding(16.dp), color = ZulixTheme.colors.textMuted) }
                }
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
        Label(label, Modifier.padding(bottom = 4.dp).clearAndSetSemantics {})
        OutlinedTextField(
            state,
            Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { isFocused = it.isFocused }
                .semantics { contentDescription = label },
            enabled = canType,
            placeholder = {
                when {
                    !check.allowsGeneralChat -> Unit
                    isFocused -> Text(stringResource(R.string.move_topic_hint, realm.emptyTopicName))
                    else -> Text(realm.emptyTopicName, fontStyle = FontStyle.Italic)
                }
            },
            trailingIcon = if (canType && text.isNotEmpty()) {
                {
                    AppIconButton(R.drawable.ic_close, stringResource(R.string.move_topic_clear), {
                        typed.clearText()
                        focus.requestFocus()
                    })
                }
            } else {
                null
            },
            isError = mustExist || check.problem == MoveProblem.TOPIC_TIME_UP,
            inputTransformation = remember(realm.maxTopicLength) {
                InputTransformation { if (Character.codePointCount(asCharSequence(), 0, length) > realm.maxTopicLength) revertAllChanges() }
            },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            lineLimits = TextFieldLineLimits.SingleLine,
            colors = textFieldColors(),
        )
        when (check.problem) {
            MoveProblem.NEW_TOPIC -> Problem(stringResource(R.string.move_topic_not_allowed), Modifier.padding(top = 4.dp))
            MoveProblem.TOPIC_TIME_UP -> Problem(stringResource(R.string.move_topic_time_up), Modifier.padding(top = 4.dp))
            MoveProblem.CHANNEL_TIME_UP, null -> Unit
        }
        if (suggestions.isNotEmpty()) {
            val shape = RoundedCornerShape(4.dp)
            Column(
                Modifier.fillMaxWidth().padding(top = 4.dp).clip(shape).background(ZulixTheme.colors.popover)
                    .border(1.dp, ZulixTheme.colors.divider, shape).heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
            ) {
                suggestions.forEachIndexed { index, topic ->
                    if (index > 0) HorizontalDivider(color = ZulixTheme.colors.divider)
                    Text(
                        realm.topicName(topic),
                        Modifier.fillMaxWidth().clickable(role = Role.Button) {
                            settled = topic
                            typed.setTextAndPlaceCursorAtEnd(topic)
                        }.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                        fontStyle = if (topic.isEmpty()) FontStyle.Italic else null,
                    )
                }
            }
        }
    }
}

@Composable
private fun WhichMessages(selected: PropagateMode?, isEnabled: Boolean, onChoose: (PropagateMode) -> Unit) = Column {
    Text(stringResource(R.string.move_which), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    Column(Modifier.selectableGroup()) {
        for (mode in PropagateMode.entries) {
            val label = when (mode) {
                PropagateMode.ONE -> R.string.move_one
                PropagateMode.LATER -> R.string.move_later
                PropagateMode.ALL -> R.string.move_all
            }
            ChoiceRow(
                label,
                Modifier.selectable(mode == selected, isEnabled, role = Role.RadioButton, onClick = { onChoose(mode) }),
            ) { RadioButton(mode == selected, onClick = null, enabled = isEnabled) }
        }
    }
}

@Composable
private fun Notice(@StringRes label: Int, isChecked: Boolean, isEnabled: Boolean, onChange: (Boolean) -> Unit) =
    ChoiceRow(label, Modifier.toggleable(isChecked, isEnabled, Role.Checkbox, onValueChange = onChange)) {
        Checkbox(isChecked, onCheckedChange = null, enabled = isEnabled)
    }

@Composable
private fun ChoiceRow(@StringRes label: Int, modifier: Modifier, control: @Composable () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).then(modifier).padding(vertical = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    control()
    Text(stringResource(label), Modifier.weight(1f))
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
    Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = ZulixTheme.colors.textMuted)
}

@Composable
private fun UnsubscribedWarning(
    people: Unsubscribed,
    realm: RealmState,
    isSubscribing: Boolean,
    error: Throwable?,
    onSubscribe: () -> Unit,
) {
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
        if (error != null) Problem(stringResource(R.string.move_subscribe_failed, errorMessage(error)))
        if (realm.canSubscribeOthers(channel)) {
            TextButton(onSubscribe, Modifier.align(Alignment.End), enabled = !isSubscribing) {
                if (isSubscribing) {
                    CircularProgressIndicator(Modifier.size(20.dp).loadingSemantics(), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(if (isFew) R.string.move_subscribe_few else R.string.move_subscribe_all))
                }
            }
        }
    }
}

/** Something to know before confirming. */
@Composable
private fun Warning(text: String, content: @Composable ColumnScope.() -> Unit = {}) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(ZulixTheme.colors.composeArea).padding(12.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    AppIcon(R.drawable.ic_exclamation_circle, tint = ZulixTheme.colors.icon)
    Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
        Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        content()
    }
}

/** Why it can't be moved like this. */
@Composable
private fun Problem(text: String, modifier: Modifier = Modifier) = Text(
    text,
    modifier.semantics { liveRegion = LiveRegionMode.Polite },
    color = ZulixTheme.colors.error,
    style = MaterialTheme.typography.bodySmall,
)

/** Asks whether to move the messages that aren't too old, as the web app's handle_message_move_failure_due_to_time_limit. */
@Composable
private fun PartlyDialog(partly: MovePartlyAllowedException, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val left = partly.total - partly.allowed
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.move_partly_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.move_partly_text))
                Text(
                    pluralStringResource(R.plurals.move_partly_allowed, partly.allowed, partly.allowed) + " " +
                        pluralStringResource(R.plurals.move_partly_left, left, left),
                )
            }
        },
        confirmButton = { TextButton(onConfirm) { Text(stringResource(R.string.move_confirm)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** The web app names up to this many people who aren't subscribed. */
private const val FEW = 5

/** Material's opacity of disabled content. */
private const val DISABLED = 0.38f
