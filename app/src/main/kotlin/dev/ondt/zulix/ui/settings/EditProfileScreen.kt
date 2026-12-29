package dev.ondt.zulix.ui.settings

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.AccountSettings
import dev.ondt.zulix.core.model.ProfileField
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.userIds
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.PartVisibility
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.UserPicture
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.groupShapes
import dev.ondt.zulix.ui.components.personInText
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.notices.missingFields
import dev.ondt.zulix.ui.person.roleName
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException

/** What's being changed about you. It's saved by [key], also if Android stops the app in the middle of it. */
private object ProfileForm {
    const val NAME = "name"
    const val TIME_ZONE = "time zone"
    const val REMOVE_PICTURE = "remove picture"
    fun key(field: ProfileField) = "field ${field.id}"
}

/** Your name, picture, time zone and what the organization asks everyone about themselves. */
@Composable
fun EditProfileScreen(
    showsMissing: Boolean,
    onBack: () -> Unit,
    viewModel: EditProfileViewModel = hiltViewModel(),
    account: AccountSettingsViewModel = hiltViewModel(),
) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val editor = rememberAccountEditor(account)
    var form by rememberSaveable { mutableStateOf<String?>(null) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val choosePicture = rememberPicturePicker { chosen = it.toString() }
    val openPerson = LocalContentEnvironment.current.onOpenPerson
    val state = realm
    EditProfileContent(
        state,
        editor,
        at = if (showsMissing) state?.missingFields()?.firstOrNull() else null,
        onBack,
        onForm = { form = it },
        onChoosePicture = choosePicture,
        onOpenCard = { state?.let { openPerson(it.selfUserId, null) } },
    )
    val self = state?.users?.get(state.selfUserId) ?: return
    val close = {
        form = null
        chosen = null
        viewModel.closeForm()
    }
    chosen?.let { PictureCropper(it.toUri(), stringResource(R.string.save), close, viewModel.saving, viewModel::setPicture) }
    LaunchedEffect(viewModel.saving.isDone) { if (viewModel.saving.isDone) close() }
    when (val open = form) {
        null -> {}

        ProfileForm.NAME -> NameDialog(self.name, viewModel, close)

        ProfileForm.TIME_ZONE -> TimeZoneSheet(editor?.settings?.get(AccountSettings.TIME_ZONE).orEmpty(), { form = null }) {
            account.set(AccountSettings.TIME_ZONE, it)
        }

        ProfileForm.REMOVE_PICTURE -> QuestionDialog(
            Question.REMOVE_PICTURE,
            stringResource(R.string.profile_picture_remove_title),
            stringResource(R.string.profile_picture_remove),
            onConfirm = viewModel::removePicture,
            onDismiss = close,
            isDestructive = true,
            isBusy = viewModel.saving.isRunning,
            hasFailed = viewModel.saving.error != null,
        ) {
            Text(stringResource(R.string.profile_picture_remove_text))
            viewModel.saving.error?.let { RequestError(errorMessage(it)) }
        }

        else -> state.profileFields.find { ProfileForm.key(it) == open }
            ?.let { ProfileFieldForm(it, self.profile[it.id]?.value.orEmpty(), state, viewModel, close) }
    }
}

@Composable
private fun EditProfileContent(
    realm: RealmState?,
    editor: AccountEditor?,
    at: ProfileField?,
    onBack: () -> Unit,
    onForm: (String) -> Unit,
    onChoosePicture: () -> Unit,
    onOpenCard: () -> Unit,
) = SettingsPage(stringResource(R.string.profile), onBack, at = at) {
    val self = realm?.users?.get(realm.selfUserId)
    if (self == null || editor == null) {
        GroupNote(stringResource(R.string.settings_connecting))
        return@SettingsPage
    }
    val rules = realm.accountRules
    Group {
        PictureRow(
            self,
            realm.avatarSource,
            isFixed = rules.areAvatarsFixed && !self.isAdministrator,
            onChoosePicture,
        ) { onForm(ProfileForm.REMOVE_PICTURE) }
        val isNameFixed = rules.areNamesFixed && !self.isAdministrator
        ValueRow(
            stringResource(R.string.profile_name),
            self.name,
            stringResource(R.string.profile_name_fixed).takeIf { isNameFixed },
            onClick = { onForm(ProfileForm.NAME) }.takeUnless { isNameFixed },
        )
        ValueRow(stringResource(R.string.profile_role), stringResource(roleName(self)))
        self.joinedAt?.let {
            val day = Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault()).toLocalDate()
            ValueRow(stringResource(R.string.profile_joined), Times.recentDate(day, withYear = true))
        }
    }
    if (realm.profileFields.isNotEmpty()) {
        GroupHeading(stringResource(R.string.profile_about))
        Group {
            for (field in realm.profileFields) {
                AskedSettingRow(field, groupShapes().shape) { FieldRow(field, self, realm) { onForm(ProfileForm.key(field)) } }
            }
        }
    }
    TimeZones(editor) { onForm(ProfileForm.TIME_ZONE) }
    Group {
        GroupRow(stringResource(R.string.profile_card), summary = stringResource(R.string.profile_card_summary), onClick = onOpenCard)
    }
}

