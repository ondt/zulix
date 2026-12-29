package dev.ondt.zulix.data

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.inspector.MetadataRetriever
import androidx.media3.inspector.frame.FrameExtractor
import coil3.ImageLoader
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import coil3.decode.DataSource as CoilDataSource

/**
 * The pieces of AndroidX Media3 that the players and the frame reader share. Media3 reads files
 * through the app's own [OkHttpClient], so uploads keep the same login as images
 * ([UploadAuthInterceptor]) and no login is ever handed to the media classes. Its extractors are
 * also more forgiving than the phone's own: they play some files that the
 * phone's MediaPlayer refuses.
 */
@OptIn(UnstableApi::class)
object Media3 {
    /**
     * Reads a file in a message, the way a browser plays a video or audio element's file. Past
     * [maxBytes] in all, reading stops with a [ReadLimitException], so a preview can't download
     * a whole film.
     */
    fun sources(client: OkHttpClient, maxBytes: Long = Long.MAX_VALUE): MediaSource.Factory {
        val http = OkHttpDataSource.Factory(client)
        val data = if (maxBytes == Long.MAX_VALUE) {
            http
        } else {
            val left = AtomicLong(maxBytes)
            DataSource.Factory { LimitedDataSource(http.createDataSource(), left) }
        }
        // Constant bitrate seeking gives MP3 and AAC files without an index a length and a working bar.
        val extractors = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)
        return ProgressiveMediaSource.Factory(data, extractors).setLoadErrorHandlingPolicy(NoRetryPastLimit)
    }

    /**
     * A player for files in messages. It takes the audio focus while playing and gives it back
     * when paused, and pauses when headphones are unplugged. A decoder that fails to start hands
     * over to the next one, often the phone's software decoder.
     */
    fun player(context: Context, client: OkHttpClient, contentType: Int): ExoPlayer =
        ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true))
            .setMediaSourceFactory(sources(client))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(contentType).build(),
                /* handleAudioFocus = */
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()

    /** Reading stops for good past the limit, instead of being tried again. */
    private object NoRetryPastLimit : DefaultLoadErrorHandlingPolicy() {
        override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
            if (info.exception.isReadLimit()) C.TIME_UNSET else super.getRetryDelayMsFor(info)
    }
}

/**
 * Counts what [source] reads against [left], shared by every read of one file. The player reads ahead as fast as it can, on a fast
 * network a megabyte before it has decoded a frame that needs a fifth of that. So it pauses after each [PAUSE_EVERY].
 */
@OptIn(UnstableApi::class)
private class LimitedDataSource(private val source: DataSource, private val left: AtomicLong) : DataSource by source {
    override fun open(dataSpec: DataSpec): Long {
        if (left.get() <= 0) throw ReadLimitException()
        return source.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val allowed = left.get()
        if (allowed <= 0) throw ReadLimitException()
        val read = source.read(buffer, offset, minOf(length.toLong(), allowed).toInt())
        if (read <= 0) return read
        left.addAndGet(-read.toLong())
        sincePause += read
        if (sincePause >= PAUSE_EVERY) {
            sincePause = 0
            try {
                Thread.sleep(PAUSE_MILLIS)
            } catch (_: InterruptedException) {
                throw InterruptedIOException()
            }
        }
        return read
    }

    private var sincePause = 0

    private companion object {
        const val PAUSE_EVERY = 256 * 1024
        const val PAUSE_MILLIS = 100L
    }
}

/** Reading would go past the limit given to [Media3.sources]. */
class ReadLimitException : IOException("Read too much for a preview")

private fun Throwable.isReadLimit() = generateSequence(this) { it.cause }.any { it is ReadLimitException }

/**
 * Waits for [this] without cancelling it when the waiting is cancelled. Media3's frame extractor
 * works through one request at a time, and a request cancelled halfway would hold up the rest.
 */
private suspend fun <T> ListenableFuture<T>.awaitDetached(): T = suspendCancellableCoroutine { waiting ->
    val future = this
    future.addListener({
        try {
            waiting.resume(Futures.getDone(future))
        } catch (e: ExecutionException) {
            waiting.resumeWithException(e.cause ?: e)
        } catch (e: Exception) {
            waiting.resumeWithException(e)
        }
    }, MoreExecutors.directExecutor())
}

/** The app's HTTP client with the upload login ([UploadAuthInterceptor]), for media read outside Coil. */
@Singleton
class MediaClient @Inject constructor(okHttp: OkHttpClient, uploadAuth: UploadAuthInterceptor) {
    val client: OkHttpClient = okHttp.newBuilder().addInterceptor(uploadAuth).build()

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Access {
        fun mediaClient(): MediaClient
    }

