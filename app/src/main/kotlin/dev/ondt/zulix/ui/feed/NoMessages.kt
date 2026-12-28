package dev.ondt.zulix.ui.feed

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.ChannelsKind
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.Search
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.model.toSearch
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canRead
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.content.LocalContentEnvironment

/** What an empty feed says, and what a tap on its button does. */
private class NoMessagesText(
    val title: String,
    val text: String? = null,
    /** A page of the help center. */
    val help: String? = null,
    val label: String? = null,
    val search: Search? = null,
)

/**
 * In a feed of [narrow] without messages, as the web app's banner there (narrow_banner.ts pick_empty_narrow_banner). With
 * [hidesMuted], there are some, all in topics you muted. What a search found nothing for is in NothingFound.kt.
 */
@Composable
internal fun NoMessages(
    narrow: Narrow,
    realm: RealmState,
    hidesMuted: Boolean,
    /** Whether there are some that the organization's plan doesn't show. */
    isLimited: Boolean,
    /** Whether you may write here. */
    canWrite: Boolean,
    onSearch: (Search) -> Unit,
) {
    val open = LocalContentEnvironment.current.onOpenLink
    if (isLimited) {
        return EmptyState(
            R.drawable.ic_symbol_error,
            stringResource(R.string.history_limited_short),
            text = stringResource(R.string.history_limited_text),
            action = stringResource(R.string.history_limited_plans),
            onAction = { open("/plans/") },
        )
    }
    val shown = noMessagesText(narrow, realm, hidesMuted, canWrite)
    EmptyState(
        icon(narrow),
        shown.title,
        text = shown.text,
        action = shown.label,
        onAction = { shown.search?.let(onSearch) },
        secondAction = if (shown.help == null) null else stringResource(R.string.learn_more),
        onSecondAction = { shown.help?.let(open) },
    )
}

private fun icon(narrow: Narrow): Int = when (narrow) {
    Narrow.Mentions -> R.drawable.ic_symbol_alternate_email
    Narrow.Starred -> R.drawable.ic_symbol_star
    Narrow.Reactions -> R.drawable.ic_symbol_add_reaction
    else -> R.drawable.ic_symbol_format_align_left
}

@Composable
private fun noMessagesText(narrow: Narrow, realm: RealmState, hidesMuted: Boolean, canWrite: Boolean): NoMessagesText {
    val isGuest = realm.users[realm.selfUserId]?.isGuest == true
    val start = if (canWrite) stringResource(R.string.empty_start) else null
    return when (narrow) {
        Narrow.CombinedFeed -> NoMessagesText(
            stringResource(R.string.empty_combined),
            label = stringResource(if (isGuest) R.string.oldest_combined_public_guest else R.string.oldest_combined_public),
            search = Search(listOf(SearchTerm.Channels(ChannelsKind.PUBLIC))),
        )

        Narrow.Mentions -> NoMessagesText(
            stringResource(R.string.empty_mentions),
            stringResource(R.string.empty_mentions_text),
            "/help/mention-a-user-or-group",
        )

        Narrow.Starred ->
            NoMessagesText(stringResource(R.string.empty_starred), stringResource(R.string.empty_starred_text), "/help/star-a-message")

        Narrow.Reactions -> NoMessagesText(stringResource(R.string.empty_reactions), help = "/help/emoji-reactions")

        Narrow.AllDirect -> NoMessagesText(stringResource(R.string.empty_direct), start)

        is Narrow.SentBy -> {
            val search = narrow.toSearch(realm.selfUserId)
            val hasMore = search.mayMissHistory(realm.selfUserId)
            val name = realm.users[narrow.userId]?.name.orEmpty()
            NoMessagesText(
                if (narrow.userId == realm.selfUserId) {
                    stringResource(R.string.empty_sent)
                } else {
                    stringResource(R.string.empty_sender, name)
                },
                label = when {
                    !hasMore -> null
                    isGuest -> stringResource(R.string.search_public_channels_guest)
                    else -> stringResource(R.string.search_public_channels)
                },
                search = search.inPublicChannels(),
            )
        }

        is Narrow.InChannel -> {
            val channel = realm.channel(narrow.channelId)
            when {
                channel != null && !realm.canRead(channel) -> NoMessagesText(stringResource(R.string.empty_private))

                hidesMuted -> NoMessagesText(
                    stringResource(R.string.empty_muted),
                    stringResource(R.string.empty_muted_text),
                    "/help/mute-a-topic",
                )

                else -> NoMessagesText(stringResource(R.string.empty_here), start)
            }
        }

        is Narrow.InConversation -> when (val conversation = narrow.conversation) {
            is Conversation.Topic -> {
                val channel = realm.channel(conversation.channelId)
                if (channel != null && !realm.canRead(channel)) {
                    NoMessagesText(stringResource(R.string.empty_private))
                } else {
                    NoMessagesText(stringResource(R.string.empty_here), start)
                }
            }

            is Conversation.Direct -> noDirectMessages(conversation, realm, start)
        }

        is Narrow.Search -> NoMessagesText(stringResource(R.string.search_nothing))
    }
}

@Composable
private fun noDirectMessages(conversation: Conversation.Direct, realm: RealmState, start: String?): NoMessagesText {
    val others = conversation.otherUserIds
    val isActive = others.all { realm.users[it]?.isActive != false }
    return when (others.size) {
        0 -> NoMessagesText(stringResource(R.string.empty_notes), stringResource(R.string.empty_notes_text))

        1 -> {
            val name = realm.users[others.single()]?.name.orEmpty()
            val title = if (isActive) R.string.empty_person else R.string.empty_person_deactivated
            NoMessagesText(stringResource(title, name), start.takeIf { isActive })
        }

        else -> {
            val title = if (isActive) R.string.empty_group else R.string.empty_group_deactivated
            NoMessagesText(stringResource(title), start.takeIf { isActive })
        }
    }
}
