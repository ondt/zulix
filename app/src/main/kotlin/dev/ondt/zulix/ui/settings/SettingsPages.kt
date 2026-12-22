package dev.ondt.zulix.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.BuildConfig
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Emojiset
import dev.ondt.zulix.core.model.MarkReadOnScroll
import dev.ondt.zulix.core.model.emojiText
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.EmojiImage
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.theme.ZulixTheme

// region Zulip account

/** Settings saved in the Zulip account: changing one here changes it in every Zulip app. */
@Composable
fun AccountSettingsScreen(onBack: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val emojisetError by viewModel.emojisetError.collectAsStateWithLifecycle()
    val pushesWhileOnlineError by viewModel.pushesWhileOnlineError.collectAsStateWithLifecycle()
    AccountSettingsContent(
        realm,
        onBack,
        emojisetError = emojisetError,
        onSetEmojiset = viewModel::setEmojiset,
        pushesWhileOnlineError = pushesWhileOnlineError,
        onSetPushesWhileOnline = viewModel::setPushesWhileOnline,
    )
}

@Composable
fun AccountSettingsContent(
    realm: RealmState?,
    onBack: () -> Unit,
    emojisetError: Throwable? = null,
    onSetEmojiset: (String) -> Unit = {},
    pushesWhileOnlineError: Throwable? = null,
    onSetPushesWhileOnline: (Boolean) -> Unit = {},
) = SettingsPage(stringResource(R.string.settings_account), onBack) {
    val muted = ZulixTheme.colors.textMuted
    val small = MaterialTheme.typography.bodySmall
    PageNote(stringResource(R.string.settings_account_note))
    SectionDivider()
    if (realm == null) {
        Section { Text(stringResource(R.string.settings_connecting), color = muted) }
        return@SettingsPage
    }

    Section {
        EmojisetChoices(realm, onSetEmojiset)
        emojisetError?.let { Text(stringResource(R.string.settings_emojiset_error, errorMessage(it)), color = ZulixTheme.colors.error) }
    }
    SectionDivider()

    Section {
        SectionHeading(stringResource(R.string.settings_notifications))
        val isOn = realm.settings.pushesWhileOnline
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(isOn, role = Role.Switch, onValueChange = onSetPushesWhileOnline),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.settings_pushes_while_online), Modifier.weight(1f))
            Switch(isOn, onCheckedChange = null)
        }
        if (!isOn) Text(stringResource(R.string.settings_pushes_while_online_off), style = small, color = muted)
        pushesWhileOnlineError?.let {
            Text(stringResource(R.string.settings_pushes_while_online_error, errorMessage(it)), color = ZulixTheme.colors.error)
        }
    }
    SectionDivider()

    Section { Text(stringResource(R.string.settings_account_follows), style = small, color = muted) }
}

