package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.model.ChannelsKind
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.HasKind
import dev.ondt.zulix.core.model.InKind
import dev.ondt.zulix.core.model.IsKind
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.MessageFlag
import dev.ondt.zulix.core.model.Search
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.isResolved
import org.jsoup.Jsoup

/**
 * Whether [search] finds [message], as far as the phone can tell: words and mentions only the
 * server knows ([Search.isLocal]). As the web app's build_term_predicate (filter.ts).
 */
fun RealmState.mayFind(message: Message, search: Search): Boolean =
    search.terms.all { fits(message, it) != it.isNegated } && !leavesOut(message, search)

/** What the phone can't tell counts as fitting. */
private fun RealmState.fits(message: Message, term: SearchTerm): Boolean {
    val conversation = message.conversation
    val topic = conversation as? Conversation.Topic
    return when (term) {
        is SearchTerm.InChannel -> topic?.channelId == term.channelId

        is SearchTerm.Channels -> topic?.let { channel(it.channelId) }?.let { channel ->
            when (term.kind) {
                ChannelsKind.PUBLIC -> !channel.isPrivate
                ChannelsKind.WEB_PUBLIC -> channel.isWebPublic
                ChannelsKind.ARCHIVED -> channel.isArchived
            }
        } == true

        is SearchTerm.Topic -> topic?.topic.equals(term.topic, ignoreCase = true)

        is SearchTerm.Dm -> conversation == Conversation.Direct.of(term.userIds, selfUserId)

        is SearchTerm.DmIncluding ->
            conversation is Conversation.Direct && conversation.otherUserIds.containsAll(term.userIds - selfUserId)

        is SearchTerm.Sender -> message.senderId == term.userId

        is SearchTerm.Has -> when (term.kind) {
            HasKind.REACTION -> message.reactions.isNotEmpty()
            HasKind.IMAGE -> message.has(".message_inline_image, .inline-image")
            HasKind.LINK -> message.has("a")
            HasKind.ATTACHMENT -> message.has("a[href^=/user_uploads], img[src^=/user_uploads], audio[src^=/user_uploads]")
        }

        is SearchTerm.Is -> when (term.kind) {
            IsKind.DM -> topic == null
            IsKind.STARRED -> message.isStarred
            IsKind.MENTIONED -> message.isMentioned
            IsKind.ALERTED -> MessageFlag.HAS_ALERT_WORD in message.flags
            IsKind.UNREAD -> !message.isRead
            IsKind.RESOLVED -> topic?.isResolved == true
            IsKind.FOLLOWED -> topic != null && visibility(topic) == TopicVisibility.FOLLOWED
            IsKind.MUTED -> topic != null && isMuted(topic)
        }

        is SearchTerm.In -> term.kind == InKind.ALL || topic == null || !isMuted(topic)

        is SearchTerm.Id -> message.id == term.messageId

        is SearchTerm.Words, is SearchTerm.Mentions -> !term.isNegated

        is SearchTerm.Near, is SearchTerm.With, is SearchTerm.Date -> true
    }
}

private fun Message.has(selector: String) = Jsoup.parseBodyFragment(html).selectFirst(selector) != null

/**
 * Whether results leave [message] out because you muted its topic or everyone it's with, as the
 * web app's do unless the search asks for just that (filter.ts excludes_muted_topics and
 * excludes_muted_users).
 */
internal fun RealmState.leavesOut(message: Message, search: Search): Boolean {
    val terms = search.terms
    val asksForMuted = SearchTerm.In(InKind.HOME, isNegated = true) in terms ||
        terms.any { it is SearchTerm.Is && !it.isNegated && (it.kind == IsKind.STARRED || it.kind == IsKind.MUTED) }
    if (asksForMuted) return false
    val wanted = terms.filter { !it.isNegated }
    return when (val conversation = message.conversation) {
        is Conversation.Direct ->
            isMuted(conversation) && wanted.none { it is SearchTerm.Dm || it is SearchTerm.DmIncluding || it is SearchTerm.Sender }

        is Conversation.Topic -> visibility(conversation) == TopicVisibility.MUTED && !message.isMentioned && !search.hasWords &&
            !(wanted.any { it is SearchTerm.InChannel } && wanted.any { it is SearchTerm.Topic })
    }
}
