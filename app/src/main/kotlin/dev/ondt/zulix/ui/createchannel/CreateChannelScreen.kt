package dev.ondt.zulix.ui.createchannel

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.then
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.ChannelKind
import dev.ondt.zulix.core.model.TopicsPolicy
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canSetTopicsPolicy
import dev.ondt.zulix.core.session.creatableChannels
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.ChannelSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.CHANNEL_SYMBOL
import dev.ondt.zulix.ui.components.ChoiceMenu
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.FormPage
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupChoice
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.JoinedFields
import dev.ondt.zulix.ui.components.OneParagraph
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.appendSymbol
import dev.ondt.zulix.ui.components.channelSymbol
import dev.ondt.zulix.ui.components.channelSymbols
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.rememberLengthLimit
import dev.ondt.zulix.ui.components.rowDetailsColor
import dev.ondt.zulix.ui.home.ChannelTaps
import dev.ondt.zulix.ui.whocan.rememberOpeningFocus

/** The form for a new channel, which only needs a name (the web app's stream_create.ts). [onCreated] gets the new channel's ID. */
@Composable
fun CreateChannelScreen(
    onClose: () -> Unit,
    onCreated: (Int) -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: CreateChannelViewModel = hiltViewModel(),
) {
    val resources = LocalResources.current
    val context = LocalContext.current
    LaunchedEffect(viewModel.created) {
        val created = viewModel.created ?: return@LaunchedEffect
        if (created.canOpen) return@LaunchedEffect onCreated(created.id)
        Toast.makeText(context, resources.getString(R.string.new_channel_created, created.name), Toast.LENGTH_LONG).show()
        onClose()
    }
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val form = viewModel.form
    val creating = viewModel.creating
    val isBusy = creating.isRunning || viewModel.created != null
    val focusManager = LocalFocusManager.current
    val nameFocus = rememberOpeningFocus()
    val open = { to: Screen ->
        focusManager.clearFocus()
        onNavigate(to)
    }
    var asksToLeave by rememberSaveable { mutableStateOf(false) }
    // While it's being created, leaving doesn't stop that.
    val asksFirst = form.hasWork && !isBusy
    BackHandler(asksFirst) { asksToLeave = true }
    val problem = nameProblem(viewModel, realm)
    FormPage(
        title = stringResource(R.string.channels_create_spoken),
        action = stringResource(R.string.channels_create),
        canConfirm = !isBusy,
        isBusy = isBusy,
        error = when {
            viewModel.lacksSubscribers -> AnnotatedString(stringResource(R.string.new_channel_no_subscribers))

            // The field says that.
            viewModel.isNameRefused -> null

            else -> creating.error?.let { AnnotatedString(errorMessage(it)) }
        },
        onConfirm = { if (problem == null && viewModel.hasName()) viewModel.create() else nameFocus.requestFocus() },
        onClose = { if (asksFirst) asksToLeave = true else onClose() },
    ) {
        NameFields(form, realm, problem, nameFocus, isEnabled = !isBusy, open)
        Column {
            KindChoice(form, realm, isEnabled = !isBusy)
            if (form.kind(realm) == ChannelKind.PRIVATE) HistorySwitch(form, realm, isEnabled = !isBusy)
            Group {
                SubscribersRow(form, realm, isEnabled = !isBusy) { open(Screen.NewChannelSubscribers) }
                FolderRow(form, realm, isEnabled = !isBusy)
                AnnounceSwitch(form, realm, isEnabled = !isBusy)
                PermissionsRow(form, realm, isEnabled = !isBusy) { open(Screen.NewChannelPermissions) }
            }
        }
    }
    if (asksToLeave) {
        QuestionDialog(
            Question.DISCARD_CHANNEL,
            stringResource(R.string.new_channel_discard),
            stringResource(R.string.discard),
            onConfirm = {
                asksToLeave = false
                onClose()
            },
            onDismiss = { asksToLeave = false },
            isDestructive = true,
        )
    }
    viewModel.asksAbout?.let { count ->
        QuestionDialog(
            Question.SUBSCRIBE_MANY,
            stringResource(R.string.new_channel_many),
            stringResource(R.string.channels_create),
            onConfirm = viewModel::confirmMany,
            onDismiss = viewModel::forgetMany,
        ) { Text(pluralStringResource(R.plurals.new_channel_many_text, count, form.name.text.trim(), count)) }
    }
}

