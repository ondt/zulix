package dev.ondt.zulix.push

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Talks to the part of Google Play services, or of microG, that gives apps push tokens and brings them pushes: a bound
 * service that takes a [Message] with a [Bundle] and answers with another. The message's form is taken from UnifiedPush's
 * embedded FCM distributor (licenses/THIRDPARTY.md).
 */
class PlayServices @Inject constructor(@param:ApplicationContext private val context: Context) {
    /** The answer to a request about a token. Throws an [IOException] if there's none. */
    suspend fun request(data: Bundle): Bundle =
        send(SEND, data, isOneWay = false, limit = 30.seconds).getBundle("data") ?: throw IOException("Play services gave no answer.")

    /** Says that the push with [data] came. */
    suspend fun confirmArrival(data: Bundle) {
        send(BROADCAST_ACK, receipt(data).apply { putBoolean("supports_message_handled", true) }, isOneWay = true, limit = 5.seconds)
    }

    /** Says that the push with [data] was dealt with, to the versions that want to know. */
    suspend fun confirmHandled(data: Bundle) {
        @Suppress("DEPRECATION")
        val version = context.packageManager.getPackageInfo(PACKAGE, 0).versionCode
        if (version >= WANTS_HANDLED) send(MESSAGE_ACK, receipt(data), isOneWay = true, limit = 5.seconds)
    }

    private fun receipt(data: Bundle) = Bundle().apply {
        putString(MESSAGE_ID, data.getString(MESSAGE_ID))
        if (data.containsKey(PRODUCT_ID)) putInt(PRODUCT_ID, data.getInt(PRODUCT_ID))
    }

    private suspend fun send(what: Int, data: Bundle, isOneWay: Boolean, limit: Duration): Bundle {
        val service = CompletableDeferred<Messenger>()
        val answer = CompletableDeferred<Bundle>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                service.complete(Messenger(binder))
            }

            // An update of Play services ends them too.
            override fun onServiceDisconnected(name: ComponentName) = fail()

            override fun onBindingDied(name: ComponentName) = fail()

            override fun onNullBinding(name: ComponentName) = fail()

            private fun fail() {
                val e = IOException("Play services stopped before they answered.")
                service.completeExceptionally(e)
                answer.completeExceptionally(e)
            }
        }
        val replies = Messenger(
            object : Handler(Looper.getMainLooper()) {
                override fun handleMessage(message: Message) {
                    if (message.data.getBoolean("unsupported")) {
                        answer.completeExceptionally(IOException("These Play services don't know this kind of request."))
                    } else {
                        answer.complete(message.data)
                    }
                }
            },
        )
        val isBound = try {
            context.bindService(registerIntent(), connection, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            throw IOException("Play services refused the connection.", e)
        }
        try {
            if (!isBound) throw IOException("Google Play services are missing, turned off or being updated.")
            return withTimeoutOrNull(limit) {
                service.await().send(
                    Message.obtain().apply {
                        this.what = what
                        arg1 = 1 // the request's number, and there's one per connection
                        replyTo = replies
                        this.data = Bundle().apply {
                            putBoolean("oneWay", isOneWay)
                            putString("pkg", context.packageName)
                            putBundle("data", data)
                        }
                    },
                )
                answer.await()
            } ?: throw IOException("Play services didn't answer in time.")
        } catch (e: RemoteException) {
            throw IOException("Play services stopped before they were asked.", e)
        } finally {
            context.unbindService(connection) // also when it returned false, says bindService
        }
    }

    companion object {
        /** microG has the same name. */
        const val PACKAGE = "com.google.android.gms"

        /** On phones with Play services, a package of its own defines the permission for sending pushes. */
        const val FRAMEWORK_PACKAGE = "com.google.android.gsf"

        const val MESSAGE_ID = "google.message_id"
        private const val PRODUCT_ID = "google.product_id"

        private const val SEND = 1
        private const val BROADCAST_ACK = 2
        private const val MESSAGE_ACK = 3

        /** The first version of Play services that wants [MESSAGE_ACK]. */
        private const val WANTS_HANDLED = 233_700_000

        fun registerIntent(): Intent = Intent("com.google.android.c2dm.intent.REGISTER").setPackage(PACKAGE)
    }
}
