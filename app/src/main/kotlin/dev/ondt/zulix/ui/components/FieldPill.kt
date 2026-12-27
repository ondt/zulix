package dev.ondt.zulix.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.feed.StatusEmojiView
import dev.ondt.zulix.ui.feed.statusEmojiOf
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.rememberHold

// The pills in text fields, for what's finished among what's still typed: operators of a search, addresses to invite, people
// to write to.
// They're filled with primaryContainer, as secondaryContainer hardly stands out from a field.

/** After each pill. It belongs to the pill's touch area. */
internal val FieldPillGap = 8.dp

/** So much of it beside the gap that half the gap belongs to it, for a finger. */
private val CrossWidth = 36.dp

internal val fieldPillHeight: Dp
    @Composable get() = with(LocalDensity.current) { MaterialTheme.typography.bodyLarge.lineHeight.toDp() } + 6.dp

/** What's behind a pill in a box that's larger than it, by the gap at its end and above and below. */
@Composable
internal fun BoxScope.FieldPillFill(isSelected: Boolean) {
    val edge = MaterialTheme.colorScheme.onPrimaryContainer
    Box(
        Modifier.matchParentSize().padding(end = FieldPillGap).wrapContentHeight().height(fieldPillHeight).fillMaxWidth()
            .background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.small)
            .then(if (isSelected) Modifier.border(1.5.dp, edge, MaterialTheme.shapes.small) else Modifier),
    )
}

/** Takes the pill out of the field. [what] it is, is read out. */
@Composable
internal fun FieldPillCross(what: String, isEnabled: Boolean = true, onClick: () -> Unit) {
    val label = stringResource(R.string.search_pill_remove, what)
    val name = rememberHeldName()
    Box(
        Modifier.width(CrossWidth).fillMaxHeight().then(name.hold())
            .clickable(null, ripple(bounded = false, radius = CrossWidth / 2), isEnabled, role = Role.Button, onClick = onClick)
            .padding(end = FieldPillGap),
        Alignment.Center,
    ) {
        AppIcon(
            R.drawable.ic_symbol_close,
            size = 16.dp,
            contentDescription = label,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        name.Tooltip(label, 32.dp)
    }
}

/** Someone chosen, with the status emoji after the name as in the web app's input_pill.hbs. Holding it opens their sheet. */
@Composable
internal fun PersonPill(userId: Int, realm: RealmState, isSelected: Boolean, onSelect: () -> Unit, onRemove: () -> Unit) {
    val name = realm.userName(userId)
    val hold = rememberHold(HasSheet.Person(userId))
    Box(Modifier.height(fieldPillHeight + FieldPillGap)) {
        FieldPillFill(isSelected)
        Row(
            Modifier.fillMaxHeight().combinedClickable(
                remember { MutableInteractionSource() },
                indication = null,
                onLongClickLabel = hold?.label,
                onLongClick = hold?.onHold,
                onClick = onSelect,
            ).semantics {
                contentDescription = name
                selected = isSelected
                // Backspace selects it while the focus stays in the text.
                if (isSelected) liveRegion = LiveRegionMode.Polite
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(realm.users[userId]?.avatarUrl?.let { absoluteUrl(it) }, fieldPillHeight - 6.dp, Modifier.padding(start = 3.dp))
            Text(
                name,
                Modifier.weight(1f, fill = false).padding(start = 6.dp).clearAndSetSemantics {},
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
            )
            realm.statusEmojiOf(userId)?.let { StatusEmojiView(it) }
            FieldPillCross(name, onClick = onRemove)
        }
    }
}
