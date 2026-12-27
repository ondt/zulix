package dev.ondt.zulix.ui.feed

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.ui.components.SteadyMotion
import dev.ondt.zulix.ui.theme.ZulixColors
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * How the reactions under a message change. One that comes grows and fades in, one that goes does the reverse, and one that
 * changes gets its new width, color and text. The others move to make room, and so does what's around the row with its height.
 *
 * Everything has its final size from the first frame on, and nothing is composed or measured again on the way. Only the row's
 * height is laid out in each frame, if it changes at all, and the rest is only drawn elsewhere.
 */
@Stable
internal class ReactionMotion(first: List<ReactionChip>) {
    /** The message's reactions now. */
    private var chips = first

    /** Those, and after them the ones that are on their way out. */
    var shown by mutableStateOf(first)
        private set

    /** The change that's going on. */
    var change by mutableStateOf<Change?>(null)
        private set

    /** Where the pills are once nothing moves, from the last layout. */
    private var places = emptyMap<Emoji, Pill>()
    private var height = 0

    /** A pill as it's drawn, in pixels. */
    internal class Pill(val x: Float, val y: Float, val width: Float, val yours: Float, val scale: Float = 1f, val alpha: Float = 1f) {
        /** Before it comes, and after it went. */
        fun gone() = Pill(x, y, width, yours, scale = GONE_SCALE, alpha = 0f)
    }

    /** From how the row looked before it, [from] and [fromHeight], to how it's laid out now. */
    @Stable
    inner class Change internal constructor(
        private val from: Map<Emoji, Pill>,
        private val fromHeight: Int,
        private val were: List<ReactionChip>,
    ) {
        private val place = Animatable(0f)
        private val growth = Animatable(0f)
        private val fade = Animatable(0f)
        private val leaving = Animatable(0f)

        /** How much of the new text of a pill shows, rather than the old. */
        val textPart: () -> Float = { fade.value.coerceIn(0f, 1f) }

        fun before(emoji: Emoji) = were.find { it.emoji == emoji }

        val changesHeight get() = fromHeight != height
        val heightNow get() = if (changesHeight) lerp(fromHeight, height, place.value).coerceAtLeast(0) else height

        internal fun pill(emoji: Emoji): Pill? {
            val to = places[emoji]
            val start = from[emoji] ?: to?.gone() ?: return to
            val end = to ?: start.gone()
            return Pill(
                lerp(start.x, end.x, place.value),
                lerp(start.y, end.y, place.value),
                lerp(start.width, end.width, place.value),
                lerp(start.yours, end.yours, textPart()),
                lerp(start.scale, end.scale, growth.value),
                lerp(start.alpha, end.alpha, if (to == null) leaving.value.coerceIn(0f, 1f) else textPart()),
            )
        }

        /** With [leavingFast], a pill that goes is out of sight before the row, as it gets lower, cuts it off. */
        internal suspend fun run(
            growing: FiniteAnimationSpec<Float>,
            fading: FiniteAnimationSpec<Float>,
            leavingFast: FiniteAnimationSpec<Float>,
        ) {
            coroutineScope {
                // What's around the row moves along with its height, so that doesn't go past where it ends.
                launch { place.animateTo(1f, SteadyMotion.defaultSpatialSpec()) }
                launch { growth.animateTo(1f, growing) }
                launch { fade.animateTo(1f, fading) }
                launch { leaving.animateTo(1f, leavingFast) }
            }
            if (change === this) {
                shown = chips
                change = null
            }
        }
    }

    /** Before the row is composed with the [new] reactions. */
    fun update(new: List<ReactionChip>) {
        if (new == chips) return
        // Reading how far it is mustn't have the row composed again in each frame.
        Snapshot.withoutReadObservation {
            val from = HashMap<Emoji, Pill>()
            for (chip in shown) pill(chip.emoji)?.let { from[chip.emoji] = it }
            val old = shown
            change = Change(from, change?.heightNow ?: height, chips)
            shown = new + old.filter { chip -> new.none { it.emoji == chip.emoji } }
        }
        chips = new
    }

    private fun pill(emoji: Emoji): Pill? = change.let { if (it == null) places[emoji] else it.pill(emoji) }

