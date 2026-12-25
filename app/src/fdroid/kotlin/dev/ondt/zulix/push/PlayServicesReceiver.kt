package dev.ondt.zulix.push

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.core.content.pm.PermissionInfoCompat
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.ondt.zulix.data.AppScope
import dev.ondt.zulix.data.debug.PushEntry
import dev.ondt.zulix.data.debug.PushLog
import dev.ondt.zulix.data.debug.StartTimes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** What this version's receivers need. They work without a screen, and maybe in an app started just for them. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface PushDependencies {
    fun receiver(): PushReceiver
    fun registrar(): PushRegistrar
    fun playServices(): PlayServices
    fun log(): PushLog

    @AppScope fun appScope(): CoroutineScope
}

private fun dependencies(context: Context) = EntryPointAccessors.fromApplication(context, PushDependencies::class.java)

/** Play services or microG start this, and the app if needed, when a push arrives. */
class PlayServicesReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        StartTimes.runsWithoutScreen()
        val data = intent.extras
        if (intent.action != ACTION || data == null || !isGenuine(context, data)) {
            Log.w(TAG, "Ignored a push that isn't from Zulip through Google")
            return
        }
        val dependencies = dependencies(context)
        val scope = dependencies.appScope()
        val isOrdered = isOrderedBroadcast
        val result = goAsync()
        val work = scope.launch {
            if (data.getString(PlayServices.MESSAGE_ID) != null) launch { quietly { dependencies.playServices().confirmArrival(data) } }
            quietly { handle(data, dependencies) }
            dependencies.log().save()
            if (data.getString(PlayServices.MESSAGE_ID) != null) quietly { dependencies.playServices().confirmHandled(data) }
        }
        scope.launch {
            // The phone stays awake until this ends, and Android calls the app stuck if it takes over 10 seconds.
            withTimeoutOrNull(9.seconds) { work.join() }
            if (isOrdered) result.resultCode = Activity.RESULT_OK
            result.finish()
        }
    }

    /**
     * Whether Zulip sent it, and Play services or microG brought it. The manifest lets only a holder of the SEND permission
     * reach the receiver. This also checks that the permission is theirs, so that no other app can have made it up where
     * they're missing. What gets past it still has to be encrypted with this phone's key to show anything.
     */
    private fun isGenuine(context: Context, data: Bundle): Boolean {
        if (data.getString("from") != PushConfig.FIREBASE_PROJECT_NUMBER) return false
        val senders = setOf(PlayServices.PACKAGE, PlayServices.FRAMEWORK_PACKAGE)
        // Known only if the sender chose to tell.
        if (Build.VERSION.SDK_INT >= 34 && sentFromPackage.let { it != null && it !in senders }) return false
        val permission = try {
            context.packageManager.getPermissionInfo("com.google.android.c2dm.permission.SEND", 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return false
        }
        return permission.packageName in senders && PermissionInfoCompat.getProtection(permission) == PermissionInfo.PROTECTION_SIGNATURE
    }

    private suspend fun handle(data: Bundle, dependencies: PushDependencies) {
        when (data.getString("message_type") ?: MESSAGE) {
            MESSAGE -> {
                val priority = data.getString("google.delivered_priority")
                    ?: if (data.getString("google.priority_reduced") == "1") "normal" else data.getString("google.priority")
                val original = data.getString("google.original_priority") ?: data.getString("google.priority")
                dependencies.receiver().receive(
                    listOf("push_key_id", "encrypted_data").mapNotNull { key -> data.getString(key)?.let { key to it } }.toMap(),
                    PushDelivery(googleAt = data.getLong("google.sent_time").takeIf { it > 0 }, wasLowered = priority != original),
                )
            }

            "deleted_messages" -> dependencies.log().add(PushEntry.What.DROPPED_BY_GOOGLE)
        }
    }

    private suspend fun quietly(step: suspend () -> Unit) = try {
        step()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't finish with a push", e)
    }

    private companion object {
        const val TAG = "PlayServicesReceiver"
        const val ACTION = "com.google.android.c2dm.intent.RECEIVE"
        const val MESSAGE = "gcm"
    }
}

/** Has the server's record checked after every update of the app, with a push token asked for anew. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        StartTimes.runsWithoutScreen()
        val dependencies = dependencies(context)
        val result = goAsync()
        dependencies.appScope().launch {
            try {
                dependencies.registrar().requestRegistrations()
            } finally {
                result.finish()
            }
        }
    }
}
