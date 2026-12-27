package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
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
import dev.ondt.zulix.ui.components.BotMark
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.UserPicture
import dev.ondt.zulix.ui.components.WithDeactivation
import dev.ondt.zulix.ui.components.WithPresence
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.groupRowColor
import dev.ondt.zulix.ui.person.rememberHold
import java.text.Collator

/** Of the pictures in lists of people. */
internal val PersonRowAvatar = 40.dp

/**
 * Someone in a sheet that lists people: their picture and name, with more [beside] or [below] the name. A tap opens their card
 * with [onOpen], and so does holding it. With [presenceOf], it also shows whether they're around and their status emoji.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PersonRow(
    person: Reactor,
    realm: RealmState,
    onOpen: () -> Unit,
    shapes: ListItemShapes,
    presenceOf: ((User) -> PresenceStatus?)? = null,
    beside: (@Composable () -> Unit)? = null,
    below: (@Composable () -> Unit)? = null,
) {
    val user = realm.users[person.userId]
    val hold = rememberHold(R.string.person_open_short, onOpen)
    GroupRow(
        onClick = onOpen,
        onClickLabel = hold.label,
        hold = hold,
        shapes = shapes,
        verticalAlignment = ListItemDefaults.verticalAlignment(),
        lead = {
            // Someone you muted has no picture, as in the recent conversations.
            if (person.isMuted) {
                MutedAvatar(PersonRowAvatar)
            } else {
                val avatar = @Composable { UserPicture(user, PersonRowAvatar) }
                val background = groupRowColor(takesEnter = false)
                if (user == null || presenceOf == null) {
                    WithDeactivation(user, background, avatar)
                } else {
                    WithPresence(remember(presenceOf, user) { { presenceOf(user) } }, background, avatar)
                }
            }
        },
        below = below,
        end = beside,
    ) { NameWithDetails(reactorNamer()(person), person, user, realm, hasStatus = presenceOf != null) }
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
private fun NameWithDetails(name: String, person: Reactor, user: User?, realm: RealmState, hasStatus: Boolean) =
    Row(verticalAlignment = Alignment.CenterVertically) {
        val (text, icons) = namesWithStatus(
            listOf(
                NameWithStatus(
                    name,
                    if (person.isMuted || !hasStatus) null else realm.statusEmojiOf(person.userId),
                    if (person.userId == realm.selfUserId && !person.isYou) stringResource(R.string.you_marker) else null,
                ),
            ),
            SpanStyle(MaterialTheme.colorScheme.onSurfaceVariant),
        )
        Name(text, Modifier.weight(1f, fill = false), icons)
        if (user?.isBot == true) BotMark()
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
        contentPadding = PaddingValues(bottom = 4.dp),
    ) {
        above()
        groupItems(people, key = { it.userId }) { person, shapes ->
            PersonRow(person, realm, { onOpen(person.userId) }, shapes, presenceOf)
        }
    }
}
