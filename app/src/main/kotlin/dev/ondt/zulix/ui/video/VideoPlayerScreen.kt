@file:OptIn(UnstableApi::class)

package dev.ondt.zulix.ui.video

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import dev.ondt.zulix.R
import dev.ondt.zulix.data.Media3
import dev.ondt.zulix.data.MediaClient
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ChoiceMenu
import dev.ondt.zulix.ui.components.FadeVisibility
import dev.ondt.zulix.ui.components.hiddenBarsBehavior
import dev.ondt.zulix.ui.components.rememberBarEdges
import dev.ondt.zulix.ui.components.rememberHeldName
import dev.ondt.zulix.ui.image.ViewerButton
import dev.ondt.zulix.ui.playerLength
import dev.ondt.zulix.ui.playerTime
import dev.ondt.zulix.ui.theme.OnPicture
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import kotlin.math.roundToInt

/**
 * Plays an uploaded or linked video file, where the web app opens it in its lightbox: a player
 * with the video's own controls, its title, and Open, Share and Download (lightbox.ts display_video,
 * templates/lightbox_overlay.hbs). It plays with Media3's ExoPlayer, reading the file through the
 * app's own client ([Media3.sources]), so uploads keep their login and can play to the end.
 *
 * A tap shows or hides the controls, which hide by themselves while playing. A double tap
 * switches between the whole video and the video filling the screen. The rotate button turns
 * the screen sideways for a wide video, as a browser's full screen does on a phone.
 */
@Composable
fun VideoPlayerScreen(
    url: String,
    title: String,
    onBack: () -> Unit,
    onOpenExternally: () -> Unit,
    onDownload: () -> Unit,
    onShare: () -> Unit,
) {
    val context = LocalContext.current
    val client = remember { MediaClient.get(context).client }
    val model = viewModel { VideoPlayerModel(context.applicationContext, client, url) }
    val activity = LocalView.current.context as? Activity

    var controlsShown by remember { mutableStateOf(true) }
    var touched by remember { mutableIntStateOf(0) }
    var position by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    var choosesSpeed by remember { mutableStateOf(false) }

    // Hides the controls a while after the last touch, while it plays.
    LaunchedEffect(controlsShown, model.isPlaying, touched, dragging, choosesSpeed) {
        if (controlsShown && model.isPlaying && dragging == null && !choosesSpeed) {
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
    // With the bars showing, Open in another app is there for a video that won't play.
    LaunchedEffect(model.failed) { if (model.failed) controlsShown = true }
    FullScreen(activity, showsBars = controlsShown, landscape = model.landscape, keepsScreenOn = model.isPlaying)

    val isOnBarEdge = rememberBarEdges()
    Box(Modifier.fillMaxSize().background(OnPicture.behind)) {
        VideoSurface(model)
        Box(
            Modifier.fillMaxSize().pointerInput(isOnBarEdge) {
                // Taps count also when the finger has moved, so a swipe that shows the hidden bars is taken from them.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (controlsShown || !isOnBarEdge(down.position, size)) return@awaitEachGesture
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val moved = event.changes.any { (it.position - down.position).getDistance() > viewConfiguration.touchSlop }
                        if (moved) event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            }.pointerInput(Unit) {
                detectTapGestures(
                    onTap = {
                        controlsShown = !controlsShown
                        touched++
                    },
                    onDoubleTap = { model.fills = !model.fills },
                )
            },
        )
        when {
            model.failed -> Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.video_failed), color = OnPicture.text)
                TextButton(onOpenExternally) { Text(stringResource(R.string.open_in_other_app), color = OnPicture.text) }
            }

            !model.isPrepared || model.isBuffering ->
                CircularProgressIndicator(Modifier.align(Alignment.Center), color = OnPicture.text)
        }
        FadeVisibility(controlsShown, Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().background(OnPicture.bar)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ViewerButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.back), onBack)
                    Text(
                        title,
                        Modifier.weight(1f).padding(horizontal = 8.dp),
                        color = OnPicture.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ViewerButton(R.drawable.ic_symbol_download, stringResource(R.string.audio_download), onDownload)
                    ViewerButton(R.drawable.ic_symbol_share, stringResource(R.string.file_share), onShare)
                    ViewerButton(
                        R.drawable.ic_symbol_open_in_new,
                        stringResource(R.string.open_in_other_app),
                        onOpenExternally,
                    )
                }
                if (model.isPrepared && !model.isBuffering && !model.failed) {
                    val label = stringResource(if (model.isPlaying) R.string.audio_pause else R.string.audio_play)
                    val name = rememberHeldName()
                    IconButton(
                        onClick = {
                            model.toggle()
                            touched++
                        },
                        Modifier.align(Alignment.Center).size(64.dp).clip(CircleShape).background(OnPicture.bar).then(
                            name.hold(),
                        ),
                    ) {
                        AppIcon(
                            if (model.isPlaying) R.drawable.ic_symbol_pause_filled else R.drawable.ic_symbol_play_arrow_filled,
                            size = 36.dp,
                            tint = OnPicture.text,
                            contentDescription = label,
                        )
                        name.Tooltip(label, 64.dp)
                    }
                }
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(OnPicture.bar)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                        .padding(start = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val duration = model.duration
                    val shown = dragging?.let { (it * duration).toInt() } ?: position
                    Text(playerTime(shown), color = OnPicture.text, fontSize = 12.sp)
                    Slider(
                        value = dragging ?: if (duration > 0) shown.toFloat() / duration else 0f,
                        onValueChange = { dragging = it },
                        onValueChangeFinished = {
                            dragging?.let {
                                model.seekTo((it * duration).toInt())
                                position = (it * duration).toInt()
                            }
                            dragging = null
                            touched++
                        },
                        enabled = model.isPrepared && duration > 0,
                        colors = SliderDefaults.colors(
                            thumbColor = OnPicture.text,
                            activeTrackColor = OnPicture.text,
                            inactiveTrackColor = OnPicture.track,
                        ),
                        modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                    )
                    Text(if (duration > 0) playerLength(duration) else "-:--", color = OnPicture.text, fontSize = 12.sp)
                    SpeedButton(model.speed, model::playAt, choosesSpeed) { choosesSpeed = it }
                    ViewerButton(
                        R.drawable.ic_symbol_screen_rotation,
                        stringResource(R.string.rotate_video),
                        onClick = {
                            model.landscape = !model.landscape
                            touched++
                        },
                    )
                }
            }
        }
    }
}

