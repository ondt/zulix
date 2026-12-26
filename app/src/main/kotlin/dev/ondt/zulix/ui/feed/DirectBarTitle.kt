package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.session.PresenceStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.markSize
import dev.ondt.zulix.ui.home.DirectAvatar
import dev.ondt.zulix.ui.home.GroupSize
import dev.ondt.zulix.ui.home.conversationTitle
import dev.ondt.zulix.ui.person.shownPresence
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * The title of a top bar about one or more people: their picture with who is around, or a group's icon, and the names on up to
 * two lines, with what never is cut after them: how many are in a group, or a bot's icon.
 */
@Composable
internal fun DirectBarTitle(
    conversation: Conversation.Direct,
    realm: RealmState,
    presence: Flow<Presence?>,
    modifier: Modifier = Modifier,
    text: String = conversationTitle(conversation, realm),
) = Row(Modifier.padding(vertical = MARGIN).then(modifier), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    val others = conversation.otherUserIds
    val person = others.singleOrNull()?.let(realm.users::get)
    // Asked for only while someone's picture shows it, and read only by the dot.
    val hasDot = others.size <= 1 && person?.isBot != true
    val current = remember(presence, hasDot) { if (hasDot) presence else emptyFlow() }.collectAsStateWithLifecycle(null)
    val presenceOf: (User) -> PresenceStatus? = remember(current) { { user -> user.shownPresence { current.value?.of(user) } } }
    DirectAvatar(conversation, realm, PICTURE, presenceOf, MaterialTheme.colorScheme.surface)
    Row(verticalAlignment = Alignment.CenterVertically) {
        val status = person?.takeIf { !it.isBot && it.id !in realm.mutedUserIds }?.let { realm.statusEmojiOf(it.id) }
        val (names, emoji) = namesWithStatus(listOf(NameWithStatus(text, status)))
        Text(
            names,
            Modifier.weight(1f, fill = false),
            inlineContent = emoji,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
        )
        if (others.size > 1) GroupSize(others.size + 1)
        if (person?.isBot == true) {
            AppIcon(R.drawable.ic_bot, Modifier.padding(start = 6.dp), markSize, ZulixTheme.colors.botIcon, stringResource(R.string.bot))
        }
    }
}

/** In dp, as in the list of direct conversations. */
private const val PICTURE = 40

/** What two lines leave free in Material's bar. It grows with larger text, but only as far as its title needs. */
private val MARGIN = 8.dp
