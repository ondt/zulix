package dev.ondt.zulix.ui.content

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.holdArea
import dev.ondt.zulix.ui.components.longPressOver

/**
 * What the web app looks up while it draws a message (rendered_markdown.ts update_elements):
 * people's, groups' and channels' current names, so a mention or a link to a channel shows
 * the name it has now rather than the one it had when the message was sent.
 *
 * Compared by identity, so a change only redraws messages when the app makes a new one.
 */
@Stable
class ContentDirectory(
    val users: Map<Int, User> = emptyMap(),
    val userGroups: Map<Int, UserGroup> = emptyMap(),
    /** A channel you can see, subscribed or not. */
    val channel: (Int) -> Channel? = { null },
    /** Whether a guest's name gets "(guest)" after it (realm_enable_guest_user_indicator). */
    val showsGuests: Boolean = false,
    /** How the topic named "" is shown (realm_empty_topic_display_name). */
    val emptyTopicName: String = "general chat",
    /** "Name (guest)". */
    val guestName: (String) -> String = { "$it (guest)" },
    /** The names the web app shows for the built-in groups, such as role:members, by their name. */
    val systemGroupNames: Map<String, String> = emptyMap(),
) {
    /** user_groups.ts get_display_group_name. */
    fun groupName(group: UserGroup): String = systemGroupNames[group.name] ?: group.name

    companion object {
        val EMPTY = ContentDirectory()
    }
}

/**
 * The [ContentDirectory] for [realm], made again only when one of the parts it uses changes, as every message on screen is composed
 * again with it. The color of a channel isn't one: no message shows it.
 */
@Composable
fun rememberContentDirectory(realm: RealmState?): ContentDirectory {
    val resources = LocalContext.current.resources
    val users = realm?.users
    val groups = realm?.userGroups
    val channels = realm?.channels
    val looks = remember(channels) { channels?.mapValues { (_, channel) -> channel.copy(color = "") } }
    val otherChannels = realm?.otherChannels
    val showsGuests = realm?.guestIndicator ?: false
    val emptyTopicName = realm?.emptyTopicName ?: "general chat"
    return remember(resources, users, groups, looks, otherChannels, showsGuests, emptyTopicName) {
        if (realm == null) return@remember ContentDirectory.EMPTY
        ContentDirectory(
            users = users.orEmpty(),
            userGroups = groups.orEmpty(),
            channel = { id -> looks?.get(id) ?: otherChannels?.get(id) },
            showsGuests = showsGuests,
            emptyTopicName = emptyTopicName,
            guestName = { resources.getString(R.string.mention_guest, it) },
            systemGroupNames = systemGroupNames(resources),
        )
    }
}

/** What to call the groups that every organization has, by the server's names for them. */
fun systemGroupNames(resources: Resources): Map<String, String> = mapOf(
    "role:internet" to R.string.group_role_internet,
    "role:everyone" to R.string.group_role_everyone,
    "role:members" to R.string.group_role_members,
    "role:fullmembers" to R.string.group_role_fullmembers,
    "role:moderators" to R.string.group_role_moderators,
    "role:administrators" to R.string.group_role_administrators,
    "role:owners" to R.string.group_role_owners,
    "role:nobody" to R.string.group_role_nobody,
).mapValues { resources.getString(it.value) }

/**
 * What drawing a message's body needs to know about the message itself, from its flags: the web
 * app's message.stream_wildcard_mentioned, topic_wildcard_mentioned and alerted, and whether its
 * row has a mention tint (the .direct_mention and .group_mention row classes).
 */
@Immutable
data class MessageContext(
    val isChannelWildcardMentioned: Boolean = false,
    val isTopicWildcardMentioned: Boolean = false,
    val hasAlertWord: Boolean = false,
    /** Where it was sent, for a message in a feed, where a tap on someone opens their card. */
    val conversation: Conversation? = null,
) {
    companion object {
        fun of(flags: Set<String>, conversation: Conversation? = null) = MessageContext(
            // "wildcard_mentioned" is the name servers before feature level 224 gave it.
            isChannelWildcardMentioned = "stream_wildcard_mentioned" in flags || "wildcard_mentioned" in flags,
            isTopicWildcardMentioned = "topic_wildcard_mentioned" in flags,
            hasAlertWord = "has_alert_word" in flags,
            conversation = conversation,
        )
    }
}

/** The message being drawn; outside a message (previews, for one) it has no flags. */
val LocalMessageContext = staticCompositionLocalOf { MessageContext() }

/** What a long press on the message being drawn does, for links and media in it, which take the press. Null where it does nothing. */
val LocalMessageLongPress = staticCompositionLocalOf<(() -> Unit)?> { null }

/** Holding this opens the menu of [held], if it has one there. */
@Composable
internal fun Modifier.holds(held: (Offset) -> Held?): Modifier {
    val open = LocalContentEnvironment.current.onHold
    return holdArea { at -> held(at)?.let { { open(it) } } }
}

/** Goes before the taps of something in a message, or around several such things. */
@Composable
internal fun Modifier.leavesLongPress(): Modifier = LocalMessageLongPress.current?.let { longPressOver(it) } ?: this
