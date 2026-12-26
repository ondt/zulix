package dev.ondt.zulix.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.AccountSetting
import dev.ondt.zulix.core.model.AccountSettings
import dev.ondt.zulix.core.model.NotificationSettings
import dev.ondt.zulix.core.model.UserSettings
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.PartVisibility
import dev.ondt.zulix.ui.components.PlainSwitch
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.rememberFullSheetState

/** The kinds of messages that can notify, the rows of the web app's table of triggers. */
private enum class Notifying(@StringRes val title: Int, val settings: NotificationSettings) {
    DIRECT(R.string.notify_direct, AccountSettings.DIRECT),
    FOLLOWED(R.string.notify_followed, AccountSettings.FOLLOWED),
    CHANNELS(R.string.notify_channels, AccountSettings.CHANNELS),
}

/** What notifies you, on the phone, on desktop and by email, and which topics follow themselves. */
@Composable
fun NotificationSettingsScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit, viewModel: AccountSettingsViewModel = hiltViewModel()) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    NotificationSettingsContent(realm, rememberAccountEditor(viewModel), onBack, onNavigate)
}

@Composable
fun NotificationSettingsContent(realm: RealmState?, editor: AccountEditor?, onBack: () -> Unit, onNavigate: (Screen) -> Unit) =
    SettingsPage(stringResource(R.string.settings_notifications), onBack) {
        if (realm == null || editor == null) {
            GroupNote(stringResource(R.string.settings_connecting))
            return@SettingsPage
        }
        with(editor) {
            Triggers(realm.exceptions().size, onNavigate)
            Pushes()
            Topics()
            Emails(realm.realmName)
        }
    }

@Composable
private fun AccountEditor.Triggers(exceptions: Int, onNavigate: (Screen) -> Unit) {
    var opened by rememberSaveable { mutableStateOf<Notifying?>(null) }
    GroupHeading(stringResource(R.string.notify_heading))
    Group {
        for (kind in Notifying.entries) {
            GroupRow(stringResource(kind.title), summary = waysOf(kind.settings), onClick = { opened = kind })
        }
        GroupRow(
            stringResource(R.string.notify_exceptions),
            summary = if (exceptions == 0) {
                stringResource(R.string.notify_exceptions_none)
            } else {
                pluralStringResource(R.plurals.notify_exceptions_count, exceptions, exceptions)
            },
            onClick = { onNavigate(Screen.ChannelNotifications) },
        )
    }
    if (!rules.hasPushes) GroupNote(stringResource(R.string.notify_no_pushes))
    opened?.let { NotifyingSheet(it) { opened = null } }
}

/** In which ways a kind of message notifies, in words. */
@Composable
private fun AccountEditor.waysOf(kind: NotificationSettings): String = waysText(
    push = settings[kind.push] == true && rules.hasPushes,
    email = settings[kind.email] == true,
    desktop = settings[kind.desktop] == true,
    sound = settings[kind.sound] == true,
    wildcards = kind.wildcards?.let { settings[it] } == true,
)

@Composable
internal fun waysText(push: Boolean, email: Boolean, desktop: Boolean, sound: Boolean, wildcards: Boolean): String {
    val ways = buildList {
        if (push) add(R.string.notify_way_push)
        if (email) add(R.string.notify_way_email)
        if (desktop) add(R.string.notify_way_desktop)
        if (sound) add(R.string.notify_way_sound)
        if (wildcards) add(R.string.notify_way_wildcards)
    }
    if (ways.isEmpty()) return stringResource(R.string.notify_way_none)
    return ways.map { stringResource(it) }.joinToString().replaceFirstChar(Char::uppercase)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountEditor.NotifyingSheet(kind: Notifying, onDismiss: () -> Unit) {
    val ways = kind.settings
    // What's about to be turned off, if nothing of the most important kind would notify after it.
    var asksFor by rememberSaveable { mutableStateOf<String?>(null) }
    val change = { setting: AccountSetting<Boolean>, isOn: Boolean ->
        val isLast = kind == Notifying.DIRECT && !isOn && ways.all().none { it !== setting && settings[it] == true }
        if (isLast) asksFor = setting.name else set(setting, isOn)
    }
    AppBottomSheet(onDismiss, rememberFullSheetState(), title = stringResource(kind.title)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            SheetTitle(stringResource(kind.title))
            NotifySwitches(settings, ways, rules.hasPushes, change)
            PartVisibility(ways.all().firstNotNullOfOrNull { errors[it.name] }) { SheetError(it) }
        }
    }
    ways.all().find { it.name == asksFor }?.let { setting ->
        QuestionDialog(
            Question.SILENCE_DIRECT,
            stringResource(R.string.notify_silence_title),
            stringResource(R.string.notify_silence_confirm),
            onConfirm = {
                asksFor = null
                set(setting, false)
            },
            onDismiss = { asksFor = null },
        ) { Text(stringResource(R.string.notify_silence_text)) }
    }
}

