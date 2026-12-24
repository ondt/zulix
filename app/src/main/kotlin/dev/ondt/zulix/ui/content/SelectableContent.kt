package dev.ondt.zulix.ui.content

import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.SelectedParts

/*
 * For selecting text in a message (ui/feed/SelectTextSheet.kt). Compose copies the characters of
 * each Text the selection covers, which here aren't always the ones to copy: padding around code
 * and mentions, icons and math are characters too, and list markers and table cells are Texts of
 * their own. So while a message is selectable, its texts say in annotations what to copy.
 */

/** Set where the content is for selecting text: its links don't open then, and its texts say how to copy them. */
val LocalSelectable = staticCompositionLocalOf<SelectableTexts?> { null }

/** Whose texts are the ones on screen, to know what of the message is selected. */
class SelectableTexts {
    /** What of the message each text is, by its ID (see [SelectedParts]). */
    private val owners = HashMap<Int, Any?>()

    internal fun newId(): Int = owners.size.also { owners[it] = null }

    internal fun setOwner(id: Int, owner: Any?) {
        owners[id] = owner
    }

    /** What of the message [selection] has. Call it when the texts are laid out. */
    fun selected(selection: SelectionState): SelectedParts? {
        val place = SelectedPlace.of(selection) ?: return null
        val selected = place.start..<place.start + place.text.length
        val parts = SelectedParts()
        var start = 0
        for (text in selection.getSelectableTexts()) {
            val end = start + text.length
            val from = selected.first.coerceIn(start, end) - start
            val to = (selected.last + 1).coerceIn(start, end) - start
            start = end
            val owner = text.id()?.let(owners::get) ?: continue
            parts.add(
                owner,
                if (owner is Block) {
                    mapOf(0 to (from..<to))
                } else {
                    text.getStringAnnotations(PART, from, to).associate { part ->
                        part.item.toInt() to (maxOf(from, part.start) - part.start..<minOf(to, part.end) - part.start)
                    }
                },
            )
        }
        return parts
    }
}

/** The markers of the list items that start with the next text, such as "• ". */
internal val LocalItemMarker = compositionLocalOf { "" }

/** Copied in place of the text it's on, all of it even if only a part is selected. */
internal const val COPIED_AS = "dev.ondt.zulix.copiedAs"

/** On an inline: its number in [SelectedParts]. */
internal const val PART = "dev.ondt.zulix.part"

/** On a whole text: what goes between the one before it and this one, if not a line break. */
private const val SEPARATOR = "dev.ondt.zulix.separator"

/** On a text's first character: the list marker before it. */
private const val MARKER = "dev.ondt.zulix.marker"

/**
 * On each piece of a text: which text it is, and where in it the piece starts. No character comes
 * twice in a piece, so the first one of a selection is enough to tell where the selection starts.
 */
private const val PLACE = "dev.ondt.zulix.place"

/**
 * This text with how to copy it next to the others, if the message is selectable. [owner] is what of the message it is
 * (see [SelectedParts]).
 */
@Composable
fun AnnotatedString.selectable(separator: String? = null, owner: Any? = null): AnnotatedString {
    val texts = LocalSelectable.current
    if (texts == null || isEmpty()) return this
    val marker = LocalItemMarker.current
    val id = remember(texts) { texts.newId() }
    texts.setOwner(id, owner)
    return remember(this, separator, marker, id) {
        AnnotatedString.Builder(this).apply {
            if (separator != null) addStringAnnotation(SEPARATOR, separator, 0, length)
            if (marker.isNotEmpty()) addStringAnnotation(MARKER, marker, 0, 1)
            addPlaces(this@selectable.text, id)
        }.toAnnotatedString()
    }
}

private fun AnnotatedString.Builder.addPlaces(text: String, id: Int) {
    var start = 0
    val seen = HashSet<Char>()
    for ((index, char) in text.withIndex()) {
        if (seen.add(char)) continue
        addStringAnnotation(PLACE, "$id:$start", start, index)
        start = index
        seen.clear()
        seen += char
    }
    addStringAnnotation(PLACE, "$id:$start", start, text.length)
}

/**
 * What's selected: [text], [start] characters into all of a message's texts one after another.
 * It can be selected again in the same message laid out anew, which SelectionState's own Saver
 * didn't manage in a sheet. SelectionState doesn't tell where its selection is, so [PLACE] does.
 */
class SelectedPlace(val start: Int, val text: String) {
    companion object {
        /** The place of what's selected now. Call it when the texts are laid out. */
        fun of(selection: SelectionState): SelectedPlace? {
            val selected = selection.selectedTexts.filter { it.isNotEmpty() }
            val first = selected.firstOrNull() ?: return null
            val id = first.id() ?: return null
            val from = first.place()?.substringAfter(':') ?: return null
            var before = 0
            for (text in selection.getSelectableTexts()) {
                if (text.id() == id) {
                    val start = before + text.text.indexOf(first.text[0], from.toInt())
                    return SelectedPlace(start, selected.joinToString("") { it.text })
                }
                before += text.length
            }
            return null
        }
    }
}

private fun AnnotatedString.place() = getStringAnnotations(PLACE, 0, length).firstOrNull { it.start == 0 && it.end > 0 }?.item
private fun AnnotatedString.id() = place()?.substringBefore(':')?.toInt()

/** Selects what was at [place], unless the message has changed there. Call it when the texts are laid out. */
fun SelectionState.select(place: SelectedPlace) {
    val texts = getSelectableTexts().joinToString("") { it.text }
    if (texts.startsWith(place.text, place.start)) select(TextRange(place.start, place.start + place.text.length))
}

/** The text to copy for the parts of a message's texts that are selected, as SelectionState has them. */
fun copiedText(selection: List<AnnotatedString>): String = buildString {
    // A selection can start at the very end of a text, or end at the very start of one.
    val selected = selection.filter { it.isNotEmpty() }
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
