package dev.ondt.zulix.ui.components

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import dev.ondt.zulix.ui.content.forEachPiece
import dev.ondt.zulix.ui.content.opensNearLinks
import dev.ondt.zulix.ui.content.underline
import dev.ondt.zulix.ui.theme.WEB_EM
import dev.ondt.zulix.ui.theme.ZulixTheme

/** A [text] of the app's own whose part [link] opens something. It looks like a link in a message, and has the touch area of one. */
@Composable
fun TextWithLink(
    text: String,
    link: String,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = LocalTextStyle.current,
) {
    val open by rememberUpdatedState(onOpen)
    val colors = ZulixTheme.colors
    val start = text.indexOf(link)
    val end = start + link.length
    val written = remember(text, link, colors) {
        val styles = TextLinkStyles(SpanStyle(colors.link), pressedStyle = SpanStyle(colors.linkActive))
        buildAnnotatedString {
            append(text, 0, start)
            withLink(LinkAnnotation.Clickable(link, styles) { open() }) { append(link) }
            append(text, end, text.length)
        }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val underlined = Modifier.drawBehind {
        // Compose lays the text out with the link's styles added, so only the characters are the same.
        val shown = layout?.takeIf { it.layoutInput.text.text == text } ?: return@drawBehind
        val em = shown.layoutInput.style.run { fontSize.toPx() * WEB_EM }
        shown.forEachPiece(start, end) { line, left, right, _, _ ->
            val place = underline(left, right, shown.getLineBaseline(line), em)
            drawRect(colors.linkUnderline(), place.topLeft, place.size)
        }
    }
    Text(written, modifier.then(underlined).opensNearLinks { layout }, color = color, style = style, onTextLayout = { layout = it })
}
