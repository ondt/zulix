package dev.ondt.zulix.ui.search

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.search.SearchSuggestion
import dev.ondt.zulix.core.search.TypedSearch
import dev.ondt.zulix.core.search.TypedTerm
import dev.ondt.zulix.core.search.parseSearch
import dev.ondt.zulix.core.search.toText
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.shownVisibility
import dev.ondt.zulix.ui.components.AppFilterChip
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.CHANNEL_SYMBOL
import dev.ondt.zulix.ui.components.ChipText
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.StateBehind
import dev.ondt.zulix.ui.components.appendSymbol
import dev.ondt.zulix.ui.components.channelSymbols
import dev.ondt.zulix.ui.components.fadingEnds
import dev.ondt.zulix.ui.components.rowDetailsColor
import dev.ondt.zulix.ui.components.shownVisibility
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.opensHeld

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

/** Longer names end in an ellipsis, so that the next chip shows too. */
private val MostWidth = 280.dp

/** The ways to narrow the search. */
@Composable
internal fun FilterChips(onChoose: (NarrowWay) -> Unit, modifier: Modifier = Modifier) = ChipRow(modifier) {
    items(NarrowWay.entries, key = { it.name }) { way ->
        AppFilterChip(stringResource(way.label), isOn = false, { onChoose(way) }, icon = way.icon, opensMore = true)
    }
}

internal val NarrowWay.label: Int
    @StringRes get() = when (this) {
        NarrowWay.PERSON -> R.string.search_person
        NarrowWay.CHANNEL -> R.string.search_channel
        NarrowWay.HAS -> R.string.search_has
        NarrowWay.DATE -> R.string.search_date
        NarrowWay.MORE -> R.string.search_more
    }

internal val NarrowWay.icon: Int
    @DrawableRes get() = when (this) {
        NarrowWay.PERSON -> R.drawable.ic_symbol_person
        NarrowWay.CHANNEL -> R.drawable.ic_symbol_tag
        NarrowWay.HAS -> R.drawable.ic_symbol_attach_file
        NarrowWay.DATE -> R.drawable.ic_symbol_calendar_today
        NarrowWay.MORE -> R.drawable.ic_symbol_tune
    }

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
                TextChip(typedText(operator), { onPick(suggestion) }) { AppIcon(open.icon, size = ButtonDefaults.ExtraSmallIconSize) }
            } else {
                TermsChip(suggestion.terms.filter { it !in typed }.ifEmpty { suggestion.terms }, realm, suggestion.terms) {
                    onPick(suggestion)
                }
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
                    AppIcon(icon, size = ButtonDefaults.ExtraSmallIconSize)
                }
            }
        }
        if (term.operand.isNotBlank()) {
            item {
                val word = AnnotatedString(stringResource(R.string.search_word_instead, term.operand))
                TextChip(word, { onReplace(SearchTerm.Words(term.operand, term.isNegated)) }) {
                    AppIcon(R.drawable.ic_symbol_search, size = ButtonDefaults.ExtraSmallIconSize)
                }
            }
        }
    }
}

/**
 * A channel has its symbol in front of its name, and a topic with its channel has that after its own name, so that the topics
 * can be told apart. Nothing else needs an icon there. [all] of the search says which channel a topic alone is in.
 */
@Composable
private fun TermsChip(terms: List<SearchTerm>, realm: RealmState, all: List<SearchTerm> = terms, onClick: () -> Unit) {
    val channel = terms.firstNotNullOfOrNull { term -> (term as? SearchTerm.InChannel)?.takeIf { !it.isNegated } }
    val topic = terms.firstNotNullOfOrNull { it as? SearchTerm.Topic }
    val isTopic = topic != null && channel != null && terms.size == 2
    val inTopic = channel?.takeIf { isTopic }?.let { realm.channel(it.channelId) }
    val held = remember(terms, all) { heldIn(terms, all, realm.selfUserId) }
    val text = (if (isTopic) listOf(topic) else terms).map { termText(it, realm) }
    TextChip(
        text.reduce { all, term -> all + AnnotatedString(" ") + term },
        onClick,
        channels = remember(terms, realm) {
            terms.mapNotNull { (it as? SearchTerm.InChannel)?.let { term -> realm.channel(term.channelId) } }
        },
        end = inTopic?.let {
            val archived = if (it.isArchived) " " + stringResource(R.string.archived_mark) else ""
            stringResource(R.string.search_suggested_topic_channel, "$CHANNEL_SYMBOL${it.name}$archived")
        },
        held = held,
        state = held.shownVisibility(realm),
        endState = inTopic?.shownVisibility,
        // Also in front of one to leave out.
        icon = if (channel != null || (terms.lastOrNull() as? SearchTerm.InChannel)?.let { realm.channel(it.channelId) } != null) {
            null
        } else {
            {
                SearchIcon(topic ?: terms.lastOrNull(), realm, 20.dp, ButtonDefaults.ExtraSmallIconSize, R.drawable.ic_symbol_search)
            }
        },
    )
}

