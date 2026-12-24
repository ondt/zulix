package dev.ondt.zulix.push

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailabilityLight
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.AccountStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** What decides whether, and how soon, a push becomes a notification you notice. */
data class PushConditions(
    /** Whether the server confirmed that it can reach this phone. */
    val isRegistered: Boolean,
    val hasFailed: Boolean,
    val confirmedAt: Long?,
    /** Whether Google gave the phone an address for pushes that the server knows. The address itself is never shown. */
    val hasToken: Boolean,
    val playServices: PlayServices,
    val areAllowed: Boolean,
    /** By Android's channel for each, as set in its settings. */
    val importances: Map<NotificationReason, Int>,
    val isDoNotDisturb: Boolean,
    val isBackgroundRestricted: Boolean,
    val isBatteryUnrestricted: Boolean,
    val isBatterySaver: Boolean,
    val isDataSaver: Boolean,
) {
    enum class PlayServices { WORKING, MISSING, NOT_WORKING }
}

/** Asks Android and looks at the stored login. Nothing is asked of the server or Google. */
class PushConditionsReader @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val accounts: AccountStore,
) {
    suspend fun read(account: AccountKey): PushConditions = withContext(Dispatchers.IO) {
        val push = accounts.loggedIn(account)?.push
        val notifications = NotificationManagerCompat.from(context)
        val power = context.getSystemService(PowerManager::class.java)
        val hasToken = push?.confirmedTokenId != null
        PushConditions(
            isRegistered = hasToken && push.error == null,
            hasFailed = push?.error != null,
            confirmedAt = push?.confirmedAt,
            hasToken = hasToken,
            playServices = when (GoogleApiAvailabilityLight.getInstance().isGooglePlayServicesAvailable(context)) {
                ConnectionResult.SUCCESS -> PushConditions.PlayServices.WORKING
                ConnectionResult.SERVICE_MISSING -> PushConditions.PlayServices.MISSING
                else -> PushConditions.PlayServices.NOT_WORKING
            },
            areAllowed = notifications.areNotificationsEnabled(),
            importances = NotificationReason.entries.mapNotNull { reason ->
                notifications.getNotificationChannelCompat(AndroidNames(account).channel(reason))?.let { reason to it.importance }
            }.toMap(),
            isDoNotDisturb = context.getSystemService(NotificationManager::class.java).currentInterruptionFilter !in
                setOf(NotificationManager.INTERRUPTION_FILTER_ALL, NotificationManager.INTERRUPTION_FILTER_UNKNOWN),
            isBackgroundRestricted = Build.VERSION.SDK_INT >= 28 &&
                context.getSystemService(ActivityManager::class.java).isBackgroundRestricted,
            isBatteryUnrestricted = power.isIgnoringBatteryOptimizations(context.packageName),
            isBatterySaver = power.isPowerSaveMode,
            isDataSaver = context.getSystemService(ConnectivityManager::class.java).restrictBackgroundStatus ==
                ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED,
        )
    }
}
