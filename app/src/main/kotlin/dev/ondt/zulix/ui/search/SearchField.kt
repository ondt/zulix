package dev.ondt.zulix.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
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
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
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
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.BackspaceInterceptor
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.FadeWidth
import dev.ondt.zulix.ui.components.PathText
import dev.ondt.zulix.ui.components.PillIconInset
import dev.ondt.zulix.ui.components.fadingEnds
import dev.ondt.zulix.ui.components.pillFieldColor
import dev.ondt.zulix.ui.components.rememberHeldName
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.opensHeld
import dev.ondt.zulix.ui.person.rememberHold
import kotlinx.coroutines.flow.drop
import kotlinx.serialization.json.Json

// The field a search is typed in, as in the web app (search_pill.ts, input_pill.ts): the finished operators are
// pills, and what's still typed is plain text after them. How both look is up to this file alone.

/** What's in the search field. The [pills] are kept beside the text, so that keyboards see only what they typed. */
@Stable
internal class SearchFieldState(pills: List<SearchTerm>, val words: TextFieldState) {
    var pills by mutableStateOf(pills)
        private set

    /** The pill that the next backspace removes, by its place, or null. */
    var marked by mutableStateOf<Int?>(null)

    val text get() = words.text.toString()

    val isEmpty get() = pills.isEmpty() && words.text.isEmpty()

    fun set(pills: List<SearchTerm>, text: String) = set(pills, text, text.length)

