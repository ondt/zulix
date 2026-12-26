package dev.ondt.zulix.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.util.LruCache
import android.util.TypedValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.useExistingImageAsPlaceholder
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.SourceFetchResult
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.request.allowConversionToBitmap
import coil3.request.crossfade
import coil3.request.transformations
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size
import coil3.transform.Transformation
import dev.ondt.zulix.core.image.EmojiOriginals
import dev.ondt.zulix.core.image.OriginalRecord
import dev.ondt.zulix.core.image.resizePremultiplied
import dev.ondt.zulix.core.model.Emojiset
import dev.ondt.zulix.ui.components.FirstShown
import dev.ondt.zulix.ui.components.untilShown
import okio.Path.Companion.toOkioPath
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Where emoji pictures come from: Google's set at 128 px (its flags and the octopus at 160 px) and
 * Twitter's at 160 px come with the app (made by tools/generate-bundled-emoji.py), and the server's
 * pictures are kept in a disk cache of their own, so that photos and avatars, which fill the app's
 * usual cache, never push them out.
 */
object EmojiImages {
    @Volatile private var loader: ImageLoader? = null

    @Volatile private var bundled: Map<String, Set<String>>? = null

    /**
     * Loads emoji from the server, and the copies made from custom emoji uploads ([OriginalEmoji]),
     * which are kept in its disk cache. Shares the memory cache with the app's usual loader.
     */
    fun loader(context: Context): ImageLoader = loader ?: synchronized(this) {
        // Its own components stay as they are: adding to those of the built loader, which end in that
        // loader's engine, would load everything with that one and its disk cache.
        loader ?: SingletonImageLoader.get(context).newBuilder()
            .diskCache {
                DiskCache.Builder().directory(context.applicationContext.cacheDir.resolve("emoji").toOkioPath())
                    .maxSizeBytes(DISK_CACHE_BYTES).build()
            }
            .build().also { loader = it }
    }

    /**
     * For each set that comes with the app, by key, the codes of the standard emoji it has a picture for.
     * They're read from a list, because AssetManager.list() on folders this large holds the lock of all the
     * app's resources for tens of milliseconds, and the first screen waits for it.
     */
    fun bundled(context: Context): Map<String, Set<String>> = bundled ?: synchronized(this) {
        bundled ?: SETS.associateWith { set ->
            context.assets.open("$FOLDER/$set.txt").bufferedReader().useLines { it.toHashSet() }
        }.also { bundled = it }
    }

    fun bundledUrl(set: String, code: String) = "file:///android_asset/$FOLDER/$set/$code.webp"

    fun isBundled(url: String) = url.startsWith("file:///android_asset/$FOLDER/")

    private val pictures = LruCache<Pair<String, Int>, ImageBitmap>(MOST_PICTURES)

    /** What [picture] made lately. */
    fun loadedPicture(url: String, pixels: Int): ImageBitmap? = pictures[url to pixels]

    /** The picture at [url], one of [bundledUrl], scaled as [EmojiResize] does. For where it has to be there at once. */
    fun picture(context: Context, url: String, pixels: Int): ImageBitmap = loadedPicture(url, pixels) ?: run {
        val input = context.assets.open(url.removePrefix("file:///android_asset/")).use(BitmapFactory::decodeStream)
        resizeBicubic(input, pixels).asImageBitmap().also { pictures.put(url to pixels, it) }
    }

    /** Each about 20 kB. */
    private const val MOST_PICTURES = 128

    const val FOLDER = "emoji"
    private val SETS = listOf(Emojiset.GOOGLE, "twitter")

