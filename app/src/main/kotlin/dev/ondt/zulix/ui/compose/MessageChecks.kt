package dev.ondt.zulix.ui.compose

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.compose.characterCount
import dev.ondt.zulix.core.compose.mentionOfEveryone
import dev.ondt.zulix.core.compose.mentions
import dev.ondt.zulix.core.compose.mentionsTopic
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.allMembers
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.TopicProblem
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.session.canMentionMany
import dev.ondt.zulix.core.session.canSubscribeOthers
import dev.ondt.zulix.core.session.topicProblem
import dev.ondt.zulix.ui.components.CHANNEL_SYMBOL
import dev.ondt.zulix.ui.components.NamedChannel
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.TextWithChannels
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.namedTopic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Instant

/** Someone a message in [channelId] is meant for won't see it, or what it links to. */
internal sealed interface ReaderWarning {
    val channelId: Int

    /** Whether [text] still has what it's about. */
    fun isIn(text: String): Boolean

    data class NotSubscribed(val user: User, override val channelId: Int) : ReaderWarning {
        override fun isIn(text: String) = mentions(text, user)
    }

    data class NobodySubscribed(val group: String, override val channelId: Int) : ReaderWarning {
        override fun isIn(text: String) = "@*$group*" in text
    }

    data class LinksPrivate(val linkedId: Int, val name: String, override val channelId: Int) : ReaderWarning {
        override fun isIn(text: String) = "#**$name**" in text || "#**$name>" in text
    }
}

/** The guests of a direct conversation, as the key of the notice about them: they're told once. */
internal data class GuestsSeen(val ids: Set<Int>)

/** What a message is about to do. */
enum class Purpose { SEND, SCHEDULE, SAVE }

/**
 * Whether to really notify the [count] people of the channel or the topic of [to] with a [mention] such as "@all". [at] is when
 * to send it, if that was chosen already.
 */
internal class EveryoneQuestion(
    val purpose: Purpose,
    val question: Question,
    val mention: String,
    val count: Int,
    val to: Conversation.Topic,
    val at: Instant? = null,
)

/** What keeps a message from being sent, in the web app's order (compose_validate.ts validate_stream_message). */
enum class Obstacle { NOT_SUBSCRIBED, TOPIC_REQUIRED, MAY_NOT_START_TOPIC, MAY_NOT_MENTION_EVERYONE }

internal val Obstacle.text: Int
    @StringRes get() = when (this) {
        Obstacle.NOT_SUBSCRIBED -> R.string.not_subscribed
        Obstacle.TOPIC_REQUIRED -> R.string.topic_required
        Obstacle.MAY_NOT_START_TOPIC -> R.string.topic_may_not_start
        Obstacle.MAY_NOT_MENTION_EVERYONE -> R.string.everyone_not_allowed_short
    }

/** What's in the way of sending [text] to [to]. With [isKnownEmpty], that surely has no messages yet. */
internal fun RealmState.obstacle(to: Conversation?, text: String, isKnownEmpty: Boolean): Obstacle? {
    val channel = (to as? Conversation.Topic)?.let { channel(it.channelId) } ?: return null
    if (text.isBlank()) return null
    if (channel.id !in channels) return Obstacle.NOT_SUBSCRIBED
    return when (topicProblem(channel, to.topic, emptyList(), isComplete = isKnownEmpty)) {
        TopicProblem.REQUIRED -> Obstacle.TOPIC_REQUIRED
        TopicProblem.MAY_NOT_START -> Obstacle.MAY_NOT_START_TOPIC
        null -> Obstacle.MAY_NOT_MENTION_EVERYONE.takeIf { !canMentionMany && notifiesMany(channel, text) }
    }
}

/** Whether [text] mentions everyone in a [channel] with many people. */
internal fun notifiesMany(channel: Channel, text: String) = (channel.subscriberCount ?: 0) > MANY && mentionOfEveryone(text) != null

/** What to ask before sending [text] to [to], because it notifies many people. Null if it doesn't. */
internal fun RealmState.everyoneQuestion(
    to: Conversation?,
    text: String,
    checks: MessageChecks,
    purpose: Purpose,
    at: Instant? = null,
): EveryoneQuestion? {
    val topic = to as? Conversation.Topic ?: return null
    val channel = channel(topic.channelId) ?: return null
    val mention = mentionOfEveryone(text)
    val subscribers = channel.subscriberCount ?: 0
    if (mention != null && subscribers > MANY) {
        return EveryoneQuestion(purpose, Question.MENTION_CHANNEL, "@$mention", subscribers, topic, at)
    }
    // The web app doesn't ask about these, but doesn't offer them in a large topic to whoever may not mention many.
    if (!mentionsTopic(text)) return null
    val participants = checks.participants(topic)
    if (participants <= MANY) return null
    return EveryoneQuestion(purpose, Question.MENTION_TOPIC, "@topic", participants, topic, at)
}