/** What's wrong with the name, with the channel that has it, if you know that one. */
private class NameProblem(val text: Int, val channel: Channel? = null)

@Composable
private fun nameProblem(viewModel: CreateChannelViewModel, realm: RealmState): NameProblem? {
    val name = viewModel.form.name.text.trim().toString()
    // By the time it's there, this one has the name.
    if (viewModel.creating.isRunning || viewModel.created != null) return null
    val same = remember(name, realm.channels, realm.otherChannels) {
        if (name.isEmpty()) return@remember null
        (realm.channels.values.asSequence() + realm.otherChannels.values).find { it.name.equals(name, ignoreCase = true) }
    }
    return when {
        same?.isArchived == true -> NameProblem(R.string.new_channel_name_archived, same)
        same != null -> NameProblem(R.string.new_channel_name_taken, same)
        name.isEmpty() && viewModel.wasNameMissing -> NameProblem(R.string.new_channel_name_missing)
        viewModel.isNameRefused -> NameProblem(R.string.new_channel_name_taken_hidden)
        else -> null
    }
}

@Composable
private fun NameFields(
    form: NewChannelForm,
    realm: RealmState,
    problem: NameProblem?,
    focus: FocusRequester,
    isEnabled: Boolean,
    onNavigate: (Screen) -> Unit,
) {
    var shown by rememberSaveable { mutableStateOf<Int?>(null) }
    JoinedFields(
        { shape ->
            FormField(
                form.name,
                stringResource(R.string.new_channel_name),
                Modifier.fillMaxWidth().focusRequester(focus),
                enabled = isEnabled,
                supportingText = problem?.let { { ProblemText(it) { channel -> shown = channel.id } } },
                isError = problem != null,
                inputTransformation = rememberLengthLimit(realm.newChannelRules.maxNameLength),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                shape = shape,
            )
        },
        { shape ->
            FormField(
                form.description,
                stringResource(R.string.new_channel_description),
                Modifier.fillMaxWidth(),
                enabled = isEnabled,
                inputTransformation = OneParagraph.then(rememberLengthLimit(realm.newChannelRules.maxDescriptionLength)),
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 6),
                shape = shape,
            )
        },
        modifier = Modifier.padding(horizontal = GroupMargin),
        isSplitAfter = { it == 0 && problem != null },
    )
    shown?.let { ChannelSheet(it, realm, onNavigate, { shown = null }, ChannelTaps.views) }
}

/** Ends with a link to the channel that has the name, as that may be the one you want. */
@Composable
private fun ProblemText(problem: NameProblem, onShow: (Channel) -> Unit) {
    val text = stringResource(problem.text)
    val channel = problem.channel ?: return RequestError(text)
    val show = stringResource(R.string.new_channel_name_show)
    RequestError(
        buildAnnotatedString {
            append(text)
            append(' ')
            withLink(
                LinkAnnotation.Clickable("channel", TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))) {
                    onShow(channel)
                },
            ) { append(show) }
        },
    )
}

@Composable
private fun KindChoice(form: NewChannelForm, realm: RealmState, isEnabled: Boolean) = Column {
    val chosen = form.kind(realm)
    GroupHeading(stringResource(R.string.new_channel_kind))
    Group(Modifier.selectableGroup()) {
        for (kind in realm.creatableChannels) {
            val (name, text) = when (kind) {
                ChannelKind.PUBLIC -> R.string.channel_public to R.string.new_channel_public_text
                ChannelKind.PRIVATE -> R.string.channel_private to R.string.new_channel_private_text
                ChannelKind.WEB_PUBLIC -> R.string.channel_web_public to R.string.new_channel_web_public_text
            }
            GroupChoice(
                stringResource(name),
                kind == chosen,
                { form.kind = kind },
                stringResource(text),
                isEnabled = isEnabled,
                icon = channelSymbol(kind == ChannelKind.PRIVATE, kind == ChannelKind.WEB_PUBLIC, isArchived = false),
            )
        }
    }
}