    /**
     * What to draw an emoji from, best first: for a custom emoji ([customUrl], its server copy) drawn
     * above 64 px, the copy made from its upload if there is one ([original]), then the pictures that
     * come with the app, then the server's. Made in this one place, as is [request], so that a picture
     * loaded ahead of time is the one a cell asks for, and is found in the memory cache.
     */
    fun candidates(context: Context, urls: List<String>, customUrl: String?, original: OriginalRecord?, pixels: Int): List<Any> {
        val stored = (original as? OriginalRecord.Ready)?.takeIf { customUrl != null && EmojiOriginals.uses(it, pixels) }
        return listOfNotNull(stored?.let { OriginalEmoji(customUrl!!, it.stored, it.isAnimated) }) +
            Emojiset.bundledFirst(urls, bundled(context), ::bundledUrl)
    }

    /**
     * The request for [data] (one of [candidates]) drawn [pixels] square: the key holds the size and
     * the transformation. Animated pictures stay animated and aren't transformed: an animated upload
     * is decoded at about the drawn size instead, fitted into the square like the server's copy.
     */
    fun request(context: Context, data: Any, pixels: Int, shown: FirstShown? = null): ImageRequest {
        val isAnimated = data is OriginalEmoji && data.isAnimated
        return ImageRequest.Builder(context).data(data).untilShown(shown)
            // Not a size to decode at for the rest: the decoder would scale with a coarse filter.
            .size(if (isAnimated && pixels > 0) Size(pixels, pixels) else Size.ORIGINAL)
            .scale(if (isAnimated) Scale.FIT else Scale.FILL).precision(Precision.INEXACT)
            // Animated ones only get it when the phone has animations off and the first frame is drawn.
            .apply { if (pixels > 0) transformations(EmojiResize(pixels, fit = isAnimated)) }
            .allowConversionToBitmap(false)
            // The server's copy stays until the upload's is read.
            .useExistingImageAsPlaceholder(data is OriginalEmoji)
            .crossfade(false).build()
    }

    /** A message of only emoji has text this large, and its emoji are [EMOJI_EM] of it (web app: .emoji-only). */
    const val EMOJI_ONLY_SP = 32f

    /** An emoji in text, relative to the text's size (web app: 1.4286em, 20px on 14px text). */
    const val EMOJI_EM = 1.4286f

    /** The emoji in the picker's name popup. */
    const val NAME_POPUP_DP = 32f

    /**
     * The most pixels any emoji is drawn across on this phone: in a message of only emoji, at the
     * phone's font size (Android 14's nonlinear font scaling included) and screen density.
     */
    fun largestDrawnPixels(context: Context): Int {
        val metrics = context.resources.displayMetrics
        val emojiOnly = EMOJI_EM * TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, EMOJI_ONLY_SP, metrics)
        return ceil(max(emojiOnly, PICKER_DP * metrics.density)).toInt()
    }

    /** The side of an emoji in the emoji picker, custom ones included, in dp. */
    const val PICKER_DP = 36f

    /** The same among the quick reactions, in a message's menu and in its settings. */
    const val QUICK_REACTION_DP = 32f

    /** The picker's cells are at least this wide, beside margins of [PICKER_MARGIN_DP]. */
    const val PICKER_MIN_CELL_DP = 52f
    const val PICKER_MARGIN_DP = 8f

    /** Frequently used shows at most this many rows. */
    const val PICKER_FREQUENT_ROWS = 4

    /** The picker's columns at [widthDp] wide: 7 on a 411 dp wide phone. */
    fun pickerColumns(widthDp: Float): Int = ((widthDp - 2 * PICKER_MARGIN_DP) / PICKER_MIN_CELL_DP).toInt().coerceAtLeast(1)

    /** The same for this screen, in a sheet no wider than Material's 640 dp. */
    fun pickerColumns(context: Context): Int = pickerColumns(minOf(context.resources.configuration.screenWidthDp.toFloat(), 640f))

    /** [dp] in pixels, as a layout rounds it. */
    fun pixels(context: Context, dp: Float): Int = (dp * context.resources.displayMetrics.density).roundToInt()

    /**
     * The server's pictures, and a copy of each custom emoji's upload: about 20 to 60 kB still (192 px
     * lossless), up to 1 MB animated. Some thousand custom emoji fit.
     */
    private const val DISK_CACHE_BYTES = 192L * 1024 * 1024
}

