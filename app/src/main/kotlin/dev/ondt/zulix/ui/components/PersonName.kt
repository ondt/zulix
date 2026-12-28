package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.feed.StatusEmojiView
import dev.ondt.zulix.ui.feed.statusEmojiOf

/** The profile picture of [user], for every place that shows one. Gray for someone who isn't known. */
@Composable
fun UserPicture(user: User?, size: Dp, modifier: Modifier = Modifier) = Avatar(user?.avatarUrl?.let { absoluteUrl(it) }, size, modifier)

/** Whether "(guest)" goes after their name (people.ts should_add_guest_user_indicator). */
fun RealmState.marksGuest(user: User?): Boolean = guestIndicator && user?.isGuest == true

/** "(guest)" after a name on one line, which stays when the name is cut. It looks as the web app's .guest-indicator. */
@Composable
fun GuestMark(modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current, color: Color = Color.Unspecified) = Text(
    "\u00A0" + stringResource(R.string.guest_marker),
    modifier,
    color,
    fontStyle = FontStyle.Italic,
    maxLines = 1,
    style = style,
)

/** The same after a name that may take several lines, as a part of it. */
@Composable
fun nameWithGuestMark(name: String, user: User?, realm: RealmState): AnnotatedString {
    val mark = stringResource(R.string.guest_marker)
    return buildAnnotatedString {
        append(name)
        if (realm.marksGuest(user)) {
            append('\u00A0')
            withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(mark) }
        }
    }
}

/**
 * Someone's name on one line, for every row, title and chip that's about a person or bot. "(guest)", "(you)", the emoji of
 * their status and the robot of a bot stay when it's cut. The [name] may have marks in it. In a sentence, use [TextWithNames].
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
    Text(
        name,
        Modifier.weight(1f, fill = false),
        color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = style,
    )
    if (realm.marksGuest(user)) GuestMark(style = style, color = color)
    if (id == realm.selfUserId) {
        Text(
            " " + stringResource(R.string.you_marker),
            color = color.takeOrElse { rowDetailsColor },
            maxLines = 1,
            style = style,
        )
    }
    // As in the web app's typeahead_list_item.hbs, before the robot.
    realm.statusEmojiOf(id)?.let { StatusEmojiView(it) }
    if (user?.isBot == true) if (color.isSpecified) BotMark(color) else BotMark()
}
