package dev.ondt.zulix.ui.widget

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.stringResource
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.session.RealmState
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
 * and where to send new ones. Without one, widgets show but can't be changed.
 */
@Stable
class WidgetHost(
    val realm: StateFlow<RealmState?>,
    val local: StateFlow<Map<Long, List<LocalSubmessage>>>,
    /** Sends a widget event of yours for a message; the session shows it at once and handles failure. */
    val send: (messageId: Long, event: JsonObject) -> Unit,
)

val LocalWidgetHost = staticCompositionLocalOf<WidgetHost?> { null }

private val noLocal = MutableStateFlow<Map<Long, List<LocalSubmessage>>>(emptyMap())
private val noRealm = MutableStateFlow<RealmState?>(null)

/**
 * A message's content: its poll or to-do list in place of the text, as the web app does
 * (widgetize.ts), or the text when it has none.
 */
@Composable
fun MessageBody(message: Message) {
    if (message.submessages.isEmpty()) return MessageContentView(message.content)
    val host = LocalWidgetHost.current
    val self = LocalContentEnvironment.current.selfUserId
    val local by (host?.local ?: noLocal).collectAsState()
    val mine = local[message.id].orEmpty()
    val widget = remember(message.senderId, message.submessages, mine, self) {
        Widgets.of(message.senderId, message.submessages, self, mine)
    }
    val send: ((JsonObject) -> Unit)? = host?.let { { event -> it.send(message.id, event) } }
    when (widget) {
        null -> MessageContentView(message.content)
        is Poll -> {
            val realm by (host?.realm ?: noRealm).collectAsState()
            PollView(widget, voterNames(realm), send)
        }
        is TodoList -> TodoView(widget, send)
    }
}

/**
 * Voters' names as the web app gives them (people.get_full_names_for_poll_option): full names,
 * "Muted user" for someone you muted.
 */
@Composable
internal fun voterNames(realm: RealmState?): (List<Int>) -> String {
    val muted = stringResource(R.string.widget_muted_user)
    val unknown = stringResource(R.string.widget_unknown_user)
    return remember(realm, muted, unknown) {
        { ids ->
            ids.joinToString(", ") { id ->
                when {
                    realm == null -> unknown
                    id in realm.mutedUserIds -> muted
                    else -> realm.users[id]?.name ?: unknown
                }
            }
        }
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