/**
 * A custom emoji's upload, as stored by [EmojiOriginalStore]: still ones made [stored] px square,
 * animated ones as they were uploaded. Read from the emoji disk cache only, never the network, so
 * only [EmojiImages.loader] finds it.
 */
data class OriginalEmoji(val url: String, val stored: Int, val isAnimated: Boolean) {
    /** Its copy has gone from the disk cache, so it's fetched again. */
    class Gone(url: String) : IOException("No stored copy of $url")

    object Keyer : coil3.key.Keyer<OriginalEmoji> {
        override fun key(data: OriginalEmoji, options: Options) = EmojiOriginals.diskKey(data.url, data.stored)
    }

    object Fetcher : coil3.fetch.Fetcher.Factory<OriginalEmoji> {
        override fun create(data: OriginalEmoji, options: Options, imageLoader: ImageLoader) = object : coil3.fetch.Fetcher {
            override suspend fun fetch(): SourceFetchResult {
                val cache = imageLoader.diskCache ?: throw Gone(data.url)
                val key = EmojiOriginals.diskKey(data.url, data.stored)
                val snapshot = cache.openSnapshot(key) ?: throw Gone(data.url)
                return SourceFetchResult(ImageSource(snapshot.data, cache.fileSystem, key, snapshot), null, DataSource.DISK)
            }
        }
    }
}

/**
 * Scales an emoji to exactly [pixels] square with a bicubic filter, so that the screen draws it
 * pixel for pixel. Drawn scaled, it would get the screen's bilinear filter, which blurs a picture
 * it makes larger and leaves jagged edges on one it makes much smaller. With [fit], a picture that
 * isn't square is fitted into the square and padded with transparency, as the server pads animated emoji.
 */
class EmojiResize(private val pixels: Int, private val fit: Boolean = false) : Transformation() {
    override val cacheKey = "emoji-$pixels" + if (fit) "-fit" else ""

    override suspend fun transform(input: Bitmap, size: Size): Bitmap = resizeBicubic(input, pixels, fit = fit)
}

/**
 * [input] scaled to [pixels] square: stretched, or its middle square with [crop] (as the server crops
 * still emoji), or fitted inside with [fit].
 */
fun resizeBicubic(input: Bitmap, pixels: Int, crop: Boolean = false, fit: Boolean = false): Bitmap {
    var source = if (input.config == Bitmap.Config.ARGB_8888) input else input.copy(Bitmap.Config.ARGB_8888, false)
    if (crop && source.width != source.height) {
        val side = minOf(source.width, source.height)
        source = Bitmap.createBitmap(source, (source.width - side) / 2, (source.height - side) / 2, side, side)
    }
    val longer = maxOf(source.width, source.height)
    val width = if (fit) maxOf(1, (source.width.toLong() * pixels / longer).toInt()) else pixels
    val height = if (fit) maxOf(1, (source.height.toLong() * pixels / longer).toInt()) else pixels
    if (source.width == pixels && source.height == pixels) return source
    if (source.rowBytes != source.width * 4) source = source.copy(Bitmap.Config.ARGB_8888, false)
    // The raw pixels, which unlike getPixels() keep their premultiplied alpha.
    val from = ByteBuffer.allocate(source.byteCount).also { source.copyPixelsToBuffer(it) }.array()
    val resized = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
        copyPixelsFromBuffer(ByteBuffer.wrap(resizePremultiplied(from, source.width, source.height, width, height)))
    }
    if (width == pixels && height == pixels) return resized
    return Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888).apply {
        Canvas(this).drawBitmap(resized, ((pixels - width) / 2).toFloat(), ((pixels - height) / 2).toFloat(), null)
    }
}
