package dev.ondt.zulip.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Size
import dev.ondt.zulip.ui.theme.ZulipTheme

/**
 * A custom emoji, at whatever size [modifier] gives it. Animated ones play while
 * they're on screen, unless the phone has animations turned off.
 */
@Composable
fun EmojiImage(url: String, modifier: Modifier = Modifier, contentDescription: String? = null) {
    val context = LocalContext.current
    // The server makes them all 64 px, so one copy does for every place they appear in.
    val request = remember(url, context) { ImageRequest.Builder(context).data(url).size(Size.ORIGINAL).crossfade(false).build() }
    var isLoading by remember(url) { mutableStateOf(true) }
    Box(modifier) {
        if (isLoading) Box(Modifier.fillMaxSize().padding(2.dp).background(ZulipTheme.colors.countBadge, RoundedCornerShape(30)))
        AsyncImage(request, contentDescription, Modifier.fillMaxSize(), onSuccess = { isLoading = false }, onError = { isLoading = false })
    }
}
