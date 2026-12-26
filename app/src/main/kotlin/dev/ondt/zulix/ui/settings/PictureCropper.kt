package dev.ondt.zulix.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.core.graphics.scale
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.Picture
import dev.ondt.zulix.ui.components.FullScreenDialog
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.RequestButton
import dev.ondt.zulix.ui.components.RequestErrorBanner
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.errorMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.min
import kotlin.math.roundToInt

/** The square of a picture that's inside the frame. All of it is in parts of the picture's shorter side, so it's the same on any screen. */
@Stable
private class Crop(zoom: Float = 1f, x: Float = 0f, y: Float = 0f) {
    /** How many times larger the picture is than where its shorter side fills the frame. */
    var zoom by mutableStateOf(zoom)
        private set

    /** Where the frame's middle is, from the picture's middle. */
    var middle by mutableStateOf(Offset(x, y))
        private set

    /** Zooms by [factor] around [point] and moves by [pan], both in parts of the frame, the point from its middle. */
    fun transform(point: Offset, pan: Offset, factor: Float, picture: Size) {
        val newZoom = (zoom * factor).coerceIn(1f, MAX_ZOOM)
        val under = middle + point / zoom
        zoom = newZoom
        val short = picture.minDimension
        val room = 1f / newZoom
        val limit = Offset((picture.width / short - room) / 2, (picture.height / short - room) / 2)
        val moved = under - (point + pan) / newZoom
        middle = Offset(moved.x.coerceIn(-limit.x, limit.x), moved.y.coerceIn(-limit.y, limit.y))
    }

    /** In the picture's pixels. */
    fun square(picture: Size): Rect {
        val short = picture.minDimension
        return Rect(picture.center + middle * short, short / zoom / 2)
    }

    companion object {
        private const val MAX_ZOOM = 8f
        val Saver = listSaver<Crop, Float>({ listOf(it.zoom, it.middle.x, it.middle.y) }, { (zoom, x, y) -> Crop(zoom, x, y) })
    }
}

/** Around the frame. */
private val FrameMargin = 24.dp

/** The square of [picture] from [left] and [top], [size] long. */
internal class CroppedPicture(private val picture: Bitmap, private val left: Int, private val top: Int, private val size: Int) {
    /** As large as it's sent. */
    suspend fun square(): Bitmap = withContext(Dispatchers.Default) {
        val square = Bitmap.createBitmap(picture, left, top, size, size)
        if (size > MAX_SENT) square.scale(MAX_SENT, MAX_SENT) else square
    }

    private companion object {
        /** The server shrinks it to 500 pixels. A picture this large stays below its limit of a few megabytes. */
        const val MAX_SENT = 1000
    }
}

internal suspend fun Bitmap.toPicture(): Picture = withContext(Dispatchers.Default) {
    val out = ByteArrayOutputStream()
    if (hasAlpha()) {
        compress(Bitmap.CompressFormat.PNG, 100, out)
        Picture(out.toByteArray(), "image/png")
    } else {
        compress(Bitmap.CompressFormat.JPEG, 92, out)
        Picture(out.toByteArray(), "image/jpeg")
    }
}

/** In pixels. A crop of a part of it is still sharper than the server keeps. */
private const val MAX_LOADED = 2048

/** The picture at [uri], upright and small enough to work with, or null if it can't be read. */
private suspend fun loadPicture(context: Context, uri: Uri): Bitmap? {
    val request = ImageRequest.Builder(context).data(uri).size(MAX_LOADED).allowHardware(false)
        .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()
    return (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
}

/** Opens the phone's picker for one picture. */
@Composable
internal fun rememberPicturePicker(onPick: (Uri) -> Unit): () -> Unit {
    val context = LocalContext.current
    val photos = rememberLauncherForActivityResult(PickVisualMedia()) { uri: Uri? -> uri?.let(onPick) }
    return {
        try {
            photos.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.file_no_app, Toast.LENGTH_SHORT).show()
        }
    }
}

