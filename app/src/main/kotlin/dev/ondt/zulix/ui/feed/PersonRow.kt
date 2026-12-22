package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.Reactor
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.theme.ZulixTheme

internal object PersonRowSizes {
    val SidePadding = 20.dp
    val VerticalPadding = 8.dp
    val Avatar = 40.dp

    /** With more below the name, so that it's clear whose it is. */
    val TallVerticalPadding = 12.dp

    /** The gap between the picture and the name. */
    val TextGap = 16.dp
}

/**
 * Someone in a sheet that lists people: their picture and name, with more [beside] or [below] the
 * name. With something below it, the picture is by the name's line, as in a message, not in the
 * middle of the row.
 */
@Composable
internal fun PersonRow(
    person: Reactor,
    realm: RealmState,
    beside: @Composable RowScope.() -> Unit = {},
    below: (@Composable ColumnScope.() -> Unit)? = null,
) = Row(
    Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}
        .padding(
            horizontal = PersonRowSizes.SidePadding,
            vertical = if (below == null) PersonRowSizes.VerticalPadding else PersonRowSizes.TallVerticalPadding,
        ),
    horizontalArrangement = Arrangement.spacedBy(PersonRowSizes.TextGap),
    verticalAlignment = if (below == null) Alignment.CenterVertically else Alignment.Top,
) {
    val picture = if (below == null) Modifier else Modifier.padding(top = 2.dp)
    // Someone you muted has no picture, as in the recent conversations.
    if (person.isMuted) {
        Box(picture.size(PersonRowSizes.Avatar), contentAlignment = Alignment.Center) {
            AppIcon(R.drawable.ic_user, size = 24.dp, tint = ZulixTheme.colors.text.copy(alpha = 0.7f))
        }
    } else {
        Avatar(realm.users[person.userId]?.avatarUrl?.let { absoluteUrl(it) }, PersonRowSizes.Avatar, picture)
    }
    Column(Modifier.weight(1f)) {
        Text(
            reactorNamer()(person),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyLarge,
        )
        below?.invoke(this)
    }
    beside()
}
