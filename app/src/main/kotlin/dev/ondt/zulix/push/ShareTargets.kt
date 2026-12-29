package dev.ondt.zulix.push

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.session.canWriteIn
import dev.ondt.zulix.data.Account
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds

/**
 * Keeps the conversations that Android's share sheet offers: dynamic shortcuts, in the order of their rank and of how often
 * they were used. The launcher's menu for the app has the first of them too.
 */
@Singleton
class ShareTargets @Inject constructor(private val notifications: MessageNotifications) {
    /**
     * Only while the app is on screen, as Android limits how often it may change them otherwise. Loads at most the pictures of
     * people on the home screen, see [MessageNotifications.setShareTargets].
     */
    suspend fun keep(session: ZulipSession, account: Account, isVisible: Flow<Boolean>): Unit = coroutineScope {
        launch(Dispatchers.IO) { session.sent.collect { notifications.reportUsed(account.key, it.conversation) } }
        isVisible.collectLatest { visible ->
            if (!visible) return@collectLatest
            var last: List<Conversation>? = null
            var tries = 0
            combine(session.state.filterNotNull(), session.store.newest.filterNotNull(), session.store.senders, session.store.from, ::Known)
                .conflate()
                .collect { known ->
                    val targets = withContext(Dispatchers.Default) { known.targets() }
                    if (targets != last) {
                        val isComplete = withContext(Dispatchers.IO) { notifications.setShareTargets(account, targets, known.realm) }
                        // A few times, as a picture may never be had.
                        val isDone = isComplete || ++tries == TRIES
                        if (isDone) tries = 0
                        last = targets.takeIf { isDone }
                    }
                    delay(PACE)
                }
        }
    }

    private class Known(
        val realm: RealmState,
        val newest: Map<Conversation, Message>,
        val senders: Map<Conversation, List<Int>>,
        val from: Long?,
    ) {
        /** Those you wrote in first, and of both the latest first. */
        fun targets(): List<Conversation> {
            val from = from ?: return emptyList()
            val since = Instant.now() - RECENT
            val latest = newest.entries.filter { (_, message) -> message.id >= from && message.sentAt >= since }
                .sortedByDescending { it.value.id }
                .asSequence()
                .map { it.key }
                .filter { !realm.isMuted(it) && realm.canWriteIn(it) }
            val yours = latest.filter { realm.selfUserId in senders[it].orEmpty() }.take(MOST).toList()
            return (yours.asSequence() + latest.filterNot { it in yours }).take(MOST).toList()
        }
    }

    private companion object {
        /** The share sheet shows about eight, of all apps together. */
        const val MOST = 8

        /** Android takes those out of the share sheet that weren't used for as long. */
        val RECENT: Duration = Duration.ofDays(30)

        val PACE = 15.seconds
        const val TRIES = 3
    }
}
