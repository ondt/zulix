package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemShapes
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.rememberHold
import dev.ondt.zulix.ui.person.sheet

// The rows of lists of single channels and people to look through or pick from. Holding one opens its sheet, and so does a tap
// without an onClick.

/** As wide as the pictures of people, for rows between theirs. */
val ListedPicture = 28.dp

/** A [channel]. The [iconRoom] keeps names in line with those of people, if there are any. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListedChannel(
    channel: Channel,
    shapes: ListItemShapes,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    takesEnter: Boolean = false,
    iconRoom: Dp = CHANNEL_ICON,
    isUnread: Boolean = false,
    below: (@Composable () -> Unit)? = null,
    end: (@Composable () -> Unit)? = null,
    buttons: (@Composable RowScope.() -> Unit)? = null,
) {
    val hold = rememberHold(HasSheet.InChannel(channel.id))
    GroupRow(
        modifier,
        onClick = onClick ?: hold?.onHold,
        hold = hold,
        shapes = shapes,
        takesEnter = takesEnter,
        lead = { Box(Modifier.width(iconRoom), Alignment.Center) { ChannelIcon(channel, size = CHANNEL_ICON) } },
        below = below,
        end = end,
        buttons = buttons,
        // As tall as a row whose title has buttons beside it.
    ) {
        val name = AnnotatedString(channel.name, if (isUnread) SpanStyle(fontWeight = FontWeight.Bold) else SpanStyle())
        ChannelName(channel, if (buttons == null || below != null) Modifier else Modifier.padding(ButtonsContentPadding), name)
    }
}

private val CHANNEL_ICON = 20.dp

/** A person or a bot. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListedPerson(
    user: User,
    realm: RealmState,
    shapes: ListItemShapes,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    takesEnter: Boolean = false,
    pictureSize: Dp = ListedPicture,
    picture: @Composable () -> Unit = { UserPicture(user, pictureSize) },
    contentPadding: PaddingValues? = null,
    below: (@Composable () -> Unit)? = null,
    end: (@Composable () -> Unit)? = null,
    buttons: (@Composable RowScope.() -> Unit)? = null,
) {
    val hold = rememberHold(user.sheet())
    GroupRow(
        modifier,
        onClick = onClick ?: hold?.onHold,
        hold = hold,
        shapes = shapes,
        takesEnter = takesEnter,
        contentPadding = contentPadding,
        lead = picture,
        below = below,
        end = end,
        buttons = buttons,
    ) { PersonName(user.id, realm) }
}
