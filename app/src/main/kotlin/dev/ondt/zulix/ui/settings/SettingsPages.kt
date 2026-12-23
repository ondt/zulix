package dev.ondt.zulix.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import dev.ondt.zulix.ui.components.BusyLabel
import dev.ondt.zulix.ui.components.EmojiImage
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.home.ChannelAction
import dev.ondt.zulix.ui.home.ChannelTouch
import dev.ondt.zulix.ui.home.ChannelTouches
import dev.ondt.zulix.ui.theme.AppFont
import dev.ondt.zulix.ui.theme.LocalAppFont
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
        SwitchRow(stringResource(R.string.settings_pushes_while_online), isOn, onSetPushesWhileOnline)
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
    AppSettingsContent(markReadOnScroll, onBack, onNavigate, viewModel::setMarkReadOnScroll, desktopMarkReadOnScroll, viewModel::setFont)
}

/** [desktopMarkReadOnScroll] is the account's own setting, or null before Zulix has heard it. */
@Composable
fun AppSettingsContent(
    markReadOnScroll: MarkReadOnScroll,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    onSetMarkReadOnScroll: (MarkReadOnScroll) -> Unit = {},
    desktopMarkReadOnScroll: MarkReadOnScroll? = null,
    onSetFont: (AppFont) -> Unit = {},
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

    Section { FontChoices(onSetFont) }
    SectionDivider()

    PageRow(R.drawable.ic_edit, stringResource(R.string.customize_tabs), stringResource(R.string.settings_customize_tabs_summary)) {
        onNavigate(Screen.CustomizeTabs)
    }
    PageRow(R.drawable.ic_hash, stringResource(R.string.channel_touch), stringResource(R.string.channel_touch_summary)) {
        onNavigate(Screen.ChannelTouchSettings)
    }
    PageRow(R.drawable.ic_smile, stringResource(R.string.message_menu), stringResource(R.string.message_menu_summary)) {
        onNavigate(Screen.MessageMenuSettings)
    }
}

