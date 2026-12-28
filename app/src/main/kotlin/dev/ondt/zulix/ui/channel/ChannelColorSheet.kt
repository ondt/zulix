package dev.ondt.zulix.ui.channel

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.core.graphics.toColorInt
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.theme.SrgbLimits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** The web app's colors for channels, in its rows (stream_color.ts stream_color_palette). Their names are in channel_color_names. */
internal val ChannelPalette = listOf(
    listOf("#a47462", "#c2726a", "#e4523d", "#e7664d", "#ee7e4a", "#f4ae55"),
    listOf("#76ce90", "#53a063", "#94c849", "#bfd56f", "#fae589", "#f5ce6e"),
    listOf("#a6dcbf", "#addfe5", "#a6c7e5", "#4f8de4", "#95a5fd", "#b0a5fd"),
    listOf("#c2c2c2", "#c8bebf", "#c6a8ad", "#e79ab5", "#bd86e5", "#9987e1"),
)

/**
 * Which color a channel has for you. One counts as you tap it, and the sheet stays, so that you can try others: the icon in
 * its title has it too.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChannelColorSheet(channel: Channel, subscribed: Collection<Channel>, onChoose: (String) -> Unit, onDismiss: () -> Unit) {
    val title = stringResource(R.string.channel_change_color)
    LaunchedEffect(Unit) {
        withContext(Dispatchers.Default) {
            prepareMorphs()
            SrgbLimits.chromas
        }
    }
    var chosen by remember { mutableStateOf(channel.color) }
    // Also back to the old one if the server refuses it.
    LaunchedEffect(channel.color) { chosen = channel.color }
    val scope = rememberCoroutineScope()

    /** The swatches change first, and everything else with the channel's color a frame later: together they'd take longer than one has. */
    fun choose(color: String) {
        chosen = color
        scope.launch {
            try {
                withFrameNanos {}
            } finally {
                // Also if the sheet has just closed.
                onChoose(color)
            }
        }
    }

    // Kept here, so that a color that isn't saved yet is still there after a look at the swatches.
    val custom = rememberSaveable(saver = PickedColor.Saver) { PickedColor(hexColor(channel.color) ?: Color.Gray) }
    var customStart by rememberSaveable { mutableStateOf(channel.color) }
    var showsCustom by rememberSaveable { mutableStateOf(false) }

    /** Begins with the channel's color again if that has changed since. */
    fun openCustom() {
        if (!chosen.equals(customStart, ignoreCase = true)) {
            hexColor(chosen)?.let(custom::set)
            customStart = chosen
        }
        showsCustom = true
    }
    AppBottomSheet(onDismiss, rememberFullSheetState(), title) {
        SheetTitle(AnnotatedString(title), start = { ChannelIcon(channel, size = 24.dp) })
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Swatches(chosen, ::choose)
            Group { CustomColorRow(chosen, ::openCustom) }
        }
        if (showsCustom) {
            val save = { color: String ->
                customStart = color
                choose(color)
            }
            CustomColorSheet(channel, subscribed, custom, save) { showsCustom = false }
        }
    }
}

/** By itself, so that it isn't composed again when the channel has the color that's [chosen] here already. */
@Composable
private fun Swatches(chosen: String, onChoose: (String) -> Unit) {
    val names = stringArrayResource(R.array.channel_color_names)
    Column(
        Modifier.selectableGroup().padding(start = SheetMargin, end = SheetMargin, bottom = 12.dp),
    ) {
        ChannelPalette.forEachIndexed { row, colors ->
            Row(Modifier.fillMaxWidth()) {
                colors.forEachIndexed { column, color ->
                    Box(Modifier.weight(1f).padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                        Swatch(color, names[row * colors.size + column], color.equals(chosen, ignoreCase = true)) { onChoose(color) }
                    }
                }
            }
        }
    }
}

