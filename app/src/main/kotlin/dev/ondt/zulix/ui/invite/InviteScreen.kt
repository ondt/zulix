package dev.ondt.zulix.ui.invite

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.InvitationFailedException
import dev.ondt.zulix.core.model.InviteTerms
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.doGuestsSeeEveryone
import dev.ondt.zulix.core.session.groupsToInviteTo
import dev.ondt.zulix.core.session.invitableRoles
import dev.ondt.zulix.ui.InviteWay
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ChoiceMenu
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.FormPage
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupMenu
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.currentMinute
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.joinedShape
import dev.ondt.zulix.ui.components.pillFieldColor
import dev.ondt.zulix.ui.components.rememberCopy
import dev.ondt.zulix.ui.components.rememberLengthLimit
import dev.ondt.zulix.ui.person.roleName
import dev.ondt.zulix.ui.whocan.rememberOpeningFocus
import java.time.Instant
import java.time.LocalDate
import kotlin.time.toJavaDuration

/** Invites people by email, or creates a link that anyone can join with (the web app's invite.ts). */
@Composable
fun InviteScreen(
    way: InviteWay,
    onClose: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: InviteViewModel = hiltViewModel<InviteViewModel, InviteViewModel.Factory> { it.create(way) },
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    LaunchedEffect(viewModel.sentCount) {
        val count = viewModel.sentCount ?: return@LaunchedEffect
        Toast.makeText(context, resources.getQuantityString(R.plurals.invite_sent, count, count), Toast.LENGTH_LONG).show()
        onClose()
    }
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val form = viewModel.form
    val isBusy = viewModel.sending.isRunning || viewModel.sentCount != null
    val emailFocus = if (way == InviteWay.EMAIL) rememberOpeningFocus() else remember { FocusRequester() }
    val expiryFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val open = { to: Screen ->
        focusManager.clearFocus()
        onNavigate(to)
    }
    var asksToLeave by rememberSaveable { mutableStateOf(false) }
    // While they're being sent, leaving doesn't stop that.
    val asksFirst = viewModel.hasWork && !isBusy
    BackHandler(asksFirst) { asksToLeave = true }
    FormPage(
        title = stringResource(if (way == InviteWay.EMAIL) R.string.invite_by_email_title else R.string.invite_by_link_title),
        action = stringResource(if (way == InviteWay.EMAIL) R.string.invite_action else R.string.invite_create_link),
        canConfirm = !isBusy,
        isBusy = isBusy,
        error = viewModel.sending.error?.let { problemText(it, realm) }?.let(::AnnotatedString),
        onConfirm = {
            when {
                viewModel.send() -> focusManager.clearFocus()
                viewModel.wrongText != null -> emailFocus.requestFocus()
                else -> expiryFocus.requestFocus()
            }
        },
        onClose = { if (asksFirst) asksToLeave = true else onClose() },
    ) {
        if (way == InviteWay.EMAIL) {
            InviteesField(
                form,
                emailProblems(viewModel),
                note = othersSentText(viewModel),
                isEnabled = !isBusy,
                emailFocus,
                Modifier.fillMaxWidth().padding(horizontal = GroupMargin),
            )
        }
        Column {
            Group {
                RoleRow(form, realm, !isBusy)
                ChannelsRow(form, realm, !isBusy) { open(Screen.InviteChannels(way)) }
                GroupsRow(form, realm, !isBusy) { open(Screen.InviteGroups(way)) }
                ExpiryRow(form, realm, !isBusy)
            }
            if (form.expiry == InviteExpiry.CUSTOM) CustomExpiry(form, viewModel.wasExpiryWrong, !isBusy, expiryFocus)
            if (form.role(realm) == User.ROLE_GUEST && !realm.doGuestsSeeEveryone) {
                val count = viewModel.visibleToGuests(realm)
                GroupNote(
                    if (count == null) {
                        stringResource(R.string.invite_guests_see)
                    } else {
                        pluralStringResource(R.plurals.invite_guests_see_count, count, count)
                    },
                )
            }
            val isAdministrator = realm.users[realm.selfUserId]?.isAdministrator == true
            if (way == InviteWay.EMAIL || isAdministrator) {
                Group {
                    if (way == InviteWay.EMAIL) {
                        GroupSwitch(
                            stringResource(R.string.invite_notify),
                            form.notifiesYou,
                            { form.notifiesYou = it },
                            isEnabled = !isBusy,
                            icon = R.drawable.ic_symbol_notifications,
                        )
                    }
                    if (isAdministrator) WelcomeSwitch(form, realm, !isBusy)
                }
            }
            if (isAdministrator && form.hasOwnMessage) WelcomeField(form, !isBusy)
            viewModel.link?.let { LinkCard(it, realm) }
        }
    }
    if (asksToLeave) {
        QuestionDialog(
            Question.DISCARD_INVITATION,
            stringResource(R.string.invite_discard),
            stringResource(R.string.discard),
            onConfirm = {
                asksToLeave = false
                onClose()
            },
            onDismiss = { asksToLeave = false },
            isDestructive = true,
        )
    }
}

