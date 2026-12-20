package dev.ondt.zulix.ui.image

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.DarkSystemBars
import dev.ondt.zulix.ui.EntryMorph
import dev.ondt.zulix.ui.LocalEntryMorph
import dev.ondt.zulix.ui.components.AppIconButton
import kotlin.math.roundToInt

/**
 * An image, fitted between the top bar and the system's navigation bar, to zoom and pan. Zoomed,
 * its edges stop at the bars, so all of it can be seen. A tap hides the bars, the system's too,
 * and gives the picture the whole screen; another brings them back.
 *
 * Opened from a picture in a message, it grows out of it and shrinks back into it
 * ([LocalEntryMorph]): the picture moves and resizes between its place in the message and its
 * place here while the black around it and the title bar fade, and it shows the picture already
 * loaded for the message until its own is.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
    var barsHidden by rememberSaveable { mutableStateOf(false) }
    // 1 with the bars, 0 without. Read only in layout and drawing, so the screen isn't composed
    // again for every frame of it.
    val bars = animateFloatAsState(if (barsHidden) 0f else 1f, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "bars")
    // The bars' room whether they show or not, so it doesn't change as the system's come and go.
    val insets = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
    // Back to the screen below with its system bars, already on the way there.
    DarkSystemBars()
    SystemBarsHidden(barsHidden && !(morph != null && morph.isRunning && !morph.isOpening))
    // Until the picture's own size is known, the one it grows from, then the whole room.
    val intrinsic = state.painter?.intrinsicSize ?: morph?.aspect?.takeIf { it > 0f }?.let { Size(it, 1f) } ?: Size.Unspecified
    val pictureSize by rememberUpdatedState(fit(intrinsic, size.toSize()).size)
    // The limits change when the picture's own size arrives after a zoom on the fallback, and as
    // the bars come and go.
    LaunchedEffect(pictureSize, size) { zoom = zoom.within(size.toSize(), pictureSize) }

    Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = morph?.progress ?: 1f) }) {
        AsyncImage(
            model = request,
            contentDescription = title.ifEmpty { stringResource(R.string.image) },
            contentScale = ContentScale.Fit,
            onState = { state = it },
            modifier = Modifier
                .fillMaxSize()
                // On the whole screen, so the bars' room takes gestures too, moved into the room's
                // pixels below. Before the zoom, so they come in the screen's pixels, as the zoom
                // moves the picture by: it stays under the fingers.
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { barsHidden = !barsHidden },
                        onDoubleTap = { zoom = zoom.toggled(size.toSize(), pictureSize, it - place.origin) },
                    )
                }
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, pan, change, _ ->
                        zoom = zoom.transformed(size.toSize(), pictureSize, centroid - place.origin, pan, change)
                    }
                }
                .layout { measurable, constraints ->
                    val shown = bars.value.coerceIn(0f, 1f)
                    val left = (insets.getLeft(this, layoutDirection) * shown).roundToInt()
                    val top = ((insets.getTop(this) + TopAppBarDefaults.TopAppBarExpandedHeight.toPx()) * shown).roundToInt()
                    val right = (insets.getRight(this, layoutDirection) * shown).roundToInt()
                    val bottom = (insets.getBottom(this) * shown).roundToInt()
                    val width = (constraints.maxWidth - left - right).coerceAtLeast(0)
                    val height = (constraints.maxHeight - top - bottom).coerceAtLeast(0)
                    val placeable = measurable.measure(Constraints.fixed(width, height))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        place.origin = Offset(left.toFloat(), top.toFloat())
                        placeable.place(left, top)
                    }
                }
                .onPlaced { place.coordinates = it }
                .onSizeChanged { size = it }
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
        TopAppBar(
            title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            modifier = Modifier
                .graphicsLayer {
                    val shown = bars.value
                    translationY = -size.height * (1f - shown)
                    alpha = shown.coerceIn(0f, 1f)
                }
                .fadingWith(morph, barLayer),
            navigationIcon = { AppIconButton(R.drawable.ic_arrow_left, stringResource(R.string.back), onBack, tint = Color.White) },
            actions = {
                AppIconButton(R.drawable.ic_external_link, stringResource(R.string.open_in_browser), onOpenExternally, tint = Color.White)
            },
            windowInsets = insets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Black.copy(alpha = 0.5f),
                titleContentColor = Color.White,
                navigationIconContentColor = Color.White,
                actionIconContentColor = Color.White,
            ),
        )
    }
}

/**
 * Hides the system bars while [hidden]; a swipe from the edge shows them for a moment. Leaving
 * the screen brings them back.
 */
@Composable
private fun SystemBarsHidden(hidden: Boolean) {
    val view = LocalView.current
    val window = LocalActivity.current?.window ?: return
    val controller = remember(window, view) { WindowCompat.getInsetsController(window, view) }
    LaunchedEffect(controller, hidden) {
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hidden) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(controller) {
        onDispose { controller.show(WindowInsetsCompat.Type.systemBars()) }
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

/**
 * The picture's room in the viewer: its place, inside the back gesture's layer, for the spot to be
 * found in, and its top left corner on the screen, for the gestures.
 */
private class Place {
    var coordinates: LayoutCoordinates? = null
    var origin = Offset.Zero
}

private class Morphed(val spot: Rect, val aspect: Float, val progress: Float)
