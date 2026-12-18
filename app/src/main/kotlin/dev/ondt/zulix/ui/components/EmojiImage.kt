package dev.ondt.zulix.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.network.HttpException
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Size
import dev.ondt.zulix.ui.theme.ZulixTheme
import java.util.concurrent.ConcurrentHashMap

/**
 * An emoji picture, at whatever size [modifier] gives it. Tries [urls] in turn, and if none of them
 * works, draws [fallback] with the phone's font in the same space, so nothing moves. Animated
 * pictures play while they're on screen, unless the phone has animations turned off.
 *
 * Without a [fallback] (a custom emoji) a grey square holds the place while the picture loads.
 * With one (a standard emoji) the space stays empty instead, because the picture usually comes
 * from the cache at once and the phone's version flashing first would look like a glitch.
 */
@Composable
fun EmojiImage(urls: List<String>, modifier: Modifier = Modifier, fallback: String? = null, contentDescription: String? = null) {
    val context = LocalContext.current
    val candidates = remember(urls) { urls.filterNot { it in missing } }
    var index by remember(candidates) { mutableIntStateOf(0) }
    var isLoading by remember(candidates) { mutableStateOf(true) }
    val url = candidates.getOrNull(index)
    // The server makes them all 64 px, so one copy does for every place they appear in.
    val request = remember(url, context) {
        url?.let { ImageRequest.Builder(context).data(it).size(Size.ORIGINAL).crossfade(false).build() }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        when {
            request != null -> {
                if (isLoading && fallback == null) {
                    Box(Modifier.fillMaxSize().padding(2.dp).background(ZulixTheme.colors.countBadge, RoundedCornerShape(30)))
                }
                AsyncImage(request, contentDescription, Modifier.fillMaxSize(),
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
}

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