/** A name with its value below it, and [note] on why it can't be changed. */
@Composable
private fun ValueRow(name: String, value: String, note: String? = null, isProblem: Boolean = false, onClick: (() -> Unit)? = null) =
    GroupRow(
        onClick = onClick,
        below = {
            Column {
                Text(value, color = if (isProblem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                if (note != null) Text(note)
            }
        },
    ) { Text(name) }

@Composable
private fun PictureRow(self: User, source: String, isFixed: Boolean, onChoose: () -> Unit, onRemove: () -> Unit) = GroupRow(
    lead = { UserPicture(self, 80.dp) },
    below = {
        Column {
            Text(
                stringResource(
                    when {
                        isFixed -> R.string.profile_picture_fixed
                        source == OWN_PICTURE -> R.string.profile_picture_yours
                        source == GRAVATAR -> R.string.profile_picture_gravatar
                        else -> R.string.profile_picture_made
                    },
                ),
            )
            if (!isFixed) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MainButton(stringResource(R.string.profile_picture_choose), onChoose)
                    if (source == OWN_PICTURE) TextAction(stringResource(R.string.profile_picture_remove), onRemove)
                }
            }
        }
    },
) { Text(stringResource(R.string.profile_picture)) }

private const val OWN_PICTURE = "U"
private const val GRAVATAR = "G"

@Composable
private fun FieldRow(field: ProfileField, self: User, realm: RealmState, onClick: () -> Unit) {
    val value = self.profile[field.id]?.value.orEmpty()
    val shown = shownValue(field, value, realm, stringResource(R.string.you_marker))
    val canChange = field.isEditable || self.isAdministrator
    val isMissing = shown.isEmpty() && field.isRequired
    ValueRow(
        field.name,
        shown.ifEmpty { stringResource(if (isMissing) R.string.profile_field_required else R.string.profile_field_empty) },
        note = if (canChange) null else stringResource(R.string.profile_field_fixed),
        isProblem = isMissing && canChange,
        onClick = onClick.takeIf { canChange },
    )
}

/** What's filled in, as others see it. */
private fun shownValue(field: ProfileField, value: String, realm: RealmState, you: String): String = when (field.type) {
    ProfileField.DROPDOWN -> field.choices[value].orEmpty()
    ProfileField.DATE -> dateOf(value)?.let { Times.recentDate(it, withYear = true) }.orEmpty()
    ProfileField.USER -> userIds(value).filter { it in realm.users }.joinToString { personInText(it, realm, you).text }
    else -> value
}

internal fun dateOf(value: String): LocalDate? = try {
    LocalDate.parse(value)
} catch (_: DateTimeParseException) {
    null
}

/** Your time zone, and the phone's if that's another one. */
@Composable
private fun TimeZones(editor: AccountEditor, onChoose: () -> Unit) {
    val setting = AccountSettings.TIME_ZONE
    val offers = AccountSettings.OFFERS_TIME_ZONE
    val zone = editor.settings[setting] ?: return
    val phone = rememberPhoneZone()
    GroupHeading(stringResource(R.string.profile_time_zone))
    Group {
        ValueRow(
            stringResource(R.string.profile_time_zone),
            if (zone.isEmpty()) stringResource(R.string.profile_time_zone_none) else zoneName(zone),
            onClick = onChoose,
        )
        editor.Switch(offers, stringResource(R.string.profile_time_zone_offers))
    }
    editor.Errors(setting, offers)
    // Below what can be pressed, as it goes once it's used.
    PartVisibility(phone.takeIf { editor.settings[offers] == true && isOther(it, zone) }) { other ->
        Group {
            GroupRow(
                stringResource(if (zone.isEmpty()) R.string.notice_zone_unset else R.string.profile_time_zone_differs),
                summary = if (zone.isEmpty()) {
                    stringResource(R.string.profile_time_zone_unset_text, zoneName(other))
                } else {
                    stringResource(R.string.profile_time_zone_differs_text, zoneName(other), zoneName(zone))
                },
                buttons = { TextAction(stringResource(R.string.profile_time_zone_update), { editor.set(setting, other) }) },
            )
        }
    }
}

/** It may change while the app is away. */
@Composable
private fun rememberPhoneZone(): String {
    var zone by remember { mutableStateOf(ZoneId.systemDefault().id) }
    LifecycleResumeEffect(Unit) {
        zone = ZoneId.systemDefault().id
        onPauseOrDispose {}
    }
    return zone
}

/** Whether they're really different: some have two names. */
internal fun isOther(phone: String, profile: String): Boolean = rulesOf(phone).let { it != null && it != rulesOf(profile) }

private fun rulesOf(zone: String) = try {
    ZoneId.of(zone).rules
} catch (_: DateTimeException) {
    null
}
