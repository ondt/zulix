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
import dev.ondt.zulix.core.store.ShownTopics
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.ui.Screen
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Instant

/** The form for this message, opened from a feed of [narrow]. Null for a direct message, which can't be moved. */
fun Message.moveMessages(narrow: Narrow): Screen.MoveMessages? = (conversation as? Conversation.Topic)?.let {
    // The web app's views that may have only some messages of a topic (filter.ts contains_no_partial_conversations).
    val isPartial = narrow == Narrow.Mentions || narrow == Narrow.Starred || narrow == Narrow.Reactions
    Screen.MoveMessages(it, id, senderId, sentAt.epochSecond, suggestsOne = isPartial)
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
class MoveMessagesViewModel @AssistedInject constructor(@Assisted private val screen: Screen.MoveMessages, sessions: SessionManager) :
    ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(screen: Screen.MoveMessages): MoveMessagesViewModel
    }

    private val session = sessions.requireLogin().session
    private val moves = session.moves
    private val sentAt = Instant.ofEpochSecond(screen.sentAt)
    val from: Conversation.Topic = screen.from
    val realm: StateFlow<RealmState?> = session.state
    val form = MoveForm(
        from,
        PropagateMode.ONE.takeIf { screen.suggestsOne || moves.prefersOne(from) },
        moves.notifyOldTopic,
        moves.notifyNewTopic,
    )

    /** Null for a moment, until the saved messages were counted. */
    var place by mutableStateOf<TopicPlace?>(null)
        private set

    /** Null until it's known what to suggest. */
    val mode: PropagateMode? get() = form.mode ?: place?.suggested

    private var topics by mutableStateOf<Pair<Int, ShownTopics>?>(null)

    /** The time as of the last limit that passed. */
    private var now by mutableStateOf(Instant.now())

    var unsubscribed by mutableStateOf<Unsubscribed?>(null)
        private set
    var isSubscribing by mutableStateOf(false)
        private set
    var subscribeError by mutableStateOf<Throwable?>(null)
        private set

    private var goneNow by mutableStateOf<Gone?>(null)

    /** Not what your own move does. */
    val gone: Gone? get() = goneNow.takeUnless { isMoving || isDone }

    private var moving: Deferred<Throwable?>? = null
    private var lastMove: MessageMove? = null
    var isMoving by mutableStateOf(false)
        private set
    var isDone by mutableStateOf(false)
        private set
    var error by mutableStateOf<Throwable?>(null)
        private set

    /** The server would move only some of the messages, and asks whether to. */
    var partly by mutableStateOf<MovePartlyAllowedException?>(null)

    init {
        viewModelScope.launch { moves.place(screen.messageId, from).collect { place = it } }
        viewModelScope.launch { snapshotFlow { form.channelId }.collectLatest(::followTopics) }
        viewModelScope.launch { followMessage() }
        viewModelScope.launch {
            session.state.filterNotNull().map { it.messageRules to it.users[it.selfUserId]?.role }.distinctUntilChanged().collectLatest {
                while (true) {
                    now = Instant.now()
                    delay(session.state.value?.nextMoveLimit(sentAt, now) ?: break)
                }
            }
        }
        viewModelScope.launch {
            snapshotFlow { Triple(form.channelId, mode, place?.count(PropagateMode.ALL)) }
                .collectLatest { (channelId, mode) -> findUnsubscribed(channelId, mode) }
        }
    }

    private suspend fun followTopics(channelId: Int) = coroutineScope {
        launch {
            try {
                session.refreshTopicList(channelId, learn = false)
            } catch (_: IOException) {
                // The saved ones do for suggestions, and the server has the last word.
            } catch (_: ZulipException) {
            }
        }
        session.shownTopics(channelId).collect { topics = channelId to it }
    }

    private suspend fun followMessage() {
        fun movedTo(to: Conversation?) {
            if (to is Conversation.Topic) goneNow = if (to == from) null else Gone.Moved(to)
        }
        session.store.changes.onSubscription { movedTo(session.store.message(screen.messageId)?.conversation) }.collect { change ->
            if (screen.messageId in change.deleted) goneNow = Gone.Deleted
            movedTo(change.moved[screen.messageId])
        }
    }

    /** By channel, as far as you picked them here. */
    private val subscribers = HashMap<Int, Set<Int>>()

    private suspend fun findUnsubscribed(channelId: Int, mode: PropagateMode?) {
        if (unsubscribed?.channelId != channelId) unsubscribed = null
        subscribeError = null
        if (channelId == from.channelId || mode == null) return
        val subscribed = subscribers[channelId] ?: try {
            session.api.subscribers(channelId).toSet().also { subscribers[channelId] = it }
        } catch (_: IOException) {
            return
        } catch (_: ZulipException) {
            // You may not see who's subscribed.
            return
        }
        val missing = moves.senders(screen.messageId, screen.senderId, from, mode) - subscribed
        unsubscribed = if (missing.isEmpty()) null else Unsubscribed(channelId, mode, missing)
    }

    fun subscribe(people: Unsubscribed) {
        val channel = realm.value?.channel(people.channelId) ?: return
        if (isSubscribing) return
        isSubscribing = true
        subscribeError = null
        viewModelScope.launch {
            try {
                session.api.subscribe(channel.name, people.userIds)
                subscribers[people.channelId] = subscribers[people.channelId].orEmpty() + people.userIds
                if (unsubscribed?.channelId == people.channelId) unsubscribed = null
            } catch (e: IOException) {
                subscribeError = e
            } catch (e: ZulipException) {
                subscribeError = e
            } finally {
                isSubscribing = false
            }
        }
    }

    /** The names of the topics in the chosen channel, the newest first. */
    val topicNames: List<String> get() = topicsHere?.topics.orEmpty().map { it.name }

    private val topicsHere: ShownTopics? get() = topics?.takeIf { it.first == form.channelId }?.second

    fun check(realm: RealmState): MoveCheck =
        realm.checkMove(from, sentAt, form.channelId, form.topic.text.toString(), mode ?: PropagateMode.ONE, topicsHere, now)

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
        start(
            MessageMove(
                screen.messageId,
                from,
                mode,
                topic = check.to.topic.takeIf { it != from.topic },
                channelId = check.to.channelId.takeIf { it != from.channelId },
                form.notifyOldTopic,
                form.notifyNewTopic,
                isWhole = place?.isWhole(mode) == true,
            ),
        )
    }

    /** Moves the messages the server said it would. */
    fun confirmPartly() {
        val allowed = partly ?: return
        val move = lastMove ?: return
        start(move.copy(messageId = allowed.firstMovableId, mode = PropagateMode.LATER, isWhole = false))
    }

    private fun start(move: MessageMove) {
        if (isMoving || isDone) return
        isMoving = true
        error = null
        partly = null
        lastMove = move
        val moving = moves.start(move).also { moving = it }
        viewModelScope.launch {
            when (val problem = moving.await()) {
                null -> isDone = true
                is MovePartlyAllowedException -> partly = problem
                else -> error = problem
            }
            isMoving = false
            this@MoveMessagesViewModel.moving = null
        }
    }

    override fun onCleared() {
        moving?.let(moves::leave)
    }
}
