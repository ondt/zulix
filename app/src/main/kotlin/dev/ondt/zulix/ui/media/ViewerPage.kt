package dev.ondt.zulix.ui.media

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.ui.EntryMorph
import dev.ondt.zulix.ui.SpotPlace
import dev.ondt.zulix.ui.theme.OnPicture
import kotlin.math.roundToInt

/** What the pages need of the viewer around them. */
internal class ViewerFrame(
    /** The screen's transform, with which the page shown moves. */
    val morph: EntryMorph?,
    /** 1 with the bars, 0 without. */
    val bars: State<Float>,
    /** How much of the bars a drag to close leaves: they fade at once as it starts. */
    val barsFade: () -> Float,
    /** The system bars, whether they show or not. */
    val insets: WindowInsets,
    /** The height of the bar at the top, and of the filmstrip at the bottom if there's one. */
    val topBar: Dp,
    val bottomBar: Dp,
    /** The drag to close, which moves the page shown. */
    val drag: DragToClose,
    val onTap: () -> Unit,
)

/**
 * Lays its content out in the room the bars leave, [share] of them, and at least [notice] pixels at the bottom. The [place] is told
 * where that is.
 */
internal fun Modifier.room(frame: ViewerFrame, place: Place?, share: () -> Float, notice: () -> Float = { 0f }) =
    layout { measurable, constraints ->
        val shown = share().coerceIn(0f, 1f)
        val insets = frame.insets
        val left = (insets.getLeft(this, layoutDirection) * shown).roundToInt()
        val top = ((insets.getTop(this) + frame.topBar.toPx()) * shown).roundToInt()
        val right = (insets.getRight(this, layoutDirection) * shown).roundToInt()
        // The notice's room holds the filmstrip's and the navigation bar's too.
        val bottom = (maxOf(insets.getBottom(this) + frame.bottomBar.toPx(), notice()) * shown).roundToInt()
        place?.page = IntSize(constraints.maxWidth, constraints.maxHeight)
        val width = (constraints.maxWidth - left - right).coerceAtLeast(0)
        val height = (constraints.maxHeight - top - bottom).coerceAtLeast(0)
        val placeable = measurable.measure(Constraints.fixed(width, height))
        layout(constraints.maxWidth, constraints.maxHeight) {
            place?.origin = Offset(left.toFloat(), top.toFloat())
            placeable.place(left, top)
        }
    }

/**
 * An image or a video on its page, fitted into the [room], zoomed by [zoom], which is only read while drawing. It moves with the
 * screen's transform and the drag to close while it's the page shown ([isCurrent]).
 */
@Composable
internal fun PagePicture(
    frame: ViewerFrame,
    place: Place,
    description: String,
    zoom: () -> Zoom,
    isCurrent: () -> Boolean,
    onDoubleTap: (Offset) -> Unit,
    share: () -> Float = { frame.bars.value },
    notice: () -> Float = { 0f },
    content: @Composable BoxScope.() -> Unit,
) {
    val morph = frame.morph
    val drag = frame.drag
    val onTap by rememberUpdatedState(frame.onTap)
    val latestDoubleTap by rememberUpdatedState(onDoubleTap)
    SideEffect { place.onDoubleTap = onDoubleTap }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .semantics { contentDescription = description }
            // On the whole page, so the bars' room takes taps too. Before the zoom, so they come in the
            // screen's pixels, as the zoom moves the picture by. Drags and pinches are the whole
            // viewer's ([detectViewerGestures]).
            .pointerInput(Unit) { detectTapGestures(onTap = { onTap() }, onDoubleTap = { latestDoubleTap(it) }) }
            .room(frame, place, share, notice)
            .onPlaced { place.coordinates = it }
            .onSizeChanged { place.room = it }
            .drawWithContent {
                val moving = morph?.takeIf { isCurrent() }?.let { morph ->
                    val progress = drag.intoSpot() ?: morph.progress
                    val coordinates = place.coordinates
                    if (progress >= 1f || coordinates == null) {
                        null
                    } else {
                        morph.spotIn(coordinates)?.let { spot -> Morphed(spot, morph.aspect, progress) }
                    }
                }
                if (moving == null) return@drawWithContent drawContent()
                // Where the picture is with the zoom below, and where it's drawn instead.
                val fitted = fit(Size(moving.aspect, 1f), this.size)
                val shown = zoom().dragged(drag)
                val zoomed = Rect(shown.onScreen(fitted.topLeft, this.size), fitted.size * shown.scale)
                val now = lerp(moving.spot.whole, zoomed, moving.progress)
                val scaleX = now.width / zoomed.width
                val scaleY = now.height / zoomed.height
                with(moving.spot) {
                    drawPart(now, moving.progress) {
                        withTransform({
                            translate(now.left - zoomed.left * scaleX, now.top - zoomed.top * scaleY)
                            this.scale(scaleX, scaleY, Offset.Zero)
                        }) { this@drawWithContent.drawContent() }
                    }
                }
            }
            .graphicsLayer {
                val shown = if (isCurrent()) zoom().dragged(drag) else zoom()
                scaleX = shown.scale
                scaleY = shown.scale
                translationX = shown.offset.x
                translationY = shown.offset.y
                alpha = if (isCurrent()) drag.alpha() else 1f
            },
        content = content,
    )
}

