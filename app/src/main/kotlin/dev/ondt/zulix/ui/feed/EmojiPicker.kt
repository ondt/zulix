package dev.ondt.zulix.ui.feed

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.EmojiCategory
import dev.ondt.zulix.core.model.EmojiChoice
import dev.ondt.zulix.core.model.EmojiSection
import dev.ondt.zulix.core.model.allChoices
import dev.ondt.zulix.core.model.search
import dev.ondt.zulix.core.model.wholeRows
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.EmojiImages
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.FastScrollbar
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.time.Duration.Companion.seconds

private sealed interface Sections {
    data object Loading : Sections
    data class Loaded(val all: List<EmojiSection>) : Sections
    data class Failed(val error: Throwable) : Sections
}

/** What every emoji in the picker needs to know. */
private class Picker(val realm: RealmState, val yours: Set<Emoji>, val onPick: (Emoji) -> Unit, val onShowName: (Emoji) -> Unit)

/** The web app's emoji picker, as a sheet: search, a tab for each section, and the sections below each other. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmojiPickerSheet(
    realm: RealmState,
    /** The ones to show as chosen. */
    yours: Set<Emoji>,
    /** What to show while [load] works, if it has answered before. */
    last: List<EmojiSection>?,
    /** Gets the sections, with Frequently used counted in rows as long as the picker's. */
    load: suspend (rowLength: Int) -> List<EmojiSection>,
    onPick: (Emoji) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    AppBottomSheet(onDismiss, sheet) {
        EmojiPicker(realm, yours, last, load) { emoji ->
            onPick(emoji)
            scope.launch {
                sheet.hide()
                onDismiss()
            }
        }
    }
}

@Composable
private fun EmojiPicker(
    realm: RealmState,
    yours: Set<Emoji>,
    last: List<EmojiSection>?,
    load: suspend (rowLength: Int) -> List<EmojiSection>,
    onPick: (Emoji) -> Unit,
) = BoxWithConstraints(Modifier.fillMaxWidth().fillMaxHeight(0.8f)) {
    val columns = columnsFor(maxWidth)
    var query by rememberSaveable { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    var named by remember { mutableStateOf<Emoji?>(null) }
    // The last sections stay when asking again fails: only the frequently used ones may be out of date.
    val sections by produceState(last?.let(Sections::Loaded) ?: Sections.Loading, attempt, columns) {
        if (value !is Sections.Loaded) value = Sections.Loading
        value = try {
            Sections.Loaded(load(columns))
        } catch (e: IOException) {
            value as? Sections.Loaded ?: Sections.Failed(e)
        } catch (e: ZulipException) {
            value as? Sections.Loaded ?: Sections.Failed(e)
        }
    }
    val picker = Picker(realm, yours, onPick, onShowName = { named = it })
    val grid = rememberLazyGridState() // kept here, so clearing a search returns to where you were
    Column(Modifier.fillMaxSize()) {
        val filterLabel = stringResource(R.string.emoji_filter_label)
        // Material 3's search bar field: filled, fully rounded, 56 dp, without the bar's expanding.
        TextField(
            query,
            {
                query = it
                named = null
            },
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)
                .heightIn(min = SearchBarDefaults.InputFieldHeight).semantics { contentDescription = filterLabel },
            placeholder = { Text(filterLabel) },
            leadingIcon = { AppIcon(R.drawable.ic_filter_alt, size = 24.dp) },
            singleLine = true,
            shape = SearchBarDefaults.inputFieldShape,
            colors = filterColors(),
        )
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when (val current = sections) {
                Sections.Loading -> CircularProgressIndicator()

                is Sections.Failed -> EmptyState(
                    R.drawable.ic_exclamation_circle,
                    errorMessage(current.error),
                    action = stringResource(R.string.retry),
                    onAction = { attempt++ },
                )

                is Sections.Loaded ->
                    if (query.isBlank()) EmojiCatalog(current.all, grid, picker) else SearchResults(current.all, query, picker)
            }
            EmojiName(named, realm, Modifier.align(Alignment.BottomCenter), onDone = { named = null })
        }
    }
}

/**
 * The search bar field's colors on the sheet: a neutral fill a step away from the sheet, and no
 * line under it.
 */
@Composable
private fun filterColors() = SearchBarDefaults.inputFieldColors(
    focusedContainerColor = ZulixTheme.colors.sheetField,
    unfocusedContainerColor = ZulixTheme.colors.sheetField,
    focusedLeadingIconColor = ZulixTheme.colors.textMuted,
    unfocusedLeadingIconColor = ZulixTheme.colors.textMuted,
).copy(
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent,
    disabledIndicatorColor = Color.Transparent,
)

