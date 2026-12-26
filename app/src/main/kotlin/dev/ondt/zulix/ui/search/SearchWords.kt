package dev.ondt.zulix.ui.search

import android.content.res.Resources
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.ChannelsKind
import dev.ondt.zulix.core.model.HasKind
import dev.ondt.zulix.core.model.InKind
import dev.ondt.zulix.core.model.IsKind
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.search.OpenOperator
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.CHANNEL_SYMBOL
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.GroupSquare
import dev.ondt.zulix.ui.components.appendSymbol
import dev.ondt.zulix.ui.components.channelSymbols
import dev.ondt.zulix.ui.components.rowDetailsColor

// A search in words instead of operators, for the recent searches and for TalkBack.

/** One or two terms that are one thing, such as a channel and its topic, with what to call it. */
internal class Phrase(val term: SearchTerm, val text: String)

/**
 * What a search mainly looks for, and the [rest], or null. [main] has the picture that goes with it ([SearchIcon]). In front
 * of the name of each of [channels], in their order, is a [CHANNEL_SYMBOL].
 */
internal class SearchInWords(val main: SearchTerm?, val title: String, val rest: String?, val channels: List<Channel> = emptyList()) {
    /** For TalkBack. */
    val whole get() = listOfNotNull(title, rest).joinToString(", ").replace("$CHANNEL_SYMBOL", "")
}

/** The text with the symbols of [channels] drawn. */
@Composable
internal fun WordsText(text: String, channels: List<Channel>, modifier: Modifier = Modifier) {
    val quiet = rowDetailsColor
    val archived = " " + stringResource(R.string.archived_mark)
    val drawn = remember(text, channels, quiet, archived) {
        buildAnnotatedString {
            val parts = text.split(CHANNEL_SYMBOL, limit = channels.size + 1)
            append(parts.first())
            parts.drop(1).zip(channels) { part, channel ->
                appendSymbol(channel)
                val start = length
                append(part)
                val mark = start + channel.name.length
                if (part.startsWith(channel.name + archived)) addStyle(SpanStyle(quiet), mark, mark + archived.length)
            }
        }
    }
    Text(drawn, modifier, inlineContent = channelSymbols(channels))
}

/** "restart" with "In mobile, from Marta Ruiz", or "From Jonas Weber" with "Has a picture". */
internal fun List<SearchTerm>.inWords(resources: Resources, realm: RealmState): SearchInWords {
    val phrases = phrases(resources, realm).sortedBy { it.term.rank }
    val first = phrases.firstOrNull() ?: return SearchInWords(null, "", null)
    val rest = phrases.drop(1).mapIndexed { index, phrase ->
        if (index == 0 || phrase.term is SearchTerm.Words) phrase.text else phrase.text.replaceFirstChar { it.lowercase() }
    }
    val channels = phrases.mapNotNull { (it.term as? SearchTerm.InChannel)?.let { term -> realm.channel(term.channelId) } }
    return SearchInWords(first.term, first.text, rest.joinToString(", ").ifEmpty { null }, channels)
}

/** What to say first: the words looked for, then who, where, and the rest. What's left out comes last. */
private val SearchTerm.rank
    get() = if (isNegated) {
        5
    } else {
        when (this) {
            is SearchTerm.Words -> 0
            is SearchTerm.Sender, is SearchTerm.Mentions, is SearchTerm.Dm, is SearchTerm.DmIncluding -> 1
            is SearchTerm.Date, is SearchTerm.Near -> 2
            is SearchTerm.InChannel, is SearchTerm.Topic, is SearchTerm.Channels -> 3
            else -> 4
        }
    }

