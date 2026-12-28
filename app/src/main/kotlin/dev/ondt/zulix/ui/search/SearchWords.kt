package dev.ondt.zulix.ui.search

import android.content.res.Resources
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.ChannelsKind
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.HasKind
import dev.ondt.zulix.core.model.InKind
import dev.ondt.zulix.core.model.IsKind
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.search.OpenOperator
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.GroupSquare
import dev.ondt.zulix.ui.components.NAME
import dev.ondt.zulix.ui.components.NameInText
import dev.ondt.zulix.ui.components.UserPicture
import dev.ondt.zulix.ui.components.channelInText
import dev.ondt.zulix.ui.components.topicInText
import java.time.LocalDate

// A search in words instead of operators, for the recent searches and for TalkBack.

/** One or two terms that are one thing, such as a channel and its topic. A [NAME] stands for the [name], which is always at the end. */
internal class Phrase(val term: SearchTerm, val text: String, val name: NameInText?, val linked: LinkedWords) {
    /** For TalkBack. */
    val spoken get() = if (name == null) text else text.replaceFirst(NAME, name.text.text)
}

/** A term as part of a sentence, "from Marta Ruiz", which ends with the [value]. */
internal class LinkedWords(val text: String, val value: String)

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

/** Each of the terms in words, with a channel and its topic as one: first the words looked for, then the filters. */
internal fun List<SearchTerm>.phrases(resources: Resources, realm: RealmState, topicsFollowChannel: Boolean = true): List<Phrase> {
    val archived = resources.getString(R.string.archived_mark)

    // Holding a search is for the search itself, so its names have no sheets.
    fun phrase(term: SearchTerm) = Phrase(
        term,
        term.inWords(resources, realm),
        (term as? SearchTerm.InChannel)?.let { realm.channel(it.channelId) }?.let { channelInText(it, archived).copy(held = null) },
        term.linked(resources, realm),
    )

    val channel = firstNotNullOfOrNull { term -> (term as? SearchTerm.InChannel)?.takeIf { !it.isNegated } }
    val topic = firstNotNullOfOrNull { term -> (term as? SearchTerm.Topic)?.takeIf { !it.isNegated } }
    if (channel == null || topic == null) return map(::phrase).sortedBy { it.term.rank }
    val name = realm.topicName(topic.topic)
    val place = topicInText(Conversation.Topic(channel.channelId, topic.topic), realm, archived, topicsFollowChannel)?.copy(held = null)
    val unknown = resources.getString(R.string.search_channel_topic, resources.getString(R.string.unknown_channel), name)
    val placeText = if (place == null) unknown else NAME
    return mapNotNull {
        when {
            it === topic -> null

            it === channel -> Phrase(
                channel,
                resources.getString(R.string.search_term_in_channel, placeText),
                place,
                LinkedWords(resources.getString(R.string.search_linked_in, placeText), placeText),
            )

            else -> phrase(it)
        }
    }.sortedBy { it.term.rank }
}

private fun RealmState.channelName(id: Int, resources: Resources): String =
    if (channel(id) == null) resources.getString(R.string.unknown_channel) else NAME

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