/** Each font's name is written in it. */
@Composable
private fun FontChoices(onSelect: (AppFont) -> Unit) {
    val selected = LocalAppFont.current
    SectionHeading(stringResource(R.string.settings_font))
    Column(Modifier.selectableGroup()) {
        for (font in AppFont.entries) {
            ChoiceRow(stringResource(font.title), font == selected, titleFont = font.family) { onSelect(font) }
        }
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
            val summary = when {
                policy != MarkReadOnScroll.SAME_AS_DESKTOP -> null
                desktop == null -> stringResource(R.string.settings_mark_read_desktop_unknown)
                else -> stringResource(R.string.settings_mark_read_desktop_now, markReadName(desktop))
            }
            ChoiceRow(markReadName(policy), policy == selected, summary) { onSelect(policy) }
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

/** What a tap and a long press on a channel do in the two lists of channels, from This app. */
@Composable
fun ChannelTouchScreen(onBack: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val touches by viewModel.channelTouches.collectAsStateWithLifecycle()
    touches?.let { ChannelTouchContent(it, onBack, viewModel::changeChannelTouches) }
}

@Composable
fun ChannelTouchContent(touches: ChannelTouches, onBack: () -> Unit, onChange: ((ChannelTouches) -> ChannelTouches) -> Unit) =
    SettingsPage(stringResource(R.string.channel_touch), onBack) {
        PageNote(stringResource(R.string.channel_touch_note))
        SectionDivider()
        ChannelTouchChoices(R.string.channel_touch_channels, touches.channels, ChannelTouches.inChannels) { change ->
            onChange { it.copy(channels = change(it.channels)) }
        }
        SectionDivider()
        ChannelTouchChoices(R.string.channel_touch_inbox, touches.inbox, ChannelTouches.inInbox) { change ->
            onChange { it.copy(inbox = change(it.inbox)) }
        }
    }

@Composable
private fun ChannelTouchChoices(
    @StringRes heading: Int,
    touch: ChannelTouch,
    choices: List<ChannelAction>,
    onChange: ((ChannelTouch) -> ChannelTouch) -> Unit,
) = Column(Modifier.padding(vertical = 14.dp)) {
    Box(Modifier.padding(start = ContentPadding, end = ContentPadding, bottom = 4.dp)) { SectionHeading(stringResource(heading)) }
    ChannelActionRow(stringResource(R.string.channel_touch_tap), touch.tap, choices) { action -> onChange { it.copy(tap = action) } }
    ChannelActionRow(stringResource(R.string.channel_touch_hold), touch.hold, choices) { action -> onChange { it.copy(hold = action) } }
}

/** Shows what's chosen, and opens the choices. */
@Composable
private fun ChannelActionRow(title: String, selected: ChannelAction, choices: List<ChannelAction>, onSelect: (ChannelAction) -> Unit) {
    var isChoosing by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clickable { isChoosing = true }.heightIn(min = 64.dp)
            .padding(horizontal = ContentPadding, vertical = 8.dp),
        Arrangement.Center,
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(stringResource(selected.title), style = MaterialTheme.typography.bodyMedium, color = ZulixTheme.colors.textMuted)
    }
    if (!isChoosing) return
    AlertDialog(
        onDismissRequest = { isChoosing = false },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                for (action in choices) {
                    val summary = if (action == ChannelAction.FOLD) stringResource(R.string.channel_touch_fold_summary) else null
                    ChoiceRow(stringResource(action.title), action == selected, summary) {
                        onSelect(action)
                        isChoosing = false
                    }
                }
            }
        },
        confirmButton = { TextButton({ isChoosing = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

private val ChannelAction.title
    get() = when (this) {
        ChannelAction.TOPICS -> R.string.channel_touch_topics
        ChannelAction.FEED -> R.string.channel_feed
        ChannelAction.FOLD -> R.string.channel_touch_fold
    }

// endregion

// region Notifications

/** Whether this phone gets push notifications, what to do if not, and a test. Nothing to set here. */
@Composable
fun NotificationStatusScreen(onBack: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val account by viewModel.account.collectAsStateWithLifecycle()
    val areAllowed = rememberNotificationsAllowed()
    val context = LocalContext.current
    account?.let {
        NotificationStatusContent(
            it,
            areAllowed,
            viewModel.test,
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
    test: ServerRequest,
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
                OutlinedButton(onSendTest, enabled = !test.isRunning) {
                    BusyLabel(stringResource(R.string.settings_send_test), test.isRunning)
                }
            }
        }
        if (test.isDone) Text(stringResource(R.string.settings_test_sent), color = ZulixTheme.colors.textMuted)
        test.error?.let { RequestError(errorMessage(it)) }
    }
}

// endregion

// region About

@Composable
fun AboutScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
    debug: DebugViewModel = hiltViewModel(),
    onOpenLicenses: () -> Unit,
) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    ReadLicenseIndexAhead()
    val onVersionClick = rememberDebugUnlock(isOn = { debug.effective.value.isOn }, turnOn = { debug.setOn(true) })
    AboutContent(realm?.featureLevel, onBack, onVersionClick, onOpenLicenses)
}

@Composable
fun AboutContent(featureLevel: Int?, onBack: () -> Unit, onVersionClick: () -> Unit, onOpenLicenses: () -> Unit) {
    SettingsPage(stringResource(R.string.settings_about), onBack) {
        val muted = ZulixTheme.colors.textMuted
        // All of it takes the taps meant for the version, which is a small line on its own.
        Box(Modifier.fillMaxWidth().clickable(onClick = onVersionClick)) {
            Section {
                Column {
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
                    Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME), color = muted)
                    if (featureLevel != null) Text(stringResource(R.string.settings_server, featureLevel), color = muted)
                }
            }
        }
        SectionDivider()
        Section {
            SectionHeading(stringResource(R.string.settings_about_credits))
            Text(stringResource(R.string.settings_licenses), style = MaterialTheme.typography.bodySmall, color = muted)
        }
        SectionDivider()
        PageRow(R.drawable.ic_info, stringResource(R.string.licenses), stringResource(R.string.licenses_summary), onOpenLicenses)
    }
}

// endregion
