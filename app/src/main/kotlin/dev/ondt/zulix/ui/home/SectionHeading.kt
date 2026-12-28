package dev.ondt.zulix.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.MentionAndCount
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.foldLabel
import dev.ondt.zulix.ui.components.foldState
import dev.ondt.zulix.ui.components.holdable
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.rememberHold

/**
 * A section's name in the Inbox or the list of channels, and a chevron right after it: the whole line folds the section. As in
 * the web app, what's unread in it shows only while it's folded. Held, it opens the sheet of what it [held] names, if that has one.
 */
@Composable
internal fun SectionHeading(
    name: String,
    isFolded: Boolean,
    canFold: Boolean,
    unread: Int,
    hasMention: Boolean,
    mentionsOnlyMuted: Boolean,
    /** Counted quietly if a mention is all there is to show, so that its @ isn't alone. */
    mutedUnread: Int,
    modifier: Modifier,
    /** Whether its count is only a dot. */
    hidesCount: Boolean = false,
    held: HasSheet? = null,
    onFold: () -> Unit,
) {
    val hold = rememberHold(held)
    val touch = when {
        canFold -> Modifier.foldState(isFolded)
            .holdable(hold?.label, hold?.onHold, onClickLabel = foldLabel(isFolded), role = Role.Button, onClick = onFold)

        // Where a tap has nothing to fold, it does the same, as in other rows.
        hold != null -> Modifier.holdable(hold.label, hold.onHold, onClickLabel = hold.label, role = Role.Button, onClick = hold.onHold)

        else -> Modifier
    }
    Row(
        modifier.fillMaxWidth().then(touch).heightIn(min = 48.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                name,
                Modifier.weight(1f, fill = false).padding(vertical = 8.dp).semantics { heading() },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.titleSmall,
            )
            if (canFold) {
                val turn by animateFloatAsState(if (isFolded) 0f else 180f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "fold")
                AppIcon(
                    R.drawable.ic_symbol_keyboard_arrow_down,
                    Modifier.padding(start = 6.dp).graphicsLayer { rotationZ = turn },
                    18.dp,
                    MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (isFolded) {
            val isQuiet = unread == 0 && hasMention
            MentionAndCount(hasMention, isMuted = isQuiet, onlyMuted = mentionsOnlyMuted) {
                UnreadCount(
                    if (isQuiet) mutedUnread else unread,
                    isDot = hidesCount,
                    background = MaterialTheme.colorScheme.surface,
                    isMuted = it,
                )
            }
        }
    }
}
