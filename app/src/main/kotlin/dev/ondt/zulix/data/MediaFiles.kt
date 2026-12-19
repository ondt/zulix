package dev.ondt.zulix.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.os.Build
import android.util.Log
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes as Media3AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource as Media3DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A file on the web read in blocks with Range requests, for the phone's media classes, which
 * otherwise fetch on their own. Going through [client] keeps uploads behind the same login as
 * images ([UploadAuthInterceptor]), and no login is ever handed to the media classes.
 * Reads stop with an [IOException] after [maxBytes], so a preview can't download a whole film.
 * For playing, [readAhead] fetches the next block while the player reads the current one.
 */
class HttpMediaSource(
    private val client: OkHttpClient,
    private val url: String,
    private val maxBytes: Long = Long.MAX_VALUE,
    private val blockSize: Long = 128 * 1024L,
    private val keptBlocks: Int = 32,
    private val readAhead: Boolean = false,
) : MediaDataSource() {
    private val blocks = object : LinkedHashMap<Long, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>) = size > keptBlocks
    }
    /** -1 while unknown. */
    private var length = -1L
    private var lengthKnown = false
    private var fetched = 0L
    /** The whole file, when the server ignored the Range header and sent it all. */
    private var whole: ByteArray? = null
    private val ahead = if (readAhead) Executors.newSingleThreadExecutor() else null
    private var next: Pair<Long, Future<ByteArray?>>? = null

    /**
     * Why reading last failed, if it did. The media classes only see that a read failed, so
     * this tells a failed download (or [ReadLimitException]) from a file they can't decode.
     */
    @Volatile var failure: IOException? = null
        private set

    @Synchronized
    override fun getSize(): Long {
        if (!lengthKnown) block(0)
        return length
    }

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size <= 0) return 0
        if (getSize() in 0..position) return -1
        val index = position / blockSize
        val block = block(index)
        val within = (position - index * blockSize).toInt()
        val count = minOf(size, block.size - within)
        if (count <= 0) return -1
        System.arraycopy(block, within, buffer, offset, count)
        return count
    }

    @Synchronized
    override fun close() {
        ahead?.shutdownNow()
        blocks.clear()
        whole = null
    }

    private fun block(index: Long): ByteArray {
        whole?.let { all ->
            val start = (index * blockSize).coerceAtMost(all.size.toLong()).toInt()
            return all.copyOfRange(start, minOf(all.size.toLong(), start + blockSize).toInt())
        }
        val block = try {
            blocks[index] ?: takeNext(index) ?: fetch(index)
        } catch (e: IOException) {
            failure = e
            throw e
        }
        fetchNext(index + 1)
        return block
    }

    /** The block [fetchNext] has been getting, once it's here. */
    private fun takeNext(index: Long): ByteArray? {
        val (nextIndex, future) = next ?: return null
        if (nextIndex != index) return null
        next = null
        val bytes = runCatching { future.get() }.getOrNull() ?: return null
        count(bytes.size)
        blocks[index] = bytes
        return bytes
    }

    private fun fetchNext(index: Long) {
        val ahead = ahead ?: return
        if (!lengthKnown || length < 0 || index * blockSize >= length || blocks.containsKey(index)) return
        if (next?.first == index) return
        next?.second?.cancel(true)
        next = index to ahead.submit<ByteArray?> {
            client.newCall(rangeRequest(index)).execute().use { if (it.code == 206) it.body.bytes() else null }
        }
    }

    private fun rangeRequest(index: Long): Request {
        val start = index * blockSize
        return Request.Builder().url(url).header("Range", "bytes=$start-${start + blockSize - 1}").build()
    }

    private fun fetch(index: Long): ByteArray {
        val start = index * blockSize
        client.newCall(rangeRequest(index)).execute().use { response ->
            val body = response.body
            when (response.code) {
                206 -> {
                    val total = response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                    length = total ?: -1L
                    lengthKnown = true
                    val bytes = body.bytes()
                    count(bytes.size)
                    blocks[index] = bytes
                    return bytes
                }
                200 -> {
                    // The server sent the whole file instead: keep it all, if it isn't too big.
                    val declared = body.contentLength()
                    if (declared > maxBytes) throw ReadLimitException()
                    val bytes = body.source().use { source ->
                        source.request(maxBytes.coerceAtMost(Int.MAX_VALUE.toLong()))
                        source.buffer.readByteArray(source.buffer.size.coerceAtMost(maxBytes))
                    }
                    count(bytes.size)
                    length = bytes.size.toLong()
                    lengthKnown = true
                    whole = bytes
                    blocks.clear()
                    return block(index)
                }
                416 -> {
                    lengthKnown = true
                    if (length < 0) length = start
                    return ByteArray(0)
                }
                else -> throw IOException("HTTP ${response.code}")
            }
        }
    }

    private fun count(bytes: Int) {
        fetched += bytes
        if (fetched > maxBytes) throw ReadLimitException()
    }
}

