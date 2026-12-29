package dev.ondt.zulix.ui.feed

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.EmojiCategory
import dev.ondt.zulix.core.model.EmojiChoice
import dev.ondt.zulix.core.model.EmojiSection
import dev.ondt.zulix.core.model.allChoices
import dev.ondt.zulix.core.model.wholeRows
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.data.EmojiImages
import dev.ondt.zulix.ui.LocalBuiltInParts
import dev.ondt.zulix.ui.WithWidth
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.EndsTyping
import dev.ondt.zulix.ui.components.EnterMark
import dev.ondt.zulix.ui.components.FadeVisibility
import dev.ondt.zulix.ui.components.FastScrollbar
import dev.ondt.zulix.ui.components.FloatingElevation
import dev.ondt.zulix.ui.components.FoundList
import dev.ondt.zulix.ui.components.LocalStepWaits
import dev.ondt.zulix.ui.components.PickField
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.ServerContentView
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.TypingEnd
import dev.ondt.zulix.ui.components.besideKeyboard
import dev.ondt.zulix.ui.components.fadingTop
import dev.ondt.zulix.ui.components.rememberEnterMark
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberHeldName
import dev.ondt.zulix.ui.components.rememberTypingEnd
import dev.ondt.zulix.ui.compose.EmojiPicking
import dev.ondt.zulix.ui.compose.EmojiRow
import dev.ondt.zulix.ui.compose.find
import dev.ondt.zulix.ui.compose.isShortWindow
import dev.ondt.zulix.ui.rememberSlices
import dev.ondt.zulix.ui.sliced
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sign
import kotlin.time.Duration.Companion.seconds

/** What every emoji in the picker needs to know. */
private class Picker(val realm: RealmState, val yours: Set<Emoji>, val onPick: (Emoji) -> Unit, val onShowName: (Emoji) -> Unit)

/**
 * What an emoji picker shows, from its first frame if the session has worked that out before. Then it stays that way
 * while the picker is open: with a newer order of Frequently used, a tap would land on another emoji. A view model holds
 * it, and calls [renew] before it opens a picker again.
 */
@Stable
class EmojiChoices(private val session: ZulipSession, private val scope: CoroutineScope) {
    private var rowLength = 0
    var sections by mutableStateOf(latest())
        private set

    private fun latest(): ServerContent<List<EmojiSection>> {
        val last = session.lastPickerEmoji
        return ServerContent(scope, session.status, last) { last ?: session.pickerEmoji(rowLength, EmojiImages.PICKER_FREQUENT_ROWS) }
    }

    /** Takes the order the session has by now. */
    fun renew() {
        sections.close()
        sections = latest()
    }

    /** Loads [sections] if they aren't there, with Frequently used counted in rows of [rowLength], as long as the picker's. */
    fun load(rowLength: Int) {
        this.rowLength = rowLength
        sections.load()
    }
}

/** The web app's emoji picker, as a sheet: a field that finds one by its name, a tab for each section, and the sections below each other. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmojiPickerSheet(
    realm: RealmState,
    /** The ones to show as chosen. */
    yours: Set<Emoji>,
    choices: EmojiChoices,
    onPick: (Emoji) -> Unit,
    onDismiss: () -> Unit,
    /** Picking one goes back to the step before it. Otherwise it closes all of the sheet. */
    isStep: Boolean = false,
    /** The field has the focus at once, and the keyboard comes up with the sheet. */
    startsInField: Boolean = false,
) {
    fun close() {
        choices.sections.close()
        onDismiss()
    }

    val scope = rememberCoroutineScope()
    val sheet = rememberFullSheetState()
    val use = rememberFieldUse(startsInField)
    // Not while it's only prepared.
    val takesFocus = use.opensKeyboard && !LocalStepWaits.current
    AppBottomSheet(::close, sheet, title = stringResource(R.string.emoji_more), opensKeyboard = use.opensKeyboard) {
        EmojiPicker(realm, yours, choices, use, takesFocus) { emoji ->
            onPick(emoji)
            if (isStep) return@EmojiPicker close()
            scope.launch {
                sheet.hide()
                close()
            }
        }
    }
}

