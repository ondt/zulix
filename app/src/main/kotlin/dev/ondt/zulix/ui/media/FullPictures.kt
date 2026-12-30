package dev.ondt.zulix.ui.media

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.IntSize
import coil3.BitmapImage
import coil3.Image
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.decode.BitmapFactoryDecoder
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import coil3.size.Scale
import dev.ondt.zulix.core.content.MediaKind
import dev.ondt.zulix.data.DownloadProgress
import dev.ondt.zulix.ui.ViewerMedia
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The full pictures shown over the pages while the [Filmstrip] is moved, by their addresses: those loaded so far, by their pages or as
 * the strip rested under the finger ([load]). They stay in Coil's memory cache, where the page finds them once the strip has stopped
 * there, except for a moving one, which the page reads from the disk cache. Used from the main thread only.
 */
@Stable
internal class FullPictures(private val context: PlatformContext, private val loader: ImageLoader) {
    private class Known(val inMemory: MemoryCache.Key, val width: Int, val isStillOfMoving: Boolean)

    private class Loading(val url: String)

    private val known = mutableStateMapOf<String, Known>()

    /** The last one loaded here, which the memory cache may have no room for. */
    private var latest by mutableStateOf<Pair<String, Image>?>(null)
    private var running by mutableStateOf<Loading?>(null)

    /** The one that loads here now. */
    val loading get() = running?.url

    /** Whether the one at [url] was loaded. */
    fun has(url: String) = url in known

    /** Whether the one at [url] moves, and only its first frame is here. */
    fun isStillOfMoving(url: String) = known[url]?.isStillOfMoving == true

    /** The one at [url], if it's still in memory. */
    fun of(url: String): Image? {
        latest?.takeIf { it.first == url }?.let { return it.second }
        val full = known[url] ?: return null
        // A picture without a thumbnail is in the strip under the same key, only smaller.
        return loader.memoryCache?.get(full.inMemory)?.image?.takeIf { it.width >= full.width }
    }

    /** The page has loaded the one at [url]. A moving one isn't kept, as it would play. */
    fun add(url: String, result: SuccessResult) {
        if (result.image is BitmapImage) add(url, result, isStillOfMoving = false)
    }

    private fun add(url: String, result: SuccessResult, isStillOfMoving: Boolean) {
        result.memoryCacheKey?.let { known[url] = Known(it, result.image.width, isStillOfMoving) }
    }

    /**
     * Loads the picture of [media] at [url] for a page with [room], as the page itself would, unless it's here already. Of a moving
     * one, only the first frame is shown, and of a video file too. Other sites' videos have nothing more to load than their small
     * picture.
     */
    suspend fun load(media: ViewerMedia, url: String, room: IntSize) {
        if (of(url) != null) return
        val data = when (media.kind) {
            MediaKind.IMAGE -> url
            MediaKind.VIDEO -> media.smallPicture() ?: return
            MediaKind.YOUTUBE, MediaKind.EMBED_VIDEO -> return
        }
        // What the page's AsyncImage asks for, whose scale is FILL for any ContentScale of our own: then the page takes this one.
        val request = ImageRequest.Builder(context).data(data).size(room.width, room.height).scale(Scale.FILL)
            .precision(Precision.INEXACT).build()
        val downloads = DownloadProgress.watch(url)
        val own = Loading(url)
        running = own
        var isDone = false
        try {
            // A page's download goes on after the page has given it up, and then the file is in the disk cache.
            if (downloads.first() != null) {
                downloads.first { it == null }
                withTimeoutOrNull(KEEP_MILLIS) { snapshotFlow { has(url) }.first { it } }
                if (of(url) != null) return
            }
            coroutineScope {
                // Only watched downloads are counted, and the page may come to show this one's progress.
                val progress = launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        downloads.collect {}
                    } finally {
                        // Here, as the request itself only notices once the download is over.
                        if (!isDone) DownloadProgress.cancel(url)
                    }
                }
                var result = loader.execute(request)
                val moves = result is SuccessResult && result.image !is BitmapImage
                if (moves) result = loader.execute(request.still(url))
                isDone = true
                progress.cancel()
                if (result is SuccessResult) {
                    latest = url to result.image
                    add(url, result, moves)
                }
            }
        } finally {
            // One that was cancelled may end after the next has begun.
            if (running === own) running = null
        }
    }

    /** The first frame, from the file just downloaded. Under a key of its own, or the page would find it instead of the moving one. */
    private fun ImageRequest.still(url: String) = newBuilder().decoderFactory(BitmapFactoryDecoder.Factory())
        .memoryCacheKey("$url#still").networkCachePolicy(CachePolicy.DISABLED).build()

    private companion object {
        /** From the last byte of a page's download until it's in the disk cache for sure. */
        const val KEEP_MILLIS = 200L
    }
}
