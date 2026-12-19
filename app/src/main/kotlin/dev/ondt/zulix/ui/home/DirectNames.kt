package dev.ondt.zulix.ui.home

import android.icu.text.ListFormatter
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.widget.VoterLabels
import dev.ondt.zulix.ui.widget.voterName
import java.text.Collator
import java.util.Locale

// region Lists of names

/**
 * Formats lists of names as the web app does with Intl.ListFormat (util.format_array_as_list,
 * long conjunction): "Aaron and Bea", "Aaron, Bea, and Cleo" in English. In the language of
 * Zulix's own words (the language_tag string, which each translation sets to its own), as the
 * web app uses the language its words are in, so the list never mixes with them.
 */
@Composable
internal fun rememberListFormatter(): ListFormatter {
    val tag = stringResource(R.string.language_tag)
    return remember(tag) { ListFormatter.getInstance(Locale.forLanguageTag(tag)) }
}

/** [items] as a list, each keeping its styles and inline content. */
internal fun ListFormatter.formatAnnotated(items: List<AnnotatedString>): AnnotatedString {
    // Each item stands in as one character from the private use area while the list is formatted.
    val pattern = format(items.indices.map { (PLACEHOLDER + it).toChar().toString() })
    return buildAnnotatedString {
        for (char in pattern) {
            val index = char.code - PLACEHOLDER
            if (index in items.indices) append(items[index]) else append(char)
        }
    }
}

private const val PLACEHOLDER = 0xE000

/** A string resource with one %s argument filled by [argument], keeping its styles. */
@Composable
internal fun annotatedStringResource(id: Int, argument: AnnotatedString): AnnotatedString {
    val text = stringResource(id, MARK)
    val at = text.indexOf(MARK)
    if (at < 0) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text.substring(0, at))
        append(argument)
        append(text.substring(at + MARK.length))
    }
}

private const val MARK = "\uE000"

/** "Aaron (guest)", the marker in italics, as the web app's recipient bar and search pills draw it. */
@Composable
private fun guestStyle(): (AnnotatedString.Builder) -> Unit {
    val guest = stringResource(R.string.guest_marker)
    return { builder ->
        builder.append('\u00A0')
        builder.withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(guest) }
    }
}

// endregion

// region Above the messages

/**
 * A conversation's name in the top bar, as the web app's message view header gives it (filter.ts
 * get_title): the topic, "Messages with yourself" for the conversation with yourself, or the
 * other people as a list, "Aaron, Bea, and Cleo" (see [rememberListFormatter]).
 */
@Composable
internal fun conversationTitle(conversation: Conversation, realm: RealmState): String = when {
    conversation !is Conversation.Direct -> conversationName(conversation, realm)

    conversation.otherUserIds.isEmpty() -> stringResource(R.string.messages_with_yourself)

    else -> {
        val names = directDisplayNames(conversation, realm)
        val formatter = rememberListFormatter()
        remember(names, formatter) { formatter.format(names) }
    }
}

/**
 * The other people of a direct conversation as the web app's top bar names them (filter.ts
 * get_title, people.get_display_full_name): "Muted user" for someone you muted, "(guest)" after
 * a guest's name where the organization marks guests, sorted by name (util.strcmp, the
 * browser's collation).
 */
@Composable
private fun directDisplayNames(conversation: Conversation.Direct, realm: RealmState): List<String> {
    val resources = LocalResources.current
    val labels = VoterLabels(
        muted = stringResource(R.string.widget_muted_user),
        mutedGuest = stringResource(R.string.widget_muted_guest),
        unknown = stringResource(R.string.widget_unknown_user),
        guest = { resources.getString(R.string.mention_guest, it) },
    )
    return remember(conversation, realm, resources) {
        conversation.otherUserIds.map { voterName(it, realm, labels) }.sortedWith(Collator.getInstance())
    }
}