/** Reading would go past [HttpMediaSource]'s or [Media3.sources]'s limit. */
class ReadLimitException : IOException("Read too much for a preview")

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
        val data = if (maxBytes == Long.MAX_VALUE) http else {
            val left = AtomicLong(maxBytes)
            Media3DataSource.Factory { LimitedDataSource(http.createDataSource(), left) }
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
                Media3AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(contentType).build(),
                /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()

    /** Reading stops for good past the limit, instead of being tried again. */
    private object NoRetryPastLimit : DefaultLoadErrorHandlingPolicy() {
        override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
            if (info.exception.isReadLimit()) C.TIME_UNSET else super.getRetryDelayMsFor(info)
    }
}

/** Counts what [source] reads against [left], shared by every read of one file. */
@OptIn(UnstableApi::class)
private class LimitedDataSource(private val source: Media3DataSource, private val left: AtomicLong) : Media3DataSource by source {
    override fun open(dataSpec: DataSpec): Long {
        if (left.get() <= 0) throw ReadLimitException()
        return source.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val allowed = left.get()
        if (allowed <= 0) throw ReadLimitException()
        val read = source.read(buffer, offset, minOf(length.toLong(), allowed).toInt())
        if (read > 0) left.addAndGet(-read.toLong())
        return read
    }
}

private fun Throwable.isReadLimit() = generateSequence(this) { it.cause }.any { it is ReadLimitException }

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
val unsupportedVideos: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

class VideoFrameKeyer : Keyer<VideoFrame> {
    override fun key(data: VideoFrame, options: Options) = "video-frame:${data.url}"
}

/**
 * The phone can't decode this video. The web app hides a video its browser can't play
 * (rendered_markdown.ts adds .video-format-unsupported on the video's error event), and so does
 * Zulix; the link to it stays in the message's text.
 */
class UnsupportedVideoException : Exception("Can't decode the video")

/**
 * Takes the first frame with the phone's [MediaMetadataRetriever], reading only the parts of the
 * video it needs through [client], and keeps it as a small JPEG in the cache folder. What it
 * learns about videos without a frame is kept there too, so they aren't read again: a ".unsupported"
 * file for a video the phone can't decode, a ".none" one for a video with no picture or with the
 * frame too far into the file. A failed download keeps nothing, so it's tried again.
 */
class VideoFrameFetcher(private val data: VideoFrame, private val client: OkHttpClient, private val folder: File) : Fetcher {
    override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
        val name = data.url.encodeUtf8().sha256().hex()
        val file = File(folder, "$name.jpg")
        val unsupported = File(folder, "$name.unsupported")
        val none = File(folder, "$name.none")
        if (unsupported.exists()) {
            unsupportedVideos += data.url
            throw UnsupportedVideoException()
        }
        if (none.exists()) throw IOException("No frame")
        if (!file.exists()) {
            val frame = when (val result = extract()) {
                is Extracted.Frame -> result.bitmap
                Extracted.Unsupported -> {
                    remember(unsupported)
                    unsupportedVideos += data.url
                    throw UnsupportedVideoException()
                }
                Extracted.None -> {
                    remember(none)
                    throw IOException("No frame")
                }
                is Extracted.Failed -> throw result.error
            }
            folder.mkdirs()
            val partial = File(file.path + ".part")
            partial.outputStream().use { frame.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            frame.recycle()
            if (!partial.renameTo(file)) partial.delete()
            trim()
        } else {
            file.setLastModified(System.currentTimeMillis())
        }
        SourceFetchResult(ImageSource(file.toOkioPath(), FileSystem.SYSTEM), "image/jpeg", DataSource.DISK)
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

    private fun extract(): Extracted {
        val retriever = MediaMetadataRetriever()
        val source = HttpMediaSource(client, data.url, MAX_BYTES)
        // A read that failed is the download's fault, whatever the retriever makes of it.
        fun failedRead(): Extracted? = when (val failure = source.failure) {
            null -> null
            is ReadLimitException -> Extracted.None
            else -> Extracted.Failed(failure)
        }
        try {
            retriever.setDataSource(source)
            val frame = if (Build.VERSION.SDK_INT >= 27) {
                retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, MAX_SIDE, MAX_SIDE)
            } else {
                retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let(::scaledDown)
            }
            if (frame != null) return Extracted.Frame(upright(frame, retriever))
            failedRead()?.let { return it }
            // Sound only plays in the web app too, as a box with no picture.
            val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
            return if (hasVideo == "yes") Extracted.Unsupported else Extracted.None
        } catch (e: Exception) {
            // Not the URL: it can carry a token.
            Log.i(TAG, "No frame: ${e.javaClass.simpleName}")
            return failedRead() ?: if (e is IOException) Extracted.Failed(e) else Extracted.Unsupported
        } finally {
            retriever.release()
            source.close()
        }
    }

