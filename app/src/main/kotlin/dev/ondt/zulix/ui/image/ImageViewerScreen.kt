package dev.ondt.zulix.ui.image

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.EntryMorph
import dev.ondt.zulix.ui.LocalEntryMorph
import dev.ondt.zulix.ui.components.AppIconButton

/**
 * An image, fitted to the screen, to zoom and pan. Opened from a picture in a message, it grows
 * out of it and shrinks back into it ([LocalEntryMorph]): the picture moves and resizes between
 * its place in the message and its place here while the black around it and the title bar fade,
 * and it shows the picture already loaded for the message until its own is.
 */
@Composable
fun ImageViewerScreen(url: String, title: String, onBack: () -> Unit, onOpenExternally: () -> Unit) {
    var zoom by remember { mutableStateOf(Zoom()) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val morph = LocalEntryMorph.current
    val place = remember { Place() }
    val context = LocalPlatformContext.current
    val request = remember(url, morph) {
        ImageRequest.Builder(context).data(url).apply { morph?.cacheKey?.let { placeholderMemoryCacheKey(it) } }.build()
    }
    var state by remember(request) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    val barLayer = rememberGraphicsLayer()
    // Until the picture's own size is known, the one it grows from, then the whole viewer.
    val intrinsic = state.painter?.intrinsicSize ?: morph?.aspect?.takeIf { it > 0f }?.let { Size(it, 1f) } ?: Size.Unspecified
    val pictureSize by rememberUpdatedState(fit(intrinsic, size.toSize()).size)
    // The limits shrink when the picture's own size arrives after a zoom on the fallback.
    LaunchedEffect(pictureSize, size) { zoom = zoom.within(size.toSize(), pictureSize) }

    Box(Modifier.fillMaxSize().onPlaced { place.coordinates = it }.drawBehind { drawRect(Color.Black, alpha = morph?.progress ?: 1f) }) {
        AsyncImage(
            model = request,
            contentDescription = title.ifEmpty { stringResource(R.string.image) },
            contentScale = ContentScale.Fit,
            onState = { state = it },
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { size = it }
                // Before the zoom below, so the gestures come in the screen's pixels, as the zoom moves
                // the picture by: it stays under the fingers.
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { zoom = zoom.toggled(size.toSize(), pictureSize, it) })
                }
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, pan, change, _ ->
                        zoom = zoom.transformed(size.toSize(), pictureSize, centroid, pan, change)
                    }
                }
                .drawWithContent {
                    val picture = morph?.let { morph ->
                        val progress = morph.progress
                        val coordinates = place.coordinates
                        if (progress >= 1f || coordinates == null) {
                            null
                        } else {
                            morph.spotIn(coordinates)?.let { spot -> Morphed(spot, morph.aspect, progress) }
                        }
                    }
                    if (picture == null) return@drawWithContent drawContent()
                    // Where the picture is with the zoom below, and where it's drawn instead.
                    val fitted = fit(Size(picture.aspect, 1f), this.size)
                    val zoomed = Rect(zoom.onScreen(fitted.topLeft, this.size), fitted.size * zoom.scale)
                    val now = lerp(picture.spot, zoomed, picture.progress)
                    val scaleX = now.width / zoomed.width
                    val scaleY = now.height / zoomed.height
                    withTransform({
                        translate(now.left - zoomed.left * scaleX, now.top - zoomed.top * scaleY)
                        this.scale(scaleX, scaleY, Offset.Zero)
                    }) { this@drawWithContent.drawContent() }
                }
                .graphicsLayer {
                    scaleX = zoom.scale
                    scaleY = zoom.scale
                    translationX = zoom.offset.x
                    translationY = zoom.offset.y
                },
        )
        when (val shown = state) {
            // With the message's picture to show while loading, that's enough.
            is AsyncImagePainter.State.Loading -> if (shown.painter == null) {
                Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = Color.White) }
            }

            is AsyncImagePainter.State.Error ->
                Box(Modifier.fillMaxSize(), Alignment.Center) { Text(stringResource(R.string.image_failed), color = Color.White) }

            else -> {}
        }
        Row(
            Modifier.fillMaxWidth().fadingWith(morph, barLayer).background(Color.Black.copy(alpha = 0.5f))
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIconButton(R.drawable.ic_arrow_left, stringResource(R.string.back), onBack, tint = Color.White)
            Text(title, Modifier.weight(1f).padding(horizontal = 8.dp), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            AppIconButton(R.drawable.ic_external_link, stringResource(R.string.open_in_browser), onOpenExternally, tint = Color.White)
        }
    }
}

/**
 * Fades with how open the viewer is. In drawing, as that's when the transform knows whether it
 * has a picture to grow from.
 */
private fun Modifier.fadingWith(morph: EntryMorph?, layer: GraphicsLayer) = if (morph == null) {
    this
} else {
    drawWithContent {
        val alpha = morph.progress
        if (alpha >= 1f) return@drawWithContent drawContent()
        layer.record { this@drawWithContent.drawContent() }
        layer.alpha = alpha
        drawLayer(layer)
    }
}

/** The viewer's place, inside the back gesture's layer, for the spot to be found in. */
private class Place {
    var coordinates: LayoutCoordinates? = null
}

private class Morphed(val spot: Rect, val aspect: Float, val progress: Float)
