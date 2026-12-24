package dev.ondt.zulix.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.RemoteInput
import dagger.Lazy
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.AccountStore
import dev.ondt.zulix.data.AppScope
import dev.ondt.zulix.data.LiveSessions
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.data.debug.StartTimes
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

/**
 * Sends what you typed into a notification, without opening the app. It needs only the stored
 * login, so it works when Android started the app just for this.
 */
class NotificationReplyReceiver : BroadcastReceiver() {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun replies(): NotificationReplies

        @AppScope fun appScope(): CoroutineScope
    }

    override fun onReceive(context: Context, intent: Intent) {
        StartTimes.runsWithoutScreen()
        val conversation = MessageNotifications.conversation(intent) ?: return
        // One that doesn't say whose it is goes nowhere.
        val owner = ShortcutOwner.of(intent) ?: return
        val text = when (intent.action) {
            ACTION_REPLY -> RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_TEXT)?.toString()
            ACTION_RETRY -> intent.getStringExtra(EXTRA_TEXT)
            else -> null
        }
        if (text.isNullOrBlank()) return
        val dependencies = EntryPointAccessors.fromApplication(context, Dependencies::class.java)
        val result = goAsync()
        dependencies.appScope().launch {
            try {
                dependencies.replies().send(owner, conversation, text)
            } finally {
                result.finish()
            }
        }
    }

    companion object {
        const val ACTION_REPLY = "dev.ondt.zulix.REPLY"
        const val ACTION_RETRY = "dev.ondt.zulix.RETRY_REPLY"
        const val KEY_TEXT = "text"
        const val EXTRA_TEXT = "dev.ondt.zulix.REPLY_TEXT"
    }
}

/** A notification that was replied to. */
interface RepliedTo {
    /** The messages from others that [conversation]'s notification shows, and a test one. */
    fun shownMessageIds(account: AccountKey, conversation: Conversation): List<Long>

    /**
     * Adds a reply sent from the notification as yours, as Android asks of messaging apps, so
     * you can reply again. One that failed stays in it with its text and a Try again button.
     * A reply that went through doesn't bring back a notification closed meanwhile.
     */
    fun showReply(owner: ShortcutOwner, conversation: Conversation, text: String, isSent: Boolean)
}

class NotificationReplies(
    private val accounts: AccountStore,
    private val httpClient: HttpClient,
    private val notifications: RepliedTo,
    private val sessions: () -> LiveSessions,
) {
    @Inject constructor(
        accounts: AccountStore,
        httpClient: HttpClient,
        notifications: MessageNotifications,
        sessions: Lazy<SessionManager>,
    ) :
        this(accounts, httpClient, notifications, { sessions.get().sessions })

    /**
     * Sends [text] to [conversation] with the login of [owner], whichever account is open, then marks the messages
     * the notification showed as read, as you just read them there. Zulip then removes the notification on every
     * device. Without that login, nothing is sent, and the notification says so.
     * Everything fits in the 10 seconds Android gives a foreground broadcast.
     */
    suspend fun send(owner: ShortcutOwner, conversation: Conversation, text: String) {
        val account = accounts.loggedIn(owner.account)
        if (account == null) {
            notifications.showReply(owner, conversation, text, isSent = false)
            return
        }
        val api = ZulipApi(httpClient, account.credentials)
        val read = notifications.shownMessageIds(account.key, conversation)
        // It takes a moment to open what's saved, so it's ready once the reply is sent.
        val sessions = sessions()
        val isSent = try {
            withTimeout(SEND_TIMEOUT) { api.sendMessage(conversation, text, account.userId) }
            true
        } catch (e: TimeoutCancellationException) {
            Log.w(TAG, "A reply from a notification timed out")
            false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Only the kind: the message could carry what the server echoed back.
            Log.w(TAG, "Couldn't send a reply from a notification: ${e::class.simpleName}")
            false
        }
        notifications.showReply(owner, conversation, text, isSent)
        if (isSent && read.isNotEmpty()) {
            try {
                withTimeoutOrNull(MARK_READ_TIMEOUT) { sessions.markReadOutside(account.key, read) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't mark a conversation read after a reply: ${e::class.simpleName}")
            }
        }
    }

    private companion object {
        const val TAG = "NotificationReply"
        val SEND_TIMEOUT = 7.seconds
        val MARK_READ_TIMEOUT = 2.seconds
    }
}