/** Each of the terms in words, with a channel and its topic as one. */
internal fun List<SearchTerm>.phrases(resources: Resources, realm: RealmState): List<Phrase> {
    val channel = firstNotNullOfOrNull { term -> (term as? SearchTerm.InChannel)?.takeIf { !it.isNegated } }
    val topic = firstNotNullOfOrNull { term -> (term as? SearchTerm.Topic)?.takeIf { !it.isNegated } }
    if (channel == null || topic == null) return map { Phrase(it, it.inWords(resources, realm)) }
    val place =
        resources.getString(R.string.search_channel_topic, realm.channelName(channel.channelId, resources), realm.topicName(topic.topic))
    return mapNotNull {
        when {
            it === topic -> null
            it === channel -> Phrase(channel, resources.getString(R.string.search_term_in_channel, place))
            else -> Phrase(it, it.inWords(resources, realm))
        }
    }
}

private fun RealmState.channelName(id: Int, resources: Resources): String {
    val channel = channel(id) ?: return resources.getString(R.string.unknown_channel)
    return CHANNEL_SYMBOL + channel.name + if (channel.isArchived) " " + resources.getString(R.string.archived_mark) else ""
}

private fun SearchTerm.inWords(resources: Resources, realm: RealmState): String {
    fun text(@StringRes wanted: Int, @StringRes unwanted: Int, vararg names: String) =
        resources.getString(if (isNegated) unwanted else wanted, *names)

    fun person(id: Int, @StringRes you: Int) = if (id == realm.selfUserId) resources.getString(you) else realm.userName(id)
    fun people(ids: List<Int>) = ids.joinToString(", ") { person(it, R.string.search_term_yourself) }
    return when (this) {
        is SearchTerm.Words -> if (isNegated) resources.getString(R.string.search_term_without, text) else text

        is SearchTerm.InChannel ->
            text(R.string.search_term_in_channel, R.string.search_term_not_in_channel, realm.channelName(channelId, resources))

        is SearchTerm.Topic -> text(R.string.search_term_in_topic, R.string.search_term_not_in_topic, realm.topicName(topic))

        is SearchTerm.Channels -> when (kind) {
            ChannelsKind.PUBLIC -> text(R.string.search_term_public, R.string.search_term_not_public)
            ChannelsKind.WEB_PUBLIC -> text(R.string.search_term_web_public, R.string.search_term_not_web_public)
            ChannelsKind.ARCHIVED -> text(R.string.search_term_archived, R.string.search_term_not_archived)
        }

        is SearchTerm.Dm -> text(R.string.search_term_dm, R.string.search_term_not_dm, people(userIds))

        is SearchTerm.DmIncluding -> text(R.string.search_term_dm_including, R.string.search_term_not_dm_including, people(userIds))

        is SearchTerm.Sender -> text(R.string.search_term_from, R.string.search_term_not_from, person(userId, R.string.search_term_you))

        is SearchTerm.Mentions ->
            text(R.string.search_term_mentions, R.string.search_term_not_mentions, person(userId, R.string.search_term_you))

        is SearchTerm.Has -> when (kind) {
            HasKind.LINK -> text(R.string.search_term_link, R.string.search_term_not_link)
            HasKind.IMAGE -> text(R.string.search_term_image, R.string.search_term_not_image)
            HasKind.ATTACHMENT -> text(R.string.search_term_file, R.string.search_term_not_file)
            HasKind.REACTION -> text(R.string.search_term_reaction, R.string.search_term_not_reaction)
        }

        is SearchTerm.Is -> when (kind) {
            IsKind.DM -> text(R.string.search_term_is_dm, R.string.search_term_not_is_dm)
            IsKind.STARRED -> text(R.string.search_term_starred, R.string.search_term_not_starred)
            IsKind.MENTIONED -> text(R.string.search_term_mentioned, R.string.search_term_not_mentioned)
            IsKind.FOLLOWED -> text(R.string.search_term_followed, R.string.search_term_not_followed)
            IsKind.ALERTED -> text(R.string.search_term_alerted, R.string.search_term_not_alerted)
            IsKind.UNREAD -> text(R.string.search_term_unread, R.string.search_term_not_unread)
            IsKind.MUTED -> text(R.string.search_term_muted, R.string.search_term_not_muted)
            IsKind.RESOLVED -> text(R.string.search_term_resolved, R.string.search_term_not_resolved)
        }

        is SearchTerm.In -> when (kind) {
            InKind.HOME -> text(R.string.search_term_home, R.string.search_term_not_home)
            InKind.ALL -> text(R.string.search_term_all, R.string.search_term_not_all)
        }

        is SearchTerm.Id -> resources.getString(R.string.search_term_id, "$messageId")

        is SearchTerm.Near -> resources.getString(R.string.search_term_near, "$messageId")

        is SearchTerm.With -> resources.getString(R.string.search_term_with, "$messageId")

        is SearchTerm.Date -> resources.getString(R.string.search_term_date, Times.longDate(day))
    }
}

