@file:OptIn(UnstableApi::class)

package dev.ondt.zulix.ui.media

import android.content.Context
import android.content.pm.ActivityInfo
import android.util.Log
import androidx.activity.compose.LocalActivity
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.YOUTUBE_PREVIEW_HEIGHT
import dev.ondt.zulix.core.content.YOUTUBE_PREVIEW_WIDTH
import dev.ondt.zulix.core.content.previewSources
import dev.ondt.zulix.data.Media3
import dev.ondt.zulix.ui.ViewerMedia
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ChoiceMenu
import dev.ondt.zulix.ui.components.FadeVisibility
import dev.ondt.zulix.ui.components.rememberHeldName
import dev.ondt.zulix.ui.content.LargerPicture
import dev.ondt.zulix.ui.media.ViewerButton
import dev.ondt.zulix.ui.playerLength
import dev.ondt.zulix.ui.playerTime
import dev.ondt.zulix.ui.theme.OnPicture
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import kotlin.math.roundToInt

/**
 * A video in the viewer. Its first frame, or a site's picture of it, has a play button until it plays: a video file plays here
 * ([playback]), a site's opens in its app or the browser ([onPlay]). A video too high for the room between the bars has the whole page while it plays, with the bars over it. Any
 * other stays where it is, also as the bars go. A double tap
 * switches between the whole video and the video filling the screen.
 */
@Composable
internal fun VideoPage(
    media: ViewerMedia,
    pageKey: String,
    place: Place,
    playback: VideoPlayback,
    isCurrent: () -> Boolean,
    frame: ViewerFrame,
    barsShown: Boolean,
    /** Whether it's about to play by itself, so it needs no play button. */
    startsSoon: Boolean,
    fallbackAspect: Float?,
    onPlay: () -> Unit,
    onOpenExternally: () -> Unit,
    onAspect: (Float) -> Unit,
    onPicture: (MemoryCache.Key) -> Unit,
    /** Something shows now, or never will. */
    onReady: () -> Unit,
) {
    val isPlayer = playback.key == pageKey
    val hasVideo = isPlayer && playback.hasPicture
    val motion = MaterialTheme.motionScheme
    var pictureAspect by remember(media) { mutableStateOf(fallbackAspect) }
    val videoSize = playback.videoSize.takeIf { isPlayer && it.width > 0 && it.height > 0 }
    val aspect = videoSize?.let { it.width.toFloat() / it.height } ?: pictureAspect
    LaunchedEffect(aspect) { aspect?.let(onAspect) }
    val density = LocalDensity.current
    // Whether the bars don't cover any of it even when it's as large as the page allows.
    val isClear = aspect != null && with(density) {
        val page = place.page.toSize()
        val insets = frame.insets
        val top = insets.getTop(this) + frame.topBar.toPx()
        val bottom = insets.getBottom(this) + frame.bottomBar.toPx()
        val sides = insets.getLeft(this, LayoutDirection.Ltr) + insets.getRight(this, LayoutDirection.Ltr)
        val whole = fit(Size(aspect, 1f), page).size
        whole.height <= page.height - top - bottom && whole.width <= page.width - sides
    }
    val takesPage = hasVideo && (playback.fills || !isClear)
    val whole = animateFloatAsState(if (takesPage) 1f else 0f, motion.defaultSpatialSpec(), label = "whole page")
    val share = { (if (isClear) 1f else frame.bars.value.coerceIn(0f, 1f)) * (1f - whole.value) }
    SideEffect { place.picture = fit(aspect?.let { Size(it, 1f) } ?: Size.Unspecified, place.room.toSize()).size }
    // Clipped, as a video that fills the page is larger.
    Box(Modifier.fillMaxSize().clipToBounds()) {
        PagePicture(
            frame,
            place,
            media.title.ifEmpty { stringResource(R.string.video) },
            { Zoom() },
            isCurrent,
            onDoubleTap = { if (hasVideo) playback.fills = !playback.fills },
            share = share,
        ) {
            if (!hasVideo) {
                Poster(media, onAspect = { pictureAspect = it }, onPicture, onReady)
            }
            val player = playback.player
            if (isPlayer && player != null) VideoSurface(player, playback, place)
        }
        Box(
            Modifier.fillMaxSize().room(frame, null, share).graphicsLayer { alpha = frame.barsFade() * (frame.morph?.progress ?: 1f) },
            Alignment.Center,
        ) {
            when {
                !isPlayer -> if (!startsSoon) RoundButton(isPlaying = false, onPlay)

                playback.failed -> Column(
                    Modifier
                        .padding(24.dp)
                        .clip(MaterialTheme.shapes.large)
                        .background(OnPicture.bar)
                        .padding(start = 24.dp, top = 24.dp, end = 24.dp, bottom = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(R.string.video_failed), color = OnPicture.text)
                    TextButton(onOpenExternally) { Text(stringResource(R.string.open_in_other_app), color = OnPicture.text) }
                }

                !playback.isPrepared || playback.isBuffering -> CircularProgressIndicator(color = OnPicture.text)

                else -> FadeVisibility(barsShown) { RoundButton(playback.isPlaying, playback::toggle) }
            }
        }
    }
}

