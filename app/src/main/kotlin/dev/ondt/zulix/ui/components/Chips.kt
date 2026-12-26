package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R

/**
 * Material's filter chip. While it's on, a check takes the place of [icon]. [opensMore]: a tap asks what to filter by, and
 * the [label] says what was chosen, so the icon stays.
 * A row of chips starts where what's right above it does: with the title below a title, with the field below a field.
 */
@Composable
fun AppFilterChip(
    label: String,
    isOn: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Int? = null,
    opensMore: Boolean = false,
) {
    // Not Material's onSurfaceVariant, which here is the grey of secondary text: the label would look disabled.
    val color = MaterialTheme.colorScheme.onSurface
    val leading = if (isOn && !opensMore) R.drawable.ic_symbol_check else icon
    FilterChip(
        isOn,
        onClick,
        label = { ChipText(AnnotatedString(label)) },
        shapes = FilterChipDefaults.shapes(),
        modifier = modifier,
        leadingIcon = leading?.let { { AppIcon(it, size = chipIconSize) } },
        trailingIcon = if (opensMore) {
            { AppIcon(R.drawable.ic_symbol_arrow_drop_down, size = chipIconSize) }
        } else {
            null
        },
        colors = FilterChipDefaults.filterChipColors(labelColor = color, iconColor = color),
    )
}

/** Material's size for the icons in a chip, which grow with the label. */
internal val chipIconSize
    @Composable get() = with(LocalDensity.current) { FilterChipDefaults.IconSize * fontScale.coerceAtLeast(1f) }

/** A chip's label. It has room above and below for when large text makes the chip taller than Material's 32 dp. */
@Composable
fun ChipText(text: AnnotatedString, modifier: Modifier = Modifier, inlineContent: Map<String, InlineTextContent> = emptyMap()) =
    Text(text, modifier.padding(vertical = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, inlineContent = inlineContent)