@Composable
private fun EmojiCatalog(all: List<EmojiSection>, grid: LazyGridState, picker: Picker) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val columns = columnsFor(maxWidth)
    // Frequently used shows whole rows only, unless it has less than one.
    val sections = remember(all, columns) {
        all.map { if (it.category == EmojiCategory.FREQUENT) it.copy(choices = it.choices.wholeRows(columns)) else it }
    }
    val scope = rememberCoroutineScope()
    // Every section is a heading followed by its emoji.
    val starts = remember(sections) { sections.runningFold(0) { index, section -> index + 1 + section.choices.size }.dropLast(1) }
    val selected by remember(starts) {
        derivedStateOf {
            // The last sections are too short to reach the top.
            if (grid.canScrollBackward && !grid.canScrollForward) {
                starts.lastIndex
            } else {
                starts.indexOfLast { it <= grid.firstVisibleItemIndex }.coerceAtLeast(0)
            }
        }
    }
    val titles = sections.map { stringResource(it.category.title) }
    Column(Modifier.fillMaxSize()) {
        EmojiTabs(sections.map { it.category }, selected) { scope.launch { grid.scrollToItem(starts[it]) } }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            EmojiGrid(grid, columns) {
                sections.forEach { section ->
                    heading(section.category.title)
                    emoji(section.choices, section.category, picker)
                }
            }
            FastScrollbar(grid, label = { index -> titles[starts.indexOfLast { it <= index }.coerceAtLeast(0)] })
        }
    }
}

/**
 * A tab for each section, sharing the width so all of them show at once, like in the web app.
 * Only where they would get too narrow, on a small screen or with large text, do they scroll.
 * The current one has the navigation bar's pill behind its icon, which also takes the ripple.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EmojiTabs(categories: List<EmojiCategory>, selected: Int, onSelect: (Int) -> Unit) =
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val fits = maxWidth / categories.size >= MIN_TAB_WIDTH * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val tabWidth = if (fits) maxWidth / categories.size else 48.dp
        val pillWidth = (tabWidth - 4.dp).coerceAtMost(PILL_WIDTH)
        val divider = @Composable { HorizontalDivider(color = ZulixTheme.colors.divider) }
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
                        (if (fits) Modifier.height(48.dp) else Modifier.size(48.dp)).semantics { contentDescription = title },
                        selectedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        unselectedContentColor = ZulixTheme.colors.textMuted,
                        interactionSource = interactions,
                    ) {
                        val pill by animateColorAsState(
                            if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                            label = "pill",
                        )
                        Box(
                            Modifier.size(pillWidth, PILL_HEIGHT).clip(CircleShape).background(pill)
                                .indication(interactions, ripple()),
                            contentAlignment = Alignment.Center,
                        ) { AppIcon(category.icon, size = 22.dp) }
                    }
                }
            }
        }
        if (fits) {
            SecondaryTabRow(
                selected,
                containerColor = Color.Transparent,
                contentColor = ZulixTheme.colors.text,
                indicator = {},
                divider = divider,
                tabs = tabs,
            )
        } else {
            SecondaryScrollableTabRow(
                selected,
                containerColor = Color.Transparent,
                contentColor = ZulixTheme.colors.text,
                edgePadding = 8.dp,
                indicator = {},
                minTabWidth = 48.dp,
                divider = divider,
                tabs = tabs,
            )
        }
    }

/** The navigation bar's active indicator is 56 by 32 dp; it narrows where the tabs share a small width. */
private val PILL_WIDTH = 48.dp
private val PILL_HEIGHT = 32.dp

/** Narrower than this, an icon tab is hard to hit. Grows with the text size. */
private val MIN_TAB_WIDTH = 32.dp

@Composable
private fun SearchResults(sections: List<EmojiSection>, query: String, picker: Picker) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val grid = rememberLazyGridState()
    val found = remember(sections, query) {
        val frequent = sections.find { it.category == EmojiCategory.FREQUENT }?.choices.orEmpty().mapTo(HashSet()) { it.emoji }
        sections.allChoices().search(query, preferred = frequent)
    }
    LaunchedEffect(found) { grid.scrollToItem(0) }
    // Like the web app, the heading stays even when nothing matches.
    EmojiGrid(grid, columnsFor(maxWidth)) {
        heading(R.string.emoji_results)
        if (found.isEmpty()) {
            item(key = "none", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    stringResource(R.string.no_matches),
                    Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                    color = ZulixTheme.colors.textMuted,
                )
            }
        }
        emoji(found, null, picker)
    }
}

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
            color = ZulixTheme.colors.textMuted,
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
    AnimatedVisibility(emoji != null, modifier.fillMaxWidth(), enter = fadeIn(), exit = fadeOut()) {
        val shown = emoji ?: last ?: return@AnimatedVisibility
        Surface(color = ZulixTheme.colors.composeArea, shadowElevation = 4.dp) {
            Row(
                Modifier.heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 10.dp),
                Arrangement.spacedBy(14.dp),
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
            .background(if (isYours) ZulixTheme.colors.countBadge else Color.Transparent)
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
        EmojiCategory.FREQUENT -> R.drawable.ic_emoji_frequent
        EmojiCategory.SMILEYS -> R.drawable.ic_emoji_smileys
        EmojiCategory.PEOPLE -> R.drawable.ic_emoji_people
        EmojiCategory.ANIMALS -> R.drawable.ic_emoji_animals
        EmojiCategory.FOOD -> R.drawable.ic_emoji_food
        EmojiCategory.ACTIVITIES -> R.drawable.ic_emoji_activities
        EmojiCategory.TRAVEL -> R.drawable.ic_emoji_travel
        EmojiCategory.OBJECTS -> R.drawable.ic_emoji_objects
        EmojiCategory.SYMBOLS -> R.drawable.ic_emoji_symbols
        EmojiCategory.FLAGS -> R.drawable.ic_emoji_flags
        EmojiCategory.CUSTOM -> R.drawable.ic_emoji_custom
    }
