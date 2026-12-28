package dev.ondt.zulix.ui.channel

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.graphicsLayer
import dev.ondt.zulix.ui.AnimationSpeed
import dev.ondt.zulix.ui.ScreenMotion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** Which of a channel's two views is open, and how a tap goes from one to the other, by a [SwitchMotion]. */
@Stable
internal class ViewSwitching(val pager: PagerState) {
    /** Where a [small change][SwitchMotion.SMALL] is, from [TOPICS] to [FEED]: how far it moved, and how far it faded. */
    private val moved = Animatable(0f)
    private val faded = Animatable(0f)

    /** Whether the views change in place. The pager is at the new one already, and [changing] draws both where they seem to be. */
    var isFading by mutableStateOf(false)
        private set

    /** The last tap, as one may come while the change of another goes on. */
    private var tap: Any? = null

    /** 0 at the topics, 1 at the feed, and between them during a swipe or a change. */
    val position: Float
        get() = (if (isFading) moved.value else pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, 1f)

    /** Whether both views show, on their way in a swipe or a change. */
    val isMoving: Boolean by derivedStateOf { isFading || pager.currentPageOffsetFraction != 0f }

    /** The view that was open when they began to move. */
    private var from by mutableIntStateOf(pager.currentPage)

    suspend fun watch() = coroutineScope {
        launch { snapshotFlow { if (isMoving) null else pager.currentPage }.collect { if (it != null) from = it } }
        // The pager can come to rest a pixel beside a page, as it rounds. Without this, the views would count as moving from then on.
        snapshotFlow { !pager.isScrollInProgress && pager.currentPageOffsetFraction.let { it != 0f && abs(it) < NEARLY_THERE } }
            .collect { if (it) pager.scrollToPage(pager.currentPage) }
    }

    /**
     * How much of the floating button of the view at [index] there is, from 0 to 1, while they move. The one that was there
     * is gone halfway, and the other one only comes when its view is nearly in place. Turning back takes the same way.
     */
    fun shownOf(index: Int): Float = (1f - abs(position - index) / (if (index == from) GONE_AFTER else COMES_WITHIN)).coerceAtLeast(0f)

    /** Opens the other view, or the one it was coming from. */
    suspend fun toggle(motion: SwitchMotion, slide: AnimationSpec<Float>) {
        val to = if (pager.targetPage == TOPICS) FEED else TOPICS
        // One that's still sliding, as after a swipe, goes on from where it is.
        if (motion == SwitchMotion.SMALL && (isFading || !pager.isScrollInProgress)) return fadeTo(to)
        val speed = currentCoroutineContext()[MotionDurationScale] as? AnimationSpeed
        val scale = speed?.atLeast(motion.leastScale) ?: return pager.animateScrollToPage(to, animationSpec = slide)
        withContext(scale) { pager.animateScrollToPage(to, animationSpec = slide) }
    }

    private suspend fun fadeTo(to: Int) {
        val mine = Any()
        tap = mine
        if (!isFading) {
            val from = pager.currentPage.toFloat()
            moved.snapTo(from)
            faded.snapTo(from)
        }
        isFading = true
        try {
            pager.scrollToPage(to)
            coroutineScope {
                launch { moved.animateTo(to.toFloat(), Slide) }
                launch { faded.animateTo(to.toFloat(), ScreenMotion.SharedAxisFade) }
            }
        } finally {
            if (tap === mine) isFading = false
        }
    }

    /** For the view at [index]: draws it where it seems to be while they change, wherever the pager has it. [side] is -1 from right to left. */
    fun Modifier.changing(index: Int, side: Int) = graphicsLayer {
        if (!isFading) return@graphicsLayer
        val at = index - pager.currentPage - pager.currentPageOffsetFraction
        translationX = side * size.width * ((index - moved.value) * ScreenMotion.SLIDE_FRACTION - at)
        alpha = if (index == FEED) faded.value else 1f - faded.value
    }

    private companion object {
        /** Parts of the way from one view to the other. */
        const val GONE_AFTER = 0.5f
        const val COMES_WITHIN = 0.25f
        const val NEARLY_THERE = 0.003f

        /** The default of slideInHorizontally, for a part of the way and not for pixels. */
        val Slide = spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 0.001f)
    }
}
