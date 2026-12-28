package dev.ondt.zulix.ui.home

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animate
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.LocalPlace
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.ChipText
import dev.ondt.zulix.ui.components.FieldTopBar
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.NameInText
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.OnOffIconButton
import dev.ondt.zulix.ui.components.PillField
import dev.ondt.zulix.ui.components.SteadyMotion
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.TextActionInset
import dev.ondt.zulix.ui.components.TextWithNames
import dev.ondt.zulix.ui.components.ViewAbout
import dev.ondt.zulix.ui.components.ViewTitle
import dev.ondt.zulix.ui.components.chipIconSize
import dev.ondt.zulix.ui.components.pageTitleStyle
import kotlin.math.roundToInt

// The header of Recent and the Inbox: the title with a filter button and View. The filter button puts a field in the
// title's place and all the filters under it. Afterwards only those that are on stay under the title.

/** What narrows a list down by its text, and whether that's being chosen. A view model holds it, so it outlives the screen's leaving. */
@Stable
class ListFilter {
    /** Its text isn't kept on the phone, as in the web app. */
    val field = TextFieldState()

    val text by derivedStateOf { field.text.toString().trim() }

    /** From the press of the filter button until it's left: the field is in the title's place. */
    var isEditing by mutableStateOf(false)
        internal set

    /** How much of what's under the bar has scrolled away with the list, in pixels. */
    internal var hidden by mutableFloatStateOf(0f)

    /** All that [FilterStrip] takes, scrolled away or not. */
    internal var height = 0
}

/**
 * The top bar of a list. [below] is a line under the title and [count] how many filters are on. Its own buttons are [firstAction],
 * so that the filter button and View are in the same place in every list, and [action], last in the bar. Without anything to choose
 * about what the list is, there's no [onView]. The arrow, Return, closing the keyboard, another tab or another screen ends the
 * editing. The filters stay on.
 */
