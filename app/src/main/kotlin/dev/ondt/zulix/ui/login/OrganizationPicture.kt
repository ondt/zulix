package dev.ondt.zulix.ui.login

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.decode.BitmapFactoryDecoder
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.theme.DarkRoles
import dev.ondt.zulix.ui.theme.LightRoles
import dev.ondt.zulix.ui.theme.contrast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * An organization's picture on the page's background. A see-through logo that would hardly be seen there, such as a
 * black one on dark, gets a white or dark square behind it. The picture shows only once that's decided.
 */
@Composable
fun OrganizationPicture(url: String?, size: Dp) {
    val context = LocalPlatformContext.current
    var isChecked by remember(url) { mutableStateOf(url == null || looks[url] != null) }
    if (url != null && !isChecked) {
        LaunchedEffect(url) {
            lookOf(url, context)?.let { looks.put(url, it) }
            isChecked = true
        }
    }
    val page = MaterialTheme.colorScheme.surface
    val square = remember(url, isChecked, page) { url?.let { looks[it] }?.squareOn(page) }
    Avatar(url.takeIf { isChecked }, size, square = square)
}

/** By address. Kept outside the screen, which is built anew when the theme changes or the phone turns. */
private val looks = LruCache<String, Look>(8)

/** Null if the picture can't be had or read. [Avatar] then does what it does for any such picture. */
private suspend fun lookOf(url: String, context: PlatformContext): Look? {
    val request = ImageRequest.Builder(context).data(url).size(SAMPLE_SIDE)
        .allowHardware(false) // its pixels couldn't be read
        .decoderFactory(BitmapFactoryDecoder.Factory()) // the first frame of an animated one
        .memoryCachePolicy(CachePolicy.DISABLED) // too small to be shown
        .build()
    val image = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image ?: return null
    return withContext(Dispatchers.Default) { Look(image.toBitmap()) }
}

/** How much of a picture is see-through, and how light the rest is. */
private class Look(picture: Bitmap) {
    private val seeThrough: Float

    /**
     * How much of what's visible has each luminance, in [LEVELS] steps from black to white. Every patch of the picture
     * with something in it counts the same, so thin letters count as much as a solid mark of their size.
     */
    private val shares = FloatArray(LEVELS)

    init {
        val pixels = IntArray(picture.width * picture.height)
        picture.getPixels(pixels, 0, picture.width, 0, 0, picture.width, picture.height)
        val colors = pixels.map(::Color)
        seeThrough = 1 - colors.fold(0f) { sum, color -> sum + color.alpha } / colors.size
        val patches = colors.indices.groupBy { it / picture.width / PATCH_SIDE to it % picture.width / PATCH_SIDE }.values
            .map { patch -> patch.map(colors::get) }
            .filter { patch -> patch.any { it.alpha > 0.5f } }
        for (patch in patches) {
            val visible = patch.fold(0f) { sum, color -> sum + color.alpha }
            for (color in patch) shares[(color.luminance() * (LEVELS - 1)).toInt()] += color.alpha / visible / patches.size
        }
    }

    /** How much of what's visible can hardly be told from [background]. */
    private fun lostOn(background: Color): Float {
        val behind = background.luminance()
        return shares.indices.sumOf { if (contrast(it / (LEVELS - 1f), behind) < MIN_CONTRAST) shares[it].toDouble() else 0.0 }.toFloat()
    }

    /** The color to put behind the picture on [background], or null if it's fine as it is. */
    fun squareOn(background: Color): Color? {
        if (seeThrough < MIN_SEE_THROUGH) return null
        val lost = lostOn(background)
        // With only its corners see-through, it brings its own background, on which the rest is seen.
        if (lost <= if (seeThrough < LOGO_SEE_THROUGH) 0.95f else 0.5f) return null
        return listOf(LightRoles.surfaceContainer, DarkRoles.surface).minBy(::lostOn).takeIf { lostOn(it) < lost }
    }
}

/** Enough to tell a logo's colors by, in pixels. */
private const val SAMPLE_SIDE = 64

/** About as wide as a letter's stroke, in pixels of the sample. */
private const val PATCH_SIDE = 4

private const val LEVELS = 256

/** Below this, a color is hardly seen. Orange on white has a little more, dark grey on the dark page less. */
private const val MIN_CONTRAST = 2f

/** Less than this is a soft edge. */
private const val MIN_SEE_THROUGH = 0.01f

/** Around a full circle, 21% is see-through. */
private const val LOGO_SEE_THROUGH = 0.25f
