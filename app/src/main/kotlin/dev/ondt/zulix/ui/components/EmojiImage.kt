package dev.ondt.zulix.ui.components

import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.decode.DataSource
import coil3.network.HttpException
import dev.ondt.zulix.core.image.EmojiOriginals
import dev.ondt.zulix.data.EmojiImages
import dev.ondt.zulix.data.EmojiOriginalStore
import dev.ondt.zulix.data.EmojiResize
import dev.ondt.zulix.data.OriginalEmoji
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds

/**
 * An emoji picture, at the size [modifier] gives it, which [size] says beforehand: finding it out only while measuring
 * would compose every emoji of a message then, all in the same frame. Tries [urls] in turn, and if none of them
 * works, draws [fallback] with the phone's font in the same space, so nothing moves. Animated
 * pictures play while they're on screen, unless the phone has animations turned off.
 *
 * Google's and Twitter's pictures come with the app at 128 and 160 px, and are used in place of
 * the server's 64 px ones. Each picture is scaled to the exact size it's drawn at (see [EmojiResize]).
 * A custom emoji ([isCustom], with its server copy as the one url) drawn above 64 px uses the copy
 * made from its upload once there is one (see [EmojiOriginalStore]), and the 64 px copy until then.
 *
 * Without a [fallback] (a custom emoji) a grey square holds the place if the picture takes a
 * moment. With one (a standard emoji) the space stays empty instead, because the picture usually
 * comes from the app or the cache at once and the phone's version flashing first would look like a glitch.
 */
@Composable
fun EmojiImage(
    urls: List<String>,
    size: Dp,
    modifier: Modifier = Modifier,
    fallback: String? = null,
    contentDescription: String? = null,
    isCustom: Boolean = false,
) {
    val expected = with(LocalDensity.current) { size.roundToPx() }
    // What it really gets may be a pixel off, as a text rounds the room for what's in it.
    var pixels by remember(expected) { mutableIntStateOf(expected) }
    Box(modifier.onSizeChanged { pixels = minOf(it.width, it.height) }, contentAlignment = Alignment.Center) {
        Picture(urls, pixels, fallback, contentDescription, isCustom)
    }
}

@Composable
private fun Picture(urls: List<String>, pixels: Int, fallback: String?, contentDescription: String?, isCustom: Boolean) {
    val context = LocalContext.current
    val shown = LocalFirstShown.current
    val filter = if (isInMutedRow) ZulixTheme.colors.muted.emojiFilter else null
    val customUrl = urls.singleOrNull()?.takeIf { isCustom && pixels > EmojiOriginals.SERVER_SIZE }
    val originals = remember(context) { EmojiOriginalStore.get(context) }
    // Only read where it can matter, so that small emoji don't follow it.
    val original = customUrl?.let { originals.state(it).value }
    if (customUrl != null) {
        val isOpen by originals.isOpen
        val isUnmetered by originals.isUnmetered.collectAsState()
        LaunchedEffect(customUrl, pixels, original, isOpen, isUnmetered) {
            shown?.await()
            originals.onDrawn(customUrl, pixels)
        }
    }
    val tries = rememberPictureTries(urls)
    val candidates = remember(urls, customUrl, original, pixels, tries.number) {
        EmojiImages.candidates(context, urls, customUrl, original, pixels).filterNot { it in missing }
    }
    var index by remember(candidates, tries.number) { mutableIntStateOf(0) }
    // Whether one of them may load another time.
    val canPass = remember(candidates, tries.number) { booleanArrayOf(false) }
    // Not again when the upload's copy takes the place of the server's.
    var isLoading by remember(urls) { mutableStateOf(true) }
    val data = candidates.getOrNull(index)
    val request = remember(data, pixels, context) { data?.let { EmojiImages.request(context, it, pixels, shown) } }
    val requested = remember(request) { SystemClock.elapsedRealtime() }
    if (tries.needsMore) Spacer(Modifier.fillMaxSize().triedAgain(tries))
    // Stays while the picture is loaded again by itself.
    if (tries.needsMore && fallback != null) FontEmoji(fallback, filter)
    when {
        request != null -> {
            if (isLoading && fallback == null && !tries.needsMore) {
                var isSlow by remember(request) { mutableStateOf(false) }
                LaunchedEffect(request) {
                    delay(PLACEHOLDER_AFTER)
                    isSlow = true
                }
                if (isSlow) Box(Modifier.fillMaxSize().padding(2.dp).background(ZulixTheme.colors.emojiPlaceholder, RoundedCornerShape(30)))
            }
            AsyncImage(
                request,
                contentDescription,
                EmojiImages.loader(context),
                Modifier.fillMaxSize(),
                colorFilter = filter,
                onSuccess = { success ->
                    isLoading = false
                    tries.onSuccess()
                    // For checking with "adb logcat -s EmojiImage" where slow pictures come from.
                    val took = SystemClock.elapsedRealtime() - requested
                    val source = success.result.dataSource
                    if (took >= SLOW_LOG_MS || source == DataSource.NETWORK) Log.d(TAG, "$data at $pixels px: $source, $took ms")
                },
                onError = { error ->
                    val throwable = error.result.throwable
                    when {
                        data is OriginalEmoji && original != null ->
                            if (throwable is OriginalEmoji.Gone) originals.lost(data.url, original) else originals.unreadable(data.url)

                        // A server without this picture says so; anything else may work next time.
                        (throwable as? HttpException)?.response?.code in 400..499 -> missing += data as String
                    }
                    if (mayPass(throwable)) canPass[0] = true
                    index++
                    if (index == candidates.size) tries.onError(canPass[0])
                },
            )
        }

        fallback != null && !tries.needsMore -> FontEmoji(fallback, filter)
    }
}

private val PLACEHOLDER_AFTER = 150.milliseconds

private const val SLOW_LOG_MS = 100
private const val TAG = "EmojiImage"

/**
 * An emoji drawn with the phone's font, whole and in the middle of the space a picture would fill.
 *
 * The line it's laid out on is scaled to that space. In the phone's own font, the line is as high
 * as the emoji itself, or a little higher, whichever font the emoji comes from. So neither that
 * font's proportions nor the font size setting, which the scaling cancels out, cut anything off.
 */
@Composable
private fun FontEmoji(text: String, filter: ColorFilter?) {
    val measurer = rememberTextMeasurer(cacheSize = 1)
    // For the few that the phone draws as plain signs.
    val color = LocalTextStyle.current.color.takeOrElse { LocalContentColor.current }
    Spacer(
        Modifier.fillMaxSize().then(if (filter == null) Modifier else Modifier.graphicsLayer { colorFilter = filter }).drawWithCache {
            if (size.isEmpty()) return@drawWithCache onDrawBehind {}
            val style = TextStyle(color, fontSize = size.minDimension.toSp(), fontFamily = FontFamily.Default)
            val line = measurer.measure(text, style, softWrap = false, maxLines = 1)
            val scale = minOf(size.width / line.size.width, size.height / line.size.height)
            onDrawBehind {
                withTransform({
                    translate((size.width - line.size.width * scale) / 2, (size.height - line.size.height * scale) / 2)
                    scale(scale, scale, Offset.Zero)
                }) { drawText(line) }
            }
        },
    )
}

/** Pictures the server doesn't have, such as Twitter's for emoji newer than that set, so they're not asked for again. */
private val missing: MutableSet<String> = ConcurrentHashMap.newKeySet()
