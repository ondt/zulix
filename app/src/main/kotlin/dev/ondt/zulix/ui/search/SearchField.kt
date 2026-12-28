package dev.ondt.zulix.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Search
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.search.TypedTerm
import dev.ondt.zulix.core.search.takeFinished
import dev.ondt.zulix.core.search.toText
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.BotMark
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.FadeWidth
import dev.ondt.zulix.ui.components.FieldPillCross
import dev.ondt.zulix.ui.components.FieldPillFill
import dev.ondt.zulix.ui.components.PathText
import dev.ondt.zulix.ui.components.PillIconInset
import dev.ondt.zulix.ui.components.PillSelection
import dev.ondt.zulix.ui.components.StateBehind
import dev.ondt.zulix.ui.components.UserPicture
import dev.ondt.zulix.ui.components.WithPills
import dev.ondt.zulix.ui.components.beforeTap
import dev.ondt.zulix.ui.components.cursorBrush
import dev.ondt.zulix.ui.components.fadingEnds
import dev.ondt.zulix.ui.components.fieldPillHeight
import dev.ondt.zulix.ui.components.personInText
import dev.ondt.zulix.ui.components.pillFieldColor
import dev.ondt.zulix.ui.components.selectsPills
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.opensHeld
import dev.ondt.zulix.ui.person.rememberHold
import kotlinx.serialization.json.Json

// The field a search is typed in, as in the web app (search_pill.ts, input_pill.ts): the finished operators are
// pills, and what's still typed is plain text after them. How both look is up to this file alone.

/** What's in the search field. The [pills] are kept beside the text, so that keyboards see only what they typed. */
@Stable
internal class SearchFieldState(pills: List<SearchTerm>, val words: TextFieldState) {
    var pills by mutableStateOf(pills)
        private set

    /** What each pill in the field has: one term, or a channel and the topic after it, as `# mobile > release`. */
    val shownPills by derivedStateOf { this.pills.asShown() }

    val selection = PillSelection(words, { shownPills.size }) { remove(it) }

    val text get() = words.text.toString()

    val isEmpty get() = pills.isEmpty() && words.text.isEmpty()

    fun set(pills: List<SearchTerm>, text: String) = set(pills, text, text.length)

    private fun set(pills: List<SearchTerm>, text: String, cursor: Int) {
        selection.clear()
        this.pills = pills.distinct()
        words.edit {
            replace(0, length, text)
            selection = TextRange(cursor.coerceIn(0, length))
        }
    }

    fun set(search: Search, realm: RealmState) {
        val (words, pills) = search.terms.partition { it.isPlainWords }
        set(pills, words.joinToString(" ") { it.toText(realm) })
    }

    fun clear() = set(emptyList(), "")

    /** Makes pills of the operators in the text that are finished, all of them once [isDone] typing. */
    fun finish(realm: RealmState, isDone: Boolean) {
        val finished = takeFinished(text, words.selection.min, realm, isDone)
        if (finished.terms.isNotEmpty()) set(pills + finished.terms, finished.text, finished.cursor)
    }

    /** Without [person] a pill of several people keeps the others, and the one of a topic keeps its channel. */
    fun remove(index: Int, person: Int? = null) {
        val pill = shownPills.getOrNull(index)?.last() ?: return
        val smaller = pill.without(person)
        pills = if (smaller == null) pills - pill else pills.map { if (it == pill) smaller else it }.distinct()
        selection.clear()
    }
}

/**
 * A topic to leave out stays apart, as it isn't where the search looks. The web app shows its suggestions like this
 * (search_pill.ts maybe_generate_combined_channel_topic_pill).
 */
private fun List<SearchTerm>.asShown(): List<List<SearchTerm>> = fold(emptyList()) { shown, term ->
    val before = shown.lastOrNull()?.singleOrNull()
    val isPath = term is SearchTerm.Topic && !term.isNegated && before is SearchTerm.InChannel && !before.isNegated
    if (isPath) shown.dropLast(1) + listOf(listOf(before, term)) else shown + listOf(listOf(term))
}

internal val SearchTerm.isPlainWords get() = this is SearchTerm.Words && !isNegated

private fun SearchTerm.without(person: Int?): SearchTerm? = when (this) {
    is SearchTerm.Dm -> copy(userIds = userIds - setOfNotNull(person)).takeIf { person != null && it.userIds.isNotEmpty() }
    is SearchTerm.DmIncluding -> copy(userIds = userIds - setOfNotNull(person)).takeIf { person != null && it.userIds.isNotEmpty() }
    else -> null
}

private val SearchTerm.people
    get() = when (this) {
        is SearchTerm.Sender -> listOf(userId)
        is SearchTerm.Mentions -> listOf(userId)
        is SearchTerm.Dm -> userIds
        is SearchTerm.DmIncluding -> userIds
        else -> emptyList()
    }

