package dev.ondt.zulix.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.ChannelNotification
import dev.ondt.zulix.core.model.UserSettings
import dev.ondt.zulix.core.model.isException
import dev.ondt.zulix.core.model.notifies
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.ChannelTitle
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.ChannelPicker
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.ListedChannel
import dev.ondt.zulix.ui.components.NAME
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.SteadyColumn
import dev.ondt.zulix.ui.components.TextWithNames
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.channelInText
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.rememberFullSheetState

/** The channels that notify in another way than the rest, in the web app's order. */
internal fun RealmState.exceptions(): List<Channel> =
    channels.values.filter { !it.isArchived && settings.isException(it) }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })

/** The web app's table of channels with notification settings of their own. */
@Composable
fun ChannelNotificationsScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit, viewModel: AccountSettingsViewModel = hiltViewModel()) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    ChannelNotificationsContent(realm, onBack, onNavigate, viewModel::setForChannel, viewModel::resetChannel)
}

@Composable
fun ChannelNotificationsContent(
    realm: RealmState?,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    onSet: (channelId: Int, ChannelNotification, Boolean) -> Unit,
    onReset: (channelId: Int) -> Unit,
) {
    var opened by rememberSaveable { mutableStateOf<Int?>(null) }
    var isAdding by rememberSaveable { mutableStateOf(false) }
    val list = rememberLazyListState()
    val exceptions = remember(realm?.channels, realm?.settings) { realm?.exceptions().orEmpty() }
    Scaffold(topBar = { PageTopBar(stringResource(R.string.notify_exceptions), onBack) }) { padding ->
        val bars = padding.behindGestureBar()
        SteadyColumn(
            Modifier.padding(bars).fillMaxSize(),
            list,
            PaddingValues(top = 4.dp, bottom = padding.bottomBehind(bars) + 4.dp),
        ) {
            if (realm == null) {
                item(key = "connecting") { GroupNote(stringResource(R.string.settings_connecting)) }
                return@SteadyColumn
            }
            // Above the channels, so that it stays in its place as they come and go.
            item(key = "add") {
                Group {
                    GroupRow(
                        stringResource(R.string.notify_exceptions_add),
                        icon = R.drawable.ic_symbol_add,
                        onClick = { isAdding = true },
                    )
                }
            }
            groupItems(exceptions, key = { it.id }, contentType = { "channel" }, modifier = { Modifier.animateItem() }) { channel, shapes ->
                ListedChannel(
                    channel,
                    shapes,
                    onClick = { opened = channel.id },
                    // In line with the row above them.
                    iconRoom = 24.dp,
                    below = { Text(realm.settings.waysOf(channel, realm.accountRules.hasPushes)) },
                )
            }
        }
    }
    if (realm == null) return
    if (isAdding) {
        val others = remember(realm.channels) {
            realm.channels.values.filter { !it.isArchived && !realm.settings.isException(it) }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        }
        var picked by remember { mutableStateOf<Int?>(null) }
        ChannelPicker(others, { picked = it.id }) {
            isAdding = false
            opened = picked
        }
    }
    opened?.let { ChannelNotificationsSheet(it, realm, onSet, onReset) { opened = null } }
}

@Composable
private fun UserSettings.waysOf(channel: Channel, hasPushes: Boolean): String {
    fun isOn(kind: ChannelNotification) = notifies(channel, kind) == true
    return waysText(
        isOn(ChannelNotification.PUSH) && hasPushes,
        isOn(ChannelNotification.EMAIL),
        isOn(ChannelNotification.DESKTOP),
        isOn(ChannelNotification.SOUND),
    )
}

@get:StringRes
private val ChannelNotification.title
    get() = when (this) {
        ChannelNotification.PUSH -> R.string.notify_push
        ChannelNotification.EMAIL -> R.string.notify_email
        ChannelNotification.DESKTOP -> R.string.notify_desktop
        ChannelNotification.SOUND -> R.string.notify_sound
        ChannelNotification.WILDCARDS -> R.string.notify_wildcards
    }

/** What one channel notifies of. On another sheet, it's a step of that. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChannelNotificationsSheet(
    channelId: Int,
    realm: RealmState,
    onSet: (Int, ChannelNotification, Boolean) -> Unit,
    onReset: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val channel = realm.channels[channelId]
    if (channel == null) {
        LaunchedEffect(Unit) { onDismiss() } // you left it meanwhile
        return
    }
    var asksReset by rememberSaveable { mutableStateOf(false) }
    val settings = realm.settings
    val hasPushes = realm.accountRules.hasPushes
    AppBottomSheet(onDismiss, rememberFullSheetState(), title = channel.name) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 4.dp)) {
            ChannelTitle(channel, canHold = true)
            GroupHeading(stringResource(R.string.channel_notifications))
            Group {
                for (kind in ChannelNotification.entries) {
                    val isOn = settings.notifies(channel, kind) ?: continue
                    val isFixed = kind == ChannelNotification.PUSH && !hasPushes
                    GroupSwitch(
                        stringResource(kind.title),
                        isOn,
                        { onSet(channelId, kind, it) },
                        summary = when {
                            isFixed -> stringResource(R.string.notify_no_pushes)
                            kind == ChannelNotification.WILDCARDS -> stringResource(R.string.notify_wildcards_summary)
                            else -> null
                        },
                        isEnabled = !isFixed,
                    )
                }
            }
            Group {
                GroupRow(
                    stringResource(R.string.notify_exception_reset),
                    onClick = { asksReset = true },
                    icon = R.drawable.ic_symbol_restart_alt,
                    isEnabled = settings.isException(channel),
                )
            }
        }
    }
    if (asksReset) {
        QuestionDialog(
            Question.RESET_CHANNEL_NOTIFICATIONS,
            stringResource(R.string.notify_exception_reset_title),
            stringResource(R.string.reset),
            onConfirm = {
                asksReset = false
                onReset(channelId)
            },
            onDismiss = { asksReset = false },
        ) {
            val text = if (channel.isMuted) R.string.notify_exception_reset_muted else R.string.notify_exception_reset_text
            TextWithNames(AnnotatedString(stringResource(text, NAME)), listOf(channelInText(channel)))
        }
    }
}