/** Asks [MessageText.question], if there is one. */
@Composable
internal fun EveryoneDialog(message: MessageText, realm: RealmState, onConfirm: (EveryoneQuestion) -> Unit) {
    val question = message.question ?: return
    QuestionDialog(
        question.question,
        pluralStringResource(R.plurals.everyone_title, question.count, question.count),
        stringResource(
            when (question.purpose) {
                Purpose.SEND -> R.string.send
                Purpose.SCHEDULE -> R.string.tool_schedule
                Purpose.SAVE -> R.string.save
            },
        ),
        onConfirm = {
            message.question = null
            onConfirm(question)
        },
        onDismiss = { message.question = null },
    ) {
        val isTopic = question.question == Question.MENTION_TOPIC
        val text = stringResource(if (isTopic) R.string.everyone_topic_text else R.string.everyone_text, question.mention, CHANNEL_SYMBOL)
        val place = if (isTopic) namedTopic(question.to, realm) else realm.channel(question.to.channelId)?.let { NamedChannel(it) }
        TextWithChannels(text.withBold(question.mention), listOfNotNull(place))
    }
}

/** The web app's wildcard_mention_threshold. */
private const val MANY = 15

/** How many more characters a message with [text] could have. */
internal fun RealmState.charactersLeft(text: String): Int = maxMessageLength - text.characterCount()

/** Whether the text of [message] can go as it is: not too long, and with all its files. If those are missing, the box says so. */
internal fun RealmState.isComplete(message: MessageText): Boolean {
    if (charactersLeft(message.markdown) < 0) return false
    if (!message.hasAllFiles) message.explainFiles()
    return message.hasAllFiles
}

/** Finds out who won't see a message, and does what the notices about it offer. A view model holds it. */
@Stable
class MessageChecks(
    private val session: ZulipSession,
    /** Where the message goes at the moment. */
    private val conversation: () -> Conversation?,
    /** Those that are loaded. */
    private val messages: () -> List<Message>,
    private val scope: CoroutineScope,
    private val newRequest: (Int) -> ServerRequest,
) {
    private data class Offered(val message: MessageText, val key: Any)

    /** How many wrote or reacted in [topic], as far as the phone knows (compose_validate.ts topic_participant_count_more_than_threshold). */
    internal fun participants(topic: Conversation.Topic): Int {
        val people = session.store.senders.value[topic].orEmpty().toHashSet()
        for (message in messages()) if (message.conversation == topic) message.reactions.mapTo(people) { it.userId }
        return people.size
    }

    private val requests = mutableStateMapOf<Offered, ServerRequest>()

    /**
     * Does what the notice [key] above [message] offers. [failure] is the text for when it fails after the screen was left,
     * or once another text took the place of this one.
     */
    internal fun start(message: MessageText, key: Any, @StringRes failure: Int, request: suspend () -> Unit) {
        val offered = Offered(message, key)
        requests[offered]?.let {
            it.reset()
            return it.start(request)
        }
        newRequest(failure).also { requests[offered] = it }.start(request)
        val turn = message.turn
        scope.launch {
            snapshotFlow { message.turn != turn }.first { it }
            forget(message, key)
        }
    }

    /** The notice [key] above [message] is gone, and what became of its request with it. */
    internal fun forget(message: MessageText, key: Any) {
        requests.remove(Offered(message, key))?.close()
    }

    internal fun isRunning(message: MessageText, key: Any) = requests[Offered(message, key)]?.isRunning == true
    internal fun error(message: MessageText, key: Any): Throwable? = requests[Offered(message, key)]?.error

    internal suspend fun subscribe(channel: Channel) = session.api.subscribe(channel.name)

    internal suspend fun subscribe(channel: Channel, user: User) = session.api.subscribe(channel.name, listOf(user.id))

    /** Warns in [message] if not everyone concerned sees what was just picked to write in it. */
    internal fun onPicked(message: MessageText, suggestion: Suggestion) {
        val channelId = (conversation() as? Conversation.Topic)?.channelId ?: return
        val realm = session.state.value ?: return
        when (suggestion) {
            is Suggestion.Person -> {
                val user = suggestion.user
                // Nobody can subscribe a deactivated account.
                if (user.isBot || !user.isActive || !mentions(suggestion.insertion, user)) return
                check(message, ReaderWarning.NotSubscribed(user, channelId)) { user.id in it }
            }

            is Suggestion.Group -> {
                val warning = ReaderWarning.NobodySubscribed(suggestion.group.name, channelId)
                if (!warning.isIn(suggestion.insertion)) return
                val members = allMembers(realm.userGroups, suggestion.group).filter { realm.users[it]?.isActive == true }
                check(message, warning) { subscribers -> members.any { it in subscribers } }
            }

            is Suggestion.InChannel -> {
                val linked = suggestion.channel
                if (!linked.isPrivate || linked.id == channelId) return
                val warning = ReaderWarning.LinksPrivate(linked.id, linked.name, channelId)
                // Better to warn for nothing than to give away a private channel.
                check(message, warning, isFineUnknown = false) { subscribers ->
                    session.api.subscribers(linked.id).containsAll(subscribers)
                }
            }

            else -> Unit
        }
    }

    private fun check(
        message: MessageText,
        warning: ReaderWarning,
        isFineUnknown: Boolean = true,
        isFine: suspend (subscribers: Set<Int>) -> Boolean,
    ) {
        if (warning in message.warnings) return
        scope.launch {
            val fine = try {
                isFine(session.api.subscribers(warning.channelId).toSet())
            } catch (_: IOException) {
                isFineUnknown
            } catch (_: ZulipException) {
                isFineUnknown
            }
            if (!fine && warning !in message.warnings) message.warnings += warning
        }
    }
}

