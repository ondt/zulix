package dev.ondt.zulix.ui.settings

import android.graphics.drawable.AdaptiveIconDrawable
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.data.LauncherIcon
import dev.ondt.zulix.data.LauncherIcons
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.TextAction
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@HiltViewModel
class LauncherIconViewModel @Inject constructor(private val icons: LauncherIcons) : ViewModel() {
    val chosen: StateFlow<LauncherIcon?> = icons.chosen

    fun choose(icon: LauncherIcon) = icons.choose(icon)
}

/** Shows the app icon, and opens the choice of another. [chosen] is null for the moment before it has been read. */
@Composable
internal fun LauncherIconRow(chosen: LauncherIcon?, onChoose: (LauncherIcon) -> Unit) {
    var isChoosing by rememberSaveable { mutableStateOf(false) }
    GroupRow(
        stringResource(R.string.settings_app_icon),
        summary = chosen?.let { stringResource(it.title) }.orEmpty(),
        onClick = { isChoosing = true },
        end = chosen?.let { { LauncherPicture(it.picture, 44.dp) } },
    )
    if (isChoosing && chosen != null) LauncherIconDialog(chosen, onChoose, onDismiss = { isChoosing = false })
}

/** A choice counts only once it's saved, as the icon may leave the home screen. */
@Composable
private fun LauncherIconDialog(chosen: LauncherIcon, onChoose: (LauncherIcon) -> Unit, onDismiss: () -> Unit) {
    var selected by rememberSaveable { mutableStateOf(chosen) }
    ChoiceDialog(stringResource(R.string.settings_app_icon), isChanged = selected != chosen, { onChoose(selected) }, onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            IconCards(selected) { selected = it }
            Text(stringResource(R.string.settings_app_icon_note), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Something to choose in a dialog, which counts only once it's saved. There's nothing to save until it's changed. */
@Composable
internal fun ChoiceDialog(title: String, isChanged: Boolean, onSave: () -> Unit, onDismiss: () -> Unit, choices: @Composable () -> Unit) =
    AlertDialog(
        onDismiss,
        title = { Text(title) },
        text = choices,
        dismissButton = { TextAction(stringResource(R.string.cancel), onDismiss) },
        confirmButton = {
            TextAction(
                stringResource(R.string.save),
                {
                    onSave()
                    onDismiss()
                },
                enabled = isChanged,
            )
        },
    )

/** Two cards in a row, or with a large font one below another, where the names have room. */
@Composable
private fun IconCards(selected: LauncherIcon, onSelect: (LauncherIcon) -> Unit) {
    val isLarge = LocalDensity.current.fontScale > LARGE_FONT
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (isLarge) {
            for (icon in LauncherIcon.entries) {
                IconCard(icon == selected, Modifier.fillMaxWidth(), { onSelect(icon) }) {
                    Row(
                        Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LauncherPicture(icon.picture, 56.dp)
                        Text(stringResource(icon.title), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        RadioButton(icon == selected, onClick = null)
                    }
                }
            }
        } else {
            for (icons in LauncherIcon.entries.chunked(IN_ROW)) {
                Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (icon in icons) {
                        IconCard(icon == selected, Modifier.weight(1f).fillMaxHeight(), { onSelect(icon) }) {
                            Column(
                                Modifier.padding(horizontal = 4.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                LauncherPicture(icon.picture, 80.dp)
                                RadioButton(icon == selected, onClick = null)
                                Text(stringResource(icon.title), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                    repeat(IN_ROW - icons.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun IconCard(isSelected: Boolean, modifier: Modifier, onSelect: () -> Unit, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val scheme = MaterialTheme.colorScheme
    Surface(
        isSelected,
        onSelect,
        modifier.semantics { role = Role.RadioButton },
        shape = MaterialTheme.shapes.large,
        color = if (isSelected) colors.secondaryContainer else Color.Transparent,
        contentColor = if (isSelected) colors.onSecondaryContainer else colors.onSurface,
        border = BorderStroke(if (isSelected) 2.dp else 1.dp, if (isSelected) scheme.primary else scheme.outline),
        content = content,
    )
}

private const val IN_ROW = 2

/** The font scale above which two names no longer fit beside each other. */
private const val LARGE_FONT = 1.3f

/**
 * An app icon in the shape the system gives to icons, with a thin line around it here, as the dark one has the
 * color of the dark theme's background.
 */
@Composable
private fun LauncherPicture(@DrawableRes id: Int, size: Dp) {
    val resources = LocalResources.current
    val drawable = remember(id, resources) { resources.getDrawable(id, null) as AdaptiveIconDrawable }
    val line = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.size(size)) {
        drawable.setBounds(0, 0, this.size.width.toInt(), this.size.height.toInt())
        drawIntoCanvas { drawable.draw(it.nativeCanvas) }
        drawPath(drawable.iconMask.asComposePath(), line, style = Stroke(1.dp.toPx()))
    }
}
