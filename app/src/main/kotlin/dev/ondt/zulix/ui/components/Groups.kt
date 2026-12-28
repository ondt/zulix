package dev.ondt.zulix.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.ui.theme.ZulixTheme

// Material's segmented lists: rows in rounded groups, on the background of a screen or a sheet.

/** Between a group and the screen's edges, and below each group. */
val GroupMargin = 12.dp

/** Between a group and the edges of what it's on. In a sheet everything begins at the same place. */
val groupSideMargin: Dp @Composable get() = if (LocalIsOnSheet.current) SheetMargin else GroupMargin

/** Where headings and notes begin: above the rows' own content, or in a sheet at the same place as the title. */
val groupTextMargin: Dp @Composable get() = if (LocalIsOnSheet.current) SheetMargin else GroupMargin + 16.dp

/**
 * Rows that belong together. Every row has the small corners of one in the middle ([groupShapes]), and
 * the group rounds the outer ones, so a row needn't know where in the group it is.
 */
@Composable
fun Group(
    modifier: Modifier = Modifier,
    sideMargin: Dp = groupSideMargin,
    bottomMargin: Dp = GroupMargin,
    content: @Composable ColumnScope.() -> Unit,
) = Column(
    Modifier.fillMaxWidth().padding(start = sideMargin, end = sideMargin, bottom = bottomMargin).clip(MaterialTheme.shapes.large)
        .then(modifier),
    Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
    content = content,
)

/** The same for the rows of a lazy list, where nothing surrounds them, so each gets the shapes of its place. */
fun <T> LazyListScope.groupItems(
    rows: List<T>,
    key: ((T) -> Any)? = null,
    contentType: (T) -> Any? = { null },
    modifier: @Composable LazyItemScope.() -> Modifier = { Modifier },
    row: @Composable (T, ListItemShapes) -> Unit,
) = itemsIndexed(rows, key?.let { { _, item -> it(item) } }, { _, item -> contentType(item) }) { index, item ->
    val below = if (index == rows.lastIndex) GroupMargin else ListItemDefaults.SegmentedGap
    Box(modifier().padding(horizontal = groupSideMargin).padding(bottom = below)) { row(item, groupShapes(index, rows.size)) }
}

/** The shapes of a row, by default of one between two others. */
@Composable
fun groupShapes(index: Int = 1, count: Int = 3): ListItemShapes = ListItemDefaults.segmentedShapes(index, count).let {
    // The radio button and the switch say what's chosen; the row stays as it is.
    it.copy(selectedShape = it.shape)
}

/**
 * What the group below it is, with an [icon] before it and [end] at the end of the line. One that [isProminent] is where the eye
 * should start, and as high as the others.
 */