/**
 * A conversation's name in the feed's recipient bar, as the web app's recipient_row.hbs gives it:
 * the topic, "Messages with yourself" for the conversation with yourself, or "You and" the other
 * people joined with commas, "You and Aaron, Bea", for one other person too. As
 * message_list_view.ts get_users_for_recipient_row names them: sorted by name, "Muted user" for
 * someone you muted, a bot's name followed by the bot icon, and a guest's by "(guest)" in
 * italics where the organization marks guests. For a Text's text and inlineContent.
 */
@Composable
internal fun recipientBarName(conversation: Conversation, realm: RealmState): Pair<AnnotatedString, Map<String, InlineTextContent>> {
    if (conversation !is Conversation.Direct) return AnnotatedString(conversationName(conversation, realm)) to emptyMap()
    if (conversation.otherUserIds.isEmpty()) return AnnotatedString(stringResource(R.string.messages_with_yourself)) to emptyMap()
    val muted = stringResource(R.string.widget_muted_user)
    val unknown = stringResource(R.string.widget_unknown_user)
    val guest = guestStyle()
    val people = remember(conversation, realm, muted, unknown) {
        conversation.otherUserIds.map { id ->
            val user = realm.users[id]
            val name = when {
                id in realm.mutedUserIds -> muted
                user == null -> unknown
                else -> user.name
            }
            Triple(name, user?.isBot == true, realm.guestIndicator && user?.isGuest == true)
        }.sortedWith(compareBy(Collator.getInstance()) { it.first })
    }
    val names = buildAnnotatedString {
        people.forEachIndexed { index, (name, isBot, isGuest) ->
            if (index > 0) append(", ")
            append(name)
            if (isBot) appendInlineContent(BOT_ICON, "[bot]")
            if (isGuest) guest(this)
        }
    }
    val text = annotatedStringResource(R.string.recipient_bar_you_and, names)
    return text to if (people.any { it.second }) mapOf(BOT_ICON to botIcon()) else emptyMap()
}

private const val BOT_ICON = "bot"

/** The bot icon after a name, the name's size with 0.3 em before it, as in message_header.css. */
@Composable
private fun botIcon(): InlineTextContent {
    val tint = ZulixTheme.colors.botIcon
    val description = stringResource(R.string.bot)
    return remember(tint, description) {
        InlineTextContent(Placeholder(1.3.em, 1.em, PlaceholderVerticalAlign.TextCenter)) {
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
                AppIcon(R.drawable.ic_bot, size = maxHeight, tint = tint, contentDescription = description)
            }
        }
    }
}

// endregion

// region Elsewhere

/**
 * The other people of a direct conversation as the web app's compose box names them
 * (compose_ui.ts compute_placeholder_text): full names, "(guest)" after a guest's where the
 * organization marks guests, as a list, in the order of its recipient field. For a conversation
 * already open that's the order of the user ids (people.sorted_other_user_ids), as Zulix keeps them.
 */
@Composable
internal fun composeDirectNames(conversation: Conversation.Direct, realm: RealmState): String {
    val resources = LocalResources.current
    val formatter = rememberListFormatter()
    return remember(conversation, realm, resources, formatter) {
        formatter.format(
            conversation.otherUserIds.map { id ->
                val name = realm.userName(id)
                if (realm.guestIndicator && realm.users[id]?.isGuest == true) resources.getString(R.string.mention_guest, name) else name
            },
        )
    }
}

/**
 * The people of a direct conversation as the search scope names them, as the web app's search
 * pill for a dm: operator lists them (search_user_pill.hbs): full names in the order of the user
 * ids, "(guest)" in italics after a guest's where the organization marks guests. Zulix says
 * them as one list, "Aaron, Bea, and Cleo", where the web app draws a pill for each.
 */
@Composable
internal fun searchDirectNames(conversation: Conversation.Direct, realm: RealmState): AnnotatedString {
    val guest = guestStyle()
    val formatter = rememberListFormatter()
    return formatter.formatAnnotated(
        conversation.otherUserIds.map { id ->
            buildAnnotatedString {
                append(realm.userName(id))
                if (realm.guestIndicator && realm.users[id]?.isGuest == true) guest(this)
            }
        },
    )
}

// endregion
