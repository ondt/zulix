package dev.ondt.zulix.ui.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.ScaleFactor
import androidx.exifinterface.media.ExifInterface
import coil3.ImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Decodes parts of a picture from its [file][open], for the media viewer to show what's on the
 * screen in full detail however large the picture is, without ever holding all of it.
 *
 * Positions are in the pixels of the picture as it's shown. The file may hold it turned or
 * mirrored, as cameras do, which [toShown] undoes.
 */
internal class PictureParts private constructor(private val decoder: BitmapRegionDecoder, exif: ExifInterface) {
    /** From the file's pixels to the shown picture's. */
    private val toShown = Matrix().apply {
        if (exif.isFlipped) postScale(-1f, 1f)
        postRotate(exif.rotationDegrees.toFloat())
        val turned = RectF(0f, 0f, decoder.width.toFloat(), decoder.height.toFloat()).also(::mapRect)
        postTranslate(-turned.left, -turned.top)
    }
    private val toFile = Matrix().also { check(toShown.invert(it)) }

    val size: Size =
        RectF(0f, 0f, decoder.width.toFloat(), decoder.height.toFloat()).also(toShown::mapRect).let { Size(it.width(), it.height()) }

    /**
     * What shows [visible], with [density] of the picture's pixels to one of the screen's, and some
     * around it for the next small move. Null if it can't be decoded. Call it on [thread].
     */
    fun decode(visible: RectF, density: Float): PicturePart? {
        val sample = sampleFor(density)
        val pixels = visible.width() * visible.height() / (sample * sample)
        val margin = ((sqrt(PART_PIXELS / pixels) - 1) / 2).coerceIn(0f, MAX_MARGIN)
        val wanted = RectF(visible).apply {
            inset(-visible.width() * margin, -visible.height() * margin)
            toFile.mapRect(this)
        }
        // On the decoder's own grid of samples, so its pixels lie exactly where the picture's do.
        val area = Rect(
            (wanted.left / sample).toInt() * sample,
            (wanted.top / sample).toInt() * sample,
            (wanted.right / sample).toInt() * sample + sample,
            (wanted.bottom / sample).toInt() * sample + sample,
        )
        if (!area.intersect(0, 0, decoder.width, decoder.height)) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.HARDWARE
        }
        val bitmap = decoder.decodeRegion(area, options) ?: return null
        return PicturePart(bitmap, RectF(area), toShown, size, sample)
    }

    /** Ends the decoder and its file. It waits for a decode under way, so call it on [thread] too. */
    fun close() = decoder.recycle()

    companion object {
        /** One at a time, as a decoder does no more. */
        val thread = Dispatchers.IO.limitedParallelism(1)

        /** The pixels a part has room for beyond what's visible, 24 MB of them. */
        private const val PART_PIXELS = 6_000_000f

        /** Of what's visible, how much more is decoded on each side at most. */
        private const val MAX_MARGIN = 0.5f

        /** Every how many of the picture's pixels to take, so that the screen's still get one each. */
        fun sampleFor(density: Float) = density.toInt().coerceAtLeast(1).takeHighestOneBit()

        /**
         * Reads the picture at [url] from Coil's disk cache. Null if it isn't there or Android decodes
         * no parts of its format, or it's one whose turning Android may see otherwise than its Exif.
         */
        suspend fun open(loader: ImageLoader, url: String): PictureParts? = withContext(thread) {
            loader.diskCache?.openSnapshot(url)?.use { snapshot ->
                runCatching {
                    val path = snapshot.data.toString()
                    val type =
                        BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(path, it) }.outMimeType
                    val exif = ExifInterface(path)
                    val isTurned = exif.isFlipped || exif.rotationDegrees != 0
                    if (type != "image/jpeg" && (isTurned || type !in listOf("image/png", "image/webp"))) return@use null
                    // It keeps the file open, so it stays readable even once the cache drops it.
                    val decoder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        BitmapRegionDecoder.newInstance(path)
                    } else {
                        @Suppress("DEPRECATION")
                        BitmapRegionDecoder.newInstance(path, false)
                    }
                    decoder?.let { PictureParts(it, exif) }
                }.getOrNull()
            }
        }
    }
}

/** A decoded part of a picture shown [picture] pixels large, every [sample]th pixel of [area] in the file. */
internal class PicturePart(
    private val bitmap: Bitmap,
    private val area: RectF,
    private val toShown: Matrix,
    private val picture: Size,
    private val sample: Int,
) {
    private val shown = RectF(area).also(toShown::mapRect)

    /** Whether it shows [visible] of the picture as sharp as [density] asks for. */
    fun covers(visible: RectF, density: Float): Boolean {
        val needed = RectF(visible)
        if (!needed.intersect(0f, 0f, picture.width, picture.height)) return true
        needed.inset(1f, 1f) // what rounding may leave out
        return sample <= PictureParts.sampleFor(density) && shown.contains(needed)
    }

    /** Draws it where it belongs in the whole picture drawn [size] large at the origin by [whole]. */
    fun DrawScope.drawOver(size: Size, whole: DrawScope.() -> Unit) = drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas
        val toScreen = Matrix(toShown).apply { postScale(size.width / picture.width, size.height / picture.height) }
        if (bitmap.hasAlpha()) {
            // Not through the see-through parts of this one.
            native.save()
            native.clipOutRect(RectF(area).also(toScreen::mapRect))
            whole()
            native.restore()
        } else {
            whole()
        }
        native.save()
        native.concat(toScreen)
        native.drawBitmap(bitmap, null, area, paint)
        native.restore()
    }

    /** Frees it at once, rather than with the next garbage collection, when nothing draws it any more. */
    fun recycle() = bitmap.recycle()

    private companion object {
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    }
}

/**
 * [ContentScale.Fit], but a picture that's as good as wide or as high as its room fills it exactly, such as a screenshot on the
 * phone it was taken on. Coil cuts the size to whole pixels, so 1079.9999 of 1080 would leave a line at the edge.
 */
internal object WholePixelFit : ContentScale {
    override fun computeScaleFactor(srcSize: Size, dstSize: Size): ScaleFactor {
        val scale = ContentScale.Fit.computeScaleFactor(srcSize, dstSize).scaleX

        fun factor(source: Float, room: Float) = if (abs(source * scale - room) < 1f) (room + ROUNDING) / source else scale
        return ScaleFactor(factor(srcSize.width, dstSize.width), factor(srcSize.height, dstSize.height))
    }

    private const val ROUNDING = 0.01f
}