@Composable
fun GroupHeading(
    text: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    isProminent: Boolean = false,
    end: @Composable RowScope.() -> Unit = {},
) = Row(
    modifier.fillMaxWidth().padding(start = groupTextMargin, end = groupSideMargin).heightIn(min = 36.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (icon != null) {
        AppIcon(icon, Modifier.padding(end = 8.dp), 18.dp, MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Text(
        text,
        Modifier.weight(1f).padding(vertical = 8.dp).semantics { heading() },
        style = with(MaterialTheme.typography) { if (isProminent) titleSmallEmphasized else titleSmall },
        color = with(MaterialTheme.colorScheme) { if (isProminent) primary else onSurfaceVariant },
    )
    end()
}

/** Explains the group above it, or the whole page at its top. */
@Composable
fun GroupNote(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    textAlign: TextAlign? = null,
) = Text(
    text,
    modifier.fillMaxWidth().padding(start = groupTextMargin, end = groupTextMargin, bottom = GroupMargin),
    textAlign = textAlign,
    style = MaterialTheme.typography.bodyMedium,
    color = color,
)

/** A note whose part [link] opens something, such as the page it names. */
@Composable
fun GroupNote(text: String, link: String, onOpen: () -> Unit) = TextWithLink(
    text,
    link,
    onOpen,
    Modifier.fillMaxWidth().padding(start = groupTextMargin, end = groupTextMargin, bottom = GroupMargin),
    MaterialTheme.colorScheme.onSurfaceVariant,
    MaterialTheme.typography.bodyMedium,
)

/** Whether groups are on a sheet. */
internal val LocalIsOnSheet = compositionLocalOf { false }

@Composable
private fun groupContainer(): Color {
    // A muted row has the color of what's behind the group.
    if (isInMutedRow) return if (LocalIsOnSheet.current) MaterialTheme.colorScheme.surfaceContainerLow else ZulixTheme.colors.muted.row
    return with(MaterialTheme.colorScheme) { if (LocalIsOnSheet.current) surfaceContainerHigh else surfaceContainer }
}

@Composable
private fun groupColors(
    container: Color = groupContainer(),
    content: Color = MaterialTheme.colorScheme.onSurface,
    details: Color = rowDetailsColor,
    icons: Color = rowIconColor,
): ListItemColors = ListItemDefaults.segmentedColors(
    containerColor = container,
    contentColor = content,
    leadingContentColor = icons,
    trailingContentColor = icons,
    supportingContentColor = details,
    disabledContainerColor = container,
    selectedContainerColor = container,
    selectedContentColor = content,
    selectedLeadingContentColor = details,
    selectedTrailingContentColor = details,
    selectedSupportingContentColor = details,
)

/**
 * For rows with icons, switches, radio buttons or only text. From three lines on, Material's own alignment is the top,
 * and the least height of such a row is larger than its text needs, so there would be more space below than above, and
 * a switch or an icon would be higher than in the rows around it. Only rows of lists that start with a picture have
 * Material's.
 */
val RowAlignment = Alignment.CenterVertically

/** Around the content of a row that ends in icon buttons, which bring space of their own. */
private val ButtonsPadding = PaddingValues(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)

/** What [ButtonsPadding] leaves out of Material's space above and below, around what isn't a button. */
private val ButtonsContentSpace = 6.dp
internal val ButtonsContentPadding = PaddingValues(vertical = ButtonsContentSpace)

/**
 * A row with an icon, its name, a line on what it is, and more at its [end]. [color] is for one that does
 * something drastic. [buttons] go at the end too, and are pressed apart from the row.
 */
@Composable
fun GroupRow(
    title: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    summary: String? = null,
    onClick: (() -> Unit)? = null,
    hold: Hold? = null,
    isEnabled: Boolean = true,
    shapes: ListItemShapes = groupShapes(),
    color: Color = Color.Unspecified,
    lead: (@Composable () -> Unit)? = null,
    elevation: Dp = 0.dp,
    verticalAlignment: Alignment.Vertical = RowAlignment,
    end: (@Composable () -> Unit)? = null,
    buttons: (@Composable RowScope.() -> Unit)? = null,
) = GroupRow(
    modifier,
    onClick,
    hold = hold,
    isEnabled = isEnabled,
    shapes = shapes,
    color = color,
    elevation = elevation,
    verticalAlignment = verticalAlignment,
    lead = lead ?: icon?.let { { AppIcon(it, tint = color.takeOrElse { LocalContentColor.current }) } },
    below = summary?.let { { Text(it, if (buttons == null) Modifier else Modifier.padding(bottom = ButtonsContentSpace)) } },
    end = end,
    buttons = buttons,
) {
    val padding = PaddingValues(top = ButtonsContentSpace, bottom = if (summary == null) ButtonsContentSpace else 0.dp)
    Text(title, if (buttons == null) Modifier else Modifier.padding(padding))
}

/**
 * Any other row: [content] with something before, [below] and after it. It's marked if it [takesEnter] from the field above or
 * below, or as the chosen one of several ([isMarked]).
 */
@Composable
fun GroupRow(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    hold: Hold? = null,
    onLongClick: (() -> Unit)? = hold?.onHold,
    onLongClickLabel: String? = hold?.label,
    isEnabled: Boolean = true,
    shapes: ListItemShapes = groupShapes(),
    container: Color = groupContainer(),
    color: Color = Color.Unspecified,
    elevation: Dp = 0.dp,
    contentPadding: PaddingValues? = null,
    takesEnter: Boolean = false,
    isMarked: Boolean = false,
    verticalAlignment: Alignment.Vertical = RowAlignment,
    lead: (@Composable () -> Unit)? = null,
    below: (@Composable () -> Unit)? = null,
    end: (@Composable () -> Unit)? = null,
    buttons: (@Composable RowScope.() -> Unit)? = null,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable () -> Unit,
) {
    val colors = when {
        // The usual gray is hard to read on it.
        takesEnter || isMarked -> with(MaterialTheme.colorScheme) {
            groupColors(primaryContainer, onPrimaryContainer, onPrimaryContainer, onPrimaryContainer)
        }

        else -> groupColors(container, color.takeOrElse { rowNameColor })
    }
    val title = @Composable { CompositionLocalProvider(LocalIsInMarkedRow provides (takesEnter || isMarked), content) }
    val padding = contentPadding ?: if (buttons == null) ListItemDefaults.ContentPadding else ButtonsPadding
    val leading = if (buttons == null || lead == null) lead else ({ Box(Modifier.padding(ButtonsContentPadding)) { lead() } })
    val trailing: (@Composable () -> Unit)? = when {
        buttons != null -> (
            {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (takesEnter) Box(Modifier.padding(end = 8.dp)) { EnterIcon() }
                    buttons()
                }
            }
            )

        takesEnter -> endWithEnter(end)

        else -> end
    }
    val place = modifier.toldToSheet()
    if (onClick == null) {
        SegmentedListItem(
            shapes,
            place,
            isEnabled,
            leadingContent = leading,
            trailingContent = trailing,
            supportingContent = below,
            verticalAlignment = verticalAlignment,
            colors = colors,
            elevation = ListItemDefaults.elevation(elevation),
            contentPadding = padding,
            content = title,
        )
    } else {
        SegmentedListItem(
            onClick,
            shapes,
            // Material's row has no parameter for it.
            if (onClickLabel == null) place else place.semantics { onClick(onClickLabel, null) },
            isEnabled,
            leadingContent = leading,
            trailingContent = trailing,
            supportingContent = below,
            verticalAlignment = verticalAlignment,
            onLongClick = onLongClick,
            onLongClickLabel = onLongClickLabel,
            colors = colors,
            elevation = ListItemDefaults.elevation(elevation),
            contentPadding = padding,
            interactionSource = interactionSource,
            content = title,
        )
    }
}

/** The color of a [GroupRow] with the same [takesEnter] and [container], for what's drawn on its picture. It fades with the row's. */
@Composable
fun groupRowColor(takesEnter: Boolean, container: Color = groupContainer()): Color {
    val color = if (takesEnter) MaterialTheme.colorScheme.primaryContainer else container
    // The motion that Material's row has for its color.
    return animateColorAsState(color, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "row").value
}

/** Turns something on and off, with a line on what it does if the name doesn't say. */
@Composable
fun GroupSwitch(
    title: String,
    isOn: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    below: (@Composable () -> Unit)? = summary?.let { { Text(it) } },
    isEnabled: Boolean = true,
    @DrawableRes icon: Int? = null,
) = SegmentedListItem(
    isOn,
    onChange,
    groupShapes(),
    modifier.toldToSheet().semantics { role = Role.Switch }, // Material's row says it's a checkbox
    isEnabled,
    leadingContent = icon?.let { { AppIcon(it) } },
    trailingContent = { Switch(isOn, onCheckedChange = null, enabled = isEnabled) },
    supportingContent = below,
    verticalAlignment = RowAlignment,
    colors = groupColors(),
) { Text(title) }

/** One of several to choose from, with an [icon] in front of its name. Its group needs [androidx.compose.foundation.selection.selectableGroup]. */
@Composable
fun GroupChoice(
    title: String,
    isSelected: Boolean,
    onSelect: () -> Unit,
    summary: String? = null,
    below: (@Composable () -> Unit)? = summary?.let { { Text(it) } },
    end: (@Composable () -> Unit)? = null,
    isEnabled: Boolean = true,
    @DrawableRes icon: Int? = null,
) = SegmentedListItem(
    isSelected,
    onSelect,
    groupShapes(),
    Modifier.toldToSheet(),
    isEnabled,
    leadingContent = { RadioButton(isSelected, onClick = null, enabled = isEnabled) },
    trailingContent = end,
    supportingContent = below,
    verticalAlignment = RowAlignment,
    colors = groupColors(),
) {
    if (icon == null) return@SegmentedListItem Text(title)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        AppIcon(icon, size = with(LocalDensity.current) { 18.sp.toDp() }, tint = rowIconColor)
        Text(title)
    }
}

/**
 * One of a filtered list that's [isChosen] or not, with a radio button, or with a checkbox if [isOneOfMany] can be. It's marked if it
 * [takesEnter] from the field above.
 */
@Composable
fun GroupPick(
    title: String,
    isChosen: Boolean,
    onClick: () -> Unit,
    isOneOfMany: Boolean,
    shapes: ListItemShapes = groupShapes(),
    takesEnter: Boolean = false,
    summary: String? = null,
    hold: Hold? = null,
    picture: (@Composable () -> Unit)? = null,
    /** Instead of the text of the [title], such as a [PersonName]. */
    content: @Composable () -> Unit = { Text(title) },
) = GroupRow(
    Modifier.semantics {
        role = if (isOneOfMany) Role.Checkbox else Role.RadioButton
        if (isOneOfMany) toggleableState = ToggleableState(isChosen) else selected = isChosen
    },
    onClick,
    hold = hold,
    shapes = shapes,
    takesEnter = takesEnter,
    lead = {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (isOneOfMany) Checkbox(isChosen, onCheckedChange = null) else RadioButton(isChosen, onClick = null)
            picture?.invoke()
        }
    },
    below = summary?.let { { Text(it) } },
    content = content,
)