/**
 * Chooses the square of the picture at [uri] that becomes a profile picture, as the web app's editor does. It stays open while
 * it's being saved with [saving], if there's such a request.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PictureCropper(uri: Uri, action: String, onDone: () -> Unit, saving: ServerRequest? = null, onCrop: (CroppedPicture) -> Unit) {
    val context = LocalContext.current
    val isSaving = saving?.isRunning == true
    val crop = rememberSaveable(uri, saver = Crop.Saver) { Crop() }
    var picture by remember(uri) { mutableStateOf<Bitmap?>(null) }
    var isUnreadable by remember(uri) { mutableStateOf(false) }
    LaunchedEffect(uri) {
        picture = loadPicture(context, uri)
        isUnreadable = picture == null
    }
    FullScreenDialog(onDone) {
        Scaffold(
            topBar = {
                PageTopBar(stringResource(R.string.profile_picture_crop), onDone, isForm = true) {
                    RequestButton(
                        action,
                        isBusy = isSaving,
                        onClick = {
                            picture?.let {
                                val square = crop.square(Size(it.width.toFloat(), it.height.toFloat()))
                                val size = square.width.roundToInt().coerceIn(1, min(it.width, it.height))
                                val left = square.left.roundToInt().coerceIn(0, it.width - size)
                                val top = square.top.roundToInt().coerceIn(0, it.height - size)
                                onCrop(CroppedPicture(it, left, top, size))
                            }
                        },
                        enabled = picture != null,
                    )
                }
            },
        ) { padding ->
            Column(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                    val loaded = picture
                    if (loaded != null) {
                        CropFrame(loaded, crop, isEnabled = !isSaving)
                    } else if (!isUnreadable) {
                        LoadingIndicator()
                    }
                }
                Text(
                    stringResource(R.string.profile_picture_crop_hint),
                    Modifier.fillMaxWidth().padding(16.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                val error = when {
                    isUnreadable -> stringResource(R.string.profile_picture_unreadable)
                    else -> saving?.error?.let { errorMessage(it) }
                }
                if (error != null) RequestErrorBanner(error)
            }
        }
    }
}

@Composable
private fun CropFrame(bitmap: Bitmap, crop: Crop, isEnabled: Boolean) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val picture = Size(bitmap.width.toFloat(), bitmap.height.toFloat())
    val shade = MaterialTheme.colorScheme.background.copy(alpha = 0.7f)
    val line = MaterialTheme.colorScheme.onSurface
    val description = stringResource(R.string.profile_picture)
    Canvas(
        Modifier.fillMaxSize().clipToBounds().semantics { contentDescription = description }.pointerInput(bitmap, isEnabled) {
            if (!isEnabled) return@pointerInput
            detectTransformGestures { centroid, pan, zoom, _ ->
                val frame = size.toSize().minDimension - 2 * FrameMargin.toPx()
                crop.transform((centroid - size.toSize().center) / frame, pan / frame, zoom, picture)
            }
        },
    ) {
        val side = size.minDimension - 2 * FrameMargin.toPx()
        if (side <= 0) return@Canvas
        val scale = side * crop.zoom / picture.minDimension
        val shown = picture * scale
        val middle = size.center - crop.middle * (side * crop.zoom)
        val corner = middle - Offset(shown.width / 2, shown.height / 2)
        drawImage(
            image,
            dstOffset = IntOffset(corner.x.roundToInt(), corner.y.roundToInt()),
            dstSize = IntSize(shown.width.roundToInt(), shown.height.roundToInt()),
        )
        // As round as pictures are in the app.
        val frame = RoundRect(Rect(size.center, side / 2), CornerRadius(side / 10))
        drawPath(
            Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(Offset.Zero, size))
                addRoundRect(frame)
            },
            shade,
        )
        drawPath(Path().apply { addRoundRect(frame) }, line, style = Stroke(2.dp.toPx()))
    }
}
