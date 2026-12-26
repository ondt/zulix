package dev.ondt.zulix.ui.components

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import dev.ondt.zulix.R

/** How far the touch area goes past the text on each side: up to the buttons beside the title, but not under them. */
private val TitleOverhang = 4.dp

/**
 * For the title of a top bar that names a conversation, a channel or a person. A tap opens what's about it, which [label]
 * says to TalkBack, and holding it copies the [link] to it. The [links] in its name have their own taps. It's as easy to hit as a button.
 */
@Composable
internal fun Modifier.barTitle(label: String, link: () -> String?, links: NameLinks? = null, onOpen: () -> Unit): Modifier {
    val copy = rememberCopy(R.string.link_copied)
    return layout { measurable, constraints ->
        // The text stays where it is without this.
        val overhang = TitleOverhang.roundToPx()
        val title = measurable.measure(constraints.offset(horizontal = 2 * overhang))
        layout(title.width - 2 * overhang, title.height) { title.place(-overhang, 0) }
    }
        .clip(MaterialTheme.shapes.small)
        .combinedClickable(
            onClickLabel = label,
            onClick = onOpen,
            onLongClickLabel = stringResource(R.string.action_copy_link_short),
            onLongClick = { link()?.let(copy) },
        )
        .then(if (links == null) Modifier else Modifier.tapAreas(links.areas))
        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
        .padding(horizontal = TitleOverhang)
        .wrapContentSize(Alignment.CenterStart)
}
