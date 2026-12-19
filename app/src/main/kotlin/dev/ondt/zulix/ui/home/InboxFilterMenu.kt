package dev.ondt.zulix.ui.home

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.InboxFilter
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.theme.ZulixTheme

/**
 * The web app's Inbox filter menu (the dropdown left of its filter field, inbox_view.hbs), as a
 * button in the top bar. Its icon is the current choice's; away from the default it sits on the
 * selected tab's pill, so you can tell the Inbox is leaving something out.
 */
@Composable
internal fun InboxFilterMenu(current: InboxFilter, onChoose: (InboxFilter) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    val description = stringResource(R.string.inbox_filter, stringResource(current.label))
    Box {
        val icon = @Composable { AppIcon(current.icon, contentDescription = description) }
        if (current == InboxFilter.DEFAULT) {
            IconButton({ isOpen = true }) { icon() }
        } // Material's secondaryContainer, ZulixColors.inputPill.
        else {
            FilledTonalIconButton({ isOpen = true }) { icon() }
        }
        DropdownMenu(isOpen, { isOpen = false }) {
            // In the web app's order, the current one in bold, with a check as in Recent's sort menu.
            for (option in InboxFilter.entries) {
                val isCurrent = option == current
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(stringResource(option.label), fontWeight = if (isCurrent) FontWeight.SemiBold else null)
                            Text(
                                stringResource(option.description),
                                style = MaterialTheme.typography.bodySmall,
                                color = ZulixTheme.colors.textMuted,
                            )
                        }
                    },
                    leadingIcon = { Box(Modifier.size(20.dp)) { if (isCurrent) AppIcon(R.drawable.ic_check, size = 20.dp) } },
                    // The icon the button shows for it, so the button can be read at a glance.
                    trailingIcon = { AppIcon(option.icon, size = 20.dp, tint = ZulixTheme.colors.menuIcon) },
                    onClick = {
                        isOpen = false
                        if (!isCurrent) onChoose(option)
                    },
                )
            }
        }
    }
}

@get:StringRes
internal val InboxFilter.label get() = when (this) {
    InboxFilter.FOLLOWED -> R.string.recent_view_followed
    InboxFilter.STANDARD -> R.string.recent_view_standard
    InboxFilter.ALL -> R.string.recent_view_all
}

@get:StringRes
private val InboxFilter.description get() = when (this) {
    InboxFilter.FOLLOWED -> R.string.recent_view_followed_text
    InboxFilter.STANDARD -> R.string.recent_view_standard_text
    InboxFilter.ALL -> R.string.recent_view_all_text
}

/**
 * The web app's menu has no icons. Followed topics gets its follow mark; the others Material's
 * funnel, struck through for all topics, which filters nothing out.
 */
@get:DrawableRes
private val InboxFilter.icon get() = when (this) {
    InboxFilter.FOLLOWED -> R.drawable.ic_follow
    InboxFilter.STANDARD -> R.drawable.ic_filter_alt
    InboxFilter.ALL -> R.drawable.ic_filter_alt_off
}
