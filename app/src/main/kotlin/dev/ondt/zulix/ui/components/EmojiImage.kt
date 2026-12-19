package dev.ondt.zulix.ui.components

import android.os.SystemClock
import android.util.Log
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
 * An emoji picture, at whatever size [modifier] gives it. Tries [urls] in turn, and if none of them
 * works, draws [fallback] with the phone's font in the same space, so nothing moves. Animated
 * pictures play while they're on screen, unless the phone has animations turned off.
 *
 * Google's and Twitter's pictures come with the app at 128 and 160 px, and are used in place of
 * the server's 64 px ones. Each picture is scaled to the exact size it's drawn at (see [EmojiResize]).
 * A custom emoji ([isCustom], with its server copy as the one url) drawn above 64 px uses the copy
 * made from its upload once there is one (see [EmojiOriginalStore]), and the 64 px copy until then.
 * [isInMessage] lets it fetch the upload at once on a network that counts data.
 *
 * Without a [fallback] (a custom emoji) a grey square holds the place if the picture takes a
 * moment. With one (a standard emoji) the space stays empty instead, because the picture usually
 * comes from the app or the cache at once and the phone's version flashing first would look like a glitch.
 */
@Composable
fun EmojiImage(
    urls: List<String>,
    modifier: Modifier = Modifier,
    fallback: String? = null,
    contentDescription: String? = null,
    isCustom: Boolean = false,
    isInMessage: Boolean = false,
) = BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
    val context = LocalContext.current
    val pixels = minOf(constraints.maxWidth, constraints.maxHeight).takeIf { it in 1 until Constraints.Infinity } ?: 0
    val customUrl = urls.singleOrNull()?.takeIf { isCustom && pixels > EmojiOriginals.SERVER_SIZE }
    val originals = remember(context) { EmojiOriginalStore.get(context) }
    // Only read where it can matter, so that small emoji don't follow it.
    val original = customUrl?.let { originals.state(it).value }
    if (customUrl != null) {
        val isOpen by originals.isOpen
        LaunchedEffect(customUrl, pixels, original, isOpen) { originals.onDrawn(customUrl, pixels, isInMessage) }
    }
    val candidates = remember(urls, customUrl, original, pixels) {
        EmojiImages.candidates(context, urls, customUrl, original, pixels).filterNot { it in missing }
    }
    var index by remember(candidates) { mutableIntStateOf(0) }
    var isLoading by remember(candidates) { mutableStateOf(true) }
    val data = candidates.getOrNull(index)
    val request = remember(data, pixels, context) { data?.let { EmojiImages.request(context, it, pixels) } }
    val requested = remember(request) { SystemClock.elapsedRealtime() }
    when {
        request != null -> {
            if (isLoading && fallback == null) {
                var isSlow by remember(request) { mutableStateOf(false) }
                LaunchedEffect(request) {
                    delay(PLACEHOLDER_AFTER)
                    isSlow = true
                }
                if (isSlow) Box(Modifier.fillMaxSize().padding(2.dp).background(ZulixTheme.colors.countBadge, RoundedCornerShape(30)))
            }
            AsyncImage(
                request,
                contentDescription,
                EmojiImages.loader(context),
                Modifier.fillMaxSize(),
                onSuccess = { success ->
                    isLoading = false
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
                    index++
                },
            )
        }

        fallback != null -> FontEmoji(fallback)
    }
}

private val PLACEHOLDER_AFTER = 150.milliseconds

private const val SLOW_LOG_MS = 100
private const val TAG = "EmojiImage"

/** An emoji drawn with the phone's font, filling the space a picture would. */
@Composable
private fun FontEmoji(text: String) = BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    val density = LocalDensity.current
    // Sized like the pictures, so it doesn't follow the font size setting.
    Text(
        text,
        Modifier.clearAndSetSemantics {},
        maxLines = 1,
        softWrap = false,
        textAlign = TextAlign.Center,
        fontSize = with(density) { (maxHeight * 0.86f).toSp() },
        lineHeight = with(density) { (maxHeight * 1.15f).toSp() },
    )
}

/** Pictures the server doesn't have, such as Twitter's for emoji newer than that set, so they're not asked for again. */
private val missing: MutableSet<String> = ConcurrentHashMap.newKeySet()