/** What shows of [media] until it plays: what messages show of it. */
@Composable
private fun Poster(media: ViewerMedia, onAspect: (Float) -> Unit, onPicture: (MemoryCache.Key) -> Unit, onReady: () -> Unit) {
    val context = LocalPlatformContext.current
    val server = media.thumbnail ?: return LaunchedEffect(Unit) { onReady() }
    val youTubeId = media.youTubeId
    if (youTubeId != null) {
        LaunchedEffect(Unit) { onAspect(YOUTUBE_PREVIEW_WIDTH.toFloat() / YOUTUBE_PREVIEW_HEIGHT) }
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            LargerPicture(
                remember(youTubeId, server) { previewSources(youTubeId, server) },
                Modifier.aspectRatio(YOUTUBE_PREVIEW_WIDTH.toFloat() / YOUTUBE_PREVIEW_HEIGHT),
                onShown = onReady,
            )
        }
        return
    }
    AsyncImage(
        remember(media, context) { ImageRequest.Builder(context).data(media.smallPicture()).crossfade(false).build() },
        contentDescription = null,
        Modifier.fillMaxSize(),
        contentScale = WholePixelFit,
        onSuccess = { state ->
            val image = state.result.image
            if (image.width > 0 && image.height > 0) onAspect(image.width.toFloat() / image.height)
            state.result.memoryCacheKey?.let(onPicture)
            onReady()
        },
        onError = { onReady() },
    )
}

@Composable
private fun RoundButton(isPlaying: Boolean, onClick: () -> Unit) {
    val label = stringResource(if (isPlaying) R.string.audio_pause else R.string.play_video)
    val name = rememberHeldName()
    IconButton(onClick, Modifier.size(64.dp).clip(CircleShape).background(OnPicture.bar).then(name.hold())) {
        AppIcon(
            if (isPlaying) R.drawable.ic_symbol_pause_filled else R.drawable.ic_symbol_play_arrow_filled,
            size = 36.dp,
            tint = OnPicture.text,
            contentDescription = label,
        )
        name.Tooltip(label, 64.dp)
    }
}

/** The same without being a button, for a picture that stands in for the page. */
@Composable
internal fun PlayMark() = Box(Modifier.size(64.dp).clip(CircleShape).background(OnPicture.bar), Alignment.Center) {
    AppIcon(R.drawable.ic_symbol_play_arrow_filled, size = 36.dp, tint = OnPicture.text)
}

