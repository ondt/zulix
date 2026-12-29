package dev.ondt.zulix.ui.media

import android.app.AppOpsManager
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Rational
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntSize
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import dagger.hilt.android.AndroidEntryPoint
import dev.ondt.zulix.InAppRequest
import dev.ondt.zulix.R
import dev.ondt.zulix.data.AccountStore
import dev.ondt.zulix.push.ShortcutOwner
import dev.ondt.zulix.ui.LaunchRequest
import dev.ondt.zulix.ui.Screen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The video that plays in a small window over everything (Android's picture-in-picture), as browsers offer it for the web app's.
 * The window has an activity of its own, [FloatingVideoActivity], so that Zulix can be used meanwhile. The player goes there from
 * the media viewer as it is, and back when the window is expanded, so the video goes on where it is. Only for the main thread.
 */
internal object FloatingVideo {
    /** The [player] of the file at [url], [size] large, from the viewer that shows it as [screen] in the account of [owner]. */
    class Playing(val player: ExoPlayer, val url: String, val size: IntSize, val screen: Screen.MediaViewer, val owner: ShortcutOwner)

    var playing: Playing? = null
        private set

    /** Of the window that has [playing]. */
    private var window: FloatingVideoActivity? = null

    /** Whether it's on its way back to the viewer, and was playing. */
    private var goesOn = false
    private val handler = Handler(Looper.getMainLooper())
    private val giveUp = Runnable { close() }

    fun isPossible(context: Context) = context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    /** Whether Android's settings allow it, which they can forbid for each app. If not, a message says so. */
    fun isAllowed(context: Context): Boolean {
        val rules = context.getSystemService(AppOpsManager::class.java)

        @Suppress("DEPRECATION") // The newer one is only in Android 10.
        val mode = rules.checkOpNoThrow(AppOpsManager.OPSTR_PICTURE_IN_PICTURE, Process.myUid(), context.packageName)
        if (mode == AppOpsManager.MODE_ALLOWED || mode == AppOpsManager.MODE_DEFAULT) return true
        Toast.makeText(context, R.string.picture_in_picture_off, Toast.LENGTH_LONG).show()
        return false
    }

    /** Takes the place of the one that floats already. */
    fun open(context: Context, video: Playing) {
        close()
        playing = video
        val intent = Intent(context, FloatingVideoActivity::class.java)
        // Without the animation of a new task, as the same video is already there.
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION
        context.startActivity(intent.addFlags(flags))
    }

    fun show(activity: FloatingVideoActivity) {
        window = activity
    }

    /**
     * Opens the viewer again, above what's open in the app by now. It gets the player from [takeBack]. If it doesn't, such as after
     * logging out, that's the end of it.
     */
    fun expand(context: Context) {
        val video = playing ?: return
        goesOn = video.player.playWhenReady
        video.player.pause()
        window = null
        handler.postDelayed(giveUp, TAKEN_WITHIN)
        context.startActivity(InAppRequest.intent(context, LaunchRequest(screen = video.screen, owner = video.owner, isOnTop = true)))
    }

    /** The player of the file at [url], if it comes back from the window. */
    fun takeBack(url: String): ExoPlayer? {
        val video = playing?.takeIf { it.url == url && window == null } ?: return null
        handler.removeCallbacks(giveUp)
        playing = null
        video.player.playWhenReady = goesOn
        return video.player
    }

    /** [activity] is gone, or about to be. If it's the window of what plays, that ends too. */
    fun endOf(activity: FloatingVideoActivity) {
        if (window === activity) close()
    }

    /** Ends the video and its window. */
    fun close() {
        handler.removeCallbacks(giveUp)
        playing?.player?.release()
        playing = null
        window?.finishAndRemoveTask()
        window = null
    }

    private const val TAKEN_WITHIN = 10_000L
}

/** The small window of [FloatingVideo]. Android has the buttons that close and expand it, and this adds the one that pauses. */
@AndroidEntryPoint
class FloatingVideoActivity : ComponentActivity() {
    @Inject lateinit var accounts: AccountStore

    private var video: FloatingVideo.Playing? = null
    private var hasEntered = false

    private val toggles = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val player = video?.player ?: return
            when {
                player.playWhenReady && player.playbackState != Player.STATE_ENDED -> player.pause()

                else -> {
                    if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                    player.play()
                }
            }
        }
    }

    private val changes = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED)) {
                setPictureInPictureParams(params())
            }
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val video = FloatingVideo.playing
        // Android may have ended the app meanwhile, and the video with it.
        if (video == null) return finishAndRemoveTask()
        this.video = video
        FloatingVideo.show(this)
        enableEdgeToEdge()
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        ContextCompat.registerReceiver(this, toggles, IntentFilter(TOGGLE), ContextCompat.RECEIVER_NOT_EXPORTED)
        video.player.addListener(changes)
        setContent {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                val aspect = video.size.run { width.toFloat() / height }
                PlayerSurface(video.player, Modifier.aspectRatio(aspect), surfaceType = SURFACE_TYPE_TEXTURE_VIEW)
            }
        }
        lifecycleScope.launch {
            // Logging out ends it.
            accounts.all.first { all -> all.none { it.key == video.owner.account } }
            if (FloatingVideo.playing === video) FloatingVideo.close()
        }
    }

    override fun onResume() {
        super.onResume()
        if (hasEntered || video == null) return
        hasEntered = true
        // The views have no size yet, which shownRect needs.
        window.decorView.doOnLayout { enter() }
    }

    private fun enter() {
        val isIn = try {
            enterPictureInPictureMode(params())
        } catch (_: IllegalStateException) {
            false
        }
        if (isIn) return
        expand()
    }

    override fun onPictureInPictureModeChanged(isIn: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isIn, newConfig)
        if (isIn) return
        // Closed, it has stopped by now. Android leaves it at that.
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) expand() else end()
    }

    /** The screen went off, or the window was closed, which is still in the mode then ([onPictureInPictureModeChanged]). */
    override fun onStop() {
        super.onStop()
        if (isFinishing) return
        if (isInPictureInPictureMode) video?.player?.pause() else end()
    }

    override fun onDestroy() {
        super.onDestroy()
        val video = video ?: return
        unregisterReceiver(toggles)
        video.player.removeListener(changes)
        end()
    }

    private fun expand() {
        video?.player?.removeListener(changes)
        FloatingVideo.expand(this)
        finishAndRemoveTask()
    }

    private fun end() = FloatingVideo.endOf(this)

    private fun params(): PictureInPictureParams {
        val video = checkNotNull(video)
        val isPlaying = video.player.playWhenReady && video.player.playbackState != Player.STATE_ENDED
        val label = getString(if (isPlaying) R.string.audio_pause else R.string.play_video)
        val icon = if (isPlaying) R.drawable.ic_symbol_pause_filled else R.drawable.ic_symbol_play_arrow_filled
        val toggle = PendingIntent.getBroadcast(this, 0, Intent(TOGGLE).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE)
        return PictureInPictureParams.Builder()
            .setAspectRatio(video.size.toAspectRatio())
            .setSourceRectHint(if (isInPictureInPictureMode) null else shownRect(video.size))
            .setActions(listOf(RemoteAction(Icon.createWithResource(this, icon), label, label, toggle)))
            .build()
    }

    /** Where the picture is before the window shrinks. Without it Android covers it with the app's icon meanwhile. */
    private fun shownRect(size: IntSize): Rect {
        val page = window.decorView.run { IntSize(width, height) }
        val scale = minOf(page.width.toFloat() / size.width, page.height.toFloat() / size.height)
        val width = (size.width * scale).toInt()
        val height = (size.height * scale).toInt()
        val left = (page.width - width) / 2
        val top = (page.height - height) / 2
        return Rect(left, top, left + width, top + height)
    }

    /** Android takes none that's more extreme than 2.39 to 1. */
    private fun IntSize.toAspectRatio(): Rational = when {
        width > height * WIDEST -> Rational(239, 100)
        height > width * WIDEST -> Rational(100, 239)
        else -> Rational(width, height)
    }

    private companion object {
        const val TOGGLE = "dev.ondt.zulix.TOGGLE_FLOATING_VIDEO"
        const val WIDEST = 2.39f
    }
}
