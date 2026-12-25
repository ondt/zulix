package dev.ondt.zulix.ui.widget

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.widget.Choice
import dev.ondt.zulix.core.widget.ChoiceForm
import dev.ondt.zulix.core.widget.LocalSubmessage
import dev.ondt.zulix.core.widget.Poll
import dev.ondt.zulix.core.widget.TodoList
import dev.ondt.zulix.core.widget.Widget
import dev.ondt.zulix.core.widget.Widgets
import dev.ondt.zulix.core.widget.plainText
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.MessageContentView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject

/**
 * What polls and to-do lists in a feed need from it: who's who, your submessages on their way,
 * and where to send new ones. Without that, or without a host, widgets show but can't be changed.
 */
@Stable
class WidgetHost(
    val realm: StateFlow<RealmState?>,
    val local: StateFlow<Map<Long, List<LocalSubmessage>>>,
    /** Sends a widget event of yours for a message; the session shows it at once. If it can't be sent, onFailed runs. */
    val send: ((messageId: Long, event: JsonObject, onFailed: () -> Unit) -> Unit)? = null,
    /** Sends a message, as a bot's buttons do; it shows in the feed while on its way, like one you typed. */
    val reply: ((to: Conversation, content: String) -> Unit)? = null,
) {
    /** For showing widgets where they can't be changed. */
    fun readOnly() = WidgetHost(realm, local)
}

val LocalWidgetHost = staticCompositionLocalOf<WidgetHost?> { null }

/**
 * What a long press inside a widget does: the same as anywhere else on the message, so the
 * parts that take taps (options, tasks, buttons, fields) don't keep the message's menu away.
 */
internal val LocalWidgetLongPress = compositionLocalOf<(() -> Unit)?> { null }

/** Sends an event for one widget. If it can't be sent, onFailed runs, also when the widget isn't on the screen anymore. */
internal fun interface SendWidgetEvent {
    operator fun invoke(event: JsonObject, onFailed: () -> Unit)
}

private val noLocal = MutableStateFlow<Map<Long, List<LocalSubmessage>>>(emptyMap())
private val noRealm = MutableStateFlow<RealmState?>(null)

/**
 * A message's content: its poll or to-do list in place of the text, as the web app does
 * (widgetize.ts), or the text when it has none.
 */
@Composable
fun MessageBody(message: Message, onLongPress: () -> Unit) {
    if (message.submessages.isEmpty()) return MessageContentView(message.content)
    val host = LocalWidgetHost.current
    val self = LocalContentEnvironment.current.selfUserId
    val local by (host?.local ?: noLocal).collectAsStateWithLifecycle()
    val mine = local[message.id].orEmpty()
    val widget = remember(message.senderId, message.submessages, mine, self) {
        Widgets.of(message.senderId, message.submessages, self, mine)
    }
    val send: SendWidgetEvent? = host?.send?.let { send -> SendWidgetEvent { event, onFailed -> send(message.id, event, onFailed) } }
    val haptics = LocalHapticFeedback.current
    val longPress = remember(onLongPress, haptics) {
        {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onLongPress()
        }
    }
    CompositionLocalProvider(LocalWidgetLongPress provides longPress) {
        when (widget) {
            null -> MessageContentView(message.content)

            is Poll -> {
                val realm by (host?.realm ?: noRealm).collectAsStateWithLifecycle()
                PollView(widget, voterNames(realm), send)
            }

            is TodoList -> TodoView(widget, send)

            is ChoiceForm -> {
                val realm by (host?.realm ?: noRealm).collectAsStateWithLifecycle()
                ChoiceView(
                    widget,
                    host?.reply?.let { reply ->
                        { choice: Choice ->
                            val nameIsShared = (realm?.users?.values?.count { it.name == message.senderName } ?: 0) > 1
                            val isChannel = message.conversation is Conversation.Topic
                            reply(
                                message.conversation,
                                choice.replyContent(isChannel, message.senderName, message.senderId, nameIsShared),
                            )
                        }
                    },
                )
            }
        }
    }
}

/**
 * Voters' names as the web app gives them (people.get_full_names_for_poll_option,
 * get_display_full_name): full names, "Muted user" for someone you muted, and "(guest)" after
 * a guest's where the organization marks guests (realm_enable_guest_user_indicator).
 */
@Composable
internal fun voterNames(realm: RealmState?): (List<Int>) -> String {
    val resources = LocalResources.current
    val labels = VoterLabels(
        muted = stringResource(R.string.widget_muted_user),
        mutedGuest = stringResource(R.string.widget_muted_guest),
        unknown = stringResource(R.string.widget_unknown_user),
        guest = { resources.getString(R.string.mention_guest, it) },
    )
    return remember(realm, resources) { { ids -> ids.joinToString(", ") { voterName(it, realm, labels) } } }
}

/** The words [voterName] uses, translated. */
internal class VoterLabels(val muted: String, val mutedGuest: String, val unknown: String, val guest: (String) -> String)

/** One voter's name, as the web app's get_display_full_name gives it. */
internal fun voterName(id: Int, realm: RealmState?, labels: VoterLabels): String {
    val user = realm?.users?.get(id)
    val isGuest = realm?.guestIndicator == true && user?.isGuest == true
    return when {
        realm == null -> labels.unknown
        id in realm.mutedUserIds -> if (isGuest) labels.mutedGuest else labels.muted
        user == null -> labels.unknown
        isGuest -> labels.guest(user.name)
        else -> user.name
    }
}

/**
 * What "Copy text" copies: for a poll or to-do list, what it shows (see [plainText]), and
 * otherwise the message's text.
 */
@Composable
fun copyText(message: Message, realm: RealmState): String {
    val names = voterNames(realm)
    val defaultTitle = stringResource(R.string.todo_task_list)
    return remember(message, names, defaultTitle) {
        val widget: Widget? = Widgets.of(message.senderId, message.submessages, realm.selfUserId)
        widget?.plainText(names, defaultTitle) ?: message.content.plainText
    }
}
