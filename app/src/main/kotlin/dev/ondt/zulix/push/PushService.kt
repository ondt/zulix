package dev.ondt.zulix.push

import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.runBlocking
import javax.inject.Inject

/** Google starts this, and the app if needed, when a push arrives. */
@AndroidEntryPoint
class PushService : FirebaseMessagingService() {
    @Inject lateinit var registrar: PushRegistrar

    @Inject lateinit var receiver: PushReceiver

    @Deprecated("Zulip's bouncer still needs registration tokens")
    override fun onNewToken(token: String) = registrar.requestRegistration()

    // Firebase calls this on a background thread and keeps the app alive until it returns.
    override fun onMessageReceived(message: RemoteMessage) = runBlocking {
        try {
            receiver.receive(message.data)
        } catch (e: Exception) {
            Log.w("PushService", "Couldn't show a notification", e)
        }
        Unit
    }
}
