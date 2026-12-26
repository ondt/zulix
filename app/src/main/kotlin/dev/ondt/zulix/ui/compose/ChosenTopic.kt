package dev.ondt.zulix.ui.compose

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.TopicProblem
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.session.canPostIn
import dev.ondt.zulix.core.session.topicProblem
import dev.ondt.zulix.core.session.topicToSend
import dev.ondt.zulix.ui.channel.RestOfTopics
import dev.ondt.zulix.ui.channel.knownTopics
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.TopicCheckOutput
import dev.ondt.zulix.ui.components.rememberTopicLimit
import dev.ondt.zulix.ui.home.annotatedStringResource
import dev.ondt.zulix.ui.newconversation.Choice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** A channel's topics, the newest first, how it goes with the [rest] of them, and whether they're surely all it has. */
internal class TopicChoices(val channelId: Int, val names: List<Choice<String>>, val rest: RestOfTopics?, val isComplete: Boolean)

/** A channel and a topic in it for a message to go to, while they're being chosen. */
@Stable
internal class ChosenTopic(private val session: ZulipSession, scope: CoroutineScope, channelId: Int?, topic: String) {
    /** Null until one is chosen. */
    var channelId by mutableStateOf(channelId)

    /** What's in the topic's field. */
    val topic = TextFieldState(topic)

    /** Those of the channel. Null until they're known, or for a moment those of the channel before. */
    var topics by mutableStateOf<TopicChoices?>(null)
        private set

    init {
        scope.launch { snapshotFlow { this@ChosenTopic.channelId }.collectLatest { if (it != null) followTopics(it) } }
    }

    private suspend fun followTopics(channelId: Int) {
        val emptyName = session.state.filterNotNull().map { it.emptyTopicName }.distinctUntilChanged()
        combine(session.knownTopics(channelId), emptyName) { known, empty ->
            val names = known.shown.topics.map { Choice(it.name, it.name.ifEmpty { empty }.folded()) }
            TopicChoices(channelId, names, known.rest, isComplete = known.isCurrent)
        }.flowOn(Dispatchers.Default).collect { topics = it }
    }

    /** What's wrong with the topic, or null if nothing is or it isn't known yet. */
    fun problem(realm: RealmState): TopicProblem? {
        val channel = channelId?.let(realm::channel)?.takeIf { !it.isGeneralChatOnly } ?: return null
        val known = topics?.takeIf { it.channelId == channel.id }
        return realm.topicProblem(
            channel,
            topicToSend(topic.text.toString()),
            known?.names.orEmpty().map { it.value },
            known?.isComplete == true,
        )
    }

    /** What's chosen, or null as long as a message can't go there. */
    fun target(realm: RealmState): Conversation.Topic? {
        val channel = channelId?.let(realm::channel)?.takeIf(realm::canPostIn) ?: return null
        if (problem(realm) != null) return null
        val typed = if (channel.isGeneralChatOnly) "" else topicToSend(topic.text.toString())
        // Topics that differ only in case are one, under the name it has.
        val known = topics?.takeIf { it.channelId == channel.id }?.names.orEmpty()
        return Conversation.Topic(channel.id, known.find { it.value.equals(typed, ignoreCase = true) }?.value ?: typed)
    }
}

internal val TopicProblem.text: Int
    get() = when (this) {
        TopicProblem.REQUIRED -> R.string.topic_required
        TopicProblem.MAY_NOT_START -> R.string.topic_may_not_start
    }

/** Whether its topics are there to choose from. */
internal fun Channel.isListed(realm: RealmState) = !isGeneralChatOnly && realm.canPostIn(this)

/** The field for the [chosen] topic, below the one for its [channel]. */
@Composable
internal fun ChosenTopicField(
    chosen: ChosenTopic,
    channel: Channel?,
    realm: RealmState,
    modifier: Modifier,
    imeAction: ImeAction,
    onEnter: () -> Unit,
    isError: Boolean,
    shape: Shape,
    note: @Composable (() -> Unit)? = null,
) {
    val isEnabled = channel?.isListed(realm) == true
    val isRequired = chosen.problem(realm) == TopicProblem.REQUIRED
    FormField(
        chosen.topic,
        stringResource(R.string.new_conversation_topic),
        modifier.fillMaxWidth(),
        enabled = isEnabled,
        keepsLabelSmall = channel != null,
        placeholder = {
            if (channel?.isGeneralChatOnly == true) {
                Text(realm.emptyTopicName, fontStyle = FontStyle.Italic)
            } else if (isEnabled && !isRequired) {
                val name = AnnotatedString(realm.emptyTopicName, SpanStyle(fontStyle = FontStyle.Italic))
                Text(annotatedStringResource(R.string.send_to_skip, name))
            }
        },
        trailingIcon = if (isEnabled && chosen.topic.text.isNotEmpty()) {
            { AppIconButton(R.drawable.ic_symbol_close, stringResource(R.string.move_topic_clear), chosen.topic::clearText) }
        } else {
            null
        },
        supportingText = note,
        isError = isError,
        inputTransformation = rememberTopicLimit(realm),
        outputTransformation = TopicCheckOutput,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = imeAction),
        onKeyboardAction = { onEnter() },
        shape = shape,
    )
}
