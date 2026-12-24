package dev.ondt.zulix.ui.compose

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.util.fastForEachIndexed
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.feed.EmojiView
import kotlin.math.roundToInt

/**
 * The emoji of [message] that are one character of its text, each drawn where that is: custom ones, and those written by
 * their names. Standard ones look like those typed on the keyboard, which the phone draws. Taps are for the text below.
 */
@Composable
internal fun EmojiPictures(
    message: MessageText,
    sizes: PillSizes,
    layout: () -> TextLayoutResult?,
    scroll: ScrollState,
    style: TextStyle,
    realm: RealmState,
    modifier: Modifier = Modifier,
) {
    val shown = message.shownEmoji
    if (shown.isEmpty()) return
    val side = with(LocalDensity.current) { sizes.emojiSide.toDp() }
    Layout(
        {
            for (placed in shown) {
                Box(contentAlignment = Alignment.Center) {
                    val text = placed.emoji.text?.takeIf(EmojiPaint::hasGlyph)
                    if (text != null) {
                        Text(text, Modifier.clearAndSetSemantics { }, style = style, maxLines = 1, softWrap = false)
                    } else {
                        EmojiView(placed.emoji, realm, side)
                    }
                }
            }
        },
        modifier.clipToBounds(),
    ) { measurables, constraints ->
        val result = layout()
        val text = result?.layoutInput?.text?.text.orEmpty()
        val places = text.indices.filter { message.emoji(text[it]) != null }
        val pictures = measurables.map { it.measure(Constraints.fixed(sizes.emojiWidth.roundToInt(), sizes.lineHeight.roundToInt())) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            if (result == null) return@layout
            pictures.fastForEachIndexed { index, picture ->
                val at = places.getOrNull(index) ?: return@fastForEachIndexed
                val line = result.getLineForOffset(at)
                val middle = (result.getLineTop(line) + result.getLineBottom(line)) / 2 - scroll.value
                picture.place(result.getBoundingBox(at).left.roundToInt(), (middle - picture.height / 2f).roundToInt())
            }
        }
    }
}