@Composable
internal fun rememberSearchFieldState(initial: Search?, realm: RealmState): SearchFieldState {
    val (words, pills) = remember { initial?.terms.orEmpty().partition { it.isPlainWords } }
    val text = rememberTextFieldState(remember { words.joinToString(" ") { it.toText(realm) } })
    val saver = remember(text) {
        Saver<SearchFieldState, String>(
            save = { Json.encodeToString(Search(it.pills)) },
            restore = { SearchFieldState(Json.decodeFromString<Search>(it).terms, text) },
        )
    }
    return rememberSaveable(saver = saver) { SearchFieldState(pills, text) }
}

private val FieldHeight = 56.dp

/**
 * Material's search bar with [state]'s pills and text in one line, which scrolls. While you type its end shows, and
 * else the words searched for. The cross at its end is for [onClear]. [wrong] is a term in the text that means nothing.
 */
@Composable
internal fun SearchField(
    state: SearchFieldState,
    realm: RealmState,
    wrong: TypedTerm?,
    isActive: Boolean,
    focus: FocusRequester,
    onFocusChange: (Boolean) -> Unit,
    onSubmit: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    start: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var isFocused by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val wordsStyle = wordsStyle
    var viewport by remember { mutableIntStateOf(0) }
    var pillsWidth by remember { mutableIntStateOf(0) }
    val keyboard = LocalSoftwareKeyboardController.current

    // It may have the focus with the keyboard closed.
    fun startTyping() {
        focus.requestFocus()
        keyboard?.show()
    }
    val height = maxOf(FieldHeight, with(density) { MaterialTheme.typography.bodyLarge.lineHeight.toDp() } + 24.dp)
    Row(
        modifier.height(height).clip(CircleShape).background(pillFieldColor(isActive))
            // Anywhere in the field you can start typing.
            .beforeTap(state.selection::clear).pointerInput(focus, keyboard) { detectTapGestures { startTyping() } },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.padding(start = PillIconInset).size(48.dp), Alignment.Center) { start() }
        Row(
            Modifier.weight(1f).fillMaxHeight().padding(end = if (state.isEmpty) 16.dp else 0.dp)
                .onSizeChanged { viewport = it.width }.fadingEnds(scroll).horizontalScroll(scroll),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.fillMaxHeight().onSizeChanged { pillsWidth = it.width }
                    .padding(start = if (state.pills.isEmpty()) 0.dp else 4.dp),
            ) {
                state.shownPills.forEachIndexed { index, pill ->
                    Pill(
                        pill,
                        realm,
                        held = remember(state.pills, pill) { heldIn(pill, state.pills, realm.selfUserId) },
                        isSelected = index == state.selection.selected,
                        onSelect = {
                            startTyping()
                            state.selection.select(index)
                        },
                        onRemove = { state.remove(index, it) },
                    )
                }
            }
            // As wide as the text: by itself the field has room for at least ten letters.
            val typed = measurer.measure(state.text, wordsStyle, softWrap = false, maxLines = 1).size.width
            // Room to press and hold, for pasting, but no more, as it pushes the start of a wide pill out of view.
            val room = with(density) { (viewport - pillsWidth).toDp() }.coerceAtLeast(if (isFocused) 24.dp else 0.dp)
            Words(
                state,
                wrong,
                hint = stringResource(R.string.search_messages).takeIf { state.isEmpty },
                onSubmit,
                Modifier.width(maxOf(room, with(density) { typed.toDp() } + 12.dp)).focusRequester(focus).onFocusChanged {
                    isFocused = it.isFocused
                    onFocusChange(it.isFocused)
                },
            )
        }
        if (!state.isEmpty) {
            AppIconButton(R.drawable.ic_symbol_close, stringResource(R.string.search_clear), onClear, Modifier.padding(end = PillIconInset))
        }
    }
    val fade = with(density) { FadeWidth.roundToPx() }
    val isAtEnd = state.words.selection.max == state.words.text.length
    LaunchedEffect(isFocused, isAtEnd, state.pills, if (isFocused && !isAtEnd) 0 else scroll.maxValue) {
        // Once the change is laid out.
        withFrameNanos {}
        when {
            isFocused -> if (isAtEnd) scroll.scrollTo(scroll.maxValue)
            state.text.isNotBlank() -> scroll.scrollTo((pillsWidth - fade).coerceIn(0, scroll.maxValue))
            else -> scroll.scrollTo(0)
        }
    }
}

private val wordsStyle
    @Composable get() = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)

