package dev.ondt.zulix.ui.person

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.ondt.zulix.R
import dev.ondt.zulix.core.image.mediumAvatarUrl
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.data.AvatarStore
import dev.ondt.zulix.ui.MorphSpot
import dev.ondt.zulix.ui.ViewerImage
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.avatarShape
import dev.ondt.zulix.ui.morphSpot
import dev.ondt.zulix.ui.rememberMorphSpot

/**
 * [user]'s picture on their profile, for which the [AvatarStore]'s copies are too small. A tap opens it large in the image viewer.
 * The server's 500 px version is fetched for it here only where data is free, and otherwise only by the viewer. Once it's on the
 * phone, it shows here too.
 */
@Composable
internal fun ProfilePicture(user: User, size: Dp, onOpen: (ViewerImage, MorphSpot) -> Unit, modifier: Modifier = Modifier) {
    val url = user.avatarUrl?.let { absoluteUrl(it) } ?: return Avatar(null, size, modifier)
    val large = remember(url) { mediumAvatarUrl(url) }
    val key = "profile picture $url"
    val spot = rememberMorphSpot(key)
    val corner = with(LocalDensity.current) { size.toPx() / 8 } // of avatarShape
    SideEffect { spot.corner = corner }
    Box(
        modifier.morphSpot(spot).size(size).clip(avatarShape(size))
            .clickable(onClickLabel = stringResource(R.string.profile_enlarge), role = Role.Image) {
                onOpen(ViewerImage(large ?: url, user.name, spotKey = key, thumbnail = url), spot)
            },
    ) {
        Avatar(url, size, onShown = { if (spot.cacheKey == null) spot.cacheKey = it })
        if (large != null) {
            val context = LocalPlatformContext.current
            val isUnmetered by remember(context) { AvatarStore.get(context).isUnmetered }.collectAsStateWithLifecycle()
            AsyncImage(
                remember(large, isUnmetered, context) {
                    ImageRequest.Builder(context).data(large).crossfade(false)
                        .networkCachePolicy(if (isUnmetered) CachePolicy.ENABLED else CachePolicy.DISABLED).build()
                },
                contentDescription = null,
                Modifier.size(size),
                contentScale = ContentScale.Crop,
                onSuccess = { spot.cacheKey = it.result.memoryCacheKey },
            )
        }
    }
}
