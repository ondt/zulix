package dev.ondt.zulix.push

import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import dev.ondt.zulix.data.debug.PushEntry
import dev.ondt.zulix.data.debug.PushLog
import dev.ondt.zulix.data.debug.StartTimes
import kotlinx.coroutines.runBlocking
import javax.inject.Inject

/** Google starts this, and the app if needed, when a push arrives. */
@AndroidEntryPoint
class PushService : FirebaseMessagingService() {
    @Inject lateinit var registrar: PushRegistrar

    @Inject lateinit var receiver: PushReceiver

    @Inject lateinit var log: PushLog

    override fun onCreate() {
        StartTimes.runsWithoutScreen()
        super.onCreate()
    }

    @Deprecated("Zulip's bouncer still needs registration tokens")
    override fun onNewToken(token: String) {
        log.add(PushEntry.What.NEW_TOKEN)
        runBlocking { registrar.requestRegistrations() }
    }

    override fun onDeletedMessages() = log.add(PushEntry.What.DROPPED_BY_GOOGLE)

    // Firebase calls this on a background thread and keeps the app alive until it returns.
    override fun onMessageReceived(message: RemoteMessage) = runBlocking {
        try {
            val wasLowered = message.priority != message.originalPriority
            receiver.receive(message.data, PushDelivery(googleAt = message.sentTime.takeIf { it > 0 }, wasLowered = wasLowered))
        } catch (e: Exception) {
            Log.w("PushService", "Couldn't show a notification", e)
        }
        log.save()
    }
}