/** What there is to say about a message, new or edited, on its way to [to]. */
@Composable
internal fun checkNotices(
    message: MessageText,
    to: Conversation?,
    realm: RealmState,
    checks: MessageChecks,
    obstacle: Obstacle?,
): List<Notice> {
    val channel = (to as? Conversation.Topic)?.let { realm.channel(it.channelId) } ?: return emptyList()
    val text = message.markdown
    val notices = ArrayList<Notice>(0)
    val mention = mentionOfEveryone(text)?.let { "@$it" }
    if (obstacle == Obstacle.MAY_NOT_MENTION_EVERYONE && mention != null && obstacle !in message.closed) {
        notices += Notice(
            obstacle,
            Notice.Kind.ERROR,
            R.drawable.ic_symbol_error,
            stringResource(R.string.everyone_not_allowed, mention).withBold(mention),
            onClose = { message.closed += obstacle },
        )
    }
    for (warning in message.warnings) {
        if (warning.channelId != channel.id || !warning.isIn(text)) continue
        val close = { message.warnings -= warning }
        notices += when (warning) {
            is ReaderWarning.NotSubscribed -> {
                val name = warning.user.name
                val isGuest = realm.guestIndicator && warning.user.isGuest
                val shown = if (isGuest) "$name ${stringResource(R.string.guest_marker)}" else name
                val notice = stringResource(R.string.reader_not_subscribed, shown).withBold(name)
                if (realm.canSubscribeOthers(channel)) {
                    checks.offer(
                        message,
                        warning,
                        Notice.Kind.WARNING,
                        R.drawable.ic_symbol_person_off,
                        notice,
                        R.string.reader_subscribe,
                        R.string.unseen_subscribe,
                        close,
                    ) {
                        checks.subscribe(channel, warning.user)
                        close()
                    }
                } else {
                    Notice(warning, Notice.Kind.WARNING, R.drawable.ic_symbol_person_off, notice, onClose = close)
                }
            }

            is ReaderWarning.NobodySubscribed -> Notice(
                warning,
                Notice.Kind.WARNING,
                R.drawable.ic_symbol_group_off,
                stringResource(R.string.group_not_subscribed, warning.group).withBold(warning.group),
                onClose = close,
            )

            is ReaderWarning.LinksPrivate -> {
                val linked = realm.channel(warning.linkedId)
                Notice(
                    warning,
                    Notice.Kind.WARNING,
                    R.drawable.ic_symbol_lock,
                    AnnotatedString(
                        stringResource(
                            R.string.links_private_channel,
                            CHANNEL_SYMBOL,
                            if (linked == null) "#${warning.name}" else CHANNEL_SYMBOL,
                        ),
                    ),
                    onClose = close,
                    channels = listOfNotNull(channel, linked).map { NamedChannel(it) },
                )
            }
        }
    }
    return notices
}

/** A notice above [message] with a button [label] for [request]. If that fails, the notice says why. */
@Composable
internal fun MessageChecks.offer(
    message: MessageText,
    key: Any,
    kind: Notice.Kind,
    @DrawableRes icon: Int,
    text: AnnotatedString,
    @StringRes label: Int,
    /** For when the screen is gone by then. */
    @StringRes failure: Int,
    onClose: (() -> Unit)?,
    request: suspend () -> Unit,
): Notice {
    // An error that was on the screen is over with its notice, also when that goes by itself.
    DisposableEffect(message, key) {
        onDispose { if (error(message, key) != null) forget(message, key) }
    }
    val error = error(message, key)
    return Notice(
        key,
        if (error == null) kind else Notice.Kind.ERROR,
        icon,
        error?.let { AnnotatedString(errorMessage(it)) } ?: text,
        listOf(stringResource(label) to { start(message, key, failure, request) }),
        isRunning(message, key),
        onClose?.let { close ->
            {
                forget(message, key)
                close()
            }
        },
    )
}
