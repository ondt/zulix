package dev.ondt.zulix.ui.feed

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItemDefaults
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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.EmojiCategory
import dev.ondt.zulix.core.model.EmojiChoice
import dev.ondt.zulix.core.model.EmojiSection
import dev.ondt.zulix.core.model.allChoices
import dev.ondt.zulix.core.model.search
import dev.ondt.zulix.core.model.wholeRows
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.data.EmojiImages
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.FadeVisibility
import dev.ondt.zulix.ui.components.FastScrollbar
import dev.ondt.zulix.ui.components.FloatingElevation
import dev.ondt.zulix.ui.components.PillField
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.ServerContentView
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.compose.EmojiRow
import dev.ondt.zulix.ui.compose.find
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign
import kotlin.time.Duration.Companion.seconds

/** What every emoji in the picker needs to know. */
private class Picker(val realm: RealmState, val yours: Set<Emoji>, val onPick: (Emoji) -> Unit, val onShowName: (Emoji) -> Unit)

/**
 * What an emoji picker shows, from its first frame if the session has worked that out before. A
 * view model holds it while the picker is open.
 */
@Stable
class EmojiChoices(session: ZulipSession, scope: CoroutineScope) {
    private var rowLength = 0
    val sections = ServerContent(scope, session.status, session.lastEmojiSections) {
        session.emojiSections(rowLength, EmojiImages.PICKER_FREQUENT_ROWS)
    }

    /** Loads [sections], with Frequently used counted in rows of [rowLength], as long as the picker's. */
    fun load(rowLength: Int) {
        this.rowLength = rowLength
        sections.load()
    }
}

/** The web app's emoji picker, as a sheet: the sections below each other, a tab for each, and a button that finds one by its name. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmojiPickerSheet(
    realm: RealmState,
    /** The ones to show as chosen. */
    yours: Set<Emoji>,
    choices: EmojiChoices,
    onPick: (Emoji) -> Unit,
    onDismiss: () -> Unit,
) {
    fun close() {
        choices.sections.close()
        onDismiss()
    }

    val scope = rememberCoroutineScope()
    val sheet = rememberFullSheetState()
    AppBottomSheet(::close, sheet) {
        EmojiPicker(realm, yours, choices) { emoji ->
            onPick(emoji)
            scope.launch {
                sheet.hide()
                close()
            }
        }
    }
}

@Composable
private fun EmojiPicker(realm: RealmState, yours: Set<Emoji>, choices: EmojiChoices, onPick: (Emoji) -> Unit) =
    BoxWithConstraints(Modifier.fillMaxWidth().fillMaxHeight(0.8f)) {
        val columns = columnsFor(maxWidth)
        val field = rememberTextFieldState()
        val typed = field.text.toString()
        var isFinding by rememberSaveable { mutableStateOf(false) }
        var named by remember { mutableStateOf<Emoji?>(null) }
        LaunchedEffect(choices, columns) { choices.load(columns) }
        LaunchedEffect(typed) { named = null }
        val picker = Picker(realm, yours, onPick, onShowName = { named = it })
        val grid = rememberLazyGridState() // kept here, so clearing a search returns to where you were
        val stopFinding = {
            isFinding = false
            field.clearText()
        }

        // A reaction has the emoji's own name, whichever found it.
        fun pickFound(found: Emoji) {
            choices.sections.value?.allChoices()?.find { it.emoji == found }?.let { onPick(it.emoji) }
        }
        // The first back closes the keyboard, which leaves more room for what was found.
        BackHandler(isFinding, stopFinding)
        Column(Modifier.fillMaxSize()) {
            if (isFinding) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                PillField(
                    field,
                    stringResource(R.string.emoji_filter_label),
                    stringResource(R.string.recent_clear_filter),
                    isActive = true,
                    Modifier.fillMaxWidth().padding(horizontal = SheetMargin).padding(bottom = 8.dp).focusRequester(focus),
                    EmojiNameKeyboard,
                    onKeyboardAction = { choices.sections.value?.find(field.text.toString())?.firstOrNull()?.let(::pickFound) },
                ) { AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.recent_stop_finding), stopFinding) }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                ServerContentView(choices.sections, Modifier.fillMaxSize()) { sections ->
                    when {
                        !isFinding -> EmojiCatalog(sections, grid, picker, onFind = { isFinding = true })
                        typed.isBlank() -> FrequentEmoji(sections, picker)
                        else -> FoundEmoji(sections, typed, realm, ::pickFound)
                    }
                }
                EmojiName(named, realm, Modifier.align(Alignment.BottomCenter), onDone = { named = null })
            }
        }
    }

