package dev.ondt.zulix.ui.channelsettings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.ChannelKind
import dev.ondt.zulix.core.model.ChannelPermission
import dev.ondt.zulix.core.model.accessKind
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canAdminister
import dev.ondt.zulix.core.session.canPostIn
import dev.ondt.zulix.core.session.canRead
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.CreatedBy
import dev.ondt.zulix.ui.channelform.FolderRow
import dev.ondt.zulix.ui.channelform.HistorySwitch
import dev.ondt.zulix.ui.channelform.KindChoice
import dev.ondt.zulix.ui.channelform.NameFields
import dev.ondt.zulix.ui.channelform.PermissionsRow
import dev.ondt.zulix.ui.channelform.nameProblem
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.FormPage
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.NAME
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.channelInText
import dev.ondt.zulix.ui.components.errorMessage

/** The settings of a channel (the web app's stream_settings.hbs), to read only for who may not change them. */
@Composable
fun ChannelSettingsScreen(
    channelId: Int,
    onClose: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: ChannelSettingsViewModel =
        hiltViewModel<ChannelSettingsViewModel, ChannelSettingsViewModel.Factory> { it.create(channelId) },
) {
    LaunchedEffect(viewModel.saving.isDone) { if (viewModel.saving.isDone) onClose() }
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val channel = realm.channel(channelId)
    if (channel == null) {
        // You can't see it anymore.
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val focusManager = LocalFocusManager.current
    val open = { to: Screen ->
        focusManager.clearFocus()
        onNavigate(to)
    }
    if (realm.canAdminister(channel)) {
        EditableSettings(channel, realm, viewModel, onClose, open)
    } else {
        FormPage(stringResource(R.string.channel_settings), action = null, canConfirm = false, isBusy = false, null, {}, onClose) {
            Column {
                GroupNote(stringResource(R.string.channel_settings_read_only))
                Group {
                    GroupRow(stringResource(R.string.new_channel_name), summary = channel.name)
                    if (channel.description.isNotEmpty()) {
                        GroupRow(stringResource(R.string.new_channel_description), summary = channel.description)
                    }
                    AccessRow(channel)
                    channel.folderId?.let(realm.folders::get)?.let {
                        GroupRow(stringResource(R.string.new_channel_folder), summary = it.name)
                    }
                }
                Group {
                    PermissionsRow(viewModel.form, realm, isEnabled = true) { open(Screen.ChannelPermissions(channelId)) }
                    EmailRow(channel, realm, viewModel)
                }
                Facts(channel, realm)
            }
        }
    }
}

@Composable
private fun EditableSettings(
    channel: Channel,
    realm: RealmState,
    viewModel: ChannelSettingsViewModel,
    onClose: () -> Unit,
    onNavigate: (Screen) -> Unit,
) {
    val form = viewModel.form
    val saving = viewModel.saving
    val isBusy = saving.isRunning || saving.isDone
    val nameFocus = remember { FocusRequester() }
    var asksToLeave by rememberSaveable { mutableStateOf(false) }
    var asksToOpen by rememberSaveable { mutableStateOf(false) }
    // While it's being saved, leaving doesn't stop that.
    val asksFirst = !isBusy && !form.changes(realm).isEmpty
    BackHandler(asksFirst) { asksToLeave = true }
    val problem = if (isBusy) {
        null
    } else {
        nameProblem(form, realm, viewModel.wasNameMissing, viewModel.isNameRefused, R.string.channel_name_missing, ownId = channel.id)
    }
    FormPage(
        title = stringResource(R.string.channel_settings),
        action = stringResource(R.string.save),
        canConfirm = !isBusy,
        isBusy = isBusy,
        // The field says that the name is taken.
        error = if (viewModel.isNameRefused) null else saving.error?.let { AnnotatedString(errorMessage(it)) },
        onConfirm = {
            when {
                problem != null || !viewModel.hasName() -> nameFocus.requestFocus()

                // Everyone it opens to sees what was written before.
                channel.isPrivate && form.kind(realm) != ChannelKind.PRIVATE -> asksToOpen = true

                else -> viewModel.save()
            }
        },
        onClose = { if (asksFirst) asksToLeave = true else onClose() },
    ) {
        NameFields(form, realm, problem, nameFocus, isEnabled = !isBusy, onNavigate)
        Column {
            val canOpen = realm.canRead(channel)
            if (form.kinds(realm).size > 1) KindChoice(form, realm, isEnabled = !isBusy) else Group { AccessRow(channel, !canOpen) }
            if (canOpen && form.kind(realm) == ChannelKind.PRIVATE) HistorySwitch(form, realm, isEnabled = !isBusy)
            if (form.shutsYouOut(channel, realm)) {
                GroupNote(
                    stringResource(R.string.channel_lose_access),
                    stringResource(R.string.channels_subscribe),
                    viewModel::subscribe,
                )
                viewModel.subscribing.error?.let { RequestError(errorMessage(it), NoteText) }
            }
            Group {
                FolderRow(form, realm, isEnabled = !isBusy)
                PermissionsRow(form, realm, isEnabled = !isBusy) { onNavigate(Screen.ChannelPermissions(channel.id)) }
                EmailRow(channel, realm, viewModel)
            }
            ArchiveRow(channel, realm, viewModel)
            Facts(channel, realm)
        }
    }
    if (asksToLeave) {
        QuestionDialog(
            Question.DISCARD_CHANNEL_SETTINGS,
            stringResource(R.string.channel_settings_discard),
            stringResource(R.string.discard),
            onConfirm = {
                asksToLeave = false
                onClose()
            },
            onDismiss = { asksToLeave = false },
            isDestructive = true,
        )
    }
    if (asksToOpen) {
        QuestionDialog(
            Question.OPEN_PRIVATE_CHANNEL,
            stringResource(R.string.channel_open_title),
            stringResource(R.string.save),
            onConfirm = {
                asksToOpen = false
                viewModel.save()
            },
            onDismiss = { asksToOpen = false },
        ) { Text(stringResource(R.string.channel_open_text)) }
    }
}

/** Whether you could no longer read it once this is saved, as you aren't subscribed (stream_ui_updates.ts). */
private fun ChannelSettingsForm.shutsYouOut(channel: Channel, realm: RealmState): Boolean {
    if (kind(realm) != ChannelKind.PRIVATE || channel.isPrivate) return false
    val rules = channel.rules.copy(
        canSubscribe = setting(ChannelPermission.SUBSCRIBE, realm),
        canAddSubscribers = setting(ChannelPermission.ADD_SUBSCRIBERS, realm),
    )
    return !realm.canRead(channel.copy(isPrivate = true, isWebPublic = false, rules = rules))
}

/** Who can see it, where that can't be changed, and unless a switch has that, whether the history too. */
@Composable
private fun AccessRow(channel: Channel, hasHistory: Boolean = true) {
    val access = stringResource(
        when (channel.accessKind) {
            ChannelKind.PUBLIC -> R.string.channel_access_public
            ChannelKind.PRIVATE -> R.string.channel_access_private
            ChannelKind.WEB_PUBLIC -> R.string.channel_access_web_public
        },
    )
    val history = when {
        !channel.isPrivate || !hasHistory -> null
        channel.historyPublicToSubscribers -> stringResource(R.string.new_channel_history)
        else -> stringResource(R.string.channel_access_history_protected)
    }
    GroupRow(stringResource(R.string.new_channel_kind), summary = listOfNotNull(access, history).joinToString("\n"))
}

@Composable
private fun EmailRow(channel: Channel, realm: RealmState, viewModel: ChannelSettingsViewModel) {
    if (!realm.canPostIn(channel)) return
    var isOpen by rememberSaveable { mutableStateOf(false) }
    GroupRow(
        stringResource(R.string.channel_email),
        icon = R.drawable.ic_symbol_mail,
        onClick = { isOpen = true },
        end = { AppIcon(R.drawable.ic_symbol_chevron_right) },
    )
    if (isOpen) ChannelEmailSheet(channel, realm, viewModel) { isOpen = false }
}

/** Archives the channel, or takes that back. Both ask first. */
@Composable
private fun ArchiveRow(channel: Channel, realm: RealmState, viewModel: ChannelSettingsViewModel) {
    // As it was when the question opened, as the answer changes it.
    var asksAbout by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val archiving = viewModel.archiving
    LaunchedEffect(archiving.isDone) {
        if (!archiving.isDone) return@LaunchedEffect
        asksAbout = null
        archiving.reset()
    }
    Group {
        GroupRow(
            stringResource(if (channel.isArchived) R.string.channel_unarchive else R.string.channel_archive),
            icon = R.drawable.ic_symbol_inventory_2,
            onClick = { asksAbout = channel.isArchived },
            color = if (channel.isArchived) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
        )
    }
    val isArchived = asksAbout ?: return
    val lost = if (isArchived) emptyList() else realm.announcedIn(channel.id).map { stringResource(it) }
    QuestionDialog(
        if (isArchived) Question.UNARCHIVE_CHANNEL else Question.ARCHIVE_CHANNEL,
        stringResource(if (isArchived) R.string.channel_unarchive_title else R.string.channel_archive_title, NAME),
        stringResource(if (isArchived) R.string.channel_unarchive_action else R.string.channel_archive_action),
        onConfirm = if (isArchived) viewModel::unarchive else viewModel::archive,
        onDismiss = {
            asksAbout = null
            archiving.reset()
        },
        isDestructive = !isArchived,
        isBusy = archiving.isRunning,
        hasFailed = archiving.error != null,
        titleNames = listOf(channelInText(channel)),
    ) {
        Text(stringResource(if (isArchived) R.string.channel_unarchive_text else R.string.channel_archive_text))
        if (lost.isNotEmpty()) Text(stringResource(R.string.channel_archive_announcements, lost.joinToString()))
        archiving.error?.let { RequestError(errorMessage(it)) }
    }
}

/** What's sent to the channel and stops with it. */
private fun RealmState.announcedIn(channelId: Int): List<Int> = listOfNotNull(
    R.string.channel_moderation_requests.takeIf { messageRules.moderationRequestChannelId == channelId },
    R.string.channel_new_channels.takeIf { newChannelRules.announcementsChannelId == channelId },
    R.string.channel_new_users.takeIf { newChannelRules.signupsChannelId == channelId },
    R.string.channel_zulip_updates.takeIf { newChannelRules.updatesChannelId == channelId },
)

@Composable
private fun Facts(channel: Channel, realm: RealmState) = Column(NoteText, Arrangement.spacedBy(4.dp)) {
    CreatedBy(channel, realm)
    Text(
        stringResource(R.string.channel_id, channel.id),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

/** In line with a [GroupNote]. */
private val NoteText = Modifier.padding(horizontal = GroupMargin + 16.dp).padding(bottom = GroupMargin)
