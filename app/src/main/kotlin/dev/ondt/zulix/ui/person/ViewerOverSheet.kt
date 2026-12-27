package dev.ondt.zulix.ui.person

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toSize
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.compose.asPainter
import dev.ondt.zulix.ui.ContainerTransform
import dev.ondt.zulix.ui.LocalContainerTransform
import dev.ondt.zulix.ui.LocalScreenBack
import dev.ondt.zulix.ui.MorphSpot
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.ScreenMotion
import dev.ondt.zulix.ui.ScreenStack
import dev.ondt.zulix.ui.ScreenStep
import dev.ondt.zulix.ui.ViewerMedia
import dev.ondt.zulix.ui.components.SheetWindow
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.media.MediaViewerScreen
import dev.ondt.zulix.ui.media.ViewerTheme
import dev.ondt.zulix.ui.morphSpot
import dev.ondt.zulix.ui.rememberMorphSpot
import dev.ondt.zulix.ui.rememberPlaces
import dev.ondt.zulix.ui.rememberScreenBack
import kotlinx.serialization.json.Json

/** A picture on a sheet that opens in the media viewer above it. */
@Stable
internal class EnlargedPicture(image: ViewerMedia?) {
    /** While the viewer's window is there. */
    var image by mutableStateOf(image)

    /** Where the picture is on the screen. */
    var place by mutableStateOf(Rect.Zero)

    /** What the picture showed when it was tapped. */
    var spot: MorphSpot? = null

    /** The viewer has the picture now, so the sheet shows a gap. */
    var isAway by mutableStateOf(false)

    fun open(image: ViewerMedia, spot: MorphSpot) {
        this.spot = spot
        this.image = image
    }

    companion object {
        val Saver = Saver<EnlargedPicture, String>(
            { it.image?.let { image -> Json.encodeToString(image) } },
            { EnlargedPicture(Json.decodeFromString<ViewerMedia>(it)) },
        )
    }
}

@Composable
internal fun rememberEnlargedPicture() = rememberSaveable(saver = EnlargedPicture.Saver) { EnlargedPicture(null) }

/** For the picture on the sheet. */
internal fun Modifier.enlarges(picture: EnlargedPicture) = this
    .onGloballyPositioned { picture.place = Rect(it.positionOnScreen(), it.size.toSize()) }
    .drawWithContent { if (!picture.isAway) drawContent() }

private object SheetBelow

/**
 * The media viewer for a [picture] of a sheet, in a window above the sheet's, which stays as it is. It opens and closes as it does
 * over a screen. A transform can't see into another window, so this one has a see-through screen under the viewer, with a copy
 * of the picture at its place.
 */
@Composable
internal fun ViewerOverSheet(picture: EnlargedPicture) {
    val image = picture.image ?: return
    val environment = LocalContentEnvironment.current
    val viewer = remember(image) { Screen.MediaViewer(listOf(image)) }
    // With a spot it was just tapped. Without one it was open before the screen turned.
    val backStack = remember(image) { mutableStateListOf<Any>(SheetBelow).apply { if (picture.spot == null) add(viewer) } }
    var wasOpen by remember(image) { mutableStateOf(false) }
    val transforms = remember(image) { ContainerTransform() }
    fun back() {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }
    SheetWindow({}, isOnBlack = { backStack.size > 1 }) {
        val screenBack = rememberScreenBack(backStack) {}
        val gestures = remember(screenBack) { screenBack.decorator<Any>() }
        val morphs = remember(transforms, screenBack) { transforms.decorator<Any>(screenBack) }
        CompositionLocalProvider(
            LocalNavigationEventDispatcherOwner provides screenBack,
            LocalScreenBack provides screenBack,
            LocalContainerTransform provides transforms,
        ) {
            ScreenStack(
                backStack,
                ::back,
                rememberPlaces(),
                listOf(rememberSaveableStateHolderNavEntryDecorator(), gestures, morphs),
                moveOf = { from, to, step ->
                    when {
                        transforms.opens(if (step == ScreenStep.FORWARD) to else from) -> ScreenMotion.Container
                        step == ScreenStep.FORWARD -> ScreenMotion.Forward
                        step == ScreenStep.BACK -> ScreenMotion.Backward
                        else -> ScreenMotion.BackwardAfterGesture
                    }
                },
                entryProvider = entryProvider {
                    entry<SheetBelow> {
                        Box(Modifier.fillMaxSize()) {
                            val spot = rememberMorphSpot(image.spotKey.orEmpty())
                            val place = picture.place
                            SideEffect {
                                picture.spot?.let {
                                    spot.corner = it.corner
                                    spot.cacheKey = it.cacheKey
                                }
                            }
                            var window by remember { mutableStateOf(Offset.Zero) }
                            Box(Modifier.fillMaxSize().onGloballyPositioned { window = it.positionOnScreen() })
                            val size = with(LocalDensity.current) { place.size.toDpSize() }
                            // The windows don't draw in step, so the copy is there while the picture on the sheet goes and comes back.
                            val context = LocalPlatformContext.current
                            val copy = remember(context) {
                                picture.spot?.cacheKey?.let { SingletonImageLoader.get(context).memoryCache?.get(it) }?.image?.asPainter(
                                    context,
                                )
                            }
                            val shape = RoundedCornerShape(picture.spot?.corner ?: 0f)
                            Box(Modifier.offset { (place.topLeft - window).round() }.size(size).morphSpot(spot).clip(shape)) {
                                if (copy !=
                                    null
                                ) {
                                    Image(copy, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                }
                            }
                            LaunchedEffect(spot) {
                                if (wasOpen || backStack.size > 1) return@LaunchedEffect
                                while (spot.showing == null) withFrameNanos {}
                                spot.open {
                                    transforms.willNavigate(viewer, backStack)
                                    backStack.add(viewer)
                                }
                            }
                        }
                    }
                    entry<Screen.MediaViewer>(metadata = { ContainerTransform.metadata(it) }) {
                        LaunchedEffect(Unit) {
                            wasOpen = true
                            repeat(2) { withFrameNanos {} }
                            picture.isAway = true
                        }
                        DisposableEffect(Unit) { onDispose { picture.isAway = false } }
                        ViewerTheme {
                            MediaViewerScreen(it, environment::absolute, ::back, onOpenExternally = { environment.onOpenLink(it.url) })
                        }
                    }
                },
            )
        }
    }
    if (wasOpen && !picture.isAway && backStack.size == 1) {
        LaunchedEffect(Unit) {
            // The sheet draws the picture again before the window goes.
            repeat(2) { withFrameNanos {} }
            picture.spot = null
            picture.image = null
        }
    }
}
