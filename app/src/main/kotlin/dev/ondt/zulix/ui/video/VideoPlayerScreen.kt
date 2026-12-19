package dev.ondt.zulix.ui.video

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.data.HttpMediaSource
import dev.ondt.zulix.data.MediaClient
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient

/**
 * Plays an uploaded or linked video file, where the web app opens it in its lightbox: a player
 * with the video's own controls, its title, and Open and Download (lightbox.ts display_video,
 * templates/lightbox_overlay.hbs). It plays with the phone's MediaPlayer, reading the file through
 * the app's own client ([HttpMediaSource]), so uploads keep their login and can play to the end.
 *
 * A tap shows or hides the controls, which hide by themselves while playing. A double tap
 * switches between the whole video and the video filling the screen. The rotate button turns
 * the screen sideways for a wide video, as a browser's full screen does on a phone.
 */
@Composable
fun VideoPlayerScreen(
    url: String, title: String, onBack: () -> Unit, onOpenExternally: () -> Unit, onDownload: () -> Unit,
) {
    val context = LocalContext.current
    val client = remember { MediaClient.get(context).client }
    val model = viewModel { VideoPlayerModel(context.applicationContext, client, url) }
    val activity = LocalView.current.context as? Activity

    var controlsShown by remember { mutableStateOf(true) }
    var touched by remember { mutableIntStateOf(0) }
    var position by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf<Float?>(null) }

    // Hides the controls a while after the last touch, while it plays.
    LaunchedEffect(controlsShown, model.isPlaying, touched, dragging) {
        if (controlsShown && model.isPlaying && dragging == null) {
            delay(3000)
            controlsShown = false
        }
    }
    LaunchedEffect(model.isPlaying, model.isPrepared) {
        while (true) {
            position = model.position
            if (!model.isPlaying) break
            delay(200)
        }
    }
    // Leaving the app pauses it, but turning the phone doesn't.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (activity?.isChangingConfigurations != true) model.pause()
    }
    FullScreen(activity, showsBars = controlsShown, landscape = model.landscape, keepsScreenOn = model.isPlaying)

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        VideoSurface(model)
        Box(Modifier.fillMaxSize().pointerInput(Unit) {
            detectTapGestures(
                onTap = { controlsShown = !controlsShown; touched++ },
                onDoubleTap = { model.fills = !model.fills })
        })
        when {
            model.failed -> Text(stringResource(R.string.video_failed), Modifier.align(Alignment.Center), color = Color.White)
            !model.isPrepared || model.isBuffering ->
                CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
        }
        AnimatedVisibility(controlsShown, Modifier.fillMaxSize(), enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.5f))
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)),
                    verticalAlignment = Alignment.CenterVertically) {
                    AppIconButton(R.drawable.ic_arrow_left, stringResource(R.string.back), onBack, tint = Color.White)
                    Text(title, Modifier.weight(1f).padding(horizontal = 8.dp), color = Color.White, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    AppIconButton(R.drawable.ic_download, stringResource(R.string.audio_download), onDownload, tint = Color.White)
                    AppIconButton(R.drawable.ic_external_link, stringResource(R.string.open_in_other_app), onOpenExternally,
                        tint = Color.White)
                }
                if (model.isPrepared && !model.isBuffering && !model.failed) {
                    IconButton(
                        onClick = { model.toggle(); touched++ },
                        Modifier.align(Alignment.Center).size(64.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)),
                    ) {
                        AppIcon(if (model.isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                            size = 36.dp, tint = Color.White,
                            contentDescription = stringResource(if (model.isPlaying) R.string.audio_pause else R.string.audio_play))
                    }
                }
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.5f))
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                        .padding(start = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val duration = model.duration
                    val shown = dragging?.let { (it * duration).toInt() } ?: position
                    Text(time(shown), color = Color.White, fontSize = 13.sp)
                    Slider(
                        value = dragging ?: if (duration > 0) shown.toFloat() / duration else 0f,
                        onValueChange = { dragging = it },
                        onValueChangeFinished = {
                            dragging?.let { model.seekTo((it * duration).toInt()); position = (it * duration).toInt() }
                            dragging = null
                            touched++
                        },
                        enabled = model.isPrepared && duration > 0,
                        colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White,
                            inactiveTrackColor = Color.White.copy(alpha = 0.3f)),
                        modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                    )
                    Text(if (duration > 0) time(duration) else "-:--", color = Color.White, fontSize = 13.sp)
                    AppIconButton(R.drawable.ic_screen_rotation, stringResource(R.string.rotate_video),
                        onClick = { model.landscape = !model.landscape; touched++ }, tint = Color.White)
                }
            }
        }
    }
}

