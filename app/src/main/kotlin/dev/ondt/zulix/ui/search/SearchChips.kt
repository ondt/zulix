package dev.ondt.zulix.ui.search

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.model.toSearch
import dev.ondt.zulix.core.search.SearchSuggestion
import dev.ondt.zulix.core.search.TypedSearch
import dev.ondt.zulix.core.search.TypedTerm
import dev.ondt.zulix.core.search.parseSearch
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.controlLabel
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.home.annotatedStringResource
import dev.ondt.zulix.ui.home.nameStyle
import dev.ondt.zulix.ui.home.searchDirectNames
import dev.ondt.zulix.ui.theme.ZulixTheme

// The row under the search field: where the search looks, then the filters, or suggestions while you type.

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

private fun Modifier.fadingEnds(state: LazyListState, width: Dp = 28.dp) =
    graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
        drawContent()
        val fade = width.toPx()
        if (state.canScrollForward) {
            val start = size.width - fade
            drawRect(
                Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), start, size.width),
                Offset(start, 0f),
                Size(fade, size.height),
                blendMode = BlendMode.DstIn,
            )
        }
        if (state.canScrollBackward) {
            drawRect(
                Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, fade),
                size = Size(fade, size.height),
                blendMode = BlendMode.DstIn,
            )
        }
    }

private val ChipShape = RoundedCornerShape(8.dp)

/** Longer names end in an ellipsis, so that the next chip shows too. */
private val MostWidth = 280.dp