/** The video's own controls: where it is, how fast it plays, and turning the screen. */
@Composable
internal fun PlaybackControls(playback: VideoPlayback, modifier: Modifier = Modifier) {
    var position by remember { mutableIntStateOf(playback.position) }
    LaunchedEffect(playback.isPlaying, playback.isPrepared, playback.key) {
        while (true) {
            position = playback.position
            if (!playback.isPlaying) break
            delay(200)
        }
    }
    Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        val duration = playback.duration
        val dragging = playback.seeksTo
        val shown = dragging?.let { (it * duration).toInt() } ?: position
        Text(playerTime(shown), color = OnPicture.text, style = MaterialTheme.typography.bodySmall)
        Slider(
            value = dragging ?: if (duration > 0) (shown.toFloat() / duration).coerceIn(0f, 1f) else 0f,
            onValueChange = { playback.seeksTo = it },
            onValueChangeFinished = {
                playback.seeksTo?.let {
                    playback.seekTo((it * duration).toInt())
                    position = (it * duration).toInt()
                }
                playback.seeksTo = null
            },
            enabled = playback.isPrepared && duration > 0,
            colors = SliderDefaults.colors(
                thumbColor = OnPicture.text,
                activeTrackColor = OnPicture.text,
                inactiveTrackColor = OnPicture.track,
            ),
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
        )
        Text(if (duration > 0) playerLength(duration) else "-:--", color = OnPicture.text, style = MaterialTheme.typography.bodySmall)
        SpeedButton(playback.speed, playback::playAt, playback.choosesSpeed) { playback.choosesSpeed = it }
        ViewerButton(
            R.drawable.ic_symbol_screen_rotation,
            stringResource(R.string.rotate_video),
            { playback.landscape = !playback.landscape },
        )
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

/**
 * The playing picture, in the middle of its room, or filling the page when [VideoPlayback.fills]. It's always laid out as large as
 * the whole video is on the page, and only drawn smaller or larger, as its decoder would have to follow every other size.
 */
@Composable
private fun BoxScope.VideoSurface(player: Player, playback: VideoPlayback, place: Place) {
    val filled = animateFloatAsState(if (playback.fills) 1f else 0f, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "fills")
    // A TextureView, which is drawn and moved like the rest of the screen.
    PlayerSurface(
        player,
        Modifier.align(Alignment.Center).layout { measurable, constraints ->
            val room = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
            val page = place.page.toSize()
            val video = playback.videoSize.toSize().takeIf { it.width > 0f && it.height > 0f } ?: page
            val whole = fit(video, page).size
            val placeable = measurable.measure(Constraints.fixed(whole.width.roundToInt(), whole.height.roundToInt()))
            layout(constraints.maxWidth, constraints.maxHeight) {
                placeable.placeWithLayer((constraints.maxWidth - placeable.width) / 2, (constraints.maxHeight - placeable.height) / 2) {
                    val fits = if (whole.width > 0f) fit(video, room).width / whole.width else 1f
                    val fills = if (whole.width > 0f) maxOf(page.width / whole.width, page.height / whole.height) else 1f
                    scaleX = fits * lerp(1f, fills, filled.value)
                    scaleY = scaleX
                }
            }
        },
        surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
    )
}

/**
 * The window while a video plays: the screen stays on, and is turned sideways on request, as a browser's full screen does on a
 * phone. Leaving the viewer puts both back, but turning the phone, which makes the screen again, doesn't.
 */
@Composable
internal fun VideoWindow(playback: VideoPlayback) {
    val view = LocalView.current
    val activity = LocalActivity.current
    LaunchedEffect(playback.landscape) {
        activity?.requestedOrientation =
            if (playback.landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
    LaunchedEffect(playback.isPlaying) { view.keepScreenOn = playback.isPlaying }
    // Leaving the app pauses it, but turning the phone doesn't.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) playback.pause() }
    DisposableEffect(playback) {
        onDispose {
            view.keepScreenOn = false
            if (activity?.isChangingConfigurations != true) {
                playback.stop()
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }
}

/**
 * The viewer's one player, which there is only while a video is played, and which outlives the screen being made again when the
 * phone turns. Media3's ExoPlayer reads the file through the app's own client ([Media3.sources]), so uploads keep their login and can play to
 * the end. It takes the audio focus while it plays, and pauses when another app takes it.
 */
internal class VideoPlayback(private val context: Context, private val client: OkHttpClient) : ViewModel() {
    /** The item in the viewer that's played, or null. */
    var key by mutableStateOf<String?>(null)
        private set
    var player by mutableStateOf<ExoPlayer?>(null)
        private set
    var isPrepared by mutableStateOf(false)
        private set

    /** Whether the player has drawn something yet. */
    var hasPicture by mutableStateOf(false)
        private set

    /** Playing or about to, once it has what it needs. */
    var isPlaying by mutableStateOf(false)
        private set
    var isBuffering by mutableStateOf(false)
        private set
    var hasEnded by mutableStateOf(false)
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

    /** Where the slider is held, of the whole length. */
    var seeksTo by mutableStateOf<Float?>(null)
    var choosesSpeed by mutableStateOf(false)

    /** Whether the video the viewer opened from has started, which it does by itself only once, not again as the phone turns. */
    var hasStarted = false
        private set

    val position: Int get() = player?.takeIf { isPrepared }?.currentPosition?.toInt() ?: 0

    /** Plays the file at [url], which is the item with [key]. It goes on where the small window had it ([FloatingVideo]). */
    fun start(key: String, url: String) {
        stop()
        hasStarted = true
        this.key = key
        val back = FloatingVideo.takeBack(url)
        if (back != null) {
            back.addListener(Listener(back).also { listener = it })
            player = back
            speed = back.playbackParameters.speed
            back.videoSize.let { if (it.width > 0 && it.height > 0) videoSize = it.shown() }
            sync(back)
            return
        }
        player = Media3.player(context, client, C.AUDIO_CONTENT_TYPE_MOVIE).also {
            it.addListener(Listener(it).also { mine -> listener = mine })
            it.setMediaItem(MediaItem.fromUri(url))
            it.playWhenReady = true
            it.prepare()
        }
    }

    /** Gives the player away as it is, or null if it doesn't play yet. */
    fun handOver(): ExoPlayer? {
        val given = player?.takeIf { hasPicture && !failed } ?: return null
        listener?.let(given::removeListener)
        player = null
        stop()
        return given
    }

    /** Ends the player and frees its decoder. */
    fun stop() {
        val last = player
        player = null
        listener = null
        last?.release()
        key = null
        isPrepared = false
        hasPicture = false
        isPlaying = false
        isBuffering = false
        hasEnded = false
        failed = false
        duration = 0
        videoSize = IntSize.Zero
        fills = false
        landscape = false
        speed = 1f
        seeksTo = null
        choosesSpeed = false
    }

    private var listener: Listener? = null

    private fun VideoSize.shown() = IntSize((width * pixelWidthHeightRatio).roundToInt(), height)

    private inner class Listener(private val from: Player) : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (this@VideoPlayback.player === from) sync(player)
        }

        override fun onVideoSizeChanged(size: VideoSize) {
            if (player === from && size.width > 0 && size.height > 0) {
                videoSize = size.shown()
            }
        }

        override fun onRenderedFirstFrame() {
            if (player === from) hasPicture = true
        }

        override fun onPlayerError(error: PlaybackException) {
            // The code only: the message can hold the address.
            Log.i(TAG, "Couldn't play: ${error.errorCodeName}")
            if (player === from) failed = true
        }
    }

    private fun sync(player: Player) {
        val state = player.playbackState
        if (state == Player.STATE_READY) isPrepared = true
        isBuffering = isPrepared && state == Player.STATE_BUFFERING
        hasEnded = state == Player.STATE_ENDED
        isPlaying = player.playWhenReady && player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
            (state == Player.STATE_READY || state == Player.STATE_BUFFERING)
        player.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.let { duration = it.toInt() }
    }

    fun playAt(speed: Float) {
        this.speed = speed
        player?.setPlaybackSpeed(speed)
    }

    fun toggle() = if (isPlaying) pause() else play()

    private fun play() {
        val player = player
        if (player == null || !isPrepared || failed) return
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        player.play()
    }

    fun pause() {
        player?.pause()
    }

    fun seekTo(milliseconds: Int) {
        if (isPrepared) player?.seekTo(milliseconds.coerceIn(0, duration).toLong())
    }

    override fun onCleared() = stop()

    private companion object {
        const val TAG = "VideoPlayback"
    }
}