    private fun set(pills: List<SearchTerm>, text: String, cursor: Int) {
        marked = null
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

    /** Without [person] a pill of several people keeps the others. */
    fun remove(index: Int, person: Int? = null) {
        val pill = pills.getOrNull(index) ?: return
        val smaller = pill.without(person)
        pills = if (smaller == null) pills - pill else pills.map { if (it == pill) smaller else it }.distinct()
        marked = null
    }

    /**
     * Backspace marks the last pill when there's no text before the cursor, and removes the marked one. Then the one
     * before it's marked. False if there's text to delete instead.
     */
    fun onBackspace(): Boolean {
        val index = marked
        if (index != null) {
            remove(index)
            marked = (index - 1).coerceAtLeast(0).takeIf { it in pills.indices }
            return true
        }
        if (words.selection != TextRange.Zero || pills.isEmpty()) return false
        marked = pills.lastIndex
        return true
    }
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
private val PillGap = 8.dp

/** So much of it beside the gap that half the gap belongs to it, for a finger. */
private val CrossWidth = 36.dp

/**
 * Material's search bar with [state]'s pills and text in one line, which scrolls. While you type its end shows, and
 * else the words searched for. The cross at its end is for [onClear]. [wrong] is a term in the text that means nothing.
 */
@OptIn(ExperimentalComposeUiApi::class)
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
    LaunchedEffect(state) {
        snapshotFlow { state.text to state.words.selection }.drop(1).collect { state.marked = null }
    }
    val height = maxOf(FieldHeight, with(density) { MaterialTheme.typography.bodyLarge.lineHeight.toDp() } + 24.dp)
    Row(
        modifier.height(height).clip(CircleShape).background(pillFieldColor(isActive))
            // Anywhere in the field you can start typing.
            .pointerInput(focus) { detectTapGestures { focus.requestFocus() } },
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
                state.pills.forEachIndexed { index, pill ->
                    Pill(
                        pill,
                        realm,
                        held = remember(state.pills, pill) { heldIn(listOf(pill), state.pills, realm.selfUserId) },
                        isMarked = index == state.marked,
                        onMark = {
                            focus.requestFocus()
                            state.marked = index
                        },
                        onRemove = { state.remove(index, it) },
                    )
                }
            }
            // As wide as the text: by itself the field has room for at least ten letters.
            val typed = measurer.measure(state.text, wordsStyle, softWrap = false, maxLines = 1).size.width
            // Room to press and hold, for pasting.
            val room = with(density) { (viewport - pillsWidth).toDp() }.coerceAtLeast(if (isFocused) 48.dp else 0.dp)
            Words(
                state,
                wrong,
                hint = stringResource(R.string.search_messages).takeIf { state.isEmpty },
                onSubmit,
                Modifier.width(maxOf(room, with(density) { typed.toDp() } + 12.dp)).focusRequester(focus).onFocusChanged {
                    isFocused = it.isFocused
                    if (!it.isFocused) state.marked = null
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

@OptIn(ExperimentalComposeUiApi::class)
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
    InterceptPlatformTextInput(remember(state) { BackspaceInterceptor(state::onBackspace) }) {
        BasicTextField(
            state.words,
            modifier.onPreviewKeyEvent { it.key == Key.Backspace && it.type == KeyEventType.KeyDown && state.onBackspace() },
            textStyle = wordsStyle,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            onKeyboardAction = { onSubmit() },
            lineLimits = TextFieldLineLimits.SingleLine,
            // The mark stands for the cursor.
            cursorBrush = SolidColor(if (state.marked == null) MaterialTheme.colorScheme.primary else Color.Transparent),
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
 * A finished operator, as `channel: mobile` in the web app. A tap marks it, its cross removes it, and holding it opens
 * the sheet of what's [held]. Several people each have a cross, and without [held] a sheet too. All of the field's
 * height belongs to the pill, for a finger.
 */
@Composable
private fun Pill(
    pill: SearchTerm,
    realm: RealmState,
    held: HasSheet?,
    isMarked: Boolean,
    onMark: () -> Unit,
    onRemove: (person: Int?) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val resources = LocalResources.current
    val inWords = remember(pill, realm, resources) { listOf(pill).inWords(resources, realm).whole }
    val style = MaterialTheme.typography.bodyLarge
    val height = with(LocalDensity.current) { style.lineHeight.toDp() } + 6.dp
    val people = pill.people
    val hold = rememberHold(held)
    Box(Modifier.fillMaxHeight(), Alignment.CenterStart) {
        Box(
            Modifier.matchParentSize().padding(end = PillGap).wrapContentHeight().height(height).fillMaxWidth()
                .background(colors.primaryContainer, MaterialTheme.shapes.small)
                .then(if (isMarked) Modifier.border(1.5.dp, colors.onPrimaryContainer, MaterialTheme.shapes.small) else Modifier),
        )
        Row(
            Modifier.fillMaxHeight()
                // Unlike [opensHeld], it leaves holding the cross to that.
                .combinedClickable(
                    remember { MutableInteractionSource() },
                    indication = null,
                    onLongClickLabel = hold?.label,
                    onLongClick = hold?.onHold,
                    onClick = onMark,
                )
                .semantics {
                    contentDescription = inWords
                    selected = isMarked
                    // Backspace marks it while the focus stays in the text.
                    liveRegion = LiveRegionMode.Polite
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
                    else -> AnnotatedString(pill.toText(realm).substringAfter(':'))
                }
                val channel = (pill as? SearchTerm.InChannel)?.let { realm.channel(it.channelId) }
                if (channel != null) PillChannelIcon(channel, style)
                PillText(value)
                // On its own, it stays whole when the name is cut.
                if (channel?.isArchived == true) PillText(AnnotatedString(" " + stringResource(R.string.archived_mark)))
                PillCross(inWords) { onRemove(null) }
            }
            for (id in people) {
                val name = realm.userName(id)
                val own = if (held != null) {
                    Modifier
                } else {
                    Modifier.opensHeld(HasSheet.Person(id)).semantics { contentDescription = name }
                }
                Row(own.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(realm.users[id]?.avatarUrl?.let { absoluteUrl(it) }, height - 6.dp)
                    PillText(AnnotatedString(name), Modifier.padding(start = 6.dp))
                }
                PillCross(if (people.size == 1) inWords else name) { onRemove(id) }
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

@Composable
private fun PillCross(what: String, onClick: () -> Unit) {
    val label = stringResource(R.string.search_pill_remove, what)
    val name = rememberHeldName()
    Box(
        Modifier.width(CrossWidth).fillMaxHeight().then(name.hold())
            .clickable(null, ripple(bounded = false, radius = CrossWidth / 2), role = Role.Button, onClick = onClick)
            .padding(end = PillGap),
        Alignment.Center,
    ) {
        AppIcon(
            R.drawable.ic_symbol_close,
            size = 16.dp,
            contentDescription = label,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        name.Tooltip(label, 32.dp)
    }
}