/** What's missing, or what the server had against each of the addresses that are still in the field. */
@Composable
private fun emailProblems(viewModel: InviteViewModel): List<String> {
    val form = viewModel.form
    val refused = form.invitees.mapNotNull { invitee -> form.reasonAgainst(invitee)?.let { invitee.address to it } }
    val rest = form.typed.text.trim().toString()
    return buildList {
        if (viewModel.wrongText == rest) {
            if (rest.isNotEmpty()) {
                add(stringResource(R.string.invite_no_address, rest))
            } else if (form.invitees.isEmpty()) {
                add(stringResource(R.string.invite_no_addresses))
            }
        }
        if (refused.isEmpty()) return@buildList
        for ((address, reason) in refused) add(stringResource(R.string.invite_refused, address, reason))
        if (viewModel.failure?.isPartlySent != true) add(stringResource(R.string.invite_none_sent))
    }
}

/** What became of the addresses that aren't in the field anymore, or null. */
@Composable
private fun othersSentText(viewModel: InviteViewModel): String? {
    val count = viewModel.othersSent
    val hasRefused = viewModel.form.invitees.any { viewModel.form.reasonAgainst(it) != null }
    return if (count > 0 && hasRefused) pluralStringResource(R.plurals.invite_others_sent, count) else null
}

/** Null where the field says it all. */
@Composable
private fun problemText(error: Throwable, realm: RealmState): String? {
    if (error !is InvitationFailedException) return errorMessage(error)
    val more = when {
        error.isDailyLimit -> stringResource(R.string.invite_daily_limit)

        error.isLicenseLimit -> stringResource(R.string.invite_license_limit)

        error.refused.any { it.isDeactivated } && realm.users[realm.selfUserId]?.isAdministrator != true ->
            stringResource(R.string.invite_deactivated)

        else -> null
    }
    return listOfNotNull(error.message.takeIf { error.refused.isEmpty() }, more).joinToString(" ").ifEmpty { null }
}

@StringRes
internal fun rolesName(role: Int): Int = when (role) {
    User.ROLE_OWNER -> R.string.roles_owners
    User.ROLE_ADMINISTRATOR -> R.string.roles_administrators
    User.ROLE_MODERATOR -> R.string.roles_moderators
    User.ROLE_GUEST -> R.string.roles_guests
    else -> R.string.roles_members
}

@Composable
private fun RoleRow(form: InviteForm, realm: RealmState, isEnabled: Boolean) = GroupMenu(
    stringResource(R.string.invite_role),
    realm.invitableRoles.map { it to stringResource(rolesName(it)) },
    form.role(realm),
    { form.role = it },
    isEnabled = isEnabled,
    icon = R.drawable.ic_symbol_person,
)

@Composable
private fun ChannelsRow(form: InviteForm, realm: RealmState, isEnabled: Boolean, onOpen: () -> Unit) {
    val count = form.channels(realm).size
    PageRow(
        R.string.invite_channels,
        R.drawable.ic_symbol_tag,
        when {
            form.hasDefaultChannels(realm) -> pluralStringResource(R.plurals.invite_default_channels, count, count)
            count == 0 -> stringResource(R.string.invite_none)
            else -> pluralStringResource(R.plurals.invite_channel_count, count, count)
        },
        isEnabled,
        onOpen,
    )
}

@Composable
private fun GroupsRow(form: InviteForm, realm: RealmState, isEnabled: Boolean, onOpen: () -> Unit) {
    if (realm.groupsToInviteTo.isEmpty()) return
    val count = form.groups(realm).size
    PageRow(
        R.string.invite_groups,
        R.drawable.ic_symbol_group,
        if (count == 0) stringResource(R.string.invite_none) else pluralStringResource(R.plurals.invite_group_count, count, count),
        isEnabled,
        onOpen,
    )
}

@Composable
private fun PageRow(@StringRes title: Int, icon: Int, summary: String, isEnabled: Boolean, onOpen: () -> Unit) = GroupRow(
    stringResource(title),
    icon = icon,
    summary = summary,
    onClick = onOpen,
    isEnabled = isEnabled,
    end = { AppIcon(R.drawable.ic_symbol_chevron_right) },
)

@Composable
private fun ExpiryRow(form: InviteForm, realm: RealmState, isEnabled: Boolean) {
    val now = currentMinute()
    val expiresAt = form.duration?.let { now + it.toJavaDuration() }
    GroupMenu(
        stringResource(R.string.invite_expiry),
        InviteExpiry.entries.map { it to stringResource(it.label) },
        form.expiry,
        { form.expiry = it },
        summary = when {
            expiresAt == null -> stringResource(form.expiry.label)
            else -> stringResource(R.string.invite_expires_after, durationText(form), dateAndTime(expiresAt, realm))
        },
        isEnabled = isEnabled,
        icon = R.drawable.ic_symbol_timer,
    )
}

