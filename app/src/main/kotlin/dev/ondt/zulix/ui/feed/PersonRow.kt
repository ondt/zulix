package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.PresenceStatus
import dev.ondt.zulix.core.session.Reactor
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.reactor
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.WithDeactivation
import dev.ondt.zulix.ui.components.WithPresence
import dev.ondt.zulix.ui.components.holdable
import dev.ondt.zulix.ui.components.markSize
import dev.ondt.zulix.ui.person.rememberHold
import dev.ondt.zulix.ui.theme.ZulixTheme
import java.text.Collator

internal object PersonRowSizes {
    val SidePadding = SheetMargin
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
 * middle of the row. A tap opens their card with [onOpen], and so does holding it. With [presenceOf], it also shows whether they're around, their
 * status emoji, and which one is you or a bot.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PersonRow(
    person: Reactor,
    realm: RealmState,
    onOpen: () -> Unit,
    presenceOf: ((User) -> PresenceStatus?)? = null,
    beside: @Composable RowScope.() -> Unit = {},
    below: (@Composable ColumnScope.() -> Unit)? = null,
) = Row(
    rememberHold(R.string.person_open_short, onOpen).let {
        Modifier.fillMaxWidth().holdable(it.label, it.onHold, onClickLabel = it.label, onClick = onOpen)
    }
        .padding(
            horizontal = PersonRowSizes.SidePadding,
            vertical = if (below == null) PersonRowSizes.VerticalPadding else PersonRowSizes.TallVerticalPadding,
        ),
    horizontalArrangement = Arrangement.spacedBy(PersonRowSizes.TextGap),
    verticalAlignment = if (below == null) Alignment.CenterVertically else Alignment.Top,
) {
    val user = realm.users[person.userId]
    val picture = if (below == null) Modifier else Modifier.padding(top = 2.dp)
    // Someone you muted has no picture, as in the recent conversations.
    if (person.isMuted) {
        MutedAvatar(PersonRowSizes.Avatar, picture)
    } else {
        val avatar = @Composable { Avatar(user?.avatarUrl?.let { absoluteUrl(it) }, PersonRowSizes.Avatar, picture) }
        if (user == null || presenceOf == null) {
            WithDeactivation(user, BottomSheetDefaults.ContainerColor, avatar)
        } else {
            WithPresence(remember(presenceOf, user) { { presenceOf(user) } }, BottomSheetDefaults.ContainerColor, avatar)
        }
    }
    Column(Modifier.weight(1f)) {
        val name = reactorNamer()(person)
        if (presenceOf == null) Name(AnnotatedString(name)) else NameWithDetails(name, person, user, realm)
        below?.invoke(this)
    }
    beside()
}

@Composable
private fun Name(name: AnnotatedString, modifier: Modifier = Modifier, icons: Map<String, InlineTextContent> = emptyMap()) = Text(
    name,
    modifier,
    inlineContent = icons,
    maxLines = 2,
    overflow = TextOverflow.Ellipsis,
    style = MaterialTheme.typography.bodyLarge,
)

@Composable
private fun NameWithDetails(name: String, person: Reactor, user: User?, realm: RealmState) =
    Row(verticalAlignment = Alignment.CenterVertically) {
        val (text, icons) = namesWithStatus(
            listOf(
                NameWithStatus(
                    name,
                    if (person.isMuted) null else realm.statusEmojiOf(person.userId),
                    if (person.userId == realm.selfUserId) stringResource(R.string.you_marker) else null,
                ),
            ),
            SpanStyle(MaterialTheme.colorScheme.onSurfaceVariant),
        )
        Name(text, Modifier.weight(1f, fill = false), icons)
        if (user?.isBot == true) {
            AppIcon(R.drawable.ic_bot, Modifier.padding(start = 6.dp), markSize, ZulixTheme.colors.botIcon, stringResource(R.string.bot))
        }
    }

/** The people with these [ids] by name, you too, below what's [above], in the part of a sheet that scrolls. [presenceOf] as in [PersonRow]. */
@Composable
internal fun PeopleList(
    ids: List<Int>,
    realm: RealmState,
    minHeight: Dp = Dp.Unspecified,
    presenceOf: ((User) -> PresenceStatus?)? = null,
    above: LazyListScope.() -> Unit = {},
    onOpen: (Int) -> Unit,
) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val people = remember(ids, realm.users, realm.mutedUserIds) {
        ids.map { realm.reactor(it).copy(isYou = false) }.sortedWith(
            compareBy<Reactor, String>(Collator.getInstance()) { it.name.orEmpty() },
        )
    }
    LazyColumn(
        Modifier.fillMaxWidth().heightIn(min = minHeight, max = if (maxHeight < 480.dp) maxHeight else maxHeight * 0.7f),
        contentPadding = PaddingValues(vertical = PersonRowSizes.VerticalPadding),
    ) {
        above()
        items(people, key = { it.userId }) { PersonRow(it, realm, { onOpen(it.userId) }, presenceOf) }
    }
}
