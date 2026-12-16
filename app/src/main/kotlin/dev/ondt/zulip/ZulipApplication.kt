package dev.ondt.zulip

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import dagger.hilt.android.HiltAndroidApp
import dev.ondt.zulip.data.UploadAuthInterceptor
import dev.ondt.zulip.push.MessageNotifications
import dev.ondt.zulip.push.PushConfig
import okhttp3.OkHttpClient
import javax.inject.Inject

@HiltAndroidApp
class ZulipApplication : Application(), Configuration.Provider, SingletonImageLoader.Factory {
    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var notifications: MessageNotifications
    @Inject lateinit var okHttpClient: OkHttpClient
    @Inject lateinit var uploadAuth: UploadAuthInterceptor

    override val workManagerConfiguration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        notifications.createChannel()
        // Here rather than in the activity, because a push can start the app without one.
        if (FirebaseApp.getApps(this).isEmpty()) {
            FirebaseApp.initializeApp(this, FirebaseOptions.Builder()
                .setApplicationId(PushConfig.FIREBASE_APP_ID)
                .setGcmSenderId(PushConfig.FIREBASE_PROJECT_NUMBER)
                .setProjectId(PushConfig.FIREBASE_PROJECT_ID)
                .setApiKey(PushConfig.FIREBASE_API_KEY)
                .build())
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val client = okHttpClient.newBuilder().addInterceptor(uploadAuth).build()
        return ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { client })) }
            .crossfade(true)
            .build()
    }
}
