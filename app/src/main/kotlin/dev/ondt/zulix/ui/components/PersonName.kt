package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.feed.StatusEmojiView
import dev.ondt.zulix.ui.feed.statusEmojiOf
import dev.ondt.zulix.ui.theme.ZulixTheme

/** The profile picture of [user], for every place that shows one. Gray for someone who isn't known. */
@Composable
fun UserPicture(user: User?, size: Dp, modifier: Modifier = Modifier) = Avatar(user?.avatarUrl?.let { absoluteUrl(it) }, size, modifier)

/**
 * Someone's name on one line, for every row, title and chip that's about a person or bot. "(you)", the emoji of their status
 * and the robot of a bot stay when it's cut. The [name] may have marks in it. In a sentence, use [TextWithNames].
 */
@Composable
fun PersonName(
    id: Int,
    realm: RealmState,
    modifier: Modifier = Modifier,
    name: AnnotatedString = AnnotatedString(realm.userName(id)),
    style: TextStyle = LocalTextStyle.current,
    /** Of everything in it, where it's on another color than the usual backgrounds. */
    color: Color = Color.Unspecified,
) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    val user = realm.users[id]
    val isGuest = realm.guestIndicator && user?.isGuest == true
    Text(
        if (isGuest) name + AnnotatedString(" " + stringResource(R.string.guest_marker)) else name,
        Modifier.weight(1f, fill = false),
        color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = style,
    )
    if (id == realm.selfUserId) {
        Text(
            " " + stringResource(R.string.you_marker),
            color = color.takeOrElse { MaterialTheme.colorScheme.onSurfaceVariant },
            maxLines = 1,
            style = style,
        )
    }
    // As in the web app's typeahead_list_item.hbs, before the robot.
    realm.statusEmojiOf(id)?.let { StatusEmojiView(it) }
    if (user?.isBot == true) BotMark(color.takeOrElse { ZulixTheme.colors.botIcon })
}
