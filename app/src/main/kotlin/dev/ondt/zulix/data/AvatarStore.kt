package dev.ondt.zulix.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.SystemClock
import android.util.Log
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.useExistingImageAsPlaceholder
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.SourceFetchResult
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.request.SuccessResult
import coil3.request.crossfade
import coil3.size.Precision
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.ondt.zulix.core.image.SMALL_AVATAR_SIZE
import dev.ondt.zulix.core.image.mediumAvatarUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Path.Companion.toOkioPath
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.ceil
import kotlin.math.max

/**
 * Profile pictures sharper than the server's usual 100 px, for drawing them larger than that. They're
 * made from its 500 px versions, which are fetched only where data is free, once per person. What's
 * kept is a copy as large as the app draws any of them, about 10 to 30 kB instead of up to half a
 * megabyte, in a disk cache of its own, so they push out neither photos nor emoji. On a metered
 * network the copies already on the phone are still used.
 */
@Singleton
class AvatarStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
    okHttpClient: OkHttpClient,
    private val connectivity: AndroidConnectivity,
    @AppScope private val scope: CoroutineScope,
) {
    /** Never with your login: no picture needs it, and Gravatar's aren't even your server's. */
    private val client = okHttpClient.newBuilder().build()
    private val inFlight = ConcurrentHashMap<SharpAvatar, Deferred<Boolean>>()
    private val fetching = Semaphore(PARALLEL)

    /** Pictures that couldn't be had, and when they may be asked for again. */
    private val failed = ConcurrentHashMap<SharpAvatar, Long>()

    val isUnmetered: StateFlow<Boolean> = connectivity.isUnmetered.stateIn(scope, SharingStarted.Eagerly, false)

    /** Reads the copies. Shares the memory cache with the app's usual loader. */
    val loader: ImageLoader by lazy {
        SingletonImageLoader.get(context).let { usual ->
            usual.newBuilder()
                .diskCache {
                    DiskCache.Builder().directory(context.cacheDir.resolve("avatars").toOkioPath()).maxSizeBytes(DISK_CACHE_BYTES).build()
                }
                // Not added to the usual loader's: those end in its own engine, which knows neither of these.
                .components {
                    add(SharpAvatar.Keyer)
                    add(SharpAvatar.Fetcher)
                }
                .build()
        }
    }

    /** The sharp version of the picture at [url], for drawing it [pixels] square, or null if the usual one is enough or all there is. */
    fun sharp(url: String?, pixels: Int): SharpAvatar? {
        if (url == null || pixels <= SMALL_AVATAR_SIZE || mediumAvatarUrl(url) == null) return null
        return SharpAvatar(url, side())
    }

    /**
     * Inexact, so a copy decoded for a larger place serves a smaller one too. The usual picture stays
     * in its place should this one have left memory just before it's drawn.
     */
    fun request(avatar: SharpAvatar, pixels: Int): ImageRequest =
        ImageRequest.Builder(context).data(avatar).size(pixels).precision(Precision.INEXACT).crossfade(false)
            .useExistingImageAsPlaceholder(true).build()

    /** Whether [request] would be answered at once. */
    fun isInMemory(avatar: SharpAvatar, pixels: Int): Boolean {
        val image = loader.memoryCache?.get(MemoryCache.Key(avatar.key))?.image ?: return false
        return minOf(image.width, image.height) >= minOf(pixels, avatar.side) - 1
    }

    /** Brings [avatar] into memory, from the phone or else, where data is free, from the server. False if it can't be had now. */
    suspend fun load(avatar: SharpAvatar, pixels: Int): Boolean {
        if (!isStored(avatar) && !(isUnmetered.value && fetch(avatar))) return false
        return loader.execute(request(avatar, pixels)) is SuccessResult
    }

    suspend fun isStored(avatar: SharpAvatar): Boolean = withContext(Dispatchers.IO) {
        loader.diskCache?.openSnapshot(avatar.key)?.use { true } == true
    }

    /**
     * Fetches the server's picture and stores a copy. It goes on when the caller is gone, such as a row
     * that has scrolled away, as someone's picture is usually wanted again soon.
     */
    suspend fun fetch(avatar: SharpAvatar): Boolean {
        if ((failed[avatar] ?: 0L) > SystemClock.elapsedRealtime()) return false
        return inFlight.computeIfAbsent(avatar) {
            scope.async(start = CoroutineStart.LAZY) {
                try {
                    fetching.withPermit { fetchNow(avatar) }
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Couldn't fetch a profile picture: ${e::class.simpleName}")
                    failed[avatar] = if (e is Missing) Long.MAX_VALUE else SystemClock.elapsedRealtime() + RETRY_MS
                    false
                } finally {
                    inFlight.remove(avatar)
                }
            }
        }.await()
    }

    /** [fetch], only where data is free. */
    suspend fun fetchIfFree(avatar: SharpAvatar): Boolean = connectivity.isUnmetered.first() && fetch(avatar)

    /** Fetches it for the next time, where data is free, without anyone waiting. */
    fun fetchAhead(avatar: SharpAvatar) {
        scope.launch { fetchIfFree(avatar) }
    }

    private suspend fun fetchNow(avatar: SharpAvatar) {
        if (isStored(avatar)) return
        val bytes = runInterruptible(Dispatchers.IO) {
            client.newCall(Request.Builder().url(mediumAvatarUrl(avatar.url)!!).build()).execute().use { response ->
                if (response.code in 400..499) throw Missing()
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val source = response.body.source()
                if (source.request(MAX_DOWNLOAD_BYTES + 1)) throw Missing()
                source.buffer.readByteArray()
            }
        }
        val copy = withContext(Dispatchers.Default) { copy(bytes, avatar.side) }
        withContext(Dispatchers.IO) { write(avatar.key, copy) }
    }

    private fun copy(bytes: ByteArray, side: Int): ByteArray {
        val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw Missing()
        if (minOf(picture.width, picture.height) <= side) return bytes
        val square = resizeBicubic(picture, side, crop = true)
        // Generated pictures are a few flat colors: tiny without loss, and with it their edges would smear.
        if (Build.VERSION.SDK_INT < 30) {
            @Suppress("DEPRECATION")
            return square.encoded(Bitmap.CompressFormat.WEBP, LOSSY_QUALITY)
        }
        return square.encoded(Bitmap.CompressFormat.WEBP_LOSSLESS, 100).takeIf { it.size <= LOSSLESS_BYTES }
            ?: square.encoded(Bitmap.CompressFormat.WEBP_LOSSY, LOSSY_QUALITY)
    }

    private fun Bitmap.encoded(format: Bitmap.CompressFormat, quality: Int): ByteArray =
        ByteArrayOutputStream().also { compress(format, quality, it) }.toByteArray()

    /** With no metadata: [SharpAvatar.Fetcher] reads it. */
    private fun write(key: String, bytes: ByteArray) {
        val cache = loader.diskCache ?: throw IOException("No disk cache")
        val editor = cache.openEditor(key) ?: throw IOException("Being written")
        try {
            cache.fileSystem.write(editor.data) { write(bytes) }
            cache.fileSystem.write(editor.metadata) { }
            editor.commit()
        } catch (e: Exception) {
            editor.abort()
            throw e
        }
    }

    /** The largest a profile picture is drawn on this phone, in the app or in a notification. */
    private fun side(): Int = max(NOTIFICATION_PIXELS, ceil(LARGEST_DP * context.resources.displayMetrics.density).toInt())

    /** The server has no such picture, or none the phone can use. */
    private class Missing : IOException()

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Access {
        fun avatars(): AvatarStore
    }

    companion object {
        private const val TAG = "AvatarStore"

        /** A notification's picture: 48 dp on the densest screens. */
        const val NOTIFICATION_PIXELS = 192

        /** Your own at the top of the settings. */
        private const val LARGEST_DP = 56
        private const val PARALLEL = 4
        private const val RETRY_MS = 10 * 60 * 1000L
        private const val MAX_DOWNLOAD_BYTES = 4L * 1024 * 1024
        private const val LOSSLESS_BYTES = 24 * 1024
        private const val LOSSY_QUALITY = 92

        /** Some two to four thousand people. */
        private const val DISK_CACHE_BYTES = 48L * 1024 * 1024

        @Volatile private var store: AvatarStore? = null

        fun get(context: Context): AvatarStore = store
            ?: EntryPointAccessors.fromApplication(context.applicationContext, Access::class.java).avatars().also { store = it }
    }
}

/** The copy, [side] px square, that [AvatarStore] keeps of the picture whose usual version is at [url]. Read from the phone only. */
data class SharpAvatar(val url: String, val side: Int) {
    val key get() = "avatar:$side:$url"

    private class Gone : IOException("No stored copy")

    object Keyer : coil3.key.Keyer<SharpAvatar> {
        override fun key(data: SharpAvatar, options: Options) = data.key
    }

    object Fetcher : coil3.fetch.Fetcher.Factory<SharpAvatar> {
        override fun create(data: SharpAvatar, options: Options, imageLoader: ImageLoader) = object : coil3.fetch.Fetcher {
            override suspend fun fetch(): SourceFetchResult {
                val cache = imageLoader.diskCache ?: throw Gone()
                val snapshot = cache.openSnapshot(data.key) ?: throw Gone()
                return SourceFetchResult(ImageSource(snapshot.data, cache.fileSystem, data.key, snapshot), null, DataSource.DISK)
            }
        }
    }
}