/** Every term as part of a sentence, "restart from Marta Ruiz in mobile". */
private fun SearchTerm.linked(resources: Resources, realm: RealmState): LinkedWords {
    fun link(@StringRes wanted: Int, @StringRes unwanted: Int, value: String) =
        LinkedWords(resources.getString(if (isNegated) unwanted else wanted, value), value)

    fun text(@StringRes id: Int) = resources.getString(id)
    fun inside(value: String) = link(R.string.search_linked_in, R.string.search_linked_not_in, value)
    fun having(@StringRes value: Int) = link(R.string.search_linked_with, R.string.search_linked_without, text(value))

    /** For what has a name of its own when it's negated. */
    fun inEither(@StringRes wanted: Int, @StringRes unwanted: Int) =
        link(R.string.search_linked_in, R.string.search_linked_in, text(if (isNegated) unwanted else wanted))

    fun person(id: Int, @StringRes you: Int) = if (id == realm.selfUserId) text(you) else realm.userName(id)
    fun people(ids: List<Int>) = ids.joinToString(", ") { person(it, R.string.search_term_yourself) }
    fun mentioning(name: String) = link(R.string.search_linked_mentioning, R.string.search_linked_not_mentioning, name)
    return when (this) {
        is SearchTerm.Words -> LinkedWords(if (isNegated) resources.getString(R.string.search_linked_without, text) else text, text)

        is SearchTerm.InChannel -> inside(realm.channelName(channelId, resources))

        is SearchTerm.Topic -> link(R.string.search_linked_in_topic, R.string.search_linked_not_in_topic, realm.topicName(topic))

        is SearchTerm.Channels -> inside(
            text(
                when (kind) {
                    ChannelsKind.PUBLIC -> if (isNegated) R.string.search_linked_public else R.string.search_linked_all_public
                    ChannelsKind.WEB_PUBLIC -> if (isNegated) R.string.search_linked_web_public else R.string.search_linked_all_web_public
                    ChannelsKind.ARCHIVED -> R.string.search_linked_archived
                },
            ),
        )

        is SearchTerm.Dm -> link(R.string.search_linked_dm, R.string.search_linked_not_dm, people(userIds))

        is SearchTerm.DmIncluding -> link(R.string.search_linked_dm_including, R.string.search_linked_not_dm_including, people(userIds))

        is SearchTerm.Sender ->
            link(R.string.search_linked_from, R.string.search_linked_not_from, person(userId, R.string.search_term_you))

        is SearchTerm.Mentions -> mentioning(person(userId, R.string.search_term_you))

        is SearchTerm.Has -> having(
            when (kind) {
                HasKind.LINK -> R.string.search_linked_link
                HasKind.IMAGE -> R.string.search_linked_image
                HasKind.ATTACHMENT -> R.string.search_linked_file
                HasKind.REACTION -> R.string.search_linked_reaction
            },
        )

        is SearchTerm.Is -> when (kind) {
            IsKind.DM -> inside(text(R.string.search_linked_direct))
            IsKind.STARRED -> inside(text(R.string.search_linked_starred))
            IsKind.MENTIONED -> mentioning(text(R.string.search_term_you))
            IsKind.FOLLOWED -> inside(text(R.string.search_linked_followed))
            IsKind.ALERTED -> having(R.string.search_linked_alerted)
            IsKind.UNREAD -> inEither(R.string.search_linked_unread, R.string.search_linked_read)
            IsKind.MUTED -> inside(text(R.string.search_linked_muted))
            IsKind.RESOLVED -> inEither(R.string.search_linked_resolved, R.string.search_linked_unresolved)
        }

        is SearchTerm.In -> when (kind) {
            InKind.HOME -> link(R.string.search_linked_without, R.string.search_linked_only_in, text(R.string.search_linked_muted_messages))
            InKind.ALL -> inEither(R.string.search_linked_all, R.string.search_linked_none)
        }

        is SearchTerm.Id -> "$messageId".let { link(R.string.search_linked_id, R.string.search_linked_id, it) }

        is SearchTerm.Near -> "$messageId".let { link(R.string.search_linked_near, R.string.search_linked_near, it) }

        is SearchTerm.With -> "$messageId".let { link(R.string.search_linked_conversation, R.string.search_linked_conversation, it) }

        is SearchTerm.Date -> Times.longDate(day).let { link(R.string.search_linked_date, R.string.search_linked_date, it) }
    }
}

/** A day in the field: the ones that suggestions offer by their names (date_util.ts get_search_pill_value). */
internal fun pillDay(resources: Resources, day: LocalDate, today: LocalDate = LocalDate.now()): String = when (day) {
    today -> resources.getString(R.string.search_day_today)
    today.minusDays(1) -> resources.getString(R.string.search_day_yesterday)
    today.minusWeeks(1) -> resources.getString(R.string.search_day_week_ago)
    today.minusMonths(1) -> resources.getString(R.string.search_day_month_ago)
    else -> "$day"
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
            people.size == 1 -> UserPicture(realm.users[people.single()], size)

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
