package dev.ondt.zulix.ui.image

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.geometry.isUnspecified
import kotlin.math.abs

/**
 * How the image viewer shows its picture: [scale] times its fitted size around the middle of the
 * viewer, then moved by [offset], in the viewer's pixels, as the gestures give them. So a point
 * of the fitted picture shows at [onScreen].
 *
 * The functions taking a viewer `size` and a `picture` keep the zoomed picture, `picture` times
 * [scale], within the viewer: on an axis where it's larger, its edges stop at the viewer's; where
 * it's smaller, it stays centered. `picture` is the picture's fitted size in the viewer, or the
 * viewer's size while that isn't known.
 */
internal data class Zoom(val scale: Float = 1f, val offset: Offset = Offset.Zero) {

    /** Where [point] of the fitted picture shows in a viewer of [size]. */
    fun onScreen(point: Offset, size: Size): Offset = size.center + (point - size.center) * scale + offset

    /**
     * Zoomed by [zoom] around [centroid], the point between the fingers, which stays under them,
     * and moved by [pan] with them, kept within [MIN]–[MAX] and the limits above.
     */
    fun transformed(size: Size, picture: Size, centroid: Offset, pan: Offset, zoom: Float): Zoom {
        val newScale = (scale * zoom).coerceIn(MIN, MAX)
        val factor = newScale / scale // what the bounds leave of the zoom
        val fromMiddle = centroid - size.center
        return Zoom(newScale, (offset - fromMiddle) * factor + fromMiddle + pan).within(size, picture)
    }

    /** A double tap at [tap]: zoomed in around it from fitted, back to fitted from zoomed. */
    fun toggled(size: Size, picture: Size, tap: Offset): Zoom =
        if (scale > MIN) Zoom() else Zoom().transformed(size, picture, tap, Offset.Zero, DOUBLE_TAP)

    /**
     * Whether a drag by [pan] is for the pager rather than for this zoom: mostly sideways, and
     * toward a side whose edge of the picture already shows, or any sideways drag when fitted.
     */
    fun leavesSideways(size: Size, picture: Size, pan: Offset): Boolean {
        if (abs(pan.x) <= abs(pan.y)) return false
        if (scale <= MIN) return true
        val length = picture.width * scale
        if (length <= size.width) return true
        val limit = (length - size.width) / 2
        return if (pan.x > 0) offset.x >= limit - EDGE else offset.x <= -limit + EDGE
    }

    /** On the way from this zoom to [other], [fraction] of it. */
    fun lerp(other: Zoom, fraction: Float) = Zoom(scale + (other.scale - scale) * fraction, offset + (other.offset - offset) * fraction)

    /** This zoom with its offset pulled back within the limits above. */
    fun within(size: Size, picture: Size): Zoom {
        val kept = Offset(offset.x.within(picture.width * scale, size.width), offset.y.within(picture.height * scale, size.height))
        return if (kept == offset) this else copy(offset = kept)
    }

    /** An offset along an axis where the zoomed picture is [length] long in a viewer [room] long. */
    private fun Float.within(length: Float, room: Float): Float {
        if (length <= room) return 0f
        val limit = (length - room) / 2
        return coerceIn(-limit, limit)
    }

    companion object {
        const val MIN = 1f
        const val MAX = 16f
        const val DOUBLE_TAP = 2.5f

        /** How near an edge, in pixels, counts as at it. */
        private const val EDGE = 1f
    }
}

/**
 * Where a picture of [intrinsic] size shows in [size], fitted and centered. The whole of [size]
 * when the picture's size isn't known.
 */
internal fun fit(intrinsic: Size, size: Size): Rect {
    if (intrinsic.isUnspecified || intrinsic.width <= 0f || intrinsic.height <= 0f || size.height <= 0f) {
        return Rect(Offset.Zero, size)
    }
    val aspect = intrinsic.width / intrinsic.height
    val fitted = if (aspect > size.width / size.height) {
        Size(size.width, size.width / aspect)
    } else {
        Size(size.height * aspect, size.height)
    }
    return Rect(Offset((size.width - fitted.width) / 2f, (size.height - fitted.height) / 2f), fitted)
}
