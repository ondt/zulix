package dev.ondt.zulix.ui.channel

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.core.graphics.toColorInt
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.rememberFullSheetState

/** The web app's colors for channels, in its rows (stream_color.ts stream_color_palette). Their names are in channel_color_names. */
private val Palette = listOf(
    listOf("#a47462", "#c2726a", "#e4523d", "#e7664d", "#ee7e4a", "#f4ae55"),
    listOf("#76ce90", "#53a063", "#94c849", "#bfd56f", "#fae589", "#f5ce6e"),
    listOf("#a6dcbf", "#addfe5", "#a6c7e5", "#4f8de4", "#95a5fd", "#b0a5fd"),
    listOf("#c2c2c2", "#c8bebf", "#c6a8ad", "#e79ab5", "#bd86e5", "#9987e1"),
)

/**
 * Which color a channel has for you. One counts as you tap it, and the sheet stays, so that you can try others: the icon in
 * its title has it too.
 */
// TODO: a color of your own, as the web app's "Custom color" lets you pick any.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChannelColorSheet(channel: Channel, onChoose: (String) -> Unit, onDismiss: () -> Unit) {
    val title = stringResource(R.string.channel_change_color)
    AppBottomSheet(onDismiss, rememberFullSheetState(), title) {
        SheetTitle(AnnotatedString(title), start = { ChannelIcon(channel, size = 24.dp) })
        val names = stringArrayResource(R.array.channel_color_names)
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).selectableGroup()
                .padding(start = SheetMargin, end = SheetMargin, bottom = 12.dp),
        ) {
            Palette.forEachIndexed { row, colors ->
                Row(Modifier.fillMaxWidth()) {
                    colors.forEachIndexed { column, color ->
                        Box(Modifier.weight(1f).padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                            Swatch(color, names[row * colors.size + column], color.equals(channel.color, ignoreCase = true)) {
                                onChoose(color)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Swatch(color: String, name: String, isSelected: Boolean, onSelect: () -> Unit) = Box(
    Modifier.size(48.dp).clip(CircleShape).selectable(isSelected, role = Role.RadioButton, onClick = onSelect)
        .semantics { contentDescription = name },
    contentAlignment = Alignment.Center,
) {
    Box(Modifier.size(40.dp).background(Color(color.toColorInt()), CircleShape), contentAlignment = Alignment.Center) {
        // Black can be read on all of them, in light and dark.
        if (isSelected) AppIcon(R.drawable.ic_symbol_check, tint = Color.Black)
    }
}
