package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R

/** Where everything in a sheet begins, as the rows of Material's lists do. */
val SheetMargin = 16.dp

@Composable
fun SheetTitle(text: String, modifier: Modifier = Modifier) = SheetTitle(AnnotatedString(text), modifier)

/**
 * A sheet's title, with a picture or a button at its [start], more in small beside it ([aside]), a button at
 * its [end] and what else it says [below] it. The buttons are higher than the title's line, but its place
 * under the handle is the same with and without them.
 */
@Composable
fun SheetTitle(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    aside: String? = null,
    start: (@Composable () -> Unit)? = null,
    end: (@Composable () -> Unit)? = null,
    below: (@Composable () -> Unit)? = null,
) = Column(modifier.fillMaxWidth().padding(start = SheetMargin, end = SheetMargin, bottom = 12.dp)) {
    val style = MaterialTheme.typography.titleLarge
    Row {
        if (start != null) Row(Modifier.padding(end = 12.dp).centeredOnLine(style.lineHeight)) { start() }
        Row(Modifier.weight(1f)) {
            Text(
                text,
                (if (aside == null) Modifier.weight(1f) else Modifier.alignByBaseline()).semantics { heading() },
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
                style = style,
            )
            if (aside != null) {
                Text(
                    aside,
                    Modifier.weight(1f).alignByBaseline().padding(start = 12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        if (end != null) Row(Modifier.centeredOnLine(style.lineHeight)) { end() }
    }
    if (below != null) {
        CompositionLocalProvider(
            LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant,
            LocalTextStyle provides MaterialTheme.typography.bodyMedium,
            content = below,
        )
    }
}

/** A title that's more than text, which gets its place and says it's a heading. */
@Composable
fun SheetTitle(title: @Composable (Modifier) -> Unit) =
    Box(Modifier.fillMaxWidth().padding(start = SheetMargin, end = SheetMargin, bottom = 12.dp)) { title(Modifier.semantics { heading() }) }

/** Takes the height of one [line] of text, and stands out above and below it by the same. */
internal fun Modifier.centeredOnLine(line: TextUnit) = layout { measurable, constraints ->
    val content = measurable.measure(constraints)
    val height = line.roundToPx()
    layout(content.width, height) { content.place(0, (height - content.height) / 2) }
}

/** What the choices below it are about. */
@Composable
fun SheetHeading(text: Int) = Text(
    stringResource(text),
    Modifier.padding(start = SheetMargin, end = SheetMargin, top = 16.dp, bottom = 4.dp).semantics { heading() },
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.titleSmall,
)

/** Between groups of a sheet's rows. */
@Composable
fun SheetDivider(modifier: Modifier = Modifier) = HorizontalDivider(modifier.padding(horizontal = SheetMargin, vertical = 4.dp))

/** Under a text to read and copy. [onCopy] is null while there's nothing to copy yet. [others] go between the two. */
@Composable
fun SheetCopyButtons(onClose: () -> Unit, onCopy: (() -> Unit)?, isEnabled: Boolean = true, others: @Composable () -> Unit = {}) =
    SheetButtons {
        TextAction(stringResource(R.string.close), onClose)
        others()
        if (onCopy != null) MainButton(stringResource(R.string.source_copy), onCopy, enabled = isEnabled)
    }

/** Under a text that scrolls: they keep their place. */
@Composable
fun SheetButtons(buttons: @Composable () -> Unit) = Column {
    HorizontalDivider()
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = SheetMargin, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    ) { buttons() }
}
