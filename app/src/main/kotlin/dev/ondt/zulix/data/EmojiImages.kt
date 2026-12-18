package dev.ondt.zulix.data

import android.content.Context
import android.graphics.Bitmap
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.request.ImageRequest
import coil3.request.allowConversionToBitmap
import coil3.request.crossfade
import coil3.request.transformations
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size
import coil3.transform.Transformation
import dev.ondt.zulix.core.image.resizePremultiplied
import dev.ondt.zulix.core.model.Emojiset
import okio.Path.Companion.toOkioPath
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/**
 * Where emoji pictures come from: Google's set at 128 px and Twitter's at 160 px come with the app
 * (made by tools/generate-bundled-emoji.py), and the server's pictures are kept in a disk cache of
 * their own, so that photos and avatars, which fill the app's usual cache, never push them out.
 */
object EmojiImages {
    @Volatile private var loader: ImageLoader? = null
    @Volatile private var bundled: Map<String, Set<String>>? = null

    /** Loads emoji from the server. Shares the memory cache with the app's usual loader. */
    fun loader(context: Context): ImageLoader = loader ?: synchronized(this) {
        loader ?: SingletonImageLoader.get(context).newBuilder()
            .diskCache {
                DiskCache.Builder().directory(context.applicationContext.cacheDir.resolve("emoji").toOkioPath())
                    .maxSizeBytes(DISK_CACHE_BYTES).build()
            }
            .build().also { loader = it }
    }

    /** For each set that comes with the app, by key, the codes of the standard emoji it has a picture for. */
    fun bundled(context: Context): Map<String, Set<String>> = bundled ?: synchronized(this) {
        bundled ?: SETS.associateWith { set ->
            context.assets.list("$FOLDER/$set").orEmpty().mapTo(HashSet()) { it.removeSuffix(".webp") } as Set<String>
        }.also { bundled = it }
    }

    fun bundledUrl(set: String, code: String) = "file:///android_asset/$FOLDER/$set/$code.webp"

    private const val FOLDER = "emoji"
    private val SETS = listOf(Emojiset.GOOGLE, "twitter")

    /**
     * The request for [url] drawn [pixels] square, made in this one place so that a picture loaded
     * ahead of time is found in the memory cache when it's shown: the key holds the size and the
     * transformation. [isOriginal] is for a custom emoji's upload, which can be huge.
     */
    fun request(context: Context, url: String, pixels: Int, isOriginal: Boolean = false): ImageRequest =
        ImageRequest.Builder(context).data(url)
            // An upload is decoded near the size it's drawn at. The rest are small.
            .size(if (isOriginal && pixels > 0) Size(pixels, pixels) else Size.ORIGINAL)
            .scale(Scale.FILL).precision(Precision.INEXACT)
            .apply { if (pixels > 0) transformations(EmojiResize(pixels, crop = isOriginal)) }
            // Animated ones stay animated, and aren't resized.
            .allowConversionToBitmap(false)
            .crossfade(false).build()

    /** The side of an emoji in the emoji picker, in dp. */
    const val PICKER_DP = 28f

    /** The same in pixels, as the picker's layout rounds it. */
    fun pickerPixels(context: Context): Int = (PICKER_DP * context.resources.displayMetrics.density).roundToInt()

    /** Every set's pictures and a few thousand custom emoji fit many times over. */
    private const val DISK_CACHE_BYTES = 96L * 1024 * 1024
}

/**
 * Scales an emoji to exactly [pixels] square with a bicubic filter, so that the screen draws it
 * pixel for pixel. Drawn scaled, it would get the screen's bilinear filter, which blurs a picture
 * it makes larger and leaves jagged edges on one it makes much smaller. With [crop], a picture
 * that isn't square loses its sides or top and bottom, as the server crops custom emoji.
 */
class EmojiResize(private val pixels: Int, private val crop: Boolean = false) : Transformation() {
    override val cacheKey = "emoji-$pixels" + if (crop) "-cropped" else ""

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        var source = if (input.config == Bitmap.Config.ARGB_8888) input else input.copy(Bitmap.Config.ARGB_8888, false)
        if (crop && source.width != source.height) {
            val side = minOf(source.width, source.height)
            source = Bitmap.createBitmap(source, (source.width - side) / 2, (source.height - side) / 2, side, side)
        }
        if (source.width == pixels && source.height == pixels) return source
        if (source.rowBytes != source.width * 4) source = source.copy(Bitmap.Config.ARGB_8888, false)
        // The raw pixels, which unlike getPixels() keep their premultiplied alpha.
        val from = ByteBuffer.allocate(source.byteCount).also { source.copyPixelsToBuffer(it) }.array()
        val resized = resizePremultiplied(from, source.width, source.height, pixels, pixels)
        return Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888).apply {
            copyPixelsFromBuffer(ByteBuffer.wrap(resized))
        }
    }
}