    private fun scaledDown(frame: Bitmap): Bitmap {
        val scale = MAX_SIDE.toFloat() / maxOf(frame.width, frame.height)
        if (scale >= 1f) return frame
        return Bitmap.createScaledBitmap(frame, (frame.width * scale).toInt().coerceAtLeast(1), (frame.height * scale).toInt().coerceAtLeast(1), true)
            .also { if (it !== frame) frame.recycle() }
    }

    /** Some phones hand back a frame of a portrait video lying on its side. */
    private fun upright(frame: Bitmap, retriever: MediaMetadataRetriever): Bitmap {
        val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return frame
        val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return frame
        if (rotation % 180 == 0 || width == height) return frame
        // Shown turned, the video's sides swap; a frame that still has the stored shape wasn't turned.
        if ((frame.width > frame.height) != (width > height)) return frame
        return Bitmap.createBitmap(frame, 0, 0, frame.width, frame.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
            .also { if (it !== frame) frame.recycle() }
    }

    class Factory(private val client: OkHttpClient, private val folder: File) : Fetcher.Factory<VideoFrame> {
        override fun create(data: VideoFrame, options: Options, imageLoader: ImageLoader) = VideoFrameFetcher(data, client, folder)
    }

    private companion object {
        const val TAG = "VideoFrame"
        const val MAX_SIDE = 720
        const val MAX_FILES = 300
        /** The header and first frame are usually well under this, even with the header at the end. */
        const val MAX_BYTES = 24L * 1024 * 1024
    }
}

/**
 * Plays the audio files in messages, one at a time, for the player the web app shows for them
 * (templates/markdown_audio.hbs). It reads them through [HttpMediaSource], so uploads keep their
 * login and a long file plays to the end, which a short-lived public link wouldn't allow.
 */
@Singleton
class AudioPlayback @Inject constructor(
    @ApplicationContext private val context: Context,
    media: MediaClient,
) {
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
    private var player: MediaPlayer? = null
    private val durations = LruCache<String, Int>(200)
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { change -> if (change < 0) pause() }
        .build()

    /** Where the playing file is, in milliseconds. */
    val position: Int get() = runCatching { player?.currentPosition }.getOrNull() ?: 0

    fun toggle(url: String) {
        val current = _state.value
        val player = player
        when {
            current.url != url || player == null || current.failed -> play(url)
            current.isPreparing -> Unit
            player.isPlaying -> pause()
            else -> start()
        }
    }

    fun seek(url: String, fraction: Float) {
        val current = _state.value
        val player = player ?: return
        if (current.url != url || current.isPreparing || current.duration <= 0) return
        player.seekTo((fraction.coerceIn(0f, 1f) * current.duration).toInt())
    }

    /** How long a file plays, read from its header, without playing it. */
    suspend fun duration(url: String): Int? {
        durations.get(url)?.let { return it }
        return withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(HttpMediaSource(client, url, 4L * 1024 * 1024))
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toIntOrNull()
                    ?.also { durations.put(url, it) }
            } catch (_: Exception) {
                null
            } finally {
                retriever.release()
            }
        }
    }

    private fun play(url: String) {
        release()
        _state.value = State(url = url, isPreparing = true, duration = durations.get(url) ?: 0)
        val player = MediaPlayer()
        this.player = player
        player.setAudioAttributes(attributes)
        player.setOnPreparedListener {
            if (this.player !== it) return@setOnPreparedListener
            durations.put(url, it.duration)
            _state.update { state -> state.copy(isPreparing = false, duration = it.duration.coerceAtLeast(0)) }
            start()
        }
        player.setOnCompletionListener {
            if (this.player !== it) return@setOnCompletionListener
            _state.update { state -> state.copy(isPlaying = false) }
            it.seekTo(0)
            audioManager.abandonAudioFocusRequest(focus)
        }
        player.setOnErrorListener { failed, _, _ ->
            if (this.player === failed) {
                _state.update { state -> state.copy(isPreparing = false, isPlaying = false, failed = true) }
                release(keepState = true)
            }
            true
        }
        try {
            player.setDataSource(HttpMediaSource(client, url))
            player.prepareAsync()
        } catch (e: Exception) {
            _state.update { it.copy(isPreparing = false, failed = true) }
            release(keepState = true)
        }
    }

    private fun start() {
        val player = player ?: return
        if (audioManager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        player.start()
        _state.update { it.copy(isPlaying = true) }
    }

    private fun pause() {
        val player = player ?: return
        if (_state.value.isPreparing) return
        runCatching { player.pause() }
        _state.update { it.copy(isPlaying = false) }
        audioManager.abandonAudioFocusRequest(focus)
    }

    private fun release(keepState: Boolean = false) {
        player?.release()
        player = null
        audioManager.abandonAudioFocusRequest(focus)
        if (!keepState) _state.value = State()
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Access {
        fun audioPlayback(): AudioPlayback
    }

    companion object {
        fun get(context: Context): AudioPlayback =
            EntryPointAccessors.fromApplication(context.applicationContext, Access::class.java).audioPlayback()
    }
}
