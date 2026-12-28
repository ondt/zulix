package dev.ondt.zulix.ui.home

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.components.NAME
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.channelInText
import dev.ondt.zulix.ui.components.topicInText
import javax.inject.Inject

/**
 * What a tap on an unread count does, in every list: marks what it counts as read. It asks first, as the count is easy to hit
 * by accident.
 */
@Composable
internal fun countReader(reader: CountReader = hiltViewModel()): CountReader {
    CountQuestion(reader)
    return reader
}

/** By itself, so that the list doesn't compose again when it comes and goes. */
@Composable
private fun CountQuestion(reader: CountReader) {
    val counted = reader.counted ?: return
    val first = counted.conversations.first()
    val place = counted.channel?.let { channelInText(it) } ?: (first as? Conversation.Topic)?.let { topicInText(it, counted.realm) }
    val name = if (place == null) conversationNameText(first, counted.realm).text else NAME
    QuestionDialog(
        if (counted.channel == null) Question.MARK_CONVERSATION_READ else Question.MARK_CHANNEL_READ,
        stringResource(R.string.count_read_title, name),
        stringResource(R.string.recent_mark_read),
        onConfirm = reader::confirm,
        onDismiss = reader::dismiss,
        titleNames = listOfNotNull(place),
    ) { Text(pluralStringResource(R.plurals.mark_read_count, counted.messages.size, counted.messages.size)) }
}

@HiltViewModel
internal class CountReader @Inject constructor(shown: ShownLogin) : ViewModel() {
    private val session = shown.get().session

    /** What was tapped, a whole [channel] or a single conversation. The [messages] are those counted then: what comes while it asks stays unread. */
    class Counted(val channel: Channel?, val conversations: List<Conversation>, val realm: RealmState) {
        val messages = conversations.flatMap(realm.unreads::ids)
    }

    /** What the open question is about. */
    var counted by mutableStateOf<Counted?>(null)
        private set

    fun read(conversation: Conversation) = ask(null, listOf(conversation))

    /** For the count of a [channel], which counts these [topics]. */
    fun read(channel: Channel, topics: List<Conversation>) = ask(channel, topics)

    private fun ask(channel: Channel?, conversations: List<Conversation>) {
        val realm = session.state.value ?: return
        counted = Counted(channel, conversations, realm).takeIf { it.messages.isNotEmpty() }
    }

    /** Without a question of its own. */
    fun readNow(conversations: Collection<Conversation>) {
        val unreads = session.state.value?.unreads ?: return
        session.markRead(conversations.flatMap(unreads::ids))
    }

    fun confirm() {
        counted?.let { session.markRead(it.messages) }
        dismiss()
    }

    fun dismiss() {
        counted = null
    }
}
