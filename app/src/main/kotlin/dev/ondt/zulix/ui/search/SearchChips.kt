package dev.ondt.zulix.ui.search

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.search.SearchSuggestion
import dev.ondt.zulix.core.search.TypedSearch
import dev.ondt.zulix.core.search.TypedTerm
import dev.ondt.zulix.core.search.parseSearch
import dev.ondt.zulix.core.search.toText
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.controlLabel
import dev.ondt.zulix.ui.theme.ZulixTheme

// The row under the search field: the filters, or suggestions while you type.

/**
 * As high as a chip is to touch, so that nothing below moves as the chips change. It scrolls, and fades where there's
 * more.
 */
@Composable
private fun ChipRow(modifier: Modifier = Modifier, state: LazyListState = rememberLazyListState(), content: LazyListScope.() -> Unit) =
    LazyRow(
        modifier.fillMaxWidth().heightIn(min = 48.dp).fadingEnds(state),
        state,
        PaddingValues(horizontal = GroupMargin),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )

/** How wide the fade at a cut-off end is at most. */
internal val FadeWidth = 28.dp

/** Fades out what [state] can scroll to, less so where only a little of it is cut off. */
internal fun Modifier.fadingEnds(state: ScrollState) = fadingEnds({ state.value }, { state.maxValue - state.value })

private fun Modifier.fadingEnds(state: LazyListState) =
    fadingEnds({ if (state.canScrollBackward) Int.MAX_VALUE else 0 }, { if (state.canScrollForward) Int.MAX_VALUE else 0 })

private fun Modifier.fadingEnds(before: () -> Int, after: () -> Int) =
    graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
        drawContent()
        val start = minOf(FadeWidth.toPx(), before().toFloat())
        if (start > 0) {
            drawRect(
                Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, start),
                size = Size(start, size.height),
                blendMode = BlendMode.DstIn,
            )
        }
        val end = minOf(FadeWidth.toPx(), after().toFloat())
        if (end > 0) {
            drawRect(
                Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - end, size.width),
                Offset(size.width - end, 0f),
                Size(end, size.height),
                blendMode = BlendMode.DstIn,
            )
        }
    }

private val ChipShape = RoundedCornerShape(8.dp)

/** Longer names end in an ellipsis, so that the next chip shows too. */
private val MostWidth = 280.dp

/** The ways to narrow the search. */
@Composable
internal fun FilterChips(onChoose: (NarrowWay) -> Unit, modifier: Modifier = Modifier) = ChipRow(modifier) {
    items(NarrowWay.entries, key = { it.name }) { way -> FilterChip(way) { onChoose(way) } }
}

@Composable
private fun FilterChip(way: NarrowWay, onClick: () -> Unit) {
    val colors = ZulixTheme.colors
    FilterChip(
        false,
        onClick,
        label = { ChipText(AnnotatedString(stringResource(way.label))) },
        trailingIcon = { AppIcon(R.drawable.ic_symbol_arrow_drop_down, size = FilterChipDefaults.IconSize) },
        shape = ChipShape,
        colors = FilterChipDefaults.filterChipColors(labelColor = colors.text, iconColor = colors.text),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    )
}

private val NarrowWay.label: Int
    @StringRes get() = when (this) {
        NarrowWay.PERSON -> R.string.search_person
        NarrowWay.CHANNEL -> R.string.search_channel
        NarrowWay.HAS -> R.string.search_has
        NarrowWay.DATE -> R.string.search_date
        NarrowWay.MORE -> R.string.search_more
    }

@Composable
private fun ChipText(text: AnnotatedString, modifier: Modifier = Modifier, color: Color = Color.Unspecified) = Text(
    text,
    modifier.padding(vertical = 4.dp),
    color = color,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    style = controlLabel,
)

/** What to go on with, for the text in the field. Null until worked out, which is the last text's meanwhile. */
@Composable
internal fun rememberSuggestions(
    pills: List<SearchTerm>,
    text: String?,
    realm: RealmState,
    viewModel: SearchViewModel,
): List<SearchSuggestion>? {
    val latest by produceState<List<SearchSuggestion>?>(null, text, pills) {
        if (text.isNullOrBlank()) {
            value = null
            return@produceState
        }
        viewModel.suggestions(pills, text).collect { found ->
            val typed = parseSearch(text, realm)
            // What's typed already shows its results.
            val other = found.filter { it.open != null || it.terms != pills + typed.search?.terms.orEmpty() }
            value = if (typed.isWordsOnly) other.kindByKind() else other
        }
    }
    return latest
}

/** Whether the last thing typed is a word that could begin anything, rather than go on with a channel's or topic's name. */
private val TypedSearch.isWordsOnly
    get() = terms.lastOrNull()?.operator == TypedTerm.WORDS && terms.getOrNull(terms.size - 2)?.operator !in setOf("channel", "topic")

/**
 * The best of each kind first, then the second best of each and so on, so that all kinds are near the start of the row.
 * In a list they'd be one kind after another, as in the web app.
 */
private fun List<SearchSuggestion>.kindByKind(): List<SearchSuggestion> {
    val kinds = groupBy { it.kind }.toSortedMap().values
    val most = kinds.maxOfOrNull { it.size } ?: return this
    return (0 until most).flatMap { index -> kinds.mapNotNull { it.getOrNull(index) } }
}

