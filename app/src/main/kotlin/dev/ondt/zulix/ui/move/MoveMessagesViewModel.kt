package dev.ondt.zulix.ui.move

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.EmptyTopicException
import dev.ondt.zulix.core.api.MovePartlyAllowedException
import dev.ondt.zulix.core.api.PropagateMode
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.MessageMove
import dev.ondt.zulix.core.session.MoveCheck
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.TopicPlace
import dev.ondt.zulix.core.session.checkMove
import dev.ondt.zulix.core.session.moveTargets
import dev.ondt.zulix.core.session.nextMoveLimit
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.channel.KnownTopics
import dev.ondt.zulix.ui.channel.RestOfTopics
import dev.ondt.zulix.ui.channel.knownTopics
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Instant

/** The form for this message, opened from a feed of [narrow]. Null for a direct message, which can't be moved. */
fun Message.moveMessages(narrow: Narrow): Screen.MoveMessages? = (conversation as? Conversation.Topic)?.let {
    Screen.MoveMessages(it, Screen.MovedMessage(id, senderId, sentAt.epochSecond, suggestsOne = narrow.isPartial))
}

/** What's filled in. */
@Stable
class MoveForm(from: Conversation.Topic, mode: PropagateMode?, notifyOldTopic: Boolean, notifyNewTopic: Boolean) {
    var channelId by mutableIntStateOf(from.channelId)

    /** As typed. A channel may not let you change it, or have only the general chat: see [MoveCheck.to]. */
    val topic = TextFieldState(from.topic)

    /** What you chose, or null for what's suggested. */
    var mode by mutableStateOf(mode)
    var notifyOldTopic by mutableStateOf(notifyOldTopic)
    var notifyNewTopic by mutableStateOf(notifyNewTopic)
}

/** People whose messages would go to a channel they aren't subscribed to. */
data class Unsubscribed(val channelId: Int, val mode: PropagateMode, val userIds: Set<Int>)

/** Someone else did something to the message while the form was open. */
sealed interface Gone {
    data object Deleted : Gone
    data class Moved(val to: Conversation.Topic) : Gone
}