/** What the [terms] of a chip are about, if it's one thing. [all] as in [TermsChip]. */
internal fun heldIn(terms: List<SearchTerm>, all: List<SearchTerm>, selfUserId: Int): HasSheet? {
    val topic = terms.firstNotNullOfOrNull { it as? SearchTerm.Topic }
    if (topic != null) {
        val channel = all.filterIsInstance<SearchTerm.InChannel>().singleOrNull { !it.isNegated } ?: return null
        return HasSheet.Talk(Conversation.Topic(channel.channelId, topic.topic)).takeIf { terms.all { it === topic || it == channel } }
    }
    return when (val term = terms.singleOrNull()) {
        is SearchTerm.InChannel -> HasSheet.InChannel(term.channelId)
        is SearchTerm.Sender -> HasSheet.Person(term.userId)
        is SearchTerm.Mentions -> HasSheet.Person(term.userId)
        is SearchTerm.DmIncluding -> term.userIds.singleOrNull()?.let { HasSheet.Person(it) }
        is SearchTerm.Dm -> HasSheet.Talk(Conversation.Direct.of(term.userIds, selfUserId))
        else -> null
    }
}

/** What the icon behind the name of a held channel or topic tells. */
@Composable
internal fun HasSheet?.shownVisibility(realm: RealmState): TopicVisibility? = when (this) {
    is HasSheet.InChannel -> realm.channel(channelId)?.shownVisibility
    is HasSheet.Talk -> shownVisibility(conversation, realm)
    else -> null
}

/** As it's typed, but a channel, a topic and a day as in the field's pills: `channel: mobile`. */
@Composable
private fun termText(term: SearchTerm, realm: RealmState): AnnotatedString {
    val channel = (term as? SearchTerm.InChannel)?.let { realm.channel(it.channelId) }
    val day = (term as? SearchTerm.Date)?.let { pillDay(LocalResources.current, it.day) }
    if (channel == null && term !is SearchTerm.Topic && day == null) return typedText(term.toText(realm))
    val operator = typedText("${if (term.isNegated) "-" else ""}${term.operator}:")
    val archived = AnnotatedString(" " + stringResource(R.string.archived_mark), SpanStyle(rowDetailsColor))
    return buildAnnotatedString {
        append(operator)
        append(' ')
        if (channel != null) {
            appendSymbol(channel)
            append(channel.name)
            if (channel.isArchived) append(archived)
        } else if (term is SearchTerm.Topic) {
            append(topicNameText(term.topic, realm))
        } else if (day != null) {
            append(day)
        }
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

/** Material has small buttons in place of its suggestion chips now, in the square form, which looks like a chip. */
@Composable
private fun TextChip(
    text: AnnotatedString,
    onClick: () -> Unit,
    /** Those whose symbols are in the text or the [end]. */
    channels: List<Channel> = emptyList(),
    end: String? = null,
    held: HasSheet? = null,
    /** Of what the [text] names, and of the channel in the [end]. */
    state: TopicVisibility? = null,
    endState: TopicVisibility? = null,
    icon: (@Composable () -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val height = ButtonDefaults.ExtraSmallContainerHeight
    OutlinedButton(
        onClick,
        ButtonDefaults.shapes(ButtonDefaults.squareShape, ButtonDefaults.extraSmallPressedShape),
        Modifier.heightIn(min = height).widthIn(max = MostWidth).opensHeld(held),
        // As AppFilterChip's label.
        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onSurface),
        contentPadding = ButtonDefaults.contentPaddingFor(height, hasStartIcon = icon != null),
    ) {
        if (icon != null) {
            icon()
            Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(height)))
        }
        val symbols = channelSymbols(channels)
        ChipText(text, Modifier.weight(1f, fill = false), symbols)
        if (state != null) StateBehind(state)
        if (end != null) {
            val shown = buildAnnotatedString {
                append(end.substringBefore(CHANNEL_SYMBOL))
                channels.firstOrNull()?.let(::appendSymbol)
                append(end.substringAfter(CHANNEL_SYMBOL))
                addStyle(SpanStyle(colors.onSurfaceVariant), 0, length)
            }
            ChipText(shown, Modifier.padding(start = 4.dp).widthIn(max = 120.dp), symbols)
            if (endState != null) StateBehind(endState)
        }
    }
}
