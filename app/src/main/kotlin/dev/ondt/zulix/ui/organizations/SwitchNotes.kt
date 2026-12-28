package dev.ondt.zulix.ui.organizations

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.FadeVisibility
import dev.ondt.zulix.ui.components.FloatingNote
import dev.ondt.zulix.ui.components.LocalBannerHost
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.aboveConnectionBanner
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

/** For a screen opened from outside the app in another organization than the one before: the way back to that. */
class WayBack(val here: String, val back: String, val onBack: () -> Unit, val onDismiss: () -> Unit)

/** For the screen that was opened. The ones opened from there don't have it. */
val LocalWayBack = staticCompositionLocalOf<WayBack?> { null }

/**
 * [content], and under it which organization this is now, with the [LocalWayBack], if there is one. That's no snackbar, which
 * would cover the end of [content]: it has its place from the first frame, and stays until it's used, swiped away or something is
 * sent. [below]: what's kept free under it.
 */
@Composable
fun AboveWayBack(modifier: Modifier = Modifier, below: () -> Dp = { 0.dp }, content: @Composable BoxScope.() -> Unit) = Column(modifier) {
    Box(Modifier.weight(1f).fillMaxWidth(), content = content)
    val way = LocalWayBack.current
    Box(Modifier.fillMaxWidth().animateContentSize()) {
        if (way != null) WayBackNote(way, Modifier.aboveHostBanner().padding(bottom = below()))
    }
}

/** Above a banner about the connection that's below the whole screen, and not in [AboveWayBack]'s content. */
@Composable
private fun Modifier.aboveHostBanner(): Modifier {
    val host = LocalBannerHost.current
    return if (host == null || host.isLeftToPage) this else aboveConnectionBanner()
}

@Composable
private fun WayBackNote(way: WayBack, modifier: Modifier) = SwipeToDismissBox(
    rememberSwipeToDismissBoxState(),
    backgroundContent = {},
    modifier = modifier,
    onDismiss = { way.onDismiss() },
) {
    val text = stringResource(R.string.organization_now_in, way.here)
    val back = stringResource(R.string.organization_back_to, way.back)
    val measurer = rememberTextMeasurer()
    val type = MaterialTheme.typography
    BoxWithConstraints(Modifier.padding(horizontal = NoteMargin).padding(bottom = 8.dp)) {
        val texts = measurer.measure(text, type.bodyMedium).size.width + measurer.measure(back, type.labelLarge).size.width
        Snackbar(
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            action = { TextAction(back, way.onBack, color = SnackbarDefaults.actionColor) },
            // With long names, neither would have room beside the other.
            actionOnNewLine = with(LocalDensity.current) { texts.toDp() } + AroundTexts > maxWidth,
        ) { Text(text, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    }
}

/** The space around and between the two texts of a snackbar and its button, at least. */
private val AroundTexts = 56.dp

/** Says for a moment which organization you've left, over the one that opened in its place. */
@Composable
fun BoxScope.LeftNote(note: SwitchNote.LoggedOut?, onDone: () -> Unit) {
    var shown by remember { mutableStateOf(note) } // while it fades out
    if (note != null) shown = note
    LaunchedEffect(note) {
        if (note == null) return@LaunchedEffect
        delay(SHOWN_FOR)
        onDone()
    }
    FadeVisibility(
        note != null,
        Modifier.align(Alignment.BottomStart).windowInsetsPadding(WindowInsets.safeDrawing).padding(NoteMargin).padding(
            bottom = AboveTabs,
        ),
    ) {
        FloatingNote(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            Text(
                stringResource(R.string.organization_left, shown?.organization.orEmpty()),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private val SHOWN_FOR = 4.seconds

/** Between the notes and the edges of the screen. */
private val NoteMargin = 12.dp

/** The height of Material's short navigation bar, which this isn't part of. */
private val AboveTabs = 64.dp