    companion object {
        fun get(context: Context): MediaClient =
            EntryPointAccessors.fromApplication(context.applicationContext, Access::class.java).mediaClient()
    }
}

/**
 * What Coil loads to show a video's first frame, the way the web app's video previews show it
 * (rendered_markdown.css .message_inline_video). The server makes no picture for videos.
 */
data class VideoFrame(val url: String)

/** Videos this phone can't decode, as learned since the app started; see [UnsupportedVideoException]. */
val unsupportedVideos: MutableSet<String> = ConcurrentHashMap.newKeySet()

class VideoFrameKeyer : Keyer<VideoFrame> {
    override fun key(data: VideoFrame, options: Options) = "video-frame:${data.url}"
}

/**
 * The phone can't decode this video. The web app hides a video its browser can't play
 * (rendered_markdown.ts adds .video-format-unsupported on the video's error event), and so does
 * Zulix; the link to it stays in the message's text.
 */
class UnsupportedVideoException : Exception("Can't decode the video")

/** A video without a picture, or with one too far into the file. */
class NoFrameException : IOException("No frame")

/** The server refused to give a video, with status [code]. */
class VideoRefusedException(val code: Int) : IOException("HTTP $code")

/**
 * Takes the first frame with Media3, reading only the parts of the video it needs through
 * [client], and keeps it as a small JPEG in the cache folder. What it learns about videos without
 * a frame is kept there too, so they aren't read again: a ".undecodable" file for a video Media3
 * can't read or this phone can't decode, a ".noframe" one for a video with no picture or with the
 * frame too far into the file. A failed download keeps nothing, so it's tried again.
 */
