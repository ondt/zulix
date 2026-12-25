package dev.ondt.zulix.push

import android.app.Application
import android.content.Context
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailabilityLight
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions

/** What differs between the versions of the app: this one gets its pushes with Google's own library. The other is in src/fdroid. */
object PushVersion {
    /** Something to say about how notifications come, as a string resource, or null. */
    val note: Int? = null

    /** Called when the app starts, also without a screen. */
    fun start(app: Application) {
        if (FirebaseApp.getApps(app).isEmpty()) {
            FirebaseApp.initializeApp(
                app,
                FirebaseOptions.Builder()
                    .setApplicationId(PushConfig.FIREBASE_APP_ID)
                    .setGcmSenderId(PushConfig.FIREBASE_PROJECT_NUMBER)
                    .setProjectId(PushConfig.FIREBASE_PROJECT_ID)
                    .setApiKey(PushConfig.FIREBASE_API_KEY)
                    .build(),
            )
        }
    }

    fun playServices(context: Context) = when (GoogleApiAvailabilityLight.getInstance().isGooglePlayServicesAvailable(context)) {
        ConnectionResult.SUCCESS -> PushConditions.PlayServices.WORKING
        ConnectionResult.SERVICE_MISSING -> PushConditions.PlayServices.MISSING
        else -> PushConditions.PlayServices.NOT_WORKING
    }

    /** What the phone lacks for notifications to come, as a string resource. Null if nothing, or if registering says it well enough. */
    @Suppress("UNUSED_PARAMETER")
    fun obstacle(context: Context): Int? = null
}
