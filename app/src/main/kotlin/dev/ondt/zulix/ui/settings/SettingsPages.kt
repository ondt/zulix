package dev.ondt.zulix.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.semantics.role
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
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ChannelSquaresViewModel
import dev.ondt.zulix.ui.components.EmojiImage
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupChoice
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.home.ChannelAction
import dev.ondt.zulix.ui.home.ChannelTouch
import dev.ondt.zulix.ui.home.ChannelTouches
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
    GroupNote(stringResource(R.string.settings_account_note))
    if (realm == null) {
        GroupNote(stringResource(R.string.settings_connecting))
        return@SettingsPage
    }

    GroupHeading(stringResource(R.string.settings_emojiset))
    EmojisetChoices(realm, onSetEmojiset)
    emojisetError?.let { ErrorNote(stringResource(R.string.settings_emojiset_error, errorMessage(it))) }

    GroupHeading(stringResource(R.string.settings_notifications))
    val isOn = realm.settings.pushesWhileOnline
    Group { GroupSwitch(stringResource(R.string.settings_pushes_while_online), isOn, onSetPushesWhileOnline) }
    pushesWhileOnlineError?.let { ErrorNote(stringResource(R.string.settings_pushes_while_online_error, errorMessage(it))) }
    if (!isOn) GroupNote(stringResource(R.string.settings_pushes_while_online_off))

    GroupNote(stringResource(R.string.settings_account_follows))
}

@Composable
private fun ErrorNote(text: String) = GroupNote(text, color = ZulixTheme.colors.error)