/** Such as "10 days". */
@Composable
private fun durationText(form: InviteForm): String {
    if (form.expiry != InviteExpiry.CUSTOM) return stringResource(form.expiry.label)
    val number = form.number.text.toString().toIntOrNull() ?: 0
    return pluralStringResource(form.unit.count, number, number)
}

/** A number and its unit, joined. */
@Composable
private fun CustomExpiry(form: InviteForm, wasTried: Boolean, isEnabled: Boolean, focus: FocusRequester) {
    // Nothing yet isn't wrong until it's needed.
    val isWrong = form.isExpiryWrong && (wasTried || form.number.text.isNotEmpty())
    Column(Modifier.padding(start = GroupMargin, end = GroupMargin, bottom = GroupMargin)) {
        Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            FormField(
                form.number,
                stringResource(R.string.invite_custom_time),
                Modifier.weight(1f).focusRequester(focus),
                enabled = isEnabled,
                isError = isWrong,
                inputTransformation = NumberOnly,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                shape = joinedShape(joinsStart = false, joinsEnd = true),
            )
            UnitButton(form, isEnabled, Modifier.weight(1f).fillMaxHeight())
        }
        // Below the pair and not the field's own, which would count as its height.
        if (isWrong) {
            RequestError(
                stringResource(R.string.invite_custom_time_wrong),
                Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp),
                MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** At most three digits, as in the web app. */
private val NumberOnly = InputTransformation {
    if (length > 3 || asCharSequence().any { it !in '0'..'9' }) revertAllChanges()
}

@Composable
private fun UnitButton(form: InviteForm, isEnabled: Boolean, modifier: Modifier) {
    var isOpen by remember { mutableStateOf(false) }
    val label = stringResource(R.string.invite_custom_unit)
    val unit = stringResource(form.unit.label)
    Surface(
        { isOpen = true },
        modifier.semantics {
            role = Role.DropdownList
            contentDescription = "$label, $unit"
        },
        isEnabled,
        shape = joinedShape(joinsStart = true, joinsEnd = false),
        color = pillFieldColor(isActive = false),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Text(unit, style = MaterialTheme.typography.bodyLarge)
            }
            Box {
                AppIcon(R.drawable.ic_symbol_arrow_drop_down, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                ChoiceMenu(isOpen, { isOpen = false }, ExpiryUnit.entries.map { it to stringResource(it.label) }, form.unit) {
                    form.unit = it
                }
            }
        }
    }
}

/** On, where the organization has a message of its own, is that one. Otherwise it's off, and there's none. */
@Composable
private fun WelcomeSwitch(form: InviteForm, realm: RealmState, isEnabled: Boolean) {
    val hasDefault = realm.inviteRules.welcomeMessage.isNotEmpty()
    GroupSwitch(
        stringResource(if (hasDefault) R.string.invite_welcome_default else R.string.invite_welcome_custom),
        form.hasOwnMessage != hasDefault,
        { form.useOwnMessage(it != hasDefault, realm) },
        isEnabled = isEnabled,
        icon = R.drawable.ic_bot,
    )
}

@Composable
private fun WelcomeField(form: InviteForm, isEnabled: Boolean) = FormField(
    form.message,
    stringResource(R.string.invite_welcome_text),
    Modifier.fillMaxWidth().padding(start = GroupMargin, end = GroupMargin, bottom = GroupMargin),
    enabled = isEnabled,
    inputTransformation = rememberLengthLimit(InviteTerms.MAX_WELCOME_MESSAGE_LENGTH),
    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
    lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 2, maxHeightInLines = 8),
)

/** The new link, with what it's for, as the form may be changed since. */
@Composable
private fun LinkCard(link: InviteViewModel.Link, realm: RealmState) {
    val bringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(link) { bringIntoView.bringIntoView() }
    val copy = rememberCopy(R.string.link_copied)
    val share = rememberShare()
    Group(Modifier.bringIntoViewRequester(bringIntoView)) {
        GroupRow(
            below = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(termsText(link.role, link.expiresAt, realm))
                    // Without room for the touch area, which there's less of the larger the text is. It reaches out of the button anyway.
                    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
                        // With the row's own padding, as much room below the buttons as beside them.
                        FlowRow(Modifier.padding(bottom = 6.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                            MainButton(stringResource(R.string.invite_share), { share(link.url) })
                            FilledTonalButton({ copy(link.url) }, ButtonDefaults.shapes()) { Text(stringResource(R.string.link_copy)) }
                        }
                    }
                }
            },
        ) { Text(link.url) }
    }
}

/** Such as "Member" and "Expires on Jan 5" below, with the time if that's today. */
@Composable
internal fun termsText(role: Int, expiresAt: Instant?, realm: RealmState): String {
    val name = stringResource(roleName(role))
    return if (expiresAt == null) {
        stringResource(R.string.invite_row_never, name)
    } else {
        stringResource(
            R.string.invite_row,
            name,
            if (Times.day(expiresAt) == LocalDate.now()) dateAndTime(expiresAt, realm) else dateOf(expiresAt),
        )
    }
}