@Composable
private fun Words(state: SearchFieldState, wrong: TypedTerm?, hint: String?, onSubmit: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val markWrong = remember(wrong, colors.error) {
        wrong?.let {
            OutputTransformation {
                val start = asCharSequence().indexOf(it.text)
                val mark = SpanStyle(colors.error, textDecoration = TextDecoration.Underline)
                if (start >= 0) addStyle(mark, start, start + it.text.length)
            }
        }
    }
    WithPills(state.selection) {
        BasicTextField(
            state.words,
            modifier.selectsPills(state.selection),
            inputTransformation = state.selection,
            textStyle = wordsStyle,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            onKeyboardAction = { onSubmit() },
            lineLimits = TextFieldLineLimits.SingleLine,
            cursorBrush = cursorBrush(isShown = state.selection.selected == null),
            outputTransformation = markWrong,
            decorator = { field ->
                Box(Modifier.padding(horizontal = 4.dp), Alignment.CenterStart) {
                    if (hint != null) {
                        val quiet = colors.onSurfaceVariant
                        Text(
                            hint,
                            color = quiet,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    field()
                }
            },
        )
    }
}

/**
 * A finished operator, as `channel: mobile` in the web app. A tap selects it, its cross removes it, and holding it opens
 * the sheet of what's [held]. Several people each have a cross, and without [held] a sheet too. All of the field's
 * height belongs to the pill, for a finger.
 */
@Composable
private fun Pill(
    /** One, or a channel and its topic. */
    terms: List<SearchTerm>,
    realm: RealmState,
    held: HasSheet?,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onRemove: (person: Int?) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val resources = LocalResources.current
    val pill = terms.last()
    val path = terms.first() as? SearchTerm.InChannel
    val inWords = remember(terms, realm, resources) { terms.phrases(resources, realm).single().spoken }
    val style = MaterialTheme.typography.bodyLarge
    val people = pill.people
    val hold = rememberHold(held)
    Box(Modifier.fillMaxHeight(), Alignment.CenterStart) {
        FieldPillFill(isSelected)
        Row(
            Modifier.fillMaxHeight()
                // Unlike [opensHeld], it leaves holding the cross to that.
                .combinedClickable(
                    remember { MutableInteractionSource() },
                    indication = null,
                    onLongClickLabel = hold?.label,
                    onLongClick = hold?.onHold,
                    onClick = onSelect,
                )
                .semantics {
                    contentDescription = inWords
                    selected = isSelected
                    // Backspace selects it while the focus stays in the text.
                    liveRegion = LiveRegionMode.Polite
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (terms.size > 1 && path != null && pill is SearchTerm.Topic) {
                PathText(
                    realm.channel(path.channelId),
                    topicNameText(pill.topic, realm),
                    Modifier.padding(start = 8.dp).widthIn(max = (240.dp * LocalDensity.current.fontScale).coerceAtMost(260.dp))
                        .clearAndSetSemantics {},
                    maxLines = 1,
                    style = style.copy(color = colors.onSurface),
                    channelColor = colors.onSurface,
                    endWeight = FontWeight.Normal,
                    state = held.shownVisibility(realm),
                )
                val topicInWords = remember(pill, realm, resources) { listOf(pill).phrases(resources, realm).single().spoken }
                FieldPillCross(topicInWords) { onRemove(null) }
                return@Row
            }
            Text(
                "${if (pill.isNegated) "-" else ""}${pill.operator}: ",
                Modifier.padding(start = 8.dp).clearAndSetSemantics {},
                color = colors.onSurface,
                maxLines = 1,
                style = style,
            )
            if (people.isEmpty()) {
                val value = when (pill) {
                    is SearchTerm.Topic -> topicNameText(pill.topic, realm)
                    is SearchTerm.InChannel -> AnnotatedString(realm.channel(pill.channelId)?.name ?: "${pill.channelId}")
                    is SearchTerm.Words -> AnnotatedString(pill.text)
                    is SearchTerm.Date -> AnnotatedString(pillDay(resources, pill.day))
                    else -> AnnotatedString(pill.toText(realm).substringAfter(':'))
                }
                val channel = (pill as? SearchTerm.InChannel)?.let { realm.channel(it.channelId) }
                if (channel != null) PillChannelIcon(channel, style)
                PillText(value)
                // On its own, it stays whole when the name is cut.
                if (channel?.isArchived == true) PillText(AnnotatedString(" " + stringResource(R.string.archived_mark)))
                held.shownVisibility(realm)?.let { StateBehind(it) }
                FieldPillCross(inWords) { onRemove(null) }
            }
            for (id in people) {
                val name = realm.userName(id)
                val own = if (held != null) {
                    Modifier
                } else {
                    Modifier.opensHeld(HasSheet.Person(id)).semantics { contentDescription = name }
                }
                Row(own.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                    UserPicture(realm.users[id], fieldPillHeight - 6.dp)
                    PillText(personInText(id, realm).text, Modifier.padding(start = 6.dp))
                    if (realm.users[id]?.isBot == true) BotMark(colors.onPrimaryContainer)
                }
                FieldPillCross(if (people.size == 1) inWords else name) { onRemove(id) }
            }
        }
    }
}

/** In front of the channel's name, as big and as far from it as in a [PathText]. */
@Composable
private fun PillChannelIcon(channel: Channel, style: TextStyle) {
    val em = with(LocalDensity.current) { style.fontSize.toDp() }
    ChannelIcon(channel, Modifier.padding(end = em * 0.375f), em * 1.125f, fill = MaterialTheme.colorScheme.primaryContainer)
}

/** Longer ones end in an ellipsis, so that a pill is never wider than the field. */
@Composable
private fun PillText(text: AnnotatedString, modifier: Modifier = Modifier) = Text(
    text,
    modifier.widthIn(max = (180.dp * LocalDensity.current.fontScale).coerceAtMost(240.dp)).clearAndSetSemantics {},
    color = MaterialTheme.colorScheme.onSurface,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    style = MaterialTheme.typography.bodyLarge,
)