@OptIn(UnstableApi::class)
class VideoFrameFetcher(
    private val data: VideoFrame,
    private val options: Options,
    private val context: Context,
    private val client: OkHttpClient,
    private val folder: File,
    private val legacyMarkersCleared: AtomicBoolean,
) : Fetcher {
    /** A message and the media viewer may want the same one at once: the second waits, and finds it kept. */
    override suspend fun fetch(): FetchResult = underWay.getOrPut(data.url, ::Mutex).withLock { fetchAlone() }

    private suspend fun fetchAlone(): FetchResult {
        val name = data.url.encodeUtf8().sha256().hex()
        val file = File(folder, "$name.jpg")
        val unsupported = File(folder, "$name.undecodable")
        val none = File(folder, "$name.noframe")
        val (cached, isUnsupported, isNone) = withContext(Dispatchers.IO) {
            clearLegacyMarkers()
            Triple(file.exists(), unsupported.exists(), none.exists())
        }
        if (isUnsupported) {
            unsupportedVideos += data.url
            throw UnsupportedVideoException()
        }
        if (isNone) throw NoFrameException()
        if (!cached && !options.networkCachePolicy.readEnabled) throw IOException("Not kept yet")
        if (!cached) {
            val frame = when (val result = extract()) {
                is Extracted.Frame -> result.bitmap

                Extracted.Unsupported -> {
                    withContext(Dispatchers.IO) { remember(unsupported) }
                    unsupportedVideos += data.url
                    throw UnsupportedVideoException()
                }

                Extracted.None -> {
                    withContext(Dispatchers.IO) { remember(none) }
                    throw NoFrameException()
                }

                is Extracted.Failed -> throw result.error
            }
            withContext(Dispatchers.IO) {
                folder.mkdirs()
                val partial = File(file.path + ".part")
                partial.outputStream().use { frame.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                frame.recycle()
                if (!partial.renameTo(file)) partial.delete()
                trim()
            }
        } else {
            withContext(Dispatchers.IO) { file.setLastModified(System.currentTimeMillis()) }
        }
        return SourceFetchResult(ImageSource(file.toOkioPath(), FileSystem.SYSTEM), "image/jpeg", CoilDataSource.DISK)
    }

    /**
     * Until 0.25.5 the phone's own reader decided which videos had no frame, and refused some
     * that play everywhere else. What it decided is forgotten once; the frames it took are kept.
     */
    private fun clearLegacyMarkers() {
        if (!legacyMarkersCleared.compareAndSet(false, true)) return
        folder.listFiles { file -> file.name.endsWith(".unsupported") || file.name.endsWith(".none") }
            ?.forEach { it.delete() }
    }

    private fun remember(marker: File) {
        folder.mkdirs()
        runCatching { marker.createNewFile() }
        trim()
    }

    /** Keeps the folder to the most recently shown frames. */
    private fun trim() {
        val files = folder.listFiles { file -> !file.name.endsWith(".part") } ?: return
        if (files.size <= MAX_FILES) return
        files.sortedBy { it.lastModified() }.take(files.size - MAX_FILES).forEach { it.delete() }
    }

    private sealed interface Extracted {
        class Frame(val bitmap: Bitmap) : Extracted
        data object Unsupported : Extracted
        data object None : Extracted
        class Failed(val error: IOException) : Extracted
    }

    private suspend fun extract(): Extracted {
        val item = MediaItem.fromUri(data.url)
        // First the header, to know there's a picture this phone has a decoder for: the frame
        // extractor would wait forever for a picture it can't decode.
        val video = try {
            MetadataRetriever.Builder(context, item).setMediaSourceFactory(Media3.sources(client, MAX_BYTES)).build().use {
                val groups = it.retrieveTrackGroups().awaitDetached()
                (0 until groups.length).map(groups::get).firstOrNull { group -> group.type == C.TRACK_TYPE_VIDEO }?.getFormat(0)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return failure(e)
        }
        // Sound only plays in the web app too, as a box with no picture.
        video ?: return Extracted.None
        if (!hasDecoder(video)) return Extracted.Unsupported
        return try {
            FrameExtractor.Builder(context, item)
                .setMediaSourceFactory(Media3.sources(client, MAX_BYTES))
                .setSeekParameters(SeekParameters.CLOSEST_SYNC)
                .setEffects(listOfNotNull(downscaling(video)))
                .build()
                .use { extractor -> withTimeout(TIMEOUT_MS) { extractor.getFrame(0).awaitDetached() } }
                .let { Extracted.Frame(scaledDown(it.bitmap)) }
        } catch (e: TimeoutCancellationException) {
            Extracted.Failed(IOException("Took too long"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure(e)
        }
    }

    private fun hasDecoder(format: Format): Boolean {
        if (format.sampleMimeType == null) return false
        return runCatching {
            MediaCodecUtil.getDecoderInfosSoftMatch(MediaCodecSelector.DEFAULT, format, false, false).isNotEmpty()
        }.getOrDefault(true)
    }

    /** Has the frame made no bigger than [MAX_SIDE] while it's drawn, rather than afterwards. */
    private fun downscaling(format: Format): Presentation? {
        val turned = format.rotationDegrees % 180 != 0
        val width = if (turned) format.height else format.width
        val height = if (turned) format.width else format.height
        if (width <= 0 || height <= 0 || maxOf(width, height) <= MAX_SIDE) return null
        return Presentation.createForHeight((height.toLong() * MAX_SIDE / maxOf(width, height)).toInt().coerceAtLeast(2))
    }

    /** What a failure says about the video: only a failed download is tried again. */
    private fun failure(e: Exception): Extracted {
        // Not the message, nor the URL: either can carry a token.
        Log.i(TAG, "No frame: ${e.javaClass.simpleName} ${(e as? PlaybackException)?.errorCodeName.orEmpty()}")
        if (e.isReadLimit()) return Extracted.None
        val refused =
            generateSequence<Throwable>(e) { it.cause }.firstNotNullOfOrNull { it as? HttpDataSource.InvalidResponseCodeException }
        if (refused != null) return Extracted.Failed(VideoRefusedException(refused.responseCode))
        return when (e) {
            is PlaybackException -> when (e.errorCode) {
                PlaybackException.ERROR_CODE_TIMEOUT,
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED,
                -> Extracted.Failed(IOException(e.errorCodeName))

                in 2000..2999 -> Extracted.Failed(IOException(e.errorCodeName))

                in 3000..4999 -> Extracted.Unsupported

                else -> Extracted.None
            }

            is ParserException -> Extracted.Unsupported

            is IOException -> Extracted.Failed(e)

            // The extractor's ways of saying there is no picture to take.
            is IllegalArgumentException -> Extracted.None

            else -> if (e.message?.startsWith("Reached end of stream") == true) {
                Extracted.None
            } else {
                Extracted.Failed(IOException(e.javaClass.simpleName))
            }
        }
    }

    private fun scaledDown(frame: Bitmap): Bitmap {
        val scale = MAX_SIDE.toFloat() / maxOf(frame.width, frame.height)
        if (scale >= 1f) return frame
        return Bitmap.createScaledBitmap(
            frame,
            (frame.width * scale).toInt().coerceAtLeast(1),
            (frame.height * scale).toInt().coerceAtLeast(1),
            true,
        )
            .also { if (it !== frame) frame.recycle() }
    }

    class Factory(context: Context, private val client: OkHttpClient, private val folder: File) : Fetcher.Factory<VideoFrame> {
        private val context = context.applicationContext
        private val legacyMarkersCleared = AtomicBoolean(false)
        override fun create(data: VideoFrame, options: Options, imageLoader: ImageLoader) =
            VideoFrameFetcher(data, options, context, client, folder, legacyMarkersCleared)
    }

    companion object {
        private const val TAG = "VideoFrame"
        private const val MAX_SIDE = 720
        private val underWay = ConcurrentHashMap<String, Mutex>()
        const val MAX_FILES = 300

        fun folder(context: Context) = File(context.cacheDir, "video_frames")

        /** The header and first frame are usually well under this, even with the header at the end. */
        private const val MAX_BYTES = 24L * 1024 * 1024
        private const val TIMEOUT_MS = 60_000L
    }
}

/**
 * Plays the audio files in messages, one at a time, for the player the web app shows for them
 * (templates/markdown_audio.hbs). It plays with Media3, reading through the app's own client
 * ([Media3.sources]), so uploads keep their login and a long file plays to the end, which a
 * short-lived public link wouldn't allow. Used from the main thread only.
 */
@OptIn(UnstableApi::class)
@Singleton
class AudioPlayback @Inject constructor(@ApplicationContext private val context: Context, media: MediaClient) {
    data class State(
        val url: String? = null,
        val isPreparing: Boolean = false,
        val isPlaying: Boolean = false,
        /** In milliseconds, 0 while unknown. */
        val duration: Int = 0,
        val failed: Boolean = false,
    )

    private val client = media.client
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    /** Made on the first play, and kept for the next files. */
    private var player: ExoPlayer? = null
    private val durations = LruCache<String, Int>(200)

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = sync(player)

        override fun onPlayerError(error: PlaybackException) {
            Log.i(TAG, "Couldn't play: ${error.errorCodeName}")
            _state.update { it.copy(isPreparing = false, isPlaying = false, failed = true) }
        }
    }

    /** Where the playing file is, in milliseconds. */
    val position: Int get() = if (_state.value.url == null) 0 else player?.currentPosition?.toInt() ?: 0

    fun toggle(url: String) {
        val current = _state.value
        val player = player
        when {
            current.url != url || player == null || current.failed -> play(url)
            current.isPreparing -> Unit
            player.playWhenReady -> player.pause()
            else -> player.play()
        }
    }

    fun seek(url: String, fraction: Float) {
        val current = _state.value
        val player = player ?: return
        if (current.url != url || current.isPreparing || current.duration <= 0) return
        player.seekTo((fraction.coerceIn(0f, 1f) * current.duration).toLong())
    }

    fun stop() {
        _state.value = State()
        player?.run {
            stop()
            clearMediaItems()
        }
    }

    /** How long a file plays, read from its header, without playing it. */
    suspend fun duration(url: String): Int? {
        durations.get(url)?.let { return it }
        return try {
            MetadataRetriever.Builder(context, MediaItem.fromUri(url))
                .setMediaSourceFactory(Media3.sources(client, 4L * 1024 * 1024)).build().use { retriever ->
                    val micros = retriever.retrieveDurationUs().awaitDetached()
                    if (micros == C.TIME_UNSET || micros <= 0) {
                        null
                    } else {
                        (micros / 1000).toInt().also { durations.put(url, it) }
                    }
                }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun play(url: String) {
        val player = player ?: Media3.player(context, client, C.AUDIO_CONTENT_TYPE_MUSIC).also {
            it.addListener(listener)
            player = it
        }
        _state.value = State(url = url, isPreparing = true, duration = durations.get(url) ?: 0)
        player.setMediaItem(MediaItem.fromUri(url))
        player.playWhenReady = true
        player.prepare()
    }

    private fun sync(player: Player) {
        val url = _state.value.url ?: return
        if (_state.value.failed) return
        val playbackState = player.playbackState
        if (playbackState == Player.STATE_ENDED) {
            // Back to the start, ready to play again.
            player.pause()
            player.seekTo(0)
            return
        }
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.toInt()
        duration?.let { durations.put(url, it) }
        _state.update {
            it.copy(
                isPreparing = it.isPreparing && playbackState != Player.STATE_READY,
                isPlaying = player.playWhenReady && player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
                    (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING),
                duration = duration ?: it.duration,
            )
        }
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Access {
        fun audioPlayback(): AudioPlayback
    }

    companion object {
        private const val TAG = "AudioPlayback"

        fun get(context: Context): AudioPlayback =
            EntryPointAccessors.fromApplication(context.applicationContext, Access::class.java).audioPlayback()
    }
}