/** A quiet line near the bottom, as the startup's progress lines are, above Android's buttons and the filmstrip. */
@Composable
internal fun StatusLine(frame: ViewerFrame, content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxSize()
            .offset { IntOffset(0, -(frame.bottomBar.toPx() * frame.bars.value).roundToInt()) }
            .windowInsetsPadding(frame.insets)
            .padding(horizontal = 16.dp, vertical = 24.dp),
        Alignment.BottomCenter,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) { content() }
    }
}

/**
 * A notice under the picture, in a band of its own at the bottom above Android's buttons and the filmstrip: the
 * picture is fitted above it ([onHeight] gives the band's height for that, [room] is the height
 * kept for it as it grows), so only a zoomed picture goes under it, as under the top bar. It
 * comes and goes with the bars, and fades with a drag to close and with the screen's transform.
 */
@Composable
internal fun BoxScope.Notice(
    frame: ViewerFrame,
    room: State<Float>,
    onHeight: (Int) -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val layer = rememberGraphicsLayer()
    val insets = frame.insets
    val latestOnHeight by rememberUpdatedState(onHeight)
    DisposableEffect(Unit) { onDispose { latestOnHeight(0) } }
    Column(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .onSizeChanged { onHeight(it.height) }
            .graphicsLayer {
                val shown = frame.bars.value.coerceIn(0f, 1f)
                translationY = size.height * (1f - shown)
                // Fades in as its room opens up, so it never sits on the picture.
                val opened = if (size.height > 0f) (room.value / size.height).coerceIn(0f, 1f) else 0f
                alpha = shown * frame.barsFade() * opened
            }
            .fadingWith(frame.morph, layer)
            .then(
                if (frame.bottomBar > 0.dp) {
                    Modifier.windowInsetsPadding(insets.only(WindowInsetsSides.Bottom)).padding(bottom = frame.bottomBar)
                } else {
                    Modifier
                },
            )
            .background(OnPicture.bar)
            .windowInsetsPadding(insets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

/**
 * A fitted picture dragged to close the viewer: where the finger took it ([offset]) and how
 * small it got, how it fades once let go without a place below, and once let go into its place,
 * how far it still is from there, 1 to 0 ([intoSpot]).
 */
internal class DragToClose(
    val offset: () -> Offset,
    val scale: () -> Float,
    val alpha: () -> Float,
    val intoSpot: () -> Float?,
    val canStart: () -> Boolean,
    val onStart: () -> Unit,
    val onMove: (Offset) -> Unit,
    val onEnd: (velocity: Offset, cancelled: Boolean) -> Unit,
)

/** This zoom with the drag to close on top, which only a fitted picture has. */
internal fun Zoom.dragged(drag: DragToClose): Zoom {
    val offset = drag.offset()
    if (offset == Offset.Zero) return this
    return Zoom(scale * drag.scale(), this.offset + offset)
}

/**
 * Fades with how open the viewer is. In drawing, as that's when the transform knows whether it
 * has a picture to grow from.
 */
internal fun Modifier.fadingWith(morph: EntryMorph?, layer: GraphicsLayer) = if (morph == null) {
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
 * The picture's room on its page: its place, inside the back gesture's layer, for the spot to be
 * found in, its top left corner on the page and its size, for the gestures, the page's size, the
 * fitted picture's size in it, and what a double tap does there.
 */
internal class Place {
    var coordinates: LayoutCoordinates? = null
    var origin by mutableStateOf(Offset.Zero)
    var room by mutableStateOf(IntSize.Zero)
    var page by mutableStateOf(IntSize.Zero)
    var picture = Size.Zero
    var onDoubleTap: (Offset) -> Unit = {}
}

private class Morphed(val spot: SpotPlace, val aspect: Float, val progress: Float)