/** Leads to any other color, and shows the one that's [chosen] if it isn't among the swatches. */
@Composable
private fun CustomColorRow(chosen: String, onOpen: () -> Unit) {
    val isCustom = remember(chosen) { ChannelPalette.none { row -> row.any { it.equals(chosen, ignoreCase = true) } } }
    GroupRow(
        stringResource(R.string.channel_custom_color),
        onClick = onOpen,
        icon = R.drawable.ic_symbol_colorize,
        summary = if (isCustom) chosen.uppercase() else null,
        end = if (isCustom) {
            {
                val fill = remember(chosen) { hexColor(chosen) ?: Color.Gray }
                Box(Modifier.size(32.dp).background(fill, CircleShape), contentAlignment = Alignment.Center) {
                    val check = if (fill.luminance() > MID_LUMINANCE) Color.Black else Color.White
                    AppIcon(
                        R.drawable.ic_symbol_check,
                        size = 20.dp,
                        tint = check,
                        contentDescription = stringResource(R.string.color_chosen),
                    )
                }
            }
        } else {
            null
        },
    )
}

/** A circle, or a cookie if it's chosen. Its place is as large either way. */
@Composable
private fun Swatch(color: String, name: String, isSelected: Boolean, onSelect: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    val isPressed by interactions.collectIsPressedAsState()
    val shape = when {
        isPressed -> SwatchShape.PRESSED
        isSelected -> SwatchShape.CHOSEN
        else -> SwatchShape.REST
    }
    val drawn = remember { ChangingSwatch(shape) }
    val motion = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    LaunchedEffect(shape) { drawn.changeTo(shape, motion) }
    val fill = remember(color) { Color(color.toColorInt()) }
    Box(
        Modifier.size(48.dp).drawBehind { with(drawn) { draw(fill) } }.clip(CircleShape)
            .selectable(isSelected, interactions, ripple(), role = Role.RadioButton, onClick = onSelect)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        // Black can be read on all of them, in light and dark.
        if (isSelected) AppIcon(R.drawable.ic_symbol_check, tint = Color.Black)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private enum class SwatchShape(val size: Dp, polygon: () -> RoundedPolygon) {
    REST(40.dp, { MaterialShapes.Circle }),
    PRESSED(38.dp, { MaterialShapes.Square }),
    CHOSEN(46.dp, { MaterialShapes.Cookie9Sided }),
    ;

    val polygon by lazy(polygon)
}

/** The way from one shape to another, worked out once for all swatches. */
private val morphs = ConcurrentHashMap<Pair<SwatchShape, SwatchShape>, Morph>()

private fun morph(from: SwatchShape, to: SwatchShape) = morphs.getOrPut(from to to) { Morph(from.polygon, to.polygon) }

/** Working one out takes longer than a frame has, so it's done before the first tap. */
private fun prepareMorphs() {
    for (from in SwatchShape.entries) for (to in SwatchShape.entries) if (from != to) morph(from, to)
}

/** What a swatch looks like while it changes. It's only read while drawing. */
private class ChangingSwatch(shape: SwatchShape) {
    private var from by mutableStateOf(if (shape == SwatchShape.REST) SwatchShape.CHOSEN else SwatchShape.REST)
    private var to by mutableStateOf(shape)
    private val progress = Animatable(1f)
    private val path = Path()

    /** A quick tap asks for the next shape before the last one is there. That one is still finished first, or it would jump. */
    suspend fun changeTo(shape: SwatchShape, motion: FiniteAnimationSpec<Float>) {
        if (shape == to) {
            progress.animateTo(1f, motion)
            return
        }
        if (progress.value < 1f) {
            progress.updateBounds(upperBound = 1f)
            try {
                progress.animateTo(1f, motion)
            } finally {
                progress.updateBounds(upperBound = null)
            }
        }
        progress.snapTo(0f)
        from = to
        to = shape
        progress.animateTo(1f, motion)
    }

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    fun DrawScope.draw(color: Color) {
        val now = progress.value
        morph(from, to).toPath(now, path)
        val size = lerp(from.size, to.size, now).toPx()
        // The path is one pixel large.
        withTransform({
            translate(center.x - size / 2, center.y - size / 2)
            scale(size, size, Offset.Zero)
        }) { drawPath(path, color) }
    }
}