internal val OpenOperator.icon: Int
    @DrawableRes get() = when (operator) {
        "channel", "channels" -> R.drawable.ic_symbol_tag
        "topic" -> R.drawable.ic_symbol_topic
        "sender" -> R.drawable.ic_symbol_person
        "dm", "dm-including" -> R.drawable.ic_symbol_group
        "mentions" -> R.drawable.ic_symbol_alternate_email
        "date" -> R.drawable.ic_symbol_calendar_today
        else -> R.drawable.ic_symbol_search
    }

internal val HasKind.icon: Int
    @DrawableRes get() = when (this) {
        HasKind.LINK -> R.drawable.ic_symbol_link
        HasKind.IMAGE -> R.drawable.ic_symbol_image
        HasKind.ATTACHMENT -> R.drawable.ic_symbol_attach_file
        HasKind.REACTION -> R.drawable.ic_symbol_add_reaction
    }

@DrawableRes
internal fun IsKind.icon(isNegated: Boolean): Int = when (this) {
    IsKind.DM -> R.drawable.ic_symbol_group
    IsKind.STARRED -> R.drawable.ic_symbol_star
    IsKind.MENTIONED -> R.drawable.ic_symbol_alternate_email
    IsKind.FOLLOWED -> R.drawable.ic_follow
    IsKind.ALERTED -> R.drawable.ic_symbol_notifications
    IsKind.UNREAD -> R.drawable.ic_symbol_mark_chat_unread
    IsKind.MUTED -> R.drawable.ic_mute
    IsKind.RESOLVED -> if (isNegated) R.drawable.ic_symbol_remove_done else R.drawable.ic_check
}

/** The person's picture or the channel's symbol where the [term] has one, and an icon otherwise. [words] is the one for words. */
@Composable
internal fun SearchIcon(term: SearchTerm?, realm: RealmState, size: Dp, iconSize: Dp, @DrawableRes words: Int) =
    Box(Modifier.size(size), Alignment.Center) {
        val people = when (term) {
            is SearchTerm.Sender -> listOf(term.userId)
            is SearchTerm.Mentions -> listOf(term.userId)
            is SearchTerm.Dm -> term.userIds
            is SearchTerm.DmIncluding -> term.userIds
            else -> emptyList()
        }
        when {
            people.size == 1 -> Avatar(realm.users[people.single()]?.avatarUrl?.let { absoluteUrl(it) }, size)

            people.size > 1 -> GroupSquare(size)

            term is SearchTerm.InChannel -> ChannelIcon(realm.channel(term.channelId), size = iconSize)

            else -> AppIcon(
                when (term) {
                    is SearchTerm.Has -> term.kind.icon
                    is SearchTerm.Is -> term.kind.icon(term.isNegated)
                    is SearchTerm.Date -> R.drawable.ic_symbol_calendar_today
                    is SearchTerm.Topic -> R.drawable.ic_symbol_topic
                    is SearchTerm.Channels -> R.drawable.ic_symbol_tag
                    else -> words
                },
                size = iconSize,
            )
        }
    }

/** Of a recent search. A channel has its symbol in the text. */
@Composable
internal fun SearchIcon(term: SearchTerm?, realm: RealmState) =
    SearchIcon(term.takeIf { it !is SearchTerm.InChannel }, realm, 24.dp, 24.dp, R.drawable.ic_symbol_history)