/** The picture, the whole video centered in the screen, or filling it when [VideoPlayerModel.fills]. */
@Composable
private fun VideoSurface(model: VideoPlayerModel) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val video = model.videoSize
        val size: Pair<Dp, Dp> = if (video.width <= 0 || video.height <= 0) maxWidth to maxHeight else {
            val scaleX = maxWidth / video.width.toFloat()
            val scaleY = maxHeight / video.height.toFloat()
            val scale = if (model.fills) maxOf(scaleX.value, scaleY.value) else minOf(scaleX.value, scaleY.value)
            Dp(video.width * scale) to Dp(video.height * scale)
        }
        Box(Modifier.fillMaxSize().clip(androidx.compose.ui.graphics.RectangleShape), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { context ->
                    TextureView(context).apply {
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) =
                                model.attach(Surface(texture))
                            override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
                            override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                                model.attach(null)
                                return true
                            }
                            override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                        }
                    }
                },
                modifier = Modifier.size(size.first, size.second),
            )
        }
    }
}

/**
 * The player's window: system bars only with the controls, the screen kept on while playing,
 * and turned sideways on request. Leaving the screen puts all of that back, but turning the
 * phone, which makes the screen again, doesn't.
 */
@Composable
private fun FullScreen(activity: Activity?, showsBars: Boolean, landscape: Boolean, keepsScreenOn: Boolean) {
    val view = LocalView.current
    val window = activity?.window ?: return
    val controller = remember(window, view) { WindowCompat.getInsetsController(window, view) }
    LaunchedEffect(showsBars) {
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (showsBars) controller.show(WindowInsetsCompat.Type.systemBars())
        else controller.hide(WindowInsetsCompat.Type.systemBars())
    }
    LaunchedEffect(landscape) {
        activity.requestedOrientation =
            if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
    LaunchedEffect(keepsScreenOn) { view.keepScreenOn = keepsScreenOn }
    DisposableEffect(window) {
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            view.keepScreenOn = false
            if (!activity.isChangingConfigurations) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
}

/** The player, which outlives the screen being made again when the phone turns. */
class VideoPlayerModel(context: Context, client: OkHttpClient, url: String) : ViewModel() {
    private val player = MediaPlayer()
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { change -> if (change < 0) pause() }
        .build()
    private var surface: Surface? = null
    private var ended = false

    var isPrepared by mutableStateOf(false); private set
    var isPlaying by mutableStateOf(false); private set
    var isBuffering by mutableStateOf(false); private set
    var failed by mutableStateOf(false); private set
    /** In milliseconds. */
    var duration by mutableIntStateOf(0); private set
    var videoSize by mutableStateOf(IntSize.Zero); private set
    var fills by mutableStateOf(false)
    var landscape by mutableStateOf(false)

    val position: Int get() = if (isPrepared) runCatching { player.currentPosition }.getOrDefault(0) else 0

    init {
        player.setAudioAttributes(attributes)
        player.setOnPreparedListener {
            isPrepared = true
            duration = it.duration.coerceAtLeast(0)
            play()
        }
        player.setOnVideoSizeChangedListener { _, width, height -> videoSize = IntSize(width, height) }
        player.setOnCompletionListener {
            isPlaying = false
            ended = true
            audioManager.abandonAudioFocusRequest(focus)
        }
        player.setOnInfoListener { _, what, _ ->
            when (what) {
                MediaPlayer.MEDIA_INFO_BUFFERING_START -> isBuffering = true
                MediaPlayer.MEDIA_INFO_BUFFERING_END -> isBuffering = false
            }
            false
        }
        player.setOnErrorListener { _, _, _ ->
            failed = true
            isPlaying = false
            true
        }
        try {
            // Bigger blocks than a preview's, with the next one on its way, to keep up with playing.
            player.setDataSource(HttpMediaSource(client, url, blockSize = 1024 * 1024L, keptBlocks = 12, readAhead = true))
            player.prepareAsync()
        } catch (_: Exception) {
            failed = true
        }
    }

    /** The surface to draw on, new each time the screen is made. A paused video draws its frame again. */
    fun attach(surface: Surface?) {
        this.surface?.release()
        this.surface = surface
        runCatching { player.setSurface(surface) }
        if (surface != null && isPrepared && !isPlaying) runCatching { player.seekTo(player.currentPosition) }
    }

    fun toggle() = if (isPlaying) pause() else play()

    fun play() {
        if (!isPrepared || failed) return
        if (audioManager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        if (ended) {
            player.seekTo(0)
            ended = false
        }
        player.start()
        isPlaying = true
    }

    fun pause() {
        if (!isPlaying) return
        runCatching { player.pause() }
        isPlaying = false
        audioManager.abandonAudioFocusRequest(focus)
    }

    fun seekTo(milliseconds: Int) {
        if (!isPrepared) return
        ended = false
        player.seekTo(milliseconds.coerceIn(0, duration))
    }

    override fun onCleared() {
        player.release()
        surface?.release()
        audioManager.abandonAudioFocusRequest(focus)
    }
}

private fun time(milliseconds: Int): String {
    val seconds = milliseconds / 1000
    return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
        else "%d:%02d".format(seconds / 60, seconds % 60)
}