/** [scope], if the search is limited to one place, and with [hasFilters] the ways to narrow it further. */
@Composable
internal fun FilterChips(
    scope: Narrow?,
    realm: RealmState,
    hasFilters: Boolean,
    onRemoveScope: () -> Unit,
    onChoose: (NarrowWay) -> Unit,
    modifier: Modifier = Modifier,
) = ChipRow(modifier) {
    if (scope != null) item(key = "scope") { ScopeChip(scope, realm, onRemoveScope) }
    if (hasFilters) items(NarrowWay.within(scope), key = { it.name }) { way -> FilterChip(way) { onChoose(way) } }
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
private fun ChipText(text: AnnotatedString, modifier: Modifier = Modifier, fontStyle: FontStyle? = null) = Text(
    text,
    modifier.padding(vertical = 4.dp),
    fontStyle = fontStyle,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    style = controlLabel,
)

/** Where the search looks. Tapping it, or its cross, searches everything instead. */
@Composable
private fun ScopeChip(scope: Narrow, realm: RealmState, onRemove: () -> Unit) {
    val colors = ZulixTheme.colors
    val conversation = (scope as? Narrow.InConversation)?.conversation
    val channelId = (conversation as? Conversation.Topic)?.channelId ?: (scope as? Narrow.InChannel)?.channelId
    InputChip(
        selected = true,
        onClick = onRemove,
        modifier = Modifier.widthIn(max = MostWidth),
        label = {
            if (conversation is Conversation.Direct) {
                ChipText(
                    if (conversation.otherUserIds.isEmpty()) {
                        AnnotatedString(stringResource(R.string.search_with_yourself))
                    } else {
                        annotatedStringResource(R.string.search_with, searchDirectNames(conversation, realm))
                    },
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val channel = channelId?.let(realm::channel)?.name ?: stringResource(R.string.unknown_channel)
                    // A long channel's name leaves room for the topic's.
                    ChipText(AnnotatedString(channel), if (conversation == null) Modifier else Modifier.widthIn(max = 100.dp))
                    if (conversation is Conversation.Topic) {
                        AppIcon(R.drawable.ic_chevron_right, Modifier.padding(horizontal = 2.dp), size = 14.dp)
                        ChipText(topicNameText(conversation.topic, realm), fontStyle = conversation.nameStyle)
                    }
                }
            }
        },
        leadingIcon = {
            val place = remember(scope, realm.selfUserId) { scope.toSearch(realm.selfUserId).terms.firstOrNull() }
            SearchIcon(place, realm, 20.dp, 18.dp, R.drawable.ic_symbol_search)
        },
        trailingIcon = {
            AppIcon(
                R.drawable.ic_symbol_close,
                size = InputChipDefaults.IconSize,
                contentDescription = stringResource(R.string.search_remove_scope),
            )
        },
        shape = ChipShape,
        colors = InputChipDefaults.inputChipColors(
            selectedContainerColor = colors.selected,
            selectedLabelColor = colors.onSelected,
            selectedLeadingIconColor = colors.onSelected,
            selectedTrailingIconColor = colors.onSelected,
        ),
    )
}

/** What to go on with, for [text] in the field. Null until worked out, which is the last text's meanwhile. */
@Composable
internal fun rememberSuggestions(text: String?, scope: Narrow?, realm: RealmState, viewModel: SearchViewModel): List<SearchSuggestion>? {
    val latest by produceState<List<SearchSuggestion>?>(null, text, scope) {
        if (text.isNullOrBlank()) {
            value = null
            return@produceState
        }
        viewModel.suggestions(text, scope).collect { found ->
            val typed = parseSearch(text, realm)
            val within = scope?.toSearch(realm.selfUserId)?.terms.orEmpty()
            // What's typed already shows its results.
            val other = found.filter { it.open != null || it.terms != within + typed.search?.terms.orEmpty() }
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

/** The suggestions in place of the filters. Each says only what it adds to what's typed. */
@Composable
internal fun SuggestionChips(
    suggestions: List<SearchSuggestion>,
    text: String,
    scope: Narrow?,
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
    val typed = remember(text, scope, realm) {
        scope?.toSearch(realm.selfUserId)?.terms.orEmpty() + parseSearch(text, realm).terms.mapNotNull { it.term }
    }
    ChipRow(modifier, state) { items(suggestions) { SuggestionChip(it, typed, realm) { onPick(it) } } }
}

@Composable
private fun SuggestionChip(suggestion: SearchSuggestion, typed: List<SearchTerm>, realm: RealmState, onClick: () -> Unit) {
    val colors = ZulixTheme.colors
    val resources = LocalResources.current
    val open = suggestion.open
    // Words typed go away with a suggestion that completes them, and don't tell the suggestions apart.
    val added = suggestion.terms.filter { it !in typed }.ifEmpty { suggestion.terms }
    val topic = added.singleOrNull { it is SearchTerm.Topic && !it.isNegated } as? SearchTerm.Topic
    SuggestionChip(
        onClick,
        label = {
            if (open != null) {
                ChipText(AnnotatedString(open.inWords?.let { stringResource(it) } ?: "${open.operator}:"))
            } else if (topic != null) {
                val channel = added.firstNotNullOfOrNull { it as? SearchTerm.InChannel }
                val place = Conversation.Topic(channel?.channelId ?: 0, topic.topic)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    ChipText(topicNameText(topic.topic, realm), Modifier.weight(1f, fill = false), place.nameStyle)
                    if (channel != null) {
                        Text(
                            stringResource(R.string.search_suggested_topic_channel, realm.channel(channel.channelId)?.name.orEmpty()),
                            Modifier.widthIn(max = 100.dp),
                            color = colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = controlLabel,
                        )
                    }
                }
            } else {
                ChipText(AnnotatedString(remember(added, realm, resources) { added.inWords(resources, realm).whole }))
            }
        },
        modifier = Modifier.widthIn(max = MostWidth),
        icon = {
            if (open != null) {
                AppIcon(open.icon, size = SuggestionChipDefaults.IconSize)
            } else {
                SearchIcon(topic ?: added.lastOrNull(), realm, 20.dp, SuggestionChipDefaults.IconSize, R.drawable.ic_symbol_search)
            }
        },
        shape = ChipShape,
        colors = SuggestionChipDefaults.suggestionChipColors(labelColor = colors.text, iconContentColor = colors.text),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    )
}