/** Those you most likely mean come first. */
private val SearchSuggestion.kind: Int
    get() = if (open != null) {
        4
    } else {
        when (terms.lastOrNull()) {
            is SearchTerm.Sender -> 0
            is SearchTerm.InChannel -> 1
            is SearchTerm.Topic -> 2
            is SearchTerm.Is, is SearchTerm.Has, is SearchTerm.Channels, is SearchTerm.In -> 3
            is SearchTerm.Dm -> 5
            is SearchTerm.Mentions -> 6
            is SearchTerm.DmIncluding -> 7
            else -> 8
        }
    }

/** The suggestions in place of the filters. Each says only what it adds to what's typed, as it would be typed. */
@Composable
internal fun SuggestionChips(
    suggestions: List<SearchSuggestion>,
    pills: List<SearchTerm>,
    text: String,
    realm: RealmState,
    onPick: (SearchSuggestion) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = rememberLazyListState()
    // The new best ones are at the start.
    var shown by remember { mutableStateOf(suggestions) }
    LaunchedEffect(suggestions) {
        if (suggestions != shown) state.scrollToItem(0)
        shown = suggestions
    }
    val typed = remember(text, pills, realm) { pills + parseSearch(text, realm).terms.mapNotNull { it.term } }
    ChipRow(modifier, state) {
        items(suggestions) { suggestion ->
            val open = suggestion.open
            if (open != null) {
                val operator = "${if (open.isNegated) "-" else ""}${open.operator}:"
                TextChip(typedText(operator), { onPick(suggestion) }) { AppIcon(open.icon, size = SuggestionChipDefaults.IconSize) }
            } else {
                TermsChip(suggestion.terms.filter { it !in typed }.ifEmpty { suggestion.terms }, realm) { onPick(suggestion) }
            }
        }
    }
}

/** Ways to put [term] right, which means nothing: what may have been meant, choosing it, or the word itself. */
@Composable
internal fun RepairChips(term: TypedTerm, realm: RealmState, onReplace: (SearchTerm) -> Unit, onChoose: (NarrowWay) -> Unit) {
    val meant = remember(term, realm) { term.meant(realm) }
    ChipRow {
        items(meant) { choice -> TermsChip(listOf(choice), realm) { onReplace(choice) } }
        val (choose, way, icon) = when (term.operator) {
            in PEOPLE -> Triple(R.string.search_choose_person, NarrowWay.PERSON, R.drawable.ic_symbol_person)
            "channel" -> Triple(R.string.search_choose_channel, NarrowWay.CHANNEL, R.drawable.ic_symbol_tag)
            "date" -> Triple(R.string.search_choose_date, NarrowWay.DATE, R.drawable.ic_symbol_calendar_today)
            else -> Triple(null, null, null)
        }
        if (choose != null && way != null && icon != null) {
            item {
                TextChip(AnnotatedString(stringResource(choose)), { onChoose(way) }) {
                    AppIcon(icon, size = SuggestionChipDefaults.IconSize)
                }
            }
        }
        if (term.operand.isNotBlank()) {
            item {
                val word = AnnotatedString(stringResource(R.string.search_word_instead, term.operand))
                TextChip(word, { onReplace(SearchTerm.Words(term.operand, term.isNegated)) }) {
                    AppIcon(R.drawable.ic_symbol_search, size = SuggestionChipDefaults.IconSize)
                }
            }
        }
    }
}

/** A topic with its channel has the channel's name after its own, so that the topics can be told apart. */
@Composable
private fun TermsChip(terms: List<SearchTerm>, realm: RealmState, onClick: () -> Unit) {
    val channel = terms.firstNotNullOfOrNull { term -> (term as? SearchTerm.InChannel)?.takeIf { !it.isNegated } }
    val topic = terms.firstNotNullOfOrNull { it as? SearchTerm.Topic }
    val isTopic = topic != null && channel != null && terms.size == 2
    val text = (if (isTopic) listOf(topic) else terms).map { typedText(it.toText(realm)) }
    val name = channel?.let { realm.channel(it.channelId)?.name }
    TextChip(
        text.reduce { all, term -> all + AnnotatedString(" ") + term },
        onClick,
        end = if (isTopic && name != null) stringResource(R.string.search_suggested_topic_channel, name) else null,
    ) {
        SearchIcon(channel ?: topic ?: terms.lastOrNull(), realm, 20.dp, SuggestionChipDefaults.IconSize, R.drawable.ic_symbol_search)
    }
}

/** [text] as it's typed, with an operator in it in the accent color. */
@Composable
private fun typedText(text: String): AnnotatedString {
    val color = MaterialTheme.colorScheme.primary
    return remember(text, color) {
        val operator = OPERATOR.find(text)?.range
        AnnotatedString(text, listOfNotNull(operator?.let { AnnotatedString.Range(SpanStyle(color), it.first, it.last + 1) }))
    }
}

private val OPERATOR = Regex("^-?[a-z-]+:")

@Composable
private fun TextChip(text: AnnotatedString, onClick: () -> Unit, end: String? = null, icon: @Composable () -> Unit) {
    val colors = ZulixTheme.colors
    SuggestionChip(
        onClick,
        label = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                ChipText(text, Modifier.weight(1f, fill = false))
                if (end != null) ChipText(AnnotatedString(end), Modifier.widthIn(max = 100.dp), colors.textMuted)
            }
        },
        modifier = Modifier.widthIn(max = MostWidth),
        icon = icon,
        shape = ChipShape,
        colors = SuggestionChipDefaults.suggestionChipColors(labelColor = colors.text, iconContentColor = colors.text),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    )
}