/** What a message's reaction is chosen from: [yours] show as chosen. */
class ReactionPicker(val yours: Set<Emoji>, val choices: EmojiChoices)

/** Whether the picker's field is in use, also after the screen has turned. */
@Stable
internal class FieldUse(private val isInUse: MutableState<Boolean>) {
    /** As the sheet opens, or is there again. */
    val opensKeyboard = isInUse.value

    fun start() {
        isInUse.value = true
    }

    fun end() {
        isInUse.value = false
    }
}

@Composable
internal fun rememberFieldUse(startsInField: Boolean): FieldUse {
    val isInUse = rememberSaveable { mutableStateOf(startsInField) }
    return remember(isInUse) { FieldUse(isInUse) }
}

/** What's in an [EmojiPickerSheet]. */
@Composable
internal fun EmojiPicker(
    realm: RealmState,
    yours: Set<Emoji>,
    choices: EmojiChoices,
    use: FieldUse,
    takesFocus: Boolean,
    onPick: (Emoji) -> Unit,
) = WithWidth(Modifier.fillMaxWidth().besideKeyboard(LEAST_HEIGHT)) { width ->
    val columns = columnsFor(width)
    val field = rememberTextFieldState()
    val typed = field.text.toString()
    var named by remember { mutableStateOf<Emoji?>(null) }
    LaunchedEffect(choices, columns) { choices.load(columns) }
    LaunchedEffect(typed) { named = null }
    val pick by rememberUpdatedState(onPick)
    // The same one while something is typed, or every emoji would be composed again for each letter.
    val picker = remember(realm, yours) { Picker(realm, yours, onPick = { pick(it) }, onShowName = { named = it }) }
    val grid = rememberLazyGridState() // kept here, so clearing the field returns to where you were

    // A reaction has the emoji's own name, whichever found it.
    fun pickFound(found: Emoji) {
        choices.sections.value?.allChoices()?.find { it.emoji == found }?.let { onPick(it.emoji) }
    }
    val all = choices.sections.value
    val found = remember(all, typed) { if (typed.isBlank()) emptyList() else all?.find(typed).orEmpty() }
    val mark = rememberEnterMark(typed)
    val focus = remember { FocusRequester() }
    val built = LocalBuiltInParts.current
    val window = LocalWindowInfo.current
    LaunchedEffect(takesFocus, built, window) {
        if (!takesFocus) return@LaunchedEffect
        built?.awaitShown()
        // A sheet that's there again after the screen turned is shown before its window has the focus, and would lose it.
        snapshotFlow { window.isWindowFocused }.first { it }
        withFrameNanos {}
        focus.requestFocus()
    }
    val catalog = all?.let { rememberCatalog(it, columns, grid) }
    // Not whenever the field loses the focus: it does so too when the screen turns.
    val ending = rememberTypingEnd(use::end)
    // Beside the keyboard there's no room for both the tabs and the emoji.
    val isShort = isShortWindow()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            PickField(
                field,
                stringResource(R.string.emoji_filter_label),
                found,
                mark,
                ::pickFound,
                Modifier.weight(FIELD_SHARE).padding(start = SheetMargin, end = if (isShort) 0.dp else SheetMargin)
                    .focusRequester(focus).onFocusChanged { if (it.isFocused) use.start() },
                EmojiNameKeyboard,
            )
            if (isShort) {
                // Empty while something is typed, so that the field stays as it is.
                Box(Modifier.weight(1f - FIELD_SHARE)) {
                    if (catalog != null && typed.isBlank()) {
                        EmojiTabs(catalog, (width - SheetMargin) * (1f - FIELD_SHARE))
                    }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().nestedScroll(ending), contentAlignment = Alignment.Center) {
            ServerContentView(choices.sections, Modifier.fillMaxSize()) {
                val isFinding = typed.isNotBlank()
                // Building it takes more than a frame, so it stays while something is typed.
                Box {
                    if (catalog != null) {
                        val shown = if (isFinding) Modifier.outOfSight() else Modifier
                        EmojiCatalog(catalog, width, picker, shown, hasTabs = !isShort, ending = ending.takeIf { !isFinding })
                    }
                    if (isFinding) FoundEmoji(found, typed, mark, realm, ::pickFound, ending = ending)
                }
            }
            EmojiName(named, realm, Modifier.align(Alignment.BottomCenter), onDone = { named = null })
        }
    }
}

