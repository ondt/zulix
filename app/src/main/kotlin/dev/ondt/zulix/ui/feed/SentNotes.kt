package dev.ondt.zulix.ui.feed

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.SentMessage
import dev.ondt.zulix.ui.components.TopicSnackbar
import dev.ondt.zulix.ui.components.withTopicCheck
import dev.ondt.zulix.ui.compose.BoxNotice
import dev.ondt.zulix.ui.compose.composeTarget
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** What to tell about a message that was sent, in the feed that's in front by then. */
sealed interface SentNote {
    /** Sending opened the [conversation]. */
    data class Opened(val conversation: Conversation) : SentNote

    /** You won't hear of answers in [topic]. */
    data class Muted(val topic: Conversation.Topic) : SentNote

    /** Writing in [topic] followed or unmuted it, as your settings say. */
    data class NewVisibility(val topic: Conversation.Topic, val visibility: TopicVisibility) : SentNote
}

/** Every [SentNote] not told yet. The screen it was sent from may be gone. */
@Singleton
class SentNotes @Inject constructor() {
    private class Entry(val note: SentNote) {
        private val since = TimeSource.Monotonic.markNow()
        val isOld get() = since.elapsedNow() > KEPT
    }

    private val entries = MutableStateFlow<List<Entry>>(emptyList())
    private val _count = MutableStateFlow(0)

    /** Changes with every new one. */
    val count: StateFlow<Int> = _count.asStateFlow()

    fun add(note: SentNote) {
        entries.update { all -> all.filterNot { it.isOld } + Entry(note) }
        _count.update { it + 1 }
    }

    /** Hands out those that [isHere] is true for, once. */
    fun take(isHere: (SentNote) -> Boolean): List<SentNote> =
        entries.getAndUpdate { all -> all.filterNot { it.isOld || isHere(it.note) } }.filter { !it.isOld && isHere(it.note) }.map {
            it.note
        }
}

/** Later than this, it's no longer clear what they're about. */
private val KEPT = 20.seconds

/** The server's names for explanations that show until they're read. */
internal const val STEP_OPENED = "jump_to_conversation_banner"
internal const val STEP_VISIBILITY = "visibility_policy_banner"

/** What there is to tell about [sent], if anything (compose.ts send_message_success). */
internal fun RealmState.noteOf(sent: SentMessage): SentNote? {
    val topic = sent.conversation as? Conversation.Topic ?: return null
    val new = sent.newVisibility
    if (new == TopicVisibility.FOLLOWED || new == TopicVisibility.UNMUTED) {
        return if (STEP_VISIBILITY in onboardingSteps) SentNote.NewVisibility(topic, new) else null
    }
    val isMuted = when (visibility(topic)) {
        TopicVisibility.MUTED -> true
        TopicVisibility.UNMUTED, TopicVisibility.FOLLOWED -> false
        TopicVisibility.INHERIT -> channel(topic.channelId)?.isMuted == true
    }
    return if (isMuted) SentNote.Muted(topic) else null
}

/** Tells the [SentNote]s in a feed while it's in front. */
@Composable
internal fun TellSent(viewModel: FeedViewModel, snackbar: SnackbarHostState, onBack: (() -> Unit)?) {
    val lifecycle = LocalLifecycleOwner.current
    val resources = LocalResources.current
    val open by rememberUpdatedState(LocalContentEnvironment.current.onOpenLink)
    val back by rememberUpdatedState(onBack)
    val notes = viewModel.sentNotes
    LaunchedEffect(viewModel, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            notes.count.collect {
                val realm = viewModel.uiState.value?.realm ?: return@collect
                val writing = viewModel.writing
                // The way to the conversation may still be ahead.
                val news = notes.take { it !is SentNote.Opened || it.conversation == viewModel.conversation }
                for (note in news) {
                    when (note) {
                        is SentNote.Opened -> launch {
                            writing.markRead(STEP_OPENED)
                            val result = snackbar.showSnackbar(
                                resources.getString(R.string.sent_opened),
                                back?.let { resources.getString(R.string.sent_back) },
                                duration = SnackbarDuration.Long,
                            )
                            if (result == SnackbarResult.ActionPerformed) back?.invoke()
                        }

                        is SentNote.Muted -> if (writing.to == note.topic) {
                            writing.text.notice = BoxNotice.SentToMuted(note.topic)
                        } else {
                            launch {
                                val result = snackbar.showSnackbar(
                                    resources.getString(R.string.sent_to_muted),
                                    resources.getString(R.string.topic_unmute),
                                    duration = SnackbarDuration.Long,
                                )
                                if (result == SnackbarResult.ActionPerformed) viewModel.unmute(note.topic)
                            }
                        }

                        is SentNote.NewVisibility -> launch {
                            val text = if (note.visibility == TopicVisibility.FOLLOWED) R.string.sent_followed else R.string.sent_unmuted
                            val result = snackbar.showSnackbar(
                                TopicSnackbar(
                                    resources.getString(text, composeTarget(note.topic, realm)).withTopicCheck(note.topic.topic),
                                    resources.getString(R.string.settings),
                                    SnackbarDuration.Long,
                                ),
                            )
                            if (result == SnackbarResult.ActionPerformed) {
                                writing.markRead(STEP_VISIBILITY)
                                // The settings for it are only in the web app.
                                open("/#settings/notifications")
                            }
                        }
                    }
                }
            }
        }
    }
}