/** The web app's "Emoji theme" setting: each set the server offers, with a few emoji drawn in it. */
@Composable
private fun EmojisetChoices(realm: RealmState, onSelect: (String) -> Unit) = Group(Modifier.selectableGroup()) {
    for (set in realm.emojisets) {
        GroupChoice(
            set.name,
            isSelected = set.key == realm.settings.emojiset,
            onSelect = { onSelect(set.key) },
            end = {
                Row(
                    Modifier.clearAndSetSemantics {},
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (set.isText) {
                        Text(":relaxed:", style = MaterialTheme.typography.bodyLarge)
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
            },
        )
    }
}

/** The ones the web app's setting shows. */
private val PREVIEW = listOf("1f604", "1f44d", "1f680", "1f389")

// endregion

// region This app

/** Settings kept only on this phone, which no other Zulip app sees. */
@Composable
fun AppSettingsScreen(
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
    channelSquares: ChannelSquaresViewModel = hiltViewModel(),
) {
    val hasChannelSquares by channelSquares.isOn.collectAsStateWithLifecycle()
    val markReadOnScroll by viewModel.markReadOnScroll.collectAsStateWithLifecycle()
    val desktopMarkReadOnScroll by viewModel.desktopMarkReadOnScroll.collectAsStateWithLifecycle()
    AppSettingsContent(
        markReadOnScroll,
        onBack,
        onNavigate,
        viewModel::setMarkReadOnScroll,
        desktopMarkReadOnScroll,
        hasChannelSquares,
        channelSquares::set,
    )
}

/** [desktopMarkReadOnScroll] is the account's own setting, or null before Zulix has heard it. */
@Composable
fun AppSettingsContent(
    markReadOnScroll: MarkReadOnScroll,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    onSetMarkReadOnScroll: (MarkReadOnScroll) -> Unit = {},
    desktopMarkReadOnScroll: MarkReadOnScroll? = null,
    hasChannelSquares: Boolean = true,
    onSetChannelSquares: (Boolean) -> Unit = {},
) = SettingsPage(stringResource(R.string.settings_app), onBack) {
    GroupNote(stringResource(R.string.settings_app_note))

    GroupHeading(stringResource(R.string.settings_mark_read))
    MarkReadChoices(markReadOnScroll, desktopMarkReadOnScroll, onSetMarkReadOnScroll)
    GroupNote(stringResource(R.string.settings_mark_read_note))

    GroupHeading(stringResource(R.string.settings_look))
    Group {
        GroupSwitch(
            stringResource(R.string.settings_channel_squares),
            hasChannelSquares,
            onSetChannelSquares,
            summary = stringResource(R.string.settings_channel_squares_summary),
        )
    }

    Group {
        GroupRow(
            stringResource(R.string.customize_tabs),
            icon = R.drawable.ic_symbol_edit,
            summary = stringResource(R.string.settings_customize_tabs_summary),
            onClick = { onNavigate(Screen.CustomizeTabs) },
        )
        GroupRow(
            stringResource(R.string.channel_touch),
            icon = R.drawable.ic_symbol_tag,
            summary = stringResource(R.string.channel_touch_summary),
            onClick = { onNavigate(Screen.ChannelTouchSettings) },
        )
        GroupRow(
            stringResource(R.string.message_menu),
            icon = R.drawable.ic_symbol_add_reaction,
            summary = stringResource(R.string.message_menu_summary),
            onClick = { onNavigate(Screen.MessageMenuSettings) },
        )
    }
}

/**
 * The web app's "Automatically mark messages as read", with its three choices and their names,
 * and a fourth that follows the account's own setting, saying what that is now.
 */
@Composable
private fun MarkReadChoices(selected: MarkReadOnScroll, desktop: MarkReadOnScroll?, onSelect: (MarkReadOnScroll) -> Unit) =
    Group(Modifier.selectableGroup()) {
        for (policy in MarkReadOnScroll.entries) {
            val summary = when {
                policy != MarkReadOnScroll.SAME_AS_DESKTOP -> null
                desktop == null -> stringResource(R.string.settings_mark_read_desktop_unknown)
                else -> stringResource(R.string.settings_mark_read_desktop_now, markReadName(desktop))
            }
            GroupChoice(markReadName(policy), policy == selected, { onSelect(policy) }, summary)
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
        GroupNote(stringResource(R.string.channel_touch_note))
        ChannelTouchChoices(R.string.channel_touch_channels, touches.channels, ChannelTouches.inChannels) { change ->
            onChange { it.copy(channels = change(it.channels)) }
        }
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
) {
    GroupHeading(stringResource(heading))
    Group {
        ChannelActionRow(stringResource(R.string.channel_touch_tap), touch.tap, choices) { action -> onChange { it.copy(tap = action) } }
        ChannelActionRow(stringResource(R.string.channel_touch_hold), touch.hold, choices) { action -> onChange { it.copy(hold = action) } }
    }
}

/** Shows what's chosen, and opens the choices. */
@Composable
private fun ChannelActionRow(title: String, selected: ChannelAction, choices: List<ChannelAction>, onSelect: (ChannelAction) -> Unit) {
    var isChoosing by rememberSaveable { mutableStateOf(false) }
    GroupRow(title, summary = stringResource(selected.title), onClick = { isChoosing = true })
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

/** One of the choices in a dialog. */
@Composable
private fun ChoiceRow(title: String, isSelected: Boolean, summary: String?, onSelect: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(isSelected, role = Role.RadioButton, onClick = onSelect),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(isSelected, onClick = null)
    Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = ZulixTheme.colors.text)
        summary?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = ZulixTheme.colors.textMuted) }
    }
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
    val status = pushStatus(account, areNotificationsAllowed)
    val isBroken = status == PushStatus.BLOCKED || status == PushStatus.FAILED
    val color = if (isBroken) ZulixTheme.colors.error else ZulixTheme.colors.text
    Group {
        GroupRow(lead = { AppIcon(status.icon, size = 24.dp, tint = if (isBroken) color else ZulixTheme.colors.textMuted) }) {
            Column(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(12.dp)) {
                Text(
                    when (status) {
                        PushStatus.BLOCKED -> stringResource(R.string.settings_push_blocked)
                        PushStatus.FAILED -> stringResource(R.string.settings_push_error, account.push?.error.orEmpty())
                        PushStatus.PENDING -> stringResource(R.string.settings_push_pending)
                        PushStatus.OK -> stringResource(R.string.settings_push_ok)
                    },
                    color = color,
                )
                when (status) {
                    PushStatus.BLOCKED -> MainButton(stringResource(R.string.settings_open_android), onOpenAndroidSettings)
                    PushStatus.FAILED, PushStatus.PENDING -> MainButton(stringResource(R.string.retry), onRetry)
                    PushStatus.OK -> MainButton(stringResource(R.string.settings_send_test), onSendTest, isBusy = test.isRunning)
                }
                if (test.isDone) Text(stringResource(R.string.settings_test_sent), color = ZulixTheme.colors.textMuted)
                test.error?.let { RequestError(errorMessage(it)) }
            }
        }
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
        Group {
            // All of it takes the taps meant for the version, which is a small line on its own.
            GroupRow(
                onClick = onVersionClick,
                below = {
                    Column {
                        Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME))
                        if (featureLevel != null) Text(stringResource(R.string.settings_server, featureLevel))
                    }
                },
            ) { Text(stringResource(R.string.app_name), style = LargeTitle) }
        }
        GroupHeading(stringResource(R.string.settings_about_credits))
        Group {
            GroupRow(
                stringResource(R.string.licenses),
                icon = R.drawable.ic_symbol_info,
                summary = stringResource(R.string.licenses_summary),
                onClick = onOpenLicenses,
            )
        }
        GroupNote(stringResource(R.string.settings_licenses))
    }
}

// endregion
