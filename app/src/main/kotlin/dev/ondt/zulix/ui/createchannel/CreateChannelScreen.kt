package dev.ondt.zulix.ui.createchannel

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.ChannelKind
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channelform.FolderRow
import dev.ondt.zulix.ui.channelform.HistorySwitch
import dev.ondt.zulix.ui.channelform.KindChoice
import dev.ondt.zulix.ui.channelform.NameFields
import dev.ondt.zulix.ui.channelform.PermissionsRow
import dev.ondt.zulix.ui.channelform.nameProblem
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.FormPage
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.NAME
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.TextWithNames
import dev.ondt.zulix.ui.components.channelInText
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.members.Added
import dev.ondt.zulix.ui.whocan.rememberOpeningFocus

/** The form for a new channel, which only needs a name (the web app's stream_create.ts), in [folderId] at first. [onCreated] gets the new channel's ID. */
@Composable
fun CreateChannelScreen(
    folderId: Int?,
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
    // Once, as another one may be chosen since. What was filled in before stays.
    var hasFolder by rememberSaveable { mutableStateOf(folderId == null) }
    LaunchedEffect(Unit) {
        if (!hasFolder) form.chooseFolder(folderId, realm)
        hasFolder = true
    }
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
    // By the time it's there, this one has the name.
    val problem = if (isBusy) {
        null
    } else {
        nameProblem(form, realm, viewModel.wasNameMissing, viewModel.isNameRefused, R.string.new_channel_name_missing)
    }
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
                PermissionsRow(form, realm, isEnabled = !isBusy) { open(Screen.ChannelPermissions()) }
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

@Composable
private fun SubscribersRow(form: NewChannelForm, realm: RealmState, isEnabled: Boolean, onOpen: () -> Unit) {
    val subscribers = form.subscribers.people
    GroupRow(
        stringResource(R.string.new_channel_subscribers),
        icon = R.drawable.ic_symbol_group,
        summary = when {
            form.subscribers.added.singleOrNull() == Added.Person(realm.selfUserId) -> stringResource(R.string.new_channel_only_you)
            form.subscribers.isLoading || subscribers == null -> stringResource(R.string.new_channel_subscribers_unknown)
            subscribers.isEmpty() -> stringResource(R.string.new_channel_nobody)
            subscribers.singleOrNull()?.value?.user?.id == realm.selfUserId -> stringResource(R.string.new_channel_only_you)
            else -> pluralStringResource(R.plurals.reactors_people, subscribers.size, subscribers.size)
        },
        onClick = onOpen,
        isEnabled = isEnabled,
        end = { AppIcon(R.drawable.ic_symbol_chevron_right) },
    )
}

/** Not for a private channel, nor where you don't know the channel it would be in. */
@Composable
private fun AnnounceSwitch(form: NewChannelForm, realm: RealmState, isEnabled: Boolean) {
    val channel = realm.newChannelRules.announcementsChannelId?.let(realm::channel) ?: return
    if (form.kind(realm) == ChannelKind.PRIVATE) return
    GroupSwitch(
        stringResource(R.string.new_channel_announce),
        form.isAnnounced,
        { form.isAnnounced = it },
        below = {
            TextWithNames(
                AnnotatedString(stringResource(R.string.new_channel_announce_text, NAME)),
                listOf(channelInText(channel)),
            )
        },
        isEnabled = isEnabled,
        icon = R.drawable.ic_symbol_campaign,
    )
}
