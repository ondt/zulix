package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.model.Conversation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** How long the server gives clients to say that someone is typing, and to believe it. */
@Serializable
data class TypingTimes(
    /** While you go on, it's told again after this long. */
    val repeatAfter: Duration = 30.seconds,
    /** Without a key for this long, you've stopped. */
    val stopAfter: Duration = 12.seconds,
    /** Without hearing of it again for this long, someone else has stopped. */
    val expireAfter: Duration = 45.seconds,
)

/** What you type in. */
sealed interface TypedIn {
    val conversation: Conversation

    data class NewMessage(override val conversation: Conversation) : TypedIn
    data class Edit(val messageId: Long, override val conversation: Conversation) : TypedIn
}

/**
 * Decides when others are told that you type in one text box, by the web app's rules (typing_status.ts update): at the
 * first key, again every [TypingTimes.repeatAfter] while you go on, and that you stopped after [TypingTimes.stopAfter]
 * without a key, at [stop], or when you go on in something else.
 *
 * A key in between only notes the time.
 */
class TypingReporter internal constructor(
    private val scope: CoroutineScope,
    private val timeSource: TimeSource,
    private val times: () -> TypingTimes,
    /** Tells others that you started or stopped. Returns false if they aren't to know, or can't be told now. */
    private val tell: (TypedIn, isStart: Boolean) -> Boolean,
) {
    /** What others were told that you type in. */
    private class Told(val typedIn: TypedIn, val at: TimeMark, var typedAt: TimeMark, val untilStop: Job)

    private var told: Told? = null

    /** You changed the text of [typedIn], and it isn't empty. */
    @Synchronized
    fun typed(typedIn: TypedIn) {
        val now = timeSource.markNow()
        val before = told
        if (before != null && before.typedIn == typedIn) {
            before.typedAt = now
            if (before.at.elapsedNow() <= times().repeatAfter) return
            before.untilStop.cancel()
            told = null
        } else {
            stop()
        }
        if (tell(typedIn, true)) told = Told(typedIn, now, now, scope.launch { stopOnceIdle() })
    }

    @Synchronized
    fun stop() = stopUnless { false }

    /** Unless what you typed in last [isStillOpen]. */
    @Synchronized
    fun stopUnless(isStillOpen: (TypedIn) -> Boolean) {
        val last = told ?: return
        if (isStillOpen(last.typedIn)) return
        told = null
        last.untilStop.cancel()
        tell(last.typedIn, false)
    }

    private suspend fun stopOnceIdle() {
        while (true) delay(untilIdle() ?: return)
    }

    /** How long until you've stopped if no key comes, or null once you have. */
    @Synchronized
    private fun untilIdle(): Duration? {
        val last = told ?: return null
        val left = times().stopAfter - last.typedAt.elapsedNow()
        if (left.isPositive()) return left
        stop()
        return null
    }
}

/** Sends what the [TypingReporter]s of a session decide, in that order. What fails isn't sent again. */
internal class TypingSender(private val session: ZulipSession) {
    private val turn = Mutex()
    private val underWay = MutableStateFlow(0)

    val isSending: Flow<Boolean> = underWay.map { it > 0 }

    fun reporter() = TypingReporter(
        session.scope,
        session.api.timeSource,
        { session.state.value?.typingTimes ?: TypingTimes() },
        ::send,
    )

    private fun send(typedIn: TypedIn, isStart: Boolean): Boolean {
        val realm = session.state.value ?: return false
        if (!realm.tellsOthers(typedIn) || !session.isReachable) return false
        underWay.update { it + 1 }
        session.scope.launch(session.confined) {
            // One that overtakes the one before would leave others with the wrong one.
            turn.withLock {
                try {
                    withTimeoutOrNull(PATIENCE) {
                        when (typedIn) {
                            is TypedIn.NewMessage -> session.api.reportTyping(typedIn.conversation, realm.selfUserId, isStart)
                            is TypedIn.Edit -> session.api.reportTypingInEdit(typedIn.messageId, isStart)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // The server has others forget it after a while.
                }
            }
        }.invokeOnCompletion { underWay.update { it - 1 } }
        return true
    }

    private companion object {
        /** An answer that takes longer comes too late to matter. */
        val PATIENCE = 10.seconds
    }
}

/** Whether others are to know that you type there, by your settings and where you may write (typing.ts). */
private fun RealmState.tellsOthers(typedIn: TypedIn): Boolean = when (val to = typedIn.conversation) {
    // Nobody else reads your notes to yourself.
    is Conversation.Direct -> settings.sendsTypingInDirect && to.otherUserIds.isNotEmpty()

    is Conversation.Topic -> settings.sendsTypingInChannels && (typedIn is TypedIn.Edit || mayPostTo(to))
}

private fun RealmState.mayPostTo(topic: Conversation.Topic): Boolean {
    val channel = channel(topic.channelId) ?: return false
    return canPostIn(channel) && topicProblem(channel, topic.topic, emptyList(), isComplete = false) == null
}
