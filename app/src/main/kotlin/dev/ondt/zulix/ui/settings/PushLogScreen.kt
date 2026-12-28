package dev.ondt.zulix.ui.settings

import android.content.res.Resources
import android.text.format.DateFormat
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.Trouble
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.data.debug.DebugLogs
import dev.ondt.zulix.data.debug.PushEntry
import dev.ondt.zulix.data.debug.PushEntry.What
import dev.ondt.zulix.push.NotificationReason
import dev.ondt.zulix.push.PushConditions
import dev.ondt.zulix.push.PushConditionsReader
import dev.ondt.zulix.push.PushRegistrar
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.errorMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject

@HiltViewModel
class PushLogViewModel @Inject constructor(
    private val logs: DebugLogs,
    private val reader: PushConditionsReader,
    private val registrar: PushRegistrar,
    unseenFailures: UnseenFailures,
    shown: ShownLogin,
) : ViewModel() {
    private val login = shown.get()

    /** Oldest first, or null until read. */
    val entries: StateFlow<List<PushEntry>?> =
        logs.pushes.entries.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun clear() {
        viewModelScope.launch { logs.pushes.clear() }
    }

    /** Null until read. */
    val conditions = MutableStateFlow<PushConditions?>(null)

    fun refresh() {
        viewModelScope.launch { conditions.value = reader.read(login.account.key) }
    }

    /** The test notification. */
    val test = unseenFailures.request(viewModelScope, login.session, R.string.unseen_test_notification)

    fun sendTest() {
        test.reset()
        test.start { registrar.sendTest(login.account.key) }
    }
}

/** From Debug: what decides whether notifications come, a test, and what became of the last pushes. */
@Composable
fun PushLogScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit, viewModel: PushLogViewModel = hiltViewModel()) {
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val conditions by viewModel.conditions.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.refresh() // may have changed in Android's settings
        onPauseOrDispose {}
    }
    PushLogContent(conditions, entries, viewModel.test, onBack, viewModel::clear, viewModel::sendTest) { onNavigate(Screen.Settings) }
}

/** A line about the state things are in. */
private class Fact(
    val name: String,
    val value: String,
    val note: String? = null,
    /** The part of the [note] that opens Settings. */
    val link: String? = null,
)

@Composable
fun PushLogContent(
    conditions: PushConditions?,
    entries: List<PushEntry>?,
    test: ServerRequest,
    onBack: () -> Unit,
    onClear: () -> Unit,
    onSendTest: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val resources = LocalResources.current
    val use24Hour = DateFormat.is24HourFormat(LocalContext.current)
    val copy = if (conditions == null || entries == null) {
        null
    } else {
        { resources: Resources ->
            val facts = resources.facts(conditions, entries, ::exactTime).flatten()
                .joinToString("\n") { fact ->
                    if (fact.value.isEmpty()) {
                        "${fact.name}: ${fact.note}"
                    } else {
                        "${fact.name}: ${fact.value}" +
                            fact.note?.let { " ($it)" }.orEmpty()
                    }
                }
            facts + "\n\n" + logText(entries, { it.at }, resources::title) { resources.details(it, ::exactTime) }
        }
    }
    LogPage(stringResource(R.string.push_log), onBack, copy, onClear.takeUnless { entries.isNullOrEmpty() }) {
        // Together, so that nothing moves when the other comes.
        if (conditions == null || entries == null) return@LogPage
        val facts = resources.facts(conditions, entries) { Times.dateAndTime(Instant.ofEpochMilli(it), use24Hour) }
        item { TestRow(test, canSend = conditions.isRegistered && conditions.areAllowed, onSendTest) }
        for (group in facts) {
            item {
                Group { for (fact in group) SizeRow(fact.name, fact.value, fact.note, link = fact.link, onOpenLink = onOpenSettings) }
            }
        }
        item { GroupNote(stringResource(R.string.push_log_note)) }
        if (entries.isEmpty()) item { GroupNote(stringResource(R.string.log_empty)) }
        logRows(entries, { it.at }) { entry, shapes ->
            LogRow(
                entry.at,
                resources.title(entry),
                resources.details(entry) { Times.timeWithSeconds(Instant.ofEpochMilli(it), use24Hour) },
                shapes,
            )
        }
    }
}

@Composable
private fun TestRow(test: ServerRequest, canSend: Boolean, onSend: () -> Unit) = Group {
    val error = test.error
    GroupRow(
        onClick = onSend,
        isEnabled = canSend && !test.isRunning,
        lead = { AppIcon(R.drawable.ic_symbol_notifications) },
        below = when {
            error != null -> ({ RequestError(errorMessage(error)) })
            test.isDone -> ({ Text(stringResource(R.string.settings_test_sent)) })
            else -> null
        },
    ) { Text(stringResource(R.string.settings_send_test)) }
}