@Composable
private fun HistorySwitch(form: NewChannelForm, realm: RealmState, isEnabled: Boolean) = Group {
    val canChange = form.canProtectHistory(realm)
    GroupSwitch(
        stringResource(R.string.new_channel_history),
        !form.isHistoryProtected(realm),
        { form.hasSharedHistory = it },
        below = {
            if (canChange) {
                Text(stringResource(R.string.new_channel_history_text))
            } else {
                // To be read, unlike the rest of a row that's off.
                Text(stringResource(R.string.new_channel_history_fixed), color = rowDetailsColor)
            }
        },
        isEnabled = isEnabled && canChange,
        icon = R.drawable.ic_symbol_history,
    )
}

@Composable
private fun SubscribersRow(form: NewChannelForm, realm: RealmState, isEnabled: Boolean, onOpen: () -> Unit) {
    val subscribers = form.subscribers
    val isLoading = form.added.any { it is Added.OfChannel && !form.isLoaded(it) }
    GroupRow(
        stringResource(R.string.new_channel_subscribers),
        icon = R.drawable.ic_symbol_group,
        summary = when {
            form.added.singleOrNull() == Added.Person(realm.selfUserId) -> stringResource(R.string.new_channel_only_you)
            isLoading || subscribers == null -> stringResource(R.string.new_channel_subscribers_unknown)
            subscribers.isEmpty() -> stringResource(R.string.new_channel_nobody)
            subscribers.singleOrNull()?.value?.user?.id == realm.selfUserId -> stringResource(R.string.new_channel_only_you)
            else -> pluralStringResource(R.plurals.reactors_people, subscribers.size, subscribers.size)
        },
        onClick = onOpen,
        isEnabled = isEnabled,
        end = { AppIcon(R.drawable.ic_symbol_chevron_right) },
    )
}

@Composable
private fun FolderRow(form: NewChannelForm, realm: RealmState, isEnabled: Boolean) {
    val folders = remember(realm.folders) { realm.folders.values.filter { !it.isArchived }.sortedBy { it.order } }
    if (folders.isEmpty()) return
    val none = stringResource(R.string.new_channel_no_folder)
    val chosen = folders.find { it.id == form.folderId }
    var isOpen by remember { mutableStateOf(false) }
    GroupRow(
        stringResource(R.string.new_channel_folder),
        icon = R.drawable.ic_symbol_folder,
        summary = chosen?.name ?: none,
        onClick = { isOpen = true },
        isEnabled = isEnabled,
        end = {
            Box {
                AppIcon(R.drawable.ic_symbol_arrow_drop_down)
                ChoiceMenu(isOpen, { isOpen = false }, listOf(null to none) + folders.map { it.id to it.name }, chosen?.id) {
                    form.folderId = it
                }
            }
        },
    )
}

/** Not for a private channel, nor where you don't know the channel it would be in. */
@Composable
private fun AnnounceSwitch(form: NewChannelForm, realm: RealmState, isEnabled: Boolean) {
    val channel = realm.newChannelRules.announcementsChannelId?.let(realm::channel) ?: return
    if (form.kind(realm) == ChannelKind.PRIVATE) return
    val (before, after) = stringResource(R.string.new_channel_announce_text, CHANNEL_SYMBOL).split(CHANNEL_SYMBOL, limit = 2)
    GroupSwitch(
        stringResource(R.string.new_channel_announce),
        form.isAnnounced,
        { form.isAnnounced = it },
        below = {
            Text(
                buildAnnotatedString {
                    append(before)
                    appendSymbol(channel)
                    append(channel.name)
                    append(after)
                },
                inlineContent = channelSymbols(listOf(channel)),
            )
        },
        isEnabled = isEnabled,
        icon = R.drawable.ic_symbol_campaign,
    )
}

@Composable
private fun PermissionsRow(form: NewChannelForm, realm: RealmState, isEnabled: Boolean, onOpen: () -> Unit) {
    val offered = form.offered(realm)
    val changed = form.permissions.keys.count { it in offered } +
        (if (form.topicsPolicy != TopicsPolicy.INHERIT && realm.canSetTopicsPolicy) 1 else 0)
    GroupRow(
        stringResource(R.string.new_channel_permissions),
        icon = R.drawable.ic_symbol_tune,
        summary = if (changed == 0) {
            stringResource(R.string.new_channel_permissions_usual)
        } else {
            pluralStringResource(R.plurals.new_channel_permissions_changed, changed, changed)
        },
        onClick = onOpen,
        isEnabled = isEnabled,
        end = { AppIcon(R.drawable.ic_symbol_chevron_right) },
    )
}