    /** Lays the pills out in lines, as many in each as fit, with [above] over them. Those on their way out take no room. */
    fun measurePolicy(above: Dp) = MeasurePolicy { measurables, constraints ->
        val gap = ReactionGap.roundToPx()
        val pills = measurables.map { it.measure(Constraints(maxWidth = constraints.maxWidth)) }
        // As in the web app, the content's last margin s above them, and s below (reactions.css), which is the message's
        // bottom padding here.
        var x = 0
        var y = above.roundToPx()
        var line = 0
        val now = chips
        places = now.indices.associate { index ->
            val pill = pills[index]
            if (x > 0 && x + pill.width > constraints.maxWidth) {
                x = 0
                y += line + gap
                line = 0
            }
            val place = Pill(x.toFloat(), y.toFloat(), pill.width.toFloat(), if (now[index].isYours) 1f else 0f)
            x += pill.width + gap
            line = maxOf(line, pill.height)
            now[index].emoji to place
        }
        height = if (now.isEmpty()) 0 else y + line
        val emojis = shown.map { it.emoji }
        layout(if (constraints.hasBoundedWidth) constraints.maxWidth else pills.sumOf { it.width + gap }, change?.heightNow ?: height) {
            pills.forEachIndexed { index, placeable ->
                val pill = pill(emojis[index]) ?: return@forEachIndexed
                placeable.placeRelative(pill.x.roundToInt(), pill.y.roundToInt())
            }
        }
    }

    /** Draws the pill of [emoji] around its content, as wide as it is now. */
    fun Modifier.pill(emoji: Emoji, colors: ZulixColors): Modifier = this
        .graphicsLayer {
            val pill = pill(emoji)
            shape = if (change == null || pill == null) ReactionPillShape else PillOfWidth(pill.width)
            clip = true
            if (pill != null) {
                scaleX = pill.scale
                scaleY = pill.scale
                alpha = pill.alpha
            }
        }
        .drawWithContent {
            val pill = pill(emoji)
            val width = pill?.width ?: size.width
            val yours = pill?.yours ?: 0f
            val left = if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f
            val radius = pillRadius(size.height)
            drawRoundRect(
                lerp(colors.reactionBackground, colors.reactionBackgroundYours, yours),
                Offset(left, 0f),
                Size(width, size.height),
                CornerRadius(radius),
            )
            drawContent()
            val edge = lerp(1.dp.toPx(), 1.5.dp.toPx(), yours)
            drawRoundRect(
                lerp(colors.reactionBorder, colors.reactionBorderYours, yours),
                Offset(left + edge / 2, edge / 2),
                Size(width - edge, size.height - edge),
                CornerRadius(radius - edge / 2),
                Stroke(edge),
            )
        }

    /** Nothing shows below the row while it's lower than its pills. */
    fun Modifier.cutToHeight(): Modifier = drawWithContent {
        if (change?.changesHeight == true) {
            clipRect(-size.width, -size.height, size.width * 2, size.height) { this@drawWithContent.drawContent() }
        } else {
            drawContent()
        }
    }
}

/** The motion of a message's reactions, now [chips]. They're there at once when the message itself comes. */
@Composable
internal fun rememberReactionMotion(chips: List<ReactionChip>): ReactionMotion {
    val motion = remember { ReactionMotion(chips) }
    motion.update(chips)
    val change = motion.change
    if (change != null) {
        val scheme = MaterialTheme.motionScheme
        LaunchedEffect(change) { change.run(scheme.fastSpatialSpec(), scheme.defaultEffectsSpec(), scheme.fastEffectsSpec()) }
    }
    return motion
}

/** 21px. One line's pill is lower than twice that, so its ends are half circles. */
private val ReactionPillRadius = 24.dp
internal val ReactionPillShape = RoundedCornerShape(ReactionPillRadius)

private fun Density.pillRadius(height: Float) = minOf(ReactionPillRadius.toPx(), height / 2)

/** [ReactionPillShape] on a part of what it's on, or on more than that. */
private class PillOfWidth(private val width: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val left = if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f
        return Outline.Rounded(RoundRect(Rect(Offset(left, 0f), Size(width, size.height)), CornerRadius(density.pillRadius(size.height))))
    }
}

private const val GONE_SCALE = 0.6f