private fun Resources.facts(now: PushConditions, entries: List<PushEntry>, time: (Long) -> String): List<List<Fact>> {
    fun yes(isSo: Boolean) = getString(if (isSo) R.string.yes else R.string.no)
    val lastPush = entries.lastOrNull { it.googleAt != null }
    return listOf(
        listOf(
            Fact(
                getString(R.string.push_registered),
                yes(now.isRegistered),
                when {
                    now.hasFailed -> getString(R.string.push_registered_failed, getString(R.string.settings))
                    now.confirmedAt != null -> getString(R.string.push_confirmed, time(now.confirmedAt))
                    else -> null
                },
                link = if (now.hasFailed) getString(R.string.settings) else null,
            ),
            Fact(getString(R.string.push_token), yes(now.hasToken), getString(R.string.push_token_note)),
            Fact(
                getString(R.string.push_play_services),
                getString(
                    when (now.playServices) {
                        PushConditions.PlayServices.WORKING -> R.string.push_play_services_working
                        PushConditions.PlayServices.MISSING -> R.string.push_play_services_missing
                        PushConditions.PlayServices.NOT_WORKING -> R.string.push_play_services_not_working
                    },
                ),
            ),
            if (lastPush == null) {
                Fact(getString(R.string.push_last), getString(R.string.push_last_none))
            } else {
                Fact(getString(R.string.push_last), "", time(lastPush.at)) // too long to go next to the name in large text
            },
        ),
        listOf(Fact(getString(R.string.push_allowed), yes(now.areAllowed))) + NotificationReason.entries.map { reason ->
            Fact(getString(reason.title), getString(importance(now.importances[reason])))
        } + Fact(getString(R.string.push_do_not_disturb), getString(if (now.isDoNotDisturb) R.string.on else R.string.off)),
        listOf(
            Fact(
                getString(R.string.push_battery),
                getString(
                    when {
                        now.isBackgroundRestricted -> R.string.push_battery_restricted
                        now.isBatteryUnrestricted -> R.string.push_battery_unrestricted
                        else -> R.string.push_battery_optimized
                    },
                ),
                getString(if (now.isBackgroundRestricted) R.string.push_battery_restricted_note else R.string.push_battery_note),
            ),
            Fact(getString(R.string.push_battery_saver), getString(if (now.isBatterySaver) R.string.on else R.string.off)),
            Fact(getString(R.string.push_data_saver), getString(if (now.isDataSaver) R.string.on else R.string.off)),
        ),
    )
}

private val NotificationReason.title
    get() = when (this) {
        NotificationReason.DIRECT_MESSAGE -> R.string.notification_channel_direct
        NotificationReason.MENTION -> R.string.notification_channel_mentions
        NotificationReason.WILDCARD_MENTION -> R.string.notification_channel_wildcard
        NotificationReason.CHANNEL -> R.string.notification_channel_channels
    }

private fun importance(importance: Int?) = when {
    importance == null || importance == NotificationManagerCompat.IMPORTANCE_NONE -> R.string.off
    importance >= NotificationManagerCompat.IMPORTANCE_HIGH -> R.string.push_channel_pops_up
    importance >= NotificationManagerCompat.IMPORTANCE_DEFAULT -> R.string.push_channel_sound
    else -> R.string.push_channel_silent
}

private fun Resources.title(entry: PushEntry): String = when (entry.what) {
    What.SHOWN -> getString(R.string.push_shown)
    What.SHOWN_QUIETLY -> getString(R.string.push_shown_quietly)
    What.HIDDEN_CONVERSATION_OPEN -> getString(R.string.push_hidden_open)
    What.BLOCKED_BY_ANDROID -> getString(R.string.push_hidden_blocked)
    What.CHANNEL_OFF -> getString(R.string.push_hidden_channel_off)
    What.DUPLICATE -> getString(R.string.push_duplicate)
    What.REMOVED -> (entry.count ?: 0).let { getQuantityString(R.plurals.push_removed, it, it) }
    What.NOTHING_TO_REMOVE -> getString(R.string.push_nothing_to_remove)
    What.OTHER_LOGIN -> getString(R.string.push_other_login)
    What.NOT_REGISTERED -> getString(R.string.push_not_registered)
    What.OLD_FORMAT -> getString(R.string.push_old_format)
    What.UNREADABLE -> getString(R.string.push_unreadable)
    What.FAILED -> getString(R.string.push_failed)
    What.UNKNOWN_KIND -> getString(R.string.push_unknown_kind)
    What.DROPPED_BY_GOOGLE -> getString(R.string.push_dropped)
    What.NEW_TOKEN -> getString(R.string.push_new_token)
    What.REGISTERED -> getString(R.string.push_registration_done)
    What.NO_TOKEN -> getString(R.string.push_registration_no_token)
    What.SERVICE_REFUSED -> getString(R.string.push_registration_refused)
    What.REGISTRATION_FAILED -> getString(R.string.push_registration_failed, trouble(entry.trouble ?: Trouble.OTHER))
    What.NOT_RECORDED -> getString(R.string.log_not_recorded)
}

private fun Resources.details(entry: PushEntry, time: (Long) -> String): List<String> = listOfNotNull(
    when (entry.kind) {
        // Its ID says so too.
        PushEntry.Kind.MESSAGE -> if (entry.messageId == null) getString(R.string.push_kind_message) else null

        PushEntry.Kind.REMOVE -> getString(R.string.push_kind_remove)

        PushEntry.Kind.TEST -> getString(R.string.push_kind_test)

        PushEntry.Kind.UNKNOWN, null -> null
    },
    // Without grouping: IDs, not amounts.
    entry.messageId?.let { getString(R.string.push_message_id, it.toString()) },
    entry.channelId?.let { getString(R.string.push_channel_id, it.toString()) },
    entry.messageAt?.let { getString(R.string.push_message_at, time(it)) },
    entry.googleAt?.let { getString(R.string.push_google_at, time(it)) },
    (entry.messageAt ?: entry.googleAt)?.let { getString(R.string.push_on_the_way, duration(entry.at - it)) },
    getString(R.string.push_lowered).takeIf { entry.wasLowered },
)
