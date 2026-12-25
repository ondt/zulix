package dev.ondt.zulix.push

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import dev.ondt.zulix.R

/** What differs between the versions of the app: this one gets its pushes without Google's library. The other is in src/google. */
object PushVersion {
    /** Something to say about how notifications come, as a string resource, or null. */
    val note: Int? = R.string.push_unofficial

    /** Called when the app starts, also without a screen. Nothing to do: Play services start the app's receiver by themselves. */
    @Suppress("UNUSED_PARAMETER")
    fun start(app: Application) = Unit

    fun playServices(context: Context): PushConditions.PlayServices {
        val packages = context.packageManager
        val app = try {
            packages.getApplicationInfo(PlayServices.PACKAGE, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return PushConditions.PlayServices.MISSING
        }
        val answers = app.enabled && packages.resolveService(PlayServices.registerIntent(), 0) != null
        return if (answers) PushConditions.PlayServices.WORKING else PushConditions.PlayServices.NOT_WORKING
    }

    /** What the phone lacks for notifications to come, as a string resource, or null if nothing. */
    fun obstacle(context: Context): Int? = when (playServices(context)) {
        PushConditions.PlayServices.WORKING -> null
        PushConditions.PlayServices.MISSING -> R.string.push_needs_play_services
        PushConditions.PlayServices.NOT_WORKING -> R.string.push_play_services_off
    }
}