@HiltViewModel(assistedFactory = MoveMessagesViewModel.Factory::class)
class MoveMessagesViewModel @AssistedInject constructor(
    @Assisted private val screen: Screen.MoveMessages,
    shown: ShownLogin,
    unseenFailures: UnseenFailures,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(screen: Screen.MoveMessages): MoveMessagesViewModel
    }

    private val session = shown.get().session
    private val moves = session.moves
    private val message = screen.message

    /** Null for a whole topic: whether its messages are too old, only the server knows. */
    private val sentAt = message?.let { Instant.ofEpochSecond(it.sentAt) }
    val from: Conversation.Topic = screen.from
    val realm: StateFlow<RealmState?> = session.state
    val form = MoveForm(
        from,
        when {
            message == null -> PropagateMode.ALL
            message.suggestsOne || moves.prefersOne(from) -> PropagateMode.ONE
            else -> null
        },
        moves.notifyOldTopic,
        moves.notifyNewTopic,
    )

    /** Null for a moment, until the saved messages were counted. */
    var place by mutableStateOf<TopicPlace?>(null)
        private set

    /** Null until it's known what to suggest. */
    val mode: PropagateMode? get() = form.mode ?: place?.suggested

    private var topics by mutableStateOf<Pair<Int, KnownTopics>?>(null)

    /** The time as of the last limit that passed. */
    private var now by mutableStateOf(Instant.now())

    var unsubscribed by mutableStateOf<Unsubscribed?>(null)
        private set
    val subscribing = unseenFailures.request(viewModelScope, session, R.string.move_subscribe_failed)

    private var goneNow by mutableStateOf<Gone?>(null)

    /** Not what your own move does. */
    val gone: Gone? get() = goneNow.takeUnless { isMoving }

    val moving = unseenFailures.request(viewModelScope, session, R.string.unseen_move)
    private val isMoving get() = moving.isRunning || moving.isDone
    private var lastMove: MessageMove? = null

    /** The server would move only some of the messages, and asks whether to. */
    val partly: MovePartlyAllowedException? get() = moving.error as? MovePartlyAllowedException

    init {
        val places = if (message == null) moves.wholePlace(from) else moves.place(message.id, from)
        viewModelScope.launch { places.collectUnlessMoving { place = it } }
        viewModelScope.launch { snapshotFlow { form.channelId }.collectLatest(::followTopics) }
        if (message != null) viewModelScope.launch { followMessage(message.id) }
        if (sentAt != null) viewModelScope.launch { followLimits(sentAt) }
        viewModelScope.launch {
            snapshotFlow { Triple(form.channelId, mode, place?.count(PropagateMode.ALL)) }
                .collectLatest { (channelId, mode) -> findUnsubscribed(channelId, mode) }
        }
    }

    private suspend fun followLimits(sentAt: Instant) =
        session.state.filterNotNull().map { it.messageRules to it.users[it.selfUserId]?.role }.distinctUntilChanged().collectLatest {
            while (true) {
                now = Instant.now()
                delay(session.state.value?.nextMoveLimit(sentAt, now) ?: break)
            }
        }

    /** Those that are known do for suggestions, and the server has the last word. */
    private suspend fun followTopics(channelId: Int) = session.knownTopics(channelId).collectUnlessMoving { topics = channelId to it }

    /** Your own move changes the numbers and topics before the form closes, which goes on showing what it moves. */
    private suspend fun <T> Flow<T>.collectUnlessMoving(onEach: (T) -> Unit) =
        combine(snapshotFlow { isMoving }) { latest, _ -> latest }.collect { if (!isMoving) onEach(it) }

    private suspend fun followMessage(messageId: Long) {
        fun movedTo(to: Conversation?) {
            if (to is Conversation.Topic) goneNow = if (to == from) null else Gone.Moved(to)
        }
        session.store.changes.onSubscription { movedTo(session.store.message(messageId)?.conversation) }.collect { change ->
            if (messageId in change.deleted) goneNow = Gone.Deleted
            movedTo(change.moved[messageId])
        }
    }

    /** By channel, as far as you picked them here. */
    private val subscribers = HashMap<Int, Set<Int>>()

    private suspend fun findUnsubscribed(channelId: Int, mode: PropagateMode?) {
        if (unsubscribed?.channelId != channelId) unsubscribed = null
        subscribing.reset()
        if (channelId == from.channelId || mode == null) return
        val subscribed = subscribers[channelId] ?: try {
            session.api.subscribers(channelId).toSet().also { subscribers[channelId] = it }
        } catch (_: IOException) {
            return
        } catch (_: ZulipException) {
            // You may not see who's subscribed.
            return
        }
        val senders = if (message == null) moves.senders(from) else moves.senders(message.id, message.senderId, from, mode)
        val missing = senders - subscribed
        unsubscribed = if (missing.isEmpty()) null else Unsubscribed(channelId, mode, missing)
    }

    fun subscribe(people: Unsubscribed) {
        val channel = realm.value?.channel(people.channelId) ?: return
        subscribing.reset()
        subscribing.start {
            session.api.subscribe(channel.name, people.userIds)
            subscribers[people.channelId] = subscribers[people.channelId].orEmpty() + people.userIds
            if (unsubscribed?.channelId == people.channelId) unsubscribed = null
        }
    }

    /** The names of the topics in the chosen channel, the newest first. */
    val topicNames: List<String> get() = topicsHere?.shown?.topics.orEmpty().map { it.name }

    /** How it goes with those that may be missing in [topicNames]. */
    val restOfTopics: RestOfTopics? get() = topicsHere?.rest

    private val topicsHere: KnownTopics? get() = topics?.takeIf { it.first == form.channelId }?.second

    fun check(realm: RealmState): MoveCheck =
        realm.checkMove(from, sentAt, form.channelId, form.topic.text.toString(), mode ?: PropagateMode.ONE, topicsHere?.shown, now)

    fun targets(realm: RealmState): List<Channel> = realm.moveTargets(from, sentAt, now, moves::hasGeneralChat)

    fun choose(mode: PropagateMode) {
        form.mode = mode
        moves.chose(from, mode)
    }

    fun confirm() {
        now = Instant.now()
        val check = check(realm.value ?: return)
        val mode = mode ?: return
        if (!check.canMove || gone != null) return
        // The fields stay as they are if it fails, and it may be tried again.
        moving.start {
            val move = MessageMove(
                message?.id ?: moves.newestIn(from) ?: throw EmptyTopicException(),
                from,
                mode,
                topic = check.to.topic.takeIf { it != from.topic },
                channelId = check.to.channelId.takeIf { it != from.channelId },
                form.notifyOldTopic,
                form.notifyNewTopic,
                // How many messages there are may not be known yet.
                isWhole = mode == PropagateMode.ALL || place?.isWhole(mode) == true,
            )
            send(move)
        }
    }

    /** Moves the messages the server said it would. */
    fun confirmPartly() {
        val allowed = partly ?: return
        val move = lastMove ?: return
        moving.start { send(move.copy(messageId = allowed.firstMovableId, mode = PropagateMode.LATER, isWhole = false)) }
    }

    private suspend fun send(move: MessageMove) {
        lastMove = move
        // Of a whole topic nothing is told, as in the web app: its feed goes along, and a list shows it.
        moves.move(move, tells = message != null)
    }
}
