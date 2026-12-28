package dev.ondt.zulix.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Search
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppMenu
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.components.NAME
import dev.ondt.zulix.ui.components.StateBehind
import dev.ondt.zulix.ui.components.TextWithNames
import dev.ondt.zulix.ui.components.rememberMarkedWhile
import dev.ondt.zulix.ui.components.rowDetailsColor
import dev.ondt.zulix.ui.theme.ZulixTheme

/**
 * How a recent search is written.
 *
 * TODO: Only one of these will stay. Then this enum and its row on the debug page (DebugVariants.kt) go, with the parts of
 *  [RecentRow] for the others. Without TEXT, so do [LinkedWords] and the texts search_linked_*.
 */
enum class RecentSearchesLook {
    /** The words as text and each filter as a pill, in as many lines as they need. */
    PILLS,

    /** All of it as one sentence, cut after two lines. */
    TEXT,

    /** The words, and each filter on a line of its own below them. */
    LINES,
}

/** A search from before. What the page's [scope] says already is left out. */
@Composable
internal fun RecentRow(
    search: Search,
    scope: List<SearchTerm>,
    realm: RealmState,
    look: RecentSearchesLook,
    onSearch: () -> Unit,
    onForget: () -> Unit,
) = Box {
    val resources = LocalResources.current
    val follow = ZulixTheme.differences.topicsFollowChannel
    val phrases = remember(search, scope, realm, resources, follow) { (search.terms - scope.toSet()).phrases(resources, realm, follow) }
    val (words, filters) = phrases.partition { it.term.isPlainWords }
    var hasMenu by remember { mutableStateOf(false) }
    val remove = stringResource(R.string.search_recent_remove)
    GroupRow(
        Modifier.heightIn(min = 56.dp).semantics {
            customActions = listOf(
                CustomAccessibilityAction(remove) {
                    onForget()
                    true
                },
            )
        },
        onClick = onSearch,
        onLongClick = { hasMenu = true },
        onLongClickLabel = stringResource(R.string.more_options),
        // One line of text is then as high as the row at least is, and more lines have as much room around them. A line of the
        // sentence has less of its own than a pill.
        contentPadding = PaddingValues(16.dp, if (look == RecentSearchesLook.TEXT) 16.dp else 14.dp),
        interactionSource = rememberMarkedWhile(hasMenu),
        lead = { AppIcon(R.drawable.ic_symbol_history) },
        below = if (look == RecentSearchesLook.LINES && words.isNotEmpty() && filters.isNotEmpty()) ({ Lines(filters) }) else null,
    ) {
        when (look) {
            RecentSearchesLook.PILLS -> Pills(phrases)
            RecentSearchesLook.TEXT -> Sentence(phrases)
            RecentSearchesLook.LINES -> Lines(words.ifEmpty { filters })
        }
    }
    AppMenu(
        hasMenu,
        { hasMenu = false },
        listOf(MenuAction(remove, R.drawable.ic_symbol_delete, isDestructive = true, onClick = onForget)),
    )
}

/** The words and the pills in lines. Words alone in the first line count only as high as their letters, so that the gaps look like the others. */
@Composable
private fun Pills(phrases: List<Phrase>) = Layout({ for (phrase in phrases) PillOrWords(phrase) }) { measurables, constraints ->
    val gap = 8.dp.roundToPx()
    val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
    val lines = ArrayList<MutableList<Int>>()
    var used = 0
    for ((index, placeable) in placeables.withIndex()) {
        if (lines.isEmpty() || used + gap + placeable.width > constraints.maxWidth) {
            lines += mutableListOf(index)
            used = placeable.width
        } else {
            lines.last() += index
            used += gap + placeable.width
        }
    }
    // What a line of text has above and below its letters.
    val above = 5.sp.roundToPx()
    val below = 4.sp.roundToPx()
    fun isTrimmed(line: List<Int>) = lines.size > 1 && line.singleOrNull()?.let { phrases[it].term.isPlainWords } == true
    val heights = lines.map { line -> line.maxOf { placeables[it].height } - if (isTrimmed(line)) above + below else 0 }
    layout(constraints.maxWidth, heights.sum() + gap * (lines.size - 1)) {
        var y = 0
        for ((line, height) in lines.zip(heights)) {
            var x = 0
            for (index in line) {
                val placeable = placeables[index]
                placeable.placeRelative(x, if (isTrimmed(line)) y - above else y + (height - placeable.height) / 2)
                x += placeable.width + gap
            }
            y += height + gap
        }
    }
}

@Composable
private fun PillOrWords(phrase: Phrase) {
    if (phrase.term.isPlainWords) return Text(phrase.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    val fill = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(Modifier.background(fill, MaterialTheme.shapes.small).padding(horizontal = 8.dp, vertical = 4.dp)) {
        ProvideTextStyle(MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface)) {
            // The channel's icon says that it's a place.
            OneLine(phrase, if (phrase.name != null && !phrase.term.isNegated) NAME else phrase.text, fill)
        }
    }
}

/** Each on a line of its own. */
@Composable
private fun Lines(phrases: List<Phrase>) = Column { for (phrase in phrases) OneLine(phrase, phrase.text) }

/** The icon of a muted or followed one stays when the name is cut. */
@Composable
private fun OneLine(phrase: Phrase, text: String, fill: Color = Color.Unspecified) = Row(verticalAlignment = Alignment.CenterVertically) {
    val name = phrase.name?.copy(state = null)
    TextWithNames(AnnotatedString(text), listOfNotNull(name), Modifier.weight(1f, fill = false), fill = fill, maxLines = 1)
    phrase.name?.state?.let { StateBehind(it) }
}

/** "restart from Marta Ruiz in # design > Release plan with a link". What links the names and the words is quieter than they are. */
@Composable
private fun Sentence(phrases: List<Phrase>) {
    val quiet = SpanStyle(rowDetailsColor)
    val text = buildAnnotatedString {
        phrases.forEachIndexed { index, phrase ->
            if (index > 0) append(' ')
            val linked = phrase.linked
            val link = linked.text.removeSuffix(linked.value)
            withStyle(quiet) { append(if (index == 0) link.replaceFirstChar { it.uppercase() } else link) }
            append(linked.value)
        }
    }
    TextWithNames(text, phrases.mapNotNull { it.name }, maxLines = 2)
}