@Composable
private fun NotifySwitches(
    settings: UserSettings,
    ways: NotificationSettings,
    hasPushes: Boolean,
    onChange: (AccountSetting<Boolean>, Boolean) -> Unit,
) {
    @Composable
    fun Way(setting: AccountSetting<Boolean>?, @StringRes title: Int, @StringRes summary: Int? = null, isEnabled: Boolean = true) {
        val isOn = setting?.let { settings[it] } ?: return
        PlainSwitch(
            stringResource(title),
            isOn,
            { onChange(setting, it) },
            summary = summary?.let { stringResource(it) },
            isEnabled = isEnabled,
        )
    }
    Way(ways.push, R.string.notify_push, if (hasPushes) null else R.string.notify_no_pushes, isEnabled = hasPushes)
    Way(ways.email, R.string.notify_email)
    Way(ways.desktop, R.string.notify_desktop)
    Way(ways.sound, R.string.notify_sound)
    Way(ways.wildcards, R.string.notify_wildcards, R.string.notify_wildcards_summary)
}

@Composable
internal fun SheetError(error: Throwable) = Text(
    stringResource(R.string.setting_error, errorMessage(error)),
    Modifier.padding(horizontal = SheetMargin, vertical = 8.dp),
    color = MaterialTheme.colorScheme.error,
    style = MaterialTheme.typography.bodyMedium,
)

@Composable
private fun AccountEditor.Pushes() {
    val setting = AccountSettings.PUSHES_WHILE_ONLINE
    val isOn = settings[setting] ?: return
    GroupHeading(stringResource(R.string.notify_phone_heading))
    Group { Switch(setting, stringResource(R.string.settings_pushes_while_online), isEnabled = rules.hasPushes) }
    Errors(setting)
    PartVisibility(!isOn) { GroupNote(stringResource(R.string.settings_pushes_while_online_off)) }
}

/** When a topic is followed or unmuted by itself. The numbers are the web app's (automatically_follow_or_unmute_topics_policy_values). */
private val PARTICIPATION = mapOf(
    1 to R.string.participation_any,
    2 to R.string.participation_send,
    3 to R.string.participation_start,
    4 to R.string.never,
)

private val RESOLVED_NOTICES = mapOf(
    "always" to R.string.always,
    "except_followed" to R.string.resolved_notices_not_followed,
    "never" to R.string.never,
)

@Composable
private fun AccountEditor.Topics() {
    val follow = AccountSettings.FOLLOW_TOPICS
    val unmute = AccountSettings.UNMUTE_TOPICS
    val mentioned = AccountSettings.FOLLOW_WHERE_MENTIONED
    val notices = AccountSettings.READ_RESOLVED_NOTICES
    if (listOf(follow, unmute, mentioned, notices).none { has(it) }) return
    GroupHeading(stringResource(R.string.notify_topics_heading))
    Group {
        Choice(follow, stringResource(R.string.notify_follow), PARTICIPATION)
        Switch(mentioned, stringResource(R.string.notify_follow_mentioned))
        Choice(unmute, stringResource(R.string.notify_unmute), PARTICIPATION)
        Choice(notices, stringResource(R.string.notify_resolved_notices), RESOLVED_NOTICES)
    }
    Errors(follow, mentioned, unmute, notices)
    GroupNote(stringResource(R.string.notify_follow_note))
}

/** In seconds, as the web app offers them. */
private val EMAIL_DELAYS = mapOf(
    120 to R.string.delay_2_minutes,
    300 to R.string.delay_5_minutes,
    600 to R.string.delay_10_minutes,
    1800 to R.string.delay_30_minutes,
    3600 to R.string.delay_1_hour,
    21_600 to R.string.delay_6_hours,
    86_400 to R.string.delay_1_day,
    604_800 to R.string.delay_1_week,
)

private val EMAIL_NAMES = mapOf(1 to R.string.email_name_automatic, 2 to R.string.always, 3 to R.string.never)

@Composable
private fun AccountEditor.Emails(realmName: String) {
    val delay = AccountSettings.EMAIL_DELAY
    val name = AccountSettings.EMAIL_ORGANIZATION_NAME
    val content = AccountSettings.EMAIL_CONTENT
    val logins = AccountSettings.EMAIL_LOGINS
    val digest = AccountSettings.EMAIL_DIGEST
    GroupHeading(stringResource(R.string.notify_email_heading))
    Group {
        Choice(delay, stringResource(R.string.notify_email_delay), EMAIL_DELAYS) { seconds ->
            pluralStringResource(R.plurals.delay_minutes, seconds / 60, seconds / 60)
        }
        Choice(name, stringResource(R.string.notify_email_name, realmName), EMAIL_NAMES)
        if (rules.allowsEmailContent) {
            Switch(content, stringResource(R.string.notify_email_content))
        } else {
            GroupSwitch(
                stringResource(R.string.notify_email_content),
                isOn = false,
                onChange = {},
                summary = stringResource(R.string.notify_email_content_fixed),
                isEnabled = false,
            )
        }
        Switch(logins, stringResource(R.string.notify_email_logins))
        if (rules.hasDigests) Switch(digest, stringResource(R.string.notify_email_digest))
    }
    Errors(delay, name, content, logins, digest)
}
