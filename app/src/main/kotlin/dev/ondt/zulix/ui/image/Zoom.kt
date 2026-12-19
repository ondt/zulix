package dev.ondt.zulix.ui.image

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center

/**
 * How the image viewer shows its picture: [scale] times its fitted size around the middle of the
 * viewer, then moved by [offset], in the viewer's pixels, as the gestures give them. So a point
 * of the fitted picture shows at [onScreen].
 */
internal data class Zoom(val scale: Float = 1f, val offset: Offset = Offset.Zero) {

    /** Where [point] of the fitted picture shows in a viewer of [size]. */
    fun onScreen(point: Offset, size: Size): Offset = size.center + (point - size.center) * scale + offset

    /**
     * Zoomed by [zoom] around [centroid], the point between the fingers, which stays under them,
     * and moved by [pan] with them, kept within [MIN]–[MAX] and so the picture covers its edges.
     */
    fun transformed(size: Size, centroid: Offset, pan: Offset, zoom: Float): Zoom {
        val newScale = (scale * zoom).coerceIn(MIN, MAX)
        val factor = newScale / scale // what the bounds leave of the zoom
        val fromMiddle = centroid - size.center
        return Zoom(newScale, clamped((offset - fromMiddle) * factor + fromMiddle + pan, newScale, size))
    }

    /** A double tap at [tap]: zoomed in around it from fitted, back to fitted from zoomed. */
    fun toggled(size: Size, tap: Offset): Zoom = if (scale > MIN) Zoom() else Zoom().transformed(size, tap, Offset.Zero, DOUBLE_TAP)

    companion object {
        const val MIN = 1f
        const val MAX = 8f
        const val DOUBLE_TAP = 2.5f

        /** [offset] kept so the picture, [scale] times the viewer, doesn't leave its edges. */
        private fun clamped(offset: Offset, scale: Float, size: Size): Offset {
            if (scale <= MIN) return Offset.Zero
            val limitX = size.width * (scale - 1) / 2
            val limitY = size.height * (scale - 1) / 2
            return Offset(offset.x.coerceIn(-limitX, limitX), offset.y.coerceIn(-limitY, limitY))
        }
    }
}
