package dev.ondt.zulix.ui.content

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.AnnotatedString

/*
 * For selecting text in a message (ui/feed/SelectTextSheet.kt). Compose copies the characters of
 * each Text the selection covers, which here aren't always the ones to copy: padding around code
 * and mentions, icons and math are characters too, and list markers and table cells are Texts of
 * their own. So while a message is selectable, its texts say in annotations what to copy.
 */

/** Whether the content is for selecting text: its links don't open then, and its texts say how to copy them. */
val LocalIsSelectable = staticCompositionLocalOf { false }

/** The markers of the list items that start with the next text, such as "• ". */
internal val LocalItemMarker = compositionLocalOf { "" }

/** Copied in place of the text it's on, all of it even if only a part is selected. */
internal const val COPIED_AS = "dev.ondt.zulix.copiedAs"

/** On a whole text: what goes between the one before it and this one, if not a line break. */
private const val SEPARATOR = "dev.ondt.zulix.separator"

/** On a text's first character: the list marker before it. */
private const val MARKER = "dev.ondt.zulix.marker"

/** This text with how to copy it next to the others, if the message is selectable. */
@Composable
internal fun AnnotatedString.selectable(separator: String? = null): AnnotatedString {
    if (!LocalIsSelectable.current || isEmpty()) return this
    val marker = LocalItemMarker.current
    return remember(this, separator, marker) {
        AnnotatedString.Builder(this).apply {
            if (separator != null) addStringAnnotation(SEPARATOR, separator, 0, length)
            if (marker.isNotEmpty()) addStringAnnotation(MARKER, marker, 0, 1)
        }.toAnnotatedString()
    }
}

/** The text to copy for the parts of a message's texts that are selected, as SelectionState has them. */
fun copiedText(selected: List<AnnotatedString>): String = buildString {
    selected.forEachIndexed { index, text ->
        if (index > 0) append(text.annotation(SEPARATOR) ?: "\n")
        // As in a browser, a single item's text goes without its marker.
        if (selected.size > 1) append(text.annotation(MARKER).orEmpty())
        var from = 0
        for (range in text.getStringAnnotations(COPIED_AS, 0, text.length).filter { it.end > it.start }.sortedBy { it.start }) {
            append(text.text, from, range.start)
            append(range.item)
            from = range.end
        }
        append(text.text, from, text.length)
    }
}

private fun AnnotatedString.annotation(tag: String) = getStringAnnotations(tag, 0, length).firstOrNull()?.item