/** The web app's "Emoji theme" setting: each set the server offers, with a few emoji drawn in it. */
@Composable
private fun EmojisetChoices(realm: RealmState, onSelect: (String) -> Unit) {
    SectionHeading(stringResource(R.string.settings_emojiset))
    Column(Modifier.selectableGroup()) {
        for (set in realm.emojisets) {
            val isSelected = set.key == realm.settings.emojiset
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .selectable(isSelected, role = Role.RadioButton, onClick = { onSelect(set.key) }),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(isSelected, onClick = null)
                Text(set.name, Modifier.weight(1f))
                Row(
                    Modifier.clearAndSetSemantics {},
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (set.isText) {
                        Text(":relaxed:", color = ZulixTheme.colors.textMuted)
                    } else {
                        for (code in PREVIEW) {
                            EmojiImage(
                                listOf(absoluteUrl(Emojiset.imageUrl(set.key, code))),
                                Modifier.size(22.dp),
                                fallback = emojiText(code),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The ones the web app's setting shows. */
private val PREVIEW = listOf("1f604", "1f44d", "1f680", "1f389")

// endregion

// region This app

/** Settings kept only on this phone, which no other Zulip app sees. */
@Composable
fun AppSettingsScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val markReadOnScroll by viewModel.markReadOnScroll.collectAsStateWithLifecycle()
    val desktopMarkReadOnScroll by viewModel.desktopMarkReadOnScroll.collectAsStateWithLifecycle()
    AppSettingsContent(markReadOnScroll, onBack, onNavigate, viewModel::setMarkReadOnScroll, desktopMarkReadOnScroll)
}

/** [desktopMarkReadOnScroll] is the account's own setting, or null before Zulix has heard it. */
@Composable
fun AppSettingsContent(
    markReadOnScroll: MarkReadOnScroll,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    onSetMarkReadOnScroll: (MarkReadOnScroll) -> Unit = {},
    desktopMarkReadOnScroll: MarkReadOnScroll? = null,
) = SettingsPage(stringResource(R.string.settings_app), onBack) {
    PageNote(stringResource(R.string.settings_app_note))
    SectionDivider()

    Section {
        MarkReadChoices(markReadOnScroll, desktopMarkReadOnScroll, onSetMarkReadOnScroll)
        Text(
            stringResource(R.string.settings_mark_read_note),
            style = MaterialTheme.typography.bodySmall,
            color = ZulixTheme.colors.textMuted,
        )
    }
    SectionDivider()

    PageRow(R.drawable.ic_edit, stringResource(R.string.customize_tabs), stringResource(R.string.settings_customize_tabs_summary)) {
        onNavigate(Screen.CustomizeTabs)
    }
    PageRow(R.drawable.ic_smile, stringResource(R.string.message_menu), stringResource(R.string.message_menu_summary)) {
        onNavigate(Screen.MessageMenuSettings)
    }
}

/**
 * The web app's "Automatically mark messages as read", with its three choices and their names,
 * and a fourth that follows the account's own setting, saying what that is now.
 */
@Composable
private fun MarkReadChoices(selected: MarkReadOnScroll, desktop: MarkReadOnScroll?, onSelect: (MarkReadOnScroll) -> Unit) {
    SectionHeading(stringResource(R.string.settings_mark_read))
    Column(Modifier.selectableGroup()) {
        for (policy in MarkReadOnScroll.entries) {
            val isSelected = policy == selected
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .selectable(isSelected, role = Role.RadioButton, onClick = { onSelect(policy) }),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(isSelected, onClick = null)
                Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                    Text(markReadName(policy))
                    if (policy == MarkReadOnScroll.SAME_AS_DESKTOP) {
                        Text(
                            if (desktop == null) {
                                stringResource(R.string.settings_mark_read_desktop_unknown)
                            } else {
                                stringResource(R.string.settings_mark_read_desktop_now, markReadName(desktop))
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = ZulixTheme.colors.textMuted,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun markReadName(policy: MarkReadOnScroll) = stringResource(
    when (policy) {
        MarkReadOnScroll.ALWAYS -> R.string.settings_mark_read_always
        MarkReadOnScroll.CONVERSATIONS_ONLY -> R.string.settings_mark_read_conversations
        MarkReadOnScroll.NEVER -> R.string.settings_mark_read_never
        MarkReadOnScroll.SAME_AS_DESKTOP -> R.string.settings_mark_read_desktop
    },
)

// endregion

// region Notifications

/** Whether this phone gets push notifications, what to do if not, and a test. Nothing to set here. */
@Composable
fun NotificationStatusScreen(onBack: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val account by viewModel.account.collectAsStateWithLifecycle()
    val test by viewModel.test.collectAsStateWithLifecycle()
    val areAllowed = rememberNotificationsAllowed()
    val context = LocalContext.current
    account?.let {
        NotificationStatusContent(
            it,
            areAllowed,
            test,
            onBack,
            viewModel::sendTest,
            viewModel::retryRegistration,
            onOpenAndroidSettings = {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                )
            },
        )
    }
}

@Composable
fun NotificationStatusContent(
    account: Account,
    areNotificationsAllowed: Boolean,
    test: TestResult?,
    onBack: () -> Unit,
    onSendTest: () -> Unit,
    onRetry: () -> Unit,
    onOpenAndroidSettings: () -> Unit,
) = SettingsPage(stringResource(R.string.settings_notifications), onBack) {
    Section {
        val push = account.push
        when (pushStatus(account, areNotificationsAllowed)) {
            PushStatus.BLOCKED -> {
                Text(stringResource(R.string.settings_push_blocked), color = ZulixTheme.colors.error)
                OutlinedButton(onOpenAndroidSettings) { Text(stringResource(R.string.settings_open_android)) }
            }

            PushStatus.FAILED -> {
                Text(stringResource(R.string.settings_push_error, push?.error.orEmpty()), color = ZulixTheme.colors.error)
                OutlinedButton(onRetry) { Text(stringResource(R.string.retry)) }
            }

            PushStatus.PENDING -> {
                Text(stringResource(R.string.settings_push_pending))
                OutlinedButton(onRetry) { Text(stringResource(R.string.retry)) }
            }

            PushStatus.OK -> {
                Text(stringResource(R.string.settings_push_ok))
                OutlinedButton(onSendTest) { Text(stringResource(R.string.settings_send_test)) }
            }
        }
        when (test) {
            null -> Unit
            TestResult.Sent -> Text(stringResource(R.string.settings_test_sent), color = ZulixTheme.colors.textMuted)
            is TestResult.Failed -> Text(errorMessage(test.error), color = ZulixTheme.colors.error)
        }
    }
}

// endregion

// region About

@Composable
fun AboutScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
    onOpenCrashReports: () -> Unit = {},
    onOpenLicenses: () -> Unit,
) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    ReadLicenseIndexAhead()
    AboutContent(realm?.featureLevel, onBack, onOpenLicenses, onOpenCrashReports)
}

@Composable
fun AboutContent(featureLevel: Int?, onBack: () -> Unit, onOpenLicenses: () -> Unit, onOpenCrashReports: () -> Unit = {}) {
    SettingsPage(stringResource(R.string.settings_about), onBack) {
        val muted = ZulixTheme.colors.textMuted
        Section {
            Column {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME), color = muted)
                if (featureLevel != null) Text(stringResource(R.string.settings_server, featureLevel), color = muted)
            }
        }
        SectionDivider()
        Section {
            SectionHeading(stringResource(R.string.settings_about_credits))
            Text(stringResource(R.string.settings_licenses), style = MaterialTheme.typography.bodySmall, color = muted)
        }
        SectionDivider()
        PageRow(R.drawable.ic_info, stringResource(R.string.licenses), stringResource(R.string.licenses_summary), onOpenLicenses)
        PageRow(
            R.drawable.ic_exclamation_circle,
            stringResource(R.string.crash_reports),
            stringResource(R.string.crash_reports_summary),
            onOpenCrashReports,
        )
    }
}

// endregion
