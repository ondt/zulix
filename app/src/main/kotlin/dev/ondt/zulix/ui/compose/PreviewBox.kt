package dev.ondt.zulix.ui.compose

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.ServerContentView
import dev.ondt.zulix.ui.components.SteadyMotion
import dev.ondt.zulix.ui.content.MessageContentView
import dev.ondt.zulix.ui.theme.messageTextStyle

/** One thing leaves before the other comes, or their words would lie over each other. */
private const val OUT_BY = 0.35f

/** How much shows of what leaves and of what comes, on the way from 0 to 1. */
internal fun leaving(part: Float) = (1f - part / OUT_BY).coerceIn(0f, 1f)
internal fun coming(part: Float) = ((part - OUT_BY) / (1f - OUT_BY)).coerceIn(0f, 1f)

/** The way between what's written in a box and its preview, which show in the same place. */
@Stable
internal class PreviewTurn(controls: State<Float>, fade: State<Float>, growth: State<Float>) {
    /** How much shows of the buttons for writing, and of the one that goes back to it. */
    val controls get() = leaving(controlsPart)
    val back get() = coming(controlsPart)
    private val controlsPart by controls

    /** How much shows of the text, and of the preview. */
    val text get() = leaving(fadePart)
    val shown get() = coming(fadePart)
    private val fadePart by fade

    /** How far a small box is from the height of the text to that of the preview. */
    val growth by growth

    /** What shows, also while it's still going away. */
    var preview by mutableStateOf<ServerContent<MessageContent>?>(null)

    val hasButton by derivedStateOf { controls.value > 0f }
    val hasPreview by derivedStateOf { fade.value > 0f || growth.value > 0f }
}

/** To [preview], or back to the text if that's null. The text stays until the server has answered, so that it never gives way to nothing. */
@Composable
internal fun rememberPreviewTurn(preview: ServerContent<MessageContent>?): PreviewTurn {
    LaunchedEffect(preview) { preview?.start() }
    val isThere = preview?.isAnswered == true
    val motion = SteadyMotion
    val controls = animateFloatAsState(if (preview != null) 1f else 0f, motion.defaultEffectsSpec(), label = "controls")
    val fade = animateFloatAsState(if (isThere) 1f else 0f, motion.defaultEffectsSpec(), label = "fade")
    val growth = animateFloatAsState(if (isThere) 1f else 0f, motion.defaultSpatialSpec(), label = "growth")
    val turn = remember { PreviewTurn(controls, fade, growth) }
    if (isThere) turn.preview = preview
    return turn
}

/** Whether there's something to show, if only why it failed. */
internal val ServerContent<*>.isAnswered get() = value != null || error != null

/** A message as it will look once it's sent, in place of its text. */
@Composable
internal fun PreviewText(preview: ServerContent<MessageContent>, isExpanded: Boolean) {
    val title = stringResource(R.string.tool_preview)
    Column(Modifier.semantics { paneTitle = title }) {
        // Expanded, it's right where the text was.
        if (!isExpanded) {
            Text(
                title,
                Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
            )
        }
        Column(
            Modifier.weight(1f, fill = isExpanded).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = if (isExpanded) 8.dp else 0.dp),
        ) {
            ServerContentView(preview, isCompact = true) {
                val style = messageTextStyle.copy(color = MaterialTheme.colorScheme.onSurface)
                CompositionLocalProvider(LocalTextStyle provides style) { MessageContentView(it) }
            }
        }
    }
}

/** What's from [top] to [bottom], in pixels, for what a growing box doesn't have room for yet. */
internal class Between(private val top: Int, private val bottom: Int = Int.MAX_VALUE) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val start = top.toFloat().coerceIn(0f, size.height)
        return Outline.Rectangle(Rect(0f, start, size.width, bottom.toFloat().coerceIn(start, size.height)))
    }
}
