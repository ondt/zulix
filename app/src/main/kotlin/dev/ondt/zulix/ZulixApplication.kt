package dev.ondt.zulix

import android.animation.ValueAnimator
import android.app.Application
import android.os.Build
import android.os.StrictMode
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.material3.ComposeMaterial3Flags
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.decode.Decoder
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.transitionFactory
import coil3.serviceLoaderEnabled
import coil3.transition.CrossfadeTransition
import coil3.transition.Transition
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import dev.ondt.zulix.data.AccountStore
import dev.ondt.zulix.data.AppScope
import dev.ondt.zulix.data.AudioPlayback
import dev.ondt.zulix.data.CrashRecorder
import dev.ondt.zulix.data.CrashStore
import dev.ondt.zulix.data.DebugOption
import dev.ondt.zulix.data.DebugOptions
import dev.ondt.zulix.data.DownloadProgress
import dev.ondt.zulix.data.OriginalEmoji
import dev.ondt.zulix.data.UploadAuthInterceptor
import dev.ondt.zulix.data.VideoFrameFetcher
import dev.ondt.zulix.data.VideoFrameKeyer
import dev.ondt.zulix.data.debug.NetworkSimulation
import dev.ondt.zulix.push.MessageNotifications
import dev.ondt.zulix.push.PushConfig
import dev.ondt.zulix.ui.AnimationSpeed
import dev.ondt.zulix.ui.components.UntilShown
import dev.ondt.zulix.ui.theme.SavedLooks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import javax.inject.Inject
import kotlin.math.roundToInt

@HiltAndroidApp
class ZulixApplication :
    Application(),
    Configuration.Provider,
    SingletonImageLoader.Factory {
    @Inject lateinit var workerFactory: HiltWorkerFactory

    @Inject lateinit var notifications: MessageNotifications

    @Inject lateinit var okHttpClient: OkHttpClient

    @Inject lateinit var networkSimulation: NetworkSimulation

    @Inject lateinit var uploadAuth: UploadAuthInterceptor

    @Inject lateinit var animationSpeed: AnimationSpeed

    @Inject lateinit var crashes: CrashStore

    /** Made here so that it's read as early as possible. */
    @Inject lateinit var debugOptions: DebugOptions

    @Inject lateinit var accounts: AccountStore

    @Inject lateinit var audio: Lazy<AudioPlayback>

    /** Likewise, so that the first screen has the right look. */
    @Inject lateinit var savedLooks: SavedLooks

    @Inject @field:AppScope
    lateinit var appScope: CoroutineScope

    override val workManagerConfiguration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        // Before anything else, so that a crash while starting is written down too.
        CrashRecorder.install(this)
        // Debug builds log disk and network work on the main thread, where it can make frames late.
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().detectNetwork().penaltyLog().build(),
            )
        }
        useNewestLooks()
        keepLinksToTheirText()
        super.onCreate()
        appScope.launch { crashes.checkAtStart() }
        // Here, because a push can start the app without a session.
        appScope.launch { accounts.all.collect(CrashRecorder::keepOut) }
        // What plays belongs to the account that was open, whose messages have the only controls.
        appScope.launch(Dispatchers.Main) {
            accounts.open.map { it?.key to it?.hasEnded }.distinctUntilChanged().drop(1).collect { audio.get().stop() }
        }
        appScope.launch(Dispatchers.IO) {
            accounts.all.distinctUntilChangedBy { all ->
                all.map {
                    listOf(it.key, it.hasEnded, it.email, it.realmName)
                }
            }.collect(notifications::follow)
        }
        appScope.launch {
            debugOptions.loaded()
            debugOptions.effective.map { DebugOption.TEST_NOTIFICATION in it }.distinctUntilChanged().drop(1)
                .collect { isOn -> if (!isOn) notifications.deleteTestChannel() }
        }
        // Here rather than in the activity, because a push can start the app without one.
        if (FirebaseApp.getApps(this).isEmpty()) {
            FirebaseApp.initializeApp(
                this,
                FirebaseOptions.Builder()
                    .setApplicationId(PushConfig.FIREBASE_APP_ID)
                    .setGcmSenderId(PushConfig.FIREBASE_PROJECT_NUMBER)
                    .setProjectId(PushConfig.FIREBASE_PROJECT_ID)
                    .setApiKey(PushConfig.FIREBASE_API_KEY)
                    .build(),
            )
        }
    }

    /**
     * Compose makes the touch area of a link in a text larger, over whatever else is in the text, and for a link on two
     * lines it's the box around both. Texts do that themselves instead, see [dev.ondt.zulix.ui.content.opensNearLinks].
     */
    @OptIn(ExperimentalFoundationApi::class)
    private fun keepLinksToTheirText() {
        ComposeFoundationFlags.isLinkMinimumTouchTargetSizeZeroEnabled = true
    }

    /** The Material 3 look of checkboxes and snackbars, which this version of the library has but doesn't use until told to. Later ones do. */
    @OptIn(ExperimentalMaterial3Api::class)
    private fun useNewestLooks() {
        ComposeMaterial3Flags.isCheckboxStylingFixEnabled = true
        ComposeMaterial3Flags.isSnackbarStylingFixEnabled = true
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        // Its own queue, because OkHttp's usual five requests per server would also hold the open
        // event request, and would fetch a page of avatars and emoji nearly one by one.
        val queue = networkSimulation.follow(Dispatcher().apply { maxRequestsPerHost = 24 })
        val client =
            okHttpClient.newBuilder().dispatcher(queue).addInterceptor(uploadAuth).addInterceptor(DownloadProgress.interceptor).build()
        val animated = if (Build.VERSION.SDK_INT >= 28) AnimatedImageDecoder.Factory() else GifDecoder.Factory()
        val crossfade = CrossfadeTransition.Factory()
        return ImageLoader.Builder(context)
            .serviceLoaderEnabled(false) // or Coil would add its own animated decoder, without the check below
            .components {
                add(UntilShown)
                add(OkHttpNetworkFetcherFactory(callFactory = { client }))
                // First frames of videos in messages, read with the same login as images.
                add(VideoFrameKeyer())
                add(VideoFrameFetcher.Factory(this@ZulixApplication, client, VideoFrameFetcher.folder(this@ZulixApplication)))
                // For EmojiImages.loader, which is built from this one.
                add(OriginalEmoji.Keyer)
                add(OriginalEmoji.Fetcher)
                // With animations turned off on the phone, the ordinary decoder shows the first frame.
                add(
                    Decoder.Factory { result, options, loader ->
                        if (ValueAnimator.areAnimatorsEnabled()) animated.create(result, options, loader) else null
                    },
                )
            }
            // Coil's crossfade runs on a clock of its own, which knows nothing of how fast animations are.
            .transitionFactory { target, result ->
                val scale = animationSpeed.scaleFactor
                val transition = when {
                    !ValueAnimator.areAnimatorsEnabled() || scale == 0f -> Transition.Factory.NONE
                    scale == 1f -> crossfade
                    else -> CrossfadeTransition.Factory((crossfade.durationMillis * scale).roundToInt().coerceAtLeast(1))
                }
                transition.create(target, result)
            }
            .build()
    }
}