/** How fast the video plays, and the choice of it. */
@Composable
private fun SpeedButton(speed: Float, onChoose: (Float) -> Unit, isOpen: Boolean, onOpen: (Boolean) -> Unit) = Box {
    val label = stringResource(R.string.video_speed)
    TextButton({ onOpen(true) }, Modifier.semantics { contentDescription = label }) {
        Text(speedText(speed), color = OnPicture.text, maxLines = 1)
    }
    ChoiceMenu(isOpen, { onOpen(false) }, Speeds.map { it to speedText(it) }, speed, onChoose)
}

private val Speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

private fun speedText(speed: Float) = "${speed.toString().removeSuffix(".0")}×"

/** The picture, the whole video centered in the screen, or filling it when [VideoPlayerModel.fills]. */
@Composable
private fun VideoSurface(model: VideoPlayerModel) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val video = model.videoSize
        val size: Pair<Dp, Dp> = if (video.width <= 0 || video.height <= 0) {
            maxWidth to maxHeight
        } else {
            val scaleX = maxWidth / video.width.toFloat()
            val scaleY = maxHeight / video.height.toFloat()
            val scale = if (model.fills) maxOf(scaleX.value, scaleY.value) else minOf(scaleX.value, scaleY.value)
            Dp(video.width * scale) to Dp(video.height * scale)
        }
        Box(Modifier.fillMaxSize().clip(androidx.compose.ui.graphics.RectangleShape), contentAlignment = Alignment.Center) {
            // A TextureView, which is clipped and drawn like the rest of the screen when filling it.
            PlayerSurface(model.player, Modifier.size(size.first, size.second), surfaceType = SURFACE_TYPE_TEXTURE_VIEW)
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
    val behavior = hiddenBarsBehavior()
    LaunchedEffect(showsBars, behavior) {
        controller.systemBarsBehavior = behavior
        if (showsBars) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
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

/**
 * The player, which outlives the screen being made again when the phone turns. Media3 takes the
 * audio focus while it plays, and pauses when another app takes it.
 */
class VideoPlayerModel(context: Context, client: OkHttpClient, url: String) : ViewModel() {
    val player = Media3.player(context, client, C.AUDIO_CONTENT_TYPE_MOVIE)

    var isPrepared by mutableStateOf(false)
        private set

    /** Playing or about to, once it has what it needs. */
    var isPlaying by mutableStateOf(false)
        private set
    var isBuffering by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    /** In milliseconds. */
    var duration by mutableIntStateOf(0)
        private set
    var videoSize by mutableStateOf(IntSize.Zero)
        private set
    var fills by mutableStateOf(false)
    var landscape by mutableStateOf(false)

    var speed by mutableFloatStateOf(1f)
        private set

    fun playAt(speed: Float) {
        this.speed = speed
        player.setPlaybackSpeed(speed)
    }

    val position: Int get() = if (isPrepared) player.currentPosition.toInt() else 0

    init {
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = sync()

            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0 && size.height > 0) {
                    videoSize = IntSize((size.width * size.pixelWidthHeightRatio).roundToInt(), size.height)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                // The code only: the message can hold the address.
                Log.i(TAG, "Couldn't play: ${error.errorCodeName}")
                failed = true
            }
        })
        player.setMediaItem(MediaItem.fromUri(url))
        player.playWhenReady = true
        player.prepare()
    }

    private fun sync() {
        val state = player.playbackState
        if (state == Player.STATE_READY) isPrepared = true
        isBuffering = isPrepared && state == Player.STATE_BUFFERING
        isPlaying = player.playWhenReady && player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
            (state == Player.STATE_READY || state == Player.STATE_BUFFERING)
        player.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.let { duration = it.toInt() }
    }

    fun toggle() = if (isPlaying) pause() else play()

    fun play() {
        if (!isPrepared || failed) return
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        player.play()
    }

    fun pause() = player.pause()

    fun seekTo(milliseconds: Int) {
        if (!isPrepared) return
        player.seekTo(milliseconds.coerceIn(0, duration).toLong())
    }

    override fun onCleared() = player.release()

    private companion object {
        const val TAG = "VideoPlayer"
    }
}