/** Laid out, but neither drawn nor there for touches and TalkBack. */
private fun Modifier.outOfSight() = layout { measurable, constraints ->
    val content = measurable.measure(constraints)
    layout(content.width, content.height) {}
}

/** For the names of emoji, which aren't words that the keyboard knows. Enter takes the first one found. */
internal val EmojiNameKeyboard = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done)

/**
 * The same above the pill of a message box, for what's typed in its text. That's in the pill, or above the picker where it
 * takes the whole page: then [isAboveField] is false.
 */
@Composable
internal fun EmojiPickerAbove(
    realm: RealmState,
    choices: EmojiChoices,
    finding: EmojiPicking,
    isAboveField: Boolean,
    /** No row is cut at the bottom to show that there are more. */
    fadesBelow: () -> Boolean,
    onPick: (Emoji) -> Unit,
) = WithWidth(Modifier.fillMaxSize()) { width ->
    val typed = finding.typed
    val columns = columnsFor(width)
    var named by remember { mutableStateOf<Emoji?>(null) }
    LaunchedEffect(choices, columns) { choices.load(columns) }
    LaunchedEffect(typed) { named = null }
    val picker = Picker(realm, emptySet(), onPick, onShowName = { named = it })
    val grid = rememberLazyGridState()
    // The next touch or scroll takes the name of the one that was held away.
    val untilTouched = Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            named = null
        }
    }
    ServerContentView(choices.sections, Modifier.fillMaxSize().then(untilTouched)) {
        if (typed.isBlank()) {
            EmojiCatalog(rememberCatalog(it, columns, grid), width, picker, Modifier.padding(top = PANEL_TOP), fadesBelow)
        } else {
            FoundEmoji(
                finding.found ?: remember(it, typed) { it.find(typed) },
                typed,
                finding.mark,
                realm,
                onPick,
                isInBox = true,
                isAboveField,
            )
        }
    }
    // Not over the emoji, which are few here.
    EmojiName(named, realm, Modifier.align(Alignment.TopCenter), onDone = { named = null })
}

/**
 * The most height up to [most] at which the picker above a box cuts a row of emoji in its middle, so that you see
 * there are more. Null if that would be less than [least], or while the [sections] aren't there.
 */
internal fun Density.cutPickerHeight(sections: List<EmojiSection>?, width: Int, least: Int, most: Int, heading: TextStyle): Int? {
    val first = sections?.firstOrNull() ?: return null
    val columns = columnsFor(width.toDp())
    val rows = ceil(first.shown(columns).size / columns.toFloat()).toInt()
    val row = (width - GRID_PADDING.roundToPx() * 2) / columns
    val title = (heading.lineHeight.toDp() + HEADING_TOP + HEADING_BOTTOM).roundToPx()
    val top = (PANEL_TOP + TABS_HEIGHT).roundToPx()
    return generateSequence(0) { it + 1 }.map { top + it * row + row / 2 + if (it < rows) 0 else title }
        .takeWhile { it <= most }.lastOrNull()?.takeIf { it >= least }
}

