package dev.ondt.zulix.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.ondt.zulix.R

/** A row of a group that opens a menu to choose one of [options]. */
@Composable
fun <T> GroupMenu(
    title: String,
    options: List<Pair<T, String>>,
    chosen: T,
    onChoose: (T) -> Unit,
    summary: String? = options.find { it.first == chosen }?.second,
    isEnabled: Boolean = true,
    @DrawableRes icon: Int? = null,
) {
    var isOpen by remember { mutableStateOf(false) }
    GroupRow(
        title,
        icon = icon,
        summary = summary,
        onClick = { isOpen = true },
        isEnabled = isEnabled,
        end = {
            Box {
                AppIcon(R.drawable.ic_symbol_arrow_drop_down)
                ChoiceMenu(isOpen, { isOpen = false }, options, chosen, onChoose)
            }
        },
    )
}
