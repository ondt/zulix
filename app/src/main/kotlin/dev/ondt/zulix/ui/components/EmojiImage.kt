package dev.ondt.zulix.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.network.HttpException
import coil3.request.ImageRequest
import coil3.request.allowConversionToBitmap
import coil3.request.crossfade
import coil3.request.transformations
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size
import dev.ondt.zulix.core.model.Emojiset
import dev.ondt.zulix.data.EmojiImages
import dev.ondt.zulix.data.EmojiResize
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds

/**
 * An emoji picture, at whatever size [modifier] gives it. Tries [urls] in turn, and if none of them
 * works, draws [fallback] with the phone's font in the same space, so nothing moves. Animated
 * pictures play while they're on screen, unless the phone has animations turned off.
 *
 * Google's pictures come with the app at twice the server's 64 px, and are used in place of the
 * server's. Each picture is scaled to the exact size it's drawn at (see [EmojiResize]). A custom
 * emoji drawn much larger than 64 px uses the picture as it was uploaded, [originalUrl], if the
 * server has it: it keeps those next to the 64 px copies.
 *
 * Without a [fallback] (a custom emoji) a grey square holds the place if the picture takes a
 * moment. With one (a standard emoji) the space stays empty instead, because the picture usually
 * comes from the app or the cache at once and the phone's version flashing first would look like a glitch.
 */
@Composable
fun EmojiImage(
    urls: List<String>, modifier: Modifier = Modifier, fallback: String? = null, contentDescription: String? = null,
    originalUrl: String? = null,
) = BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
    val context = LocalContext.current
    val pixels = minOf(constraints.maxWidth, constraints.maxHeight).takeIf { it in 1 until Constraints.Infinity } ?: 0
    val large = originalUrl != null && pixels > ORIGINAL_ABOVE
    val candidates = remember(urls, originalUrl, large) {
        val bundled = EmojiImages.bundled(context)
        (listOfNotNull(originalUrl.takeIf { large }) + Emojiset.bundledFirst(urls, bundled, EmojiImages::bundledUrl))
            .filterNot { it in missing }
    }
    var index by remember(candidates) { mutableIntStateOf(0) }
    var isLoading by remember(candidates) { mutableStateOf(true) }
    val url = candidates.getOrNull(index)
    val isOriginal = url != null && url == originalUrl
    val request = remember(url, pixels, context) {
        url?.let {
            ImageRequest.Builder(context).data(it)
                // An upload can be huge, so it's decoded near the size it's drawn at. The rest are small.
                .size(if (isOriginal && pixels > 0) Size(pixels, pixels) else Size.ORIGINAL)
                .scale(Scale.FILL).precision(Precision.INEXACT)
                .apply { if (pixels > 0) transformations(EmojiResize(pixels, crop = isOriginal)) }
                // Animated ones stay animated, and aren't resized.
                .allowConversionToBitmap(false)
                .crossfade(false).build()
        }
    }
    // Uploads go to the usual cache, so that they don't push out the small pictures.
    val loader = if (isOriginal) SingletonImageLoader.get(context) else EmojiImages.loader(context)
    when {
        request != null -> {
            if (isLoading && fallback == null) {
                var isSlow by remember(request) { mutableStateOf(false) }
                LaunchedEffect(request) { delay(PLACEHOLDER_AFTER); isSlow = true }
                if (isSlow) Box(Modifier.fillMaxSize().padding(2.dp).background(ZulixTheme.colors.countBadge, RoundedCornerShape(30)))
            }
            AsyncImage(request, contentDescription, loader, Modifier.fillMaxSize(),
                onSuccess = { isLoading = false },
                onError = { error ->
                    // A server without this picture says so; anything else may work next time.
                    if ((error.result.throwable as? HttpException)?.response?.code in 400..499) missing += url!!
                    index++
                })
        }
        fallback != null -> FontEmoji(fallback)
    }
}

/** Twice the server's size: below that, its 64 px copy scaled up well looks as good. */
private const val ORIGINAL_ABOVE = 96

private val PLACEHOLDER_AFTER = 150.milliseconds

/** An emoji drawn with the phone's font, filling the space a picture would. */
@Composable
private fun FontEmoji(text: String) = BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    val density = LocalDensity.current
    // Sized like the pictures, so it doesn't follow the font size setting.
    Text(text, Modifier.clearAndSetSemantics {}, maxLines = 1, softWrap = false, textAlign = TextAlign.Center,
        fontSize = with(density) { (maxHeight * 0.86f).toSp() }, lineHeight = with(density) { (maxHeight * 1.15f).toSp() })
}

/** Pictures the server doesn't have, such as Twitter's for emoji newer than that set, so they're not asked for again. */
private val missing: MutableSet<String> = ConcurrentHashMap.newKeySet()