/** For the names of emoji, which aren't words that the keyboard knows. Enter takes the first one found. */
internal val EmojiNameKeyboard = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done)

/** The same above the field that finds an emoji for a message, where [typed] is. Its categories are at the top. */
@Composable
internal fun EmojiPickerAbove(realm: RealmState, choices: EmojiChoices, typed: String, onPick: (Emoji) -> Unit) =
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = columnsFor(maxWidth)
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
                EmojiCatalog(it, grid, picker, onFind = null)
            } else {
                FoundEmoji(it, typed, realm, onPick, isAboveField = true)
            }
        }
        // Not over the emoji, which are few here.
        EmojiName(named, realm, Modifier.align(Alignment.TopCenter), onDone = { named = null })
    }

/**
 * What [typed] finds, the best first, in the rows that a message's suggestions have. Few of them stand right on the field
 * if they're [isAboveField].
 */
@Composable
private fun FoundEmoji(
    sections: List<EmojiSection>,
    typed: String,
    realm: RealmState,
    onPick: (Emoji) -> Unit,
    isAboveField: Boolean = false,
) = Box(
    // As wide as the field, and below the line that's above it all.
    if (isAboveField) {
        Modifier.fillMaxSize().padding(horizontal = 8.dp).padding(top = 8.dp)
    } else {
        Modifier.fillMaxSize().padding(
            horizontal = SheetMargin,
        )
    },
    if (isAboveField) Alignment.BottomCenter else Alignment.TopCenter,
) {
    val found = remember(sections, typed) { sections.find(typed) }
    // A new one starts at the best result. The old one would stay with the row that was the first.
    val list = remember(found) { LazyListState() }
    val count = if (found.isEmpty()) {
        stringResource(R.string.emoji_none)
    } else {
        pluralStringResource(
            R.plurals.emoji_found,
            found.size,
            found.size,
        )
    }
    val said = Modifier.semantics {
        liveRegion = LiveRegionMode.Polite
        contentDescription = count
    }
    if (found.isEmpty()) {
        Text(
            count,
            said.padding(horizontal = 12.dp, vertical = 16.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    } else {
        LazyColumn(
            said.fillMaxWidth().clip(MaterialTheme.shapes.large),
            list,
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            itemsIndexed(found, key = { _, emoji -> "${emoji.type} ${emoji.code}" }) { index, emoji ->
                EmojiRow(emoji, typed, realm, { onPick(emoji) }, takesEnter = index == 0)
            }
        }
    }
}

/** Before the first letter. */
@Composable
private fun FrequentEmoji(sections: List<EmojiSection>, picker: Picker) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val frequent = sections.find { it.category == EmojiCategory.FREQUENT }?.choices.orEmpty()
    EmojiGrid(rememberLazyGridState(), columnsFor(maxWidth)) { emoji(frequent, EmojiCategory.FREQUENT, picker) }
}

/**
 * All of them. With [onFind] the tabs are at the bottom, near the thumb, and the current section's name stays at the top,
 * with a button that finds one. Without it the tabs are at the top and say themselves which section is the first.
 */
@Composable
private fun EmojiCatalog(all: List<EmojiSection>, grid: LazyGridState, picker: Picker, onFind: (() -> Unit)?) =
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = columnsFor(maxWidth)
        // Frequently used shows whole rows only, unless it has less than one.
        val sections = remember(all, columns) {
            all.map { if (it.category == EmojiCategory.FREQUENT) it.copy(choices = it.choices.wholeRows(columns)) else it }
        }
        val hasFirstHeading = onFind != null
        val scope = rememberCoroutineScope()
        // Every section is a heading followed by its emoji.
        val starts = remember(sections, hasFirstHeading) {
            sections.runningFold(if (hasFirstHeading) 0 else -1) { index, section -> index + 1 + section.choices.size }
                .dropLast(1).map { it.coerceAtLeast(0) }
        }
        var picked by remember { mutableStateOf<PickedTab?>(null) }
        val selected by remember(starts) {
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
        val titles = sections.map { stringResource(it.category.title) }
        val tabs = @Composable {
            EmojiTabs(sections.map { it.category }, selected) { index ->
                val tab = PickedTab(index)
                picked = tab
                scope.launch {
                    grid.scrollToItem(starts[index])
                    if (picked === tab) picked = PickedTab(index, grid.position)
                }
            }
        }
        Column(Modifier.fillMaxSize()) {
            if (onFind == null) {
                tabs()
                HorizontalDivider()
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                EmojiGrid(grid, columns) {
                    sections.forEachIndexed { index, section ->
                        if (onFind != null) {
                            stickyHeading(section.category.title)
                        } else if (index > 0) {
                            heading(section.category.title)
                        }
                        emoji(section.choices, section.category, picker)
                    }
                }
                Box(Modifier.padding(top = if (onFind == null) 0.dp else StickyHeight)) {
                    FastScrollbar(grid, label = { index -> titles[starts.indexOfLast { it <= index }.coerceAtLeast(0)] })
                }
                if (onFind != null) {
                    AppIconButton(
                        R.drawable.ic_symbol_filter_alt,
                        stringResource(R.string.emoji_filter_label),
                        onFind,
                        Modifier.align(Alignment.TopEnd).padding(end = GRID_PADDING),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (onFind != null) {
                HorizontalDivider()
                tabs()
            }
        }
    }

/**
 * The section chosen last, by its tab. It stays the current one until the list scrolls away from
 * where it [landed], as the last sections are too short to reach the top. Null until it has got there.
 */
private class PickedTab(val index: Int, val landed: Pair<Int, Int>? = null)

private val LazyGridState.position get() = firstVisibleItemIndex to firstVisibleItemScrollOffset

/**
 * A tab for each section, sharing the width so all of them show at once, like in the web app.
 * Only where they would get too narrow, on a small screen or with large text, do they scroll.
 * The current one has the navigation bar's pill behind its icon, which also takes the ripple.
 * A finger moving sideways over them selects each one it comes to.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EmojiTabs(categories: List<EmojiCategory>, selected: Int, onSelect: (Int) -> Unit) =
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val fits = maxWidth / categories.size >= MIN_TAB_WIDTH * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val tabWidth = if (fits) (maxWidth - TABS_PADDING * 2) / categories.size else SCROLLING_TAB_WIDTH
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
                    val interactions = remember { MutableInteractionSource() }
                    val isSelected = index == selected
                    Tab(
                        isSelected,
                        { onSelect(index) },
                        (if (fits) Modifier.height(48.dp) else Modifier.size(SCROLLING_TAB_WIDTH, 48.dp)).semantics {
                            contentDescription = title
                        },
                        selectedContentColor = MaterialTheme.colorScheme.onSurface,
                        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        interactionSource = interactions,
                    ) {
                        val pill = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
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
                        ) { AppIcon(category.icon) }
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

/** Before the first tab and after the last, so that the pill of neither touches the edge of the screen. */
private val TABS_PADDING = 8.dp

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
private fun EmojiGrid(state: LazyGridState, columns: Int, content: LazyGridScope.() -> Unit) = LazyVerticalGrid(
    GridCells.Fixed(columns),
    Modifier.fillMaxSize(),
    state,
    PaddingValues(start = GRID_PADDING, end = GRID_PADDING, bottom = 8.dp),
    content = content,
)

/** Neutral, as list headers are in the other apps' pickers, and lined up with the first emoji. */
private fun LazyGridScope.heading(@StringRes title: Int) =
    item(key = title, span = { GridItemSpan(maxLineSpan) }, contentType = "heading") {
        Text(
            stringResource(title),
            Modifier.padding(start = 10.dp, end = 10.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

/** The same, at the top as long as its section is there, on the sheet's own color. */
@OptIn(ExperimentalMaterial3Api::class)
private fun LazyGridScope.stickyHeading(@StringRes title: Int) = stickyHeader(key = title, contentType = "heading") {
    Box(
        Modifier.fillMaxWidth().height(StickyHeight).background(BottomSheetDefaults.ContainerColor).padding(horizontal = 10.dp),
        Alignment.CenterStart,
    ) {
        Text(
            stringResource(title),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** As high as the button beside it. */
private val StickyHeight = 48.dp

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
internal fun Modifier.emojiClickable(role: Role, onClick: () -> Unit, onShowName: (() -> Unit)?): Modifier {
    val haptics = LocalHapticFeedback.current
    return combinedClickable(
        role = role,
        onLongClickLabel = stringResource(R.string.emoji_show_name).takeIf { onShowName != null },
        onLongClick = onShowName?.let {
            {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                it()
            }
        },
        onClick = onClick,
    )
}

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
        Modifier.matchParentSize().clip(CircleShape)
            .background(if (isYours) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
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