@Composable
internal fun FilterTopBar(
    filter: ListFilter,
    title: String,
    hint: String,
    count: Int,
    onBack: (() -> Unit)?,
    onView: (() -> Unit)?,
    about: ViewAbout? = null,
    below: String? = null,
    titleNames: List<NameInText> = emptyList(),
    firstAction: (@Composable () -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val focusManager = LocalFocusManager.current
    val activity = LocalActivity.current
    val leave = {
        focusManager.clearFocus()
        filter.isEditing = false
    }
    BackHandler(filter.isEditing, leave)
    // A tab, or a screen under another one, stays composed while it doesn't show.
    val isShown = LocalPlace.current?.isShown != false
    DisposableEffect(filter, isShown) {
        onDispose { if (activity?.isChangingConfigurations != true) filter.isEditing = false }
    }
    AnimatedContent(filter.isEditing, transitionSpec = { crossfade() }, label = "bar") { isEditing ->
        if (isEditing) {
            FieldBar(filter, hint, leave)
        } else {
            TitleBar(title, titleNames, about, below, count, onBack, { filter.isEditing = true }, onView, firstAction, action)
        }
    }
}

/** The new one fades in where the old one was, and what's below moves to the new height. */
internal fun AnimatedContentTransitionScope<*>.crossfade(): ContentTransform = fadeIn(SteadyMotion.defaultEffectsSpec()) togetherWith
    fadeOut(SteadyMotion.defaultEffectsSpec()) using SizeTransform { _, _ -> SteadyMotion.defaultSpatialSpec() }

@Composable
private fun FieldBar(filter: ListFilter, hint: String, onLeave: () -> Unit) {
    val focus = remember { FocusRequester() }
    var isFocused by remember { mutableStateOf(false) }
    LaunchedEffect(focus) { focus.requestFocus() }
    OnKeyboardClosed({ isFocused }, onLeave)
    FieldTopBar {
        PillField(
            filter.field,
            hint,
            stringResource(R.string.recent_clear_filter),
            isActive = true,
            Modifier.weight(1f).focusRequester(focus).onFocusChanged { isFocused = it.isFocused },
            onKeyboardAction = { onLeave() },
        ) { AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.filter_leave), onLeave) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TitleBar(
    title: String,
    names: List<NameInText>,
    about: ViewAbout?,
    below: String?,
    count: Int,
    onBack: (() -> Unit)?,
    onFilter: () -> Unit,
    onView: (() -> Unit)?,
    firstAction: (@Composable () -> Unit)?,
    action: (@Composable () -> Unit)?,
) = Row(
    // Material's bar, but it grows with large text, which can have several lines here.
    Modifier.fillMaxWidth().windowInsetsPadding(TopAppBarDefaults.windowInsets)
        .heightIn(min = TopAppBarDefaults.TopAppBarExpandedHeight).padding(horizontal = 4.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (onBack != null) AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.back), onBack)
    Box(Modifier.weight(1f).padding(start = if (onBack == null) 12.dp else 4.dp)) {
        ViewTitle(title, about) { modifier ->
            Column(modifier) {
                TextWithNames(
                    AnnotatedString(title),
                    names,
                    Modifier.semantics { heading() },
                    style = pageTitleStyle(isTab = onBack == null),
                    // Two lines fit in Material's height, and a channel's name is often long.
                    maxLines = if (names.isEmpty()) 1 else 2,
                )
                if (below != null) {
                    Text(
                        below,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
    firstAction?.invoke()
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant // as the actions in Material's bars
    val label = if (count == 0) stringResource(R.string.filter) else pluralStringResource(R.plurals.filter_on, count, count)
    // A tap opens the filters and turns nothing off, so for TalkBack it isn't a switch.
    val button = Modifier.clearAndSetSemantics {
        contentDescription = label
        role = Role.Button
        onClick {
            onFilter()
            true
        }
    }
    val icon = if (count == 0) R.drawable.ic_symbol_filter_alt else R.drawable.ic_symbol_filter_alt_filled
    OnOffIconButton(icon, label, count > 0, onFilter, button)
    if (onView != null) AppIconButton(R.drawable.ic_symbol_tune, stringResource(R.string.recent_view), onView, tint = quiet)
    action?.invoke()
}

private enum class Strip { NONE, SET, ALL }

/**
 * Under the bar: all the [choices] while editing, otherwise what's [set], with a way to take all of it back. It scrolls away with
 * the list ([rememberStripScroll]), but isn't a part of it, so that the choices also come up in the middle of the list.
 * While editing, that way back always has its room, so that nothing moves with the first filter.
 * A list with nothing but the field has no strip while editing.
 * The choices come after the field and one in a frame, as all of it at once would take more than a frame's time to build.
 */
@Composable
internal fun FilterStrip(filter: ListFilter, set: List<SetFilter>, onReset: () -> Unit, choices: List<@Composable () -> Unit>) {
    var hasField by remember { mutableStateOf(filter.isEditing) }
    LaunchedEffect(filter.isEditing) {
        if (filter.isEditing) withFrameNanos {}
        hasField = filter.isEditing
    }
    val strip = when {
        filter.isEditing && hasField -> if (choices.isEmpty()) Strip.NONE else Strip.ALL
        set.isNotEmpty() -> Strip.SET
        else -> Strip.NONE
    }
    LaunchedEffect(filter.isEditing) { if (filter.isEditing) filter.showStrip() }
    AnimatedContent(strip, Modifier.scrolledAway(filter), transitionSpec = { crossfade() }, label = "filters") { shown ->
        if (shown == Strip.NONE) return@AnimatedContent Spacer(Modifier.fillMaxWidth())
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = GroupMargin),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (shown == Strip.ALL) return@FlowRow OneByOne(choices + { ResetFilters(onReset, set.isNotEmpty()) })
            for (one in set) RemovableChip(one)
            ResetFilters(onReset)
        }
    }
}

/** On a line of its own, its label starts where the chips above do. After a chip it stays clear of the chip's cross. */
@Composable
private fun ResetFilters(onReset: () -> Unit, enabled: Boolean = true) {
    val inset = TextActionInset
    val lined = Modifier.layout { measurable, constraints ->
        val button = measurable.measure(constraints)
        layout(button.width, button.height) {
            val startsLine = coordinates?.positionInParent()?.x == 0f
            button.placeRelative(if (startsLine) -inset.roundToPx() else 0, 0)
        }
    }
    TextAction(stringResource(R.string.recent_reset), onReset, lined, enabled)
}

@Composable
private fun OneByOne(parts: List<@Composable () -> Unit>) {
    var built by remember { mutableIntStateOf(1) }
    LaunchedEffect(parts.size) { while (built < parts.size) withFrameNanos { built++ } }
    for (part in parts.take(built)) part()
}

/** What's typed, as one of the filters that are on. */
@Composable
internal fun ListFilter.typed(): SetFilter? = text.takeIf { it.isNotEmpty() }?.let {
    SetFilter(R.drawable.ic_symbol_filter_alt, stringResource(R.string.filter_typed, it)) { field.clearText() }
}

private fun Modifier.scrolledAway(filter: ListFilter) = clipToBounds().layout { measurable, constraints ->
    val content = measurable.measure(constraints)
    filter.height = content.height
    val hidden = filter.hidden.roundToInt().coerceAtMost(content.height)
    layout(content.width, content.height - hidden) { content.place(0, -hidden) }
}

private suspend fun ListFilter.showStrip() {
    if (hidden == 0f) return
    animate(minOf(hidden, height.toFloat()), 0f, animationSpec = SteadyMotion.defaultSpatialSpec()) { value, _ -> hidden = value }
}

/** Scrolls [FilterStrip] as if it were the first row of [list], below it. */
@Composable
internal fun rememberStripScroll(filter: ListFilter, list: LazyListState): NestedScrollConnection {
    val reselected = LocalTabReselected.current
    LaunchedEffect(filter, reselected) { reselected?.collect { filter.showStrip() } }
    return remember(filter, list) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y >= 0 || !list.canScrollForward) return Offset.Zero
                return move(-available.y)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                if (available.y > 0) move(-available.y) else Offset.Zero

            private fun move(by: Float): Offset {
                val before = filter.hidden.coerceAtMost(filter.height.toFloat())
                filter.hidden = (before + by).coerceIn(0f, filter.height.toFloat())
                return Offset(0f, before - filter.hidden)
            }
        }
    }
}

/** At the end of a list: what View leaves out of it, with the way there. */
@Composable
internal fun HiddenByView(text: String, onView: () -> Unit, modifier: Modifier = Modifier) = FlowRow(
    modifier.fillMaxWidth().padding(horizontal = 16.dp),
    horizontalArrangement = Arrangement.Center,
    itemVerticalAlignment = Alignment.CenterVertically,
) {
    Text(
        text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
    )
    TextAction(stringResource(R.string.recent_view), onView)
}

/** In place of the rows, where the filters that are on leave none. What View leaves out as well is [hidden]. */
@Composable
internal fun NoMatchesInView(title: String, @StringRes hidden: Int?, onView: () -> Unit) = NoMatches(
    title,
    text = hidden?.let { stringResource(it) },
    action = hidden?.let { stringResource(R.string.recent_view) },
    onAction = onView,
)

/** A filter that's on, and how to take it back. */
internal class SetFilter(@param:DrawableRes val icon: Int, val label: String, val remove: () -> Unit)

/** All of it takes the filter back, not only the cross. */
@Composable
internal fun RemovableChip(filter: SetFilter) {
    val label = stringResource(R.string.filter_remove, filter.label)
    InputChip(
        selected = true,
        onClick = filter.remove,
        label = { ChipText(AnnotatedString(filter.label)) },
        shapes = InputChipDefaults.shapes(),
        // Material's says that it's selected, as if another tap would only turn it off.
        modifier = Modifier.clearAndSetSemantics {
            contentDescription = label
            role = Role.Button
            onClick {
                filter.remove()
                true
            }
        },
        leadingIcon = { AppIcon(filter.icon, size = chipIconSize) },
        trailingIcon = { AppIcon(R.drawable.ic_symbol_close, size = chipIconSize) },
    )
}