/** Frequently used shows whole rows only, unless it has less than one. */
private fun EmojiSection.shown(columns: Int) = if (category == EmojiCategory.FREQUENT) choices.wholeRows(columns) else choices

/** What was [found] for what's [typed], in the rows that a message's suggestions have. */
@Composable
private fun FoundEmoji(
    found: List<Emoji>,
    typed: String,
    mark: EnterMark,
    realm: RealmState,
    onPick: (Emoji) -> Unit,
    /** Of a message, rather than in a sheet. */
    isInBox: Boolean = false,
    isAboveField: Boolean = false,
    ending: TypingEnd? = null,
) = Box(
    // As wide as the pill, and as far from the top of the panel.
    if (isInBox) {
        Modifier.fillMaxSize().padding(horizontal = 8.dp).padding(top = 8.dp)
    } else {
        Modifier.fillMaxSize().padding(horizontal = SheetMargin)
    },
    if (isAboveField) Alignment.BottomCenter else Alignment.TopCenter,
) {
    if (found.isEmpty()) {
        Text(
            stringResource(R.string.emoji_none),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }.padding(horizontal = 12.dp, vertical = 16.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    } else {
        FoundList(
            found,
            typed,
            mark,
            pluralStringResource(R.plurals.emoji_found, found.size, found.size),
            isAboveField,
            key = { "${it.type} ${it.code}" },
            ending = ending,
        ) { emoji, takesEnter ->
            if (isInBox) {
                EmojiRow(emoji, typed, realm, takesEnter, ZulixTheme.colors.onPickerPanel) { onPick(emoji) }
            } else {
                EmojiRow(emoji, typed, realm, takesEnter) { onPick(emoji) }
            }
        }
    }
}

/** All of the emoji in their [sections], where those start in the [grid], and which one is current. */
@Stable
private class Catalog(
    val sections: List<EmojiSection>,
    val grid: LazyGridState,
    val columns: Int,
    val starts: List<Int>,
    selected: State<Int>,
    val onSelect: (Int) -> Unit,
) {
    val selected by selected
}

@Composable
private fun rememberCatalog(all: List<EmojiSection>, columns: Int, grid: LazyGridState): Catalog {
    val sections = remember(all, columns) { all.map { it.copy(choices = it.shown(columns)) } }
    val scope = rememberCoroutineScope()
    // Every section but the first is a heading followed by its emoji.
    val starts = remember(sections) {
        sections.runningFold(-1) { index, section -> index + 1 + section.choices.size }
            .dropLast(1).map { it.coerceAtLeast(0) }
    }
    var picked by remember { mutableStateOf<PickedTab?>(null) }
    val selected = remember(starts) {
        derivedStateOf {
            val tab = picked?.takeIf { it.landed == null || it.landed == grid.position }
            if (tab != null) {
                tab.index.coerceAtMost(starts.lastIndex)
            } else if (grid.canScrollBackward && !grid.canScrollForward) {
                // The last sections are too short to reach the top.
                starts.lastIndex
            } else {
                starts.indexOfLast { it <= grid.firstVisibleItemIndex }.coerceAtLeast(0)
            }
        }
    }
    return remember(sections, grid, starts, selected) {
        Catalog(sections, grid, columns, starts, selected) { index ->
            val tab = PickedTab(index)
            picked = tab
            scope.launch {
                grid.scrollToItem(starts[index])
                if (picked === tab) picked = PickedTab(index, grid.position)
            }
        }
    }
}

/** All of them, below the tabs if it [hasTabs]. The first section has no heading, as its tab says what it is. */
@Composable
private fun EmojiCatalog(
    catalog: Catalog,
    width: Dp,
    picker: Picker,
    modifier: Modifier = Modifier,
    fadesBelow: () -> Boolean = { false },
    hasTabs: Boolean = true,
    ending: TypingEnd? = null,
) = Column(modifier.fillMaxSize()) {
    val sections = catalog.sections
    val grid = catalog.grid
    val titles = sections.map { stringResource(it.category.title) }
    if (ending != null) EndsTyping(ending, grid)
    if (hasTabs) EmojiTabs(catalog, width)
    Box(Modifier.weight(1f).fillMaxWidth()) {
        EmojiGrid(grid, catalog.columns, Modifier.fadingTop(grid, fadesBelow), below = ending?.room ?: 0.dp) {
            sections.forEachIndexed { index, section ->
                if (index > 0) heading(section.category.title)
                emoji(section.choices, section.category, picker)
            }
        }
        FastScrollbar(
            grid,
            label = { index -> titles[catalog.starts.indexOfLast { it <= index }.coerceAtLeast(0)] },
            onDragStart = { ending?.end() },
        )
    }
}

@Composable
private fun EmojiTabs(catalog: Catalog, width: Dp) =
    EmojiTabs(catalog.sections.map { it.category }, width, catalog.selected, catalog.onSelect)

/**
 * The section chosen last, by its tab. It stays the current one until the list scrolls away from
 * where it [landed], as the last sections are too short to reach the top. Null until it has got there.
 */
private class PickedTab(val index: Int, val landed: Pair<Int, Int>? = null)

private val LazyGridState.position get() = firstVisibleItemIndex to firstVisibleItemScrollOffset

/**
 * A tab for each section, sharing the width so all of them show at once, like in the web app.
 * Only where they would get too narrow, on a small screen or with large text, do they scroll.
 * The current one has a pill behind its icon, as in the navigation bar, which also takes the ripple.
 * A finger moving sideways over them selects each one it comes to.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EmojiTabs(categories: List<EmojiCategory>, width: Dp, selected: Int, onSelect: (Int) -> Unit) = Box(Modifier.fillMaxWidth()) {
    val fits = width / categories.size >= MIN_TAB_WIDTH * LocalDensity.current.fontScale.coerceAtLeast(1f)
    val tabWidth = if (fits) (width - TABS_PADDING * 2) / categories.size else SCROLLING_TAB_WIDTH
    val pillWidth = (tabWidth - 4.dp).coerceAtMost(PILL_WIDTH)
    val scroll = rememberScrollState()
    var isDragging by remember { mutableStateOf(false) }
    val dragged =
        Modifier.dragAcrossTabs(categories.size, selected, scroll.takeIf { !fits }, onSelect, onDragging = { isDragging = it })
    val tabs = @Composable {
        // The ripple goes on the pill instead of the whole tab.
        CompositionLocalProvider(LocalRippleConfiguration provides null) {
            categories.forEachIndexed { index, category ->
                val title = stringResource(category.title)
                val name = rememberHeldName()
                val interactions = remember { MutableInteractionSource() }
                val isSelected = index == selected
                Tab(
                    isSelected,
                    { onSelect(index) },
                    (if (fits) Modifier.height(TABS_HEIGHT) else Modifier.size(SCROLLING_TAB_WIDTH, TABS_HEIGHT)).then(name.hold())
                        .semantics { contentDescription = title },
                    selectedContentColor = MaterialTheme.colorScheme.onSurface,
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    interactionSource = interactions,
                ) {
                    val pill = if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
                    val fading by animateColorAsState(
                        pill,
                        if (isDragging) snap() else MaterialTheme.motionScheme.defaultEffectsSpec(),
                        label = "pill",
                    )
                    Box(
                        Modifier.size(pillWidth, PILL_HEIGHT).clip(CircleShape)
                            // A fade would trail behind the finger.
                            .background(if (isDragging) pill else fading)
                            .indication(interactions, ripple()),
                        contentAlignment = Alignment.Center,
                    ) {
                        AppIcon(category.icon)
                        name.Tooltip(title, PILL_HEIGHT)
                    }
                }
            }
        }
    }
    if (fits) {
        SecondaryTabRow(
            selected,
            Modifier.padding(horizontal = TABS_PADDING).then(dragged),
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface,
            indicator = {},
            divider = {},
            tabs = tabs,
        )
    } else {
        SecondaryScrollableTabRow(
            selected,
            dragged,
            scroll,
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface,
            edgePadding = TABS_PADDING,
            indicator = {},
            minTabWidth = SCROLLING_TAB_WIDTH,
            divider = {},
            tabs = tabs,
        )
    }
}

/**
 * Selects the tab under a finger that moves sideways, from the moment it does until it's lifted,
 * wherever it goes. One that starts out more down or up than sideways is left to the sheet.
 *
 * With [scroll], the tabs don't all fit. The finger selects there too instead of scrolling them,
 * and moving it to an edge brings in the ones beyond.
 */
@Composable
private fun Modifier.dragAcrossTabs(
    count: Int,
    selected: Int,
    scroll: ScrollState?,
    onSelect: (Int) -> Unit,
    onDragging: (Boolean) -> Unit,
): Modifier {
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val current by rememberUpdatedState(selected)
    val select by rememberUpdatedState(onSelect)
    // The first and last tab are where Android's back gesture starts.
    return systemGestureExclusion().pointerInput(count, scroll, isRtl) {
        var settling: Job? = null
        awaitEachGesture {
            // Before the tabs and their scrolling get to see it.
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var change = awaitSideways(down) ?: return@awaitEachGesture
            var last = current

            fun fromStart() = if (isRtl) size.width - change.position.x else change.position.x

            fun selectUnderFinger() {
                val index = if (scroll == null) {
                    fromStart() / (size.width / count) // whole pixels, as Material's row shares them
                } else {
                    (fromStart() + scroll.value - TABS_PADDING.toPx()) / SCROLLING_TAB_WIDTH.toPx()
                }.toInt().coerceIn(0, count - 1)
                if (index == last) return
                last = index
                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                select(index)
            }

            // 1 while the finger moves towards the end, -1 towards the start: it may have started at an edge.
            var heading = 0f
            // Also keeps the row from centering the selected tab, which would move the tabs under the finger.
            val scrolling = scroll?.let {
                scope.launch {
                    it.scroll(MutatePriority.PreventUserInput) {
                        var before = withFrameNanos { time -> time }
                        while (true) {
                            val now = withFrameNanos { time -> time }
                            val x = fromStart()
                            val edge = SCROLLING_TAB_WIDTH.toPx()
                            val isAtEdge = if (heading > 0) x > size.width - edge else heading < 0 && x < edge
                            if (isAtEdge && scrollBy(heading * EDGE_SCROLL_SPEED.toPx() * (now - before) / 1e9f) != 0f) selectUnderFinger()
                            before = now
                        }
                    }
                }
            }
            try {
                settling?.cancel()
                onDragging(true)
                heading = sign(change.position.x - down.position.x) * if (isRtl) -1 else 1
                while (true) {
                    change.consume()
                    selectUnderFinger() // where it's lifted too, which a fast finger has moved on to
                    if (!change.pressed) break
                    change = awaitPointerEvent(PointerEventPass.Initial).changes.find { it.id == down.id } ?: break
                    val moved = change.positionChangeIgnoreConsumed().x
                    if (moved != 0f) heading = sign(moved) * if (isRtl) -1 else 1
                }
            } finally {
                scrolling?.cancel()
                // Once the last change has been drawn, or it would still fade.
                settling = scope.launch {
                    repeat(2) { withFrameNanos {} }
                    onDragging(false)
                }
            }
        }
    }
}

/** The move with which the finger has gone sideways, or null if it's lifted or something else has taken it first. */
private suspend fun AwaitPointerEventScope.awaitSideways(down: PointerInputChange): PointerInputChange? {
    while (true) {
        val change = awaitPointerEvent(PointerEventPass.Initial).changes.find { it.id == down.id }
        if (change == null || !change.pressed) return null
        val moved = change.position - down.position
        if (abs(moved.x) > viewConfiguration.touchSlop && abs(moved.x) > abs(moved.y)) return change
        // The sheet takes a drag down once everything on it has had the chance.
        val final = awaitPointerEvent(PointerEventPass.Final).changes.find { it.id == down.id }
        if (final == null || final.isConsumed) return null
    }
}

/** The field, the tabs and two and a half rows of emoji, which show that there are more. */
private val LEAST_HEIGHT = 240.dp

/** How much of the width the field has with the tabs beside it. */
private const val FIELD_SHARE = 0.4f

/** Before the first tab and after the last, so that the pill of neither touches the edge of the screen. */
private val TABS_PADDING = 8.dp

private val TABS_HEIGHT = 48.dp

/** Above the tabs, where the panel has round corners. */
private val PANEL_TOP = 4.dp

private val HEADING_TOP = 12.dp
private val HEADING_BOTTOM = 4.dp

/** The tabs where they don't all fit. */
private val SCROLLING_TAB_WIDTH = 48.dp

/** How far a finger at the edge scrolls them in a second: five tabs. */
private val EDGE_SCROLL_SPEED = 240.dp

/** The navigation bar's active indicator is 56 by 32 dp; it narrows where the tabs share a small width. */
private val PILL_WIDTH = 48.dp
private val PILL_HEIGHT = 32.dp

/** Narrower than this, an icon tab is hard to hit. Grows with the text size. */
private val MIN_TAB_WIDTH = 32.dp

/** Counted here rather than by the grid, as Frequently used needs it to end on a whole row. */
private fun columnsFor(width: Dp) = EmojiImages.pickerColumns(width.value)

private val GRID_PADDING = EmojiImages.PICKER_MARGIN_DP.dp

@Composable
private fun EmojiGrid(
    state: LazyGridState,
    columns: Int,
    modifier: Modifier,
    /** Room below the last row, besides its own. */
    below: Dp,
    content: LazyGridScope.() -> Unit,
) = LazyVerticalGrid(
    GridCells.Fixed(columns),
    modifier.fillMaxSize().sliced(rememberSlices(state, LocalBuiltInParts.current)),
    state,
    PaddingValues(start = GRID_PADDING, end = GRID_PADDING, bottom = 8.dp + below),
    content = content,
)

/** Neutral, as list headers are in the other apps' pickers, and lined up with the first emoji. */
private fun LazyGridScope.heading(@StringRes title: Int) =
    item(key = title, span = { GridItemSpan(maxLineSpan) }, contentType = "heading") {
        Text(
            stringResource(title),
            Modifier.padding(start = 10.dp, end = 10.dp, top = HEADING_TOP, bottom = HEADING_BOTTOM).semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

/** The same emoji can be in two sections, so [section] is part of the key. */
private fun LazyGridScope.emoji(choices: List<EmojiChoice>, section: EmojiCategory?, picker: Picker) =
    items(choices, key = { "$section ${it.emoji.type} ${it.emoji.code}" }, contentType = { it.emoji.type }) { (emoji) ->
        EmojiButton(
            emoji,
            picker.realm,
            isYours = emoji in picker.yours,
            onClick = { picker.onPick(emoji) },
            emojiSize = EmojiImages.PICKER_DP.dp,
            modifier = Modifier.fillMaxWidth().aspectRatio(1f),
            onLongClick = { picker.onShowName(emoji) },
        )
    }

/** Says what an emoji is called, like the bottom of the web app's picker does for the one you point at. */
@Composable
internal fun EmojiName(emoji: Emoji?, realm: RealmState, modifier: Modifier, onDone: () -> Unit) {
    var last by remember { mutableStateOf(emoji) } // still needed while it fades out
    LaunchedEffect(emoji) {
        if (emoji == null) return@LaunchedEffect
        last = emoji
        delay(3.seconds)
        onDone()
    }
    FadeVisibility(emoji != null, modifier.fillMaxWidth()) {
        val shown = emoji ?: last ?: return@FadeVisibility
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shadowElevation = FloatingElevation) {
            Row(
                Modifier.heightIn(min = 56.dp).padding(horizontal = SheetMargin, vertical = 8.dp),
                Arrangement.spacedBy(12.dp),
                Alignment.CenterVertically,
            ) {
                EmojiView(shown, realm, EmojiImages.NAME_POPUP_DP.dp)
                Text(":${shown.name}:", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Something with an emoji on it that can be tapped, and held to show the emoji's name, in an [EmojiName]. */
@Composable
internal fun Modifier.emojiClickable(role: Role, onClick: () -> Unit, onShowName: (() -> Unit)?): Modifier = combinedClickable(
    role = role,
    onLongClickLabel = stringResource(R.string.emoji_show_name).takeIf { onShowName != null },
    onLongClick = onShowName,
    onClick = onClick,
)

/** An emoji to react with, in the picker or a message's menu. */
@Composable
fun EmojiButton(
    emoji: Emoji,
    realm: RealmState,
    isYours: Boolean,
    onClick: () -> Unit,
    /** The side of the emoji itself. */
    emojiSize: Dp,
    /** Gives the size of what can be tapped. */
    modifier: Modifier,
    onLongClick: (() -> Unit)? = null,
) = Box(modifier, contentAlignment = Alignment.Center) {
    // Beside the emoji rather than around it, so the circle doesn't cut the corners off a square one.
    Box(
        // Material's buttons become square too when they're on.
        Modifier.matchParentSize().clip(if (isYours) MaterialTheme.shapes.large else CircleShape)
            .background(if (isYours) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .emojiClickable(Role.Button, onClick, onShowName = onLongClick)
            .semantics {
                contentDescription = emoji.name
                selected = isYours
            },
    )
    EmojiView(emoji, realm, emojiSize)
}

private val EmojiCategory.title
    @StringRes get() = when (this) {
        EmojiCategory.FREQUENT -> R.string.emoji_frequent
        EmojiCategory.SMILEYS -> R.string.emoji_smileys
        EmojiCategory.PEOPLE -> R.string.emoji_people
        EmojiCategory.ANIMALS -> R.string.emoji_animals
        EmojiCategory.FOOD -> R.string.emoji_food
        EmojiCategory.ACTIVITIES -> R.string.emoji_activities
        EmojiCategory.TRAVEL -> R.string.emoji_travel
        EmojiCategory.OBJECTS -> R.string.emoji_objects
        EmojiCategory.SYMBOLS -> R.string.emoji_symbols
        EmojiCategory.FLAGS -> R.string.emoji_flags
        EmojiCategory.CUSTOM -> R.string.emoji_custom
    }

private val EmojiCategory.icon
    @DrawableRes get() = when (this) {
        EmojiCategory.FREQUENT -> R.drawable.ic_symbol_star
        EmojiCategory.SMILEYS -> R.drawable.ic_symbol_sentiment_satisfied
        EmojiCategory.PEOPLE -> R.drawable.ic_symbol_thumb_up
        EmojiCategory.ANIMALS -> R.drawable.ic_symbol_eco
        EmojiCategory.FOOD -> R.drawable.ic_symbol_restaurant
        EmojiCategory.ACTIVITIES -> R.drawable.ic_symbol_sports_soccer
        EmojiCategory.TRAVEL -> R.drawable.ic_symbol_directions_car
        EmojiCategory.OBJECTS -> R.drawable.ic_symbol_lightbulb
        EmojiCategory.SYMBOLS -> R.drawable.ic_symbol_tag
        EmojiCategory.FLAGS -> R.drawable.ic_symbol_flag
        EmojiCategory.CUSTOM -> R.drawable.ic_symbol_settings
    }
