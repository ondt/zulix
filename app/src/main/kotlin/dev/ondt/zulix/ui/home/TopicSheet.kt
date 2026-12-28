package dev.ondt.zulix.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.RESOLVED_TOPIC_PREFIX
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.isResolved
import dev.ondt.zulix.core.recent.directNames
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canMoveOutOf
import dev.ondt.zulix.core.session.canMoveWithin
import dev.ondt.zulix.core.session.canResolveTopics
import dev.ondt.zulix.core.session.canSummarizeTopics
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.LinkTarget
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.HalfOpenSheet
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.rememberCopyLink
import dev.ondt.zulix.ui.components.rememberSheetCloser
import dev.ondt.zulix.ui.components.rememberSheetLeaver
import dev.ondt.zulix.ui.components.rememberStepCloser
import dev.ondt.zulix.ui.components.rememberTopicLinks
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.components.withTopicCheck
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject

/**
 * The web app's topic menu (left_sidebar_topic_actions_popover.hbs), from a long press on a topic in a
 * list: its visibility, then what else can be done with it. [link] is the topic's address, if it has one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TopicSheet(
    topic: Conversation.Topic,
    realm: RealmState,
    link: String?,
    sheet: SheetState,
    onVisibility: (Conversation.Topic, TopicVisibility) -> Unit,
    onMarkRead: () -> Unit,
    onNavigate: (Screen) -> Unit,
    onDismiss: () -> Unit,
    viewModel: TopicSheetViewModel = hiltViewModel(),
) {
    val copy = rememberCopyLink()
    val channel = realm.channel(topic.channelId)
    val isOpen = channel?.isArchived == false
    // As it opened. The rows below would move as you go to touch them.
    val hasUnread = remember(topic) { realm.unreads.count(topic) > 0 }
    // As collected by then. After a start, that may be too little for a moment, but the row never leads to nothing.
    val linked = remember(topic) { viewModel.linkedConversations(topic, realm) }
    var showsLinked by rememberSaveable(topic) { mutableStateOf(false) }
    var showsSummary by rememberSaveable(topic) { mutableStateOf(false) }
    HalfOpenSheet(onDismiss, sheet) {
        val leave = rememberStepCloser()
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 4.dp)) {
            SheetTitle { modifier ->
                // Choosing another state below moves nothing.
                ConversationPath(
                    topic,
                    realm,
                    modifier,
                    maxLines = Int.MAX_VALUE,
                    MaterialTheme.typography.titleLarge,
                    keepsStateRoom = isOpen,
                )
            }
            // The web app's switcher. Since Zulip 7.0.
            if (isOpen && topic.channelId in realm.channels && realm.featureLevel >= 170) {
                TopicStateChoice(realm.visibility(topic), channel) { onVisibility(topic, it) }
                Spacer(Modifier.height(12.dp))
            }
            Group {
                OpenConversationRow(topic, onNavigate)
                TopicLinkRows(topic, realm)
                if (hasUnread) {
                    GroupRow(
                        stringResource(R.string.mark_all_read),
                        onClick = {
                            onMarkRead()
                            leave {}
                        },
                        icon = R.drawable.ic_symbol_mark_chat_read,
                    )
                }
                // The server keeps no unread messages in channels you aren't subscribed to.
                val canMarkUnread = !hasUnread && isOpen && topic.channelId in realm.channels
                val onShowLinked = { showsLinked = true }.takeUnless { linked.isEmpty() }
                TopicActions(topic, realm, link, canMarkUnread, viewModel, onNavigate, onShowLinked, {
                    viewModel.forgetSummary()
                    showsSummary = true
                }) {
                    copy(it)
                    leave {}
                }
            }
        }
        if (showsLinked && !linked.isEmpty()) LinkedConversationsSheet(linked, realm, onNavigate) { showsLinked = false }
        if (showsSummary) {
            TopicSummarySheet(topic, realm, viewModel.summary(topic), onMarkRead.takeIf { hasUnread }) { showsSummary = false }
        }
    }
}

/** Opens what's linked in the topic's name. It's in every sheet of the topic, as the name may be cut, and isn't a link in lists. */
@Composable
private fun TopicLinkRows(topic: Conversation.Topic, realm: RealmState) {
    val close = rememberSheetCloser()
    val environment = LocalContentEnvironment.current
    // What opens in Zulix closes the sheet, or is the next step in it, by itself.
    val open = { url: String ->
        if (environment.targetOf(url) == LinkTarget.Other) close { environment.onOpenLink(url) } else environment.onOpenLink(url)
    }
    // As it opened, like the row below.
    val now = rememberTopicLinks(topic, realm)
    val links = remember(topic.topic) { now }
    for (link in links) {
        GroupRow(onClick = { open(link.url) }, lead = { AppIcon(R.drawable.ic_symbol_open_in_new) }) {
            Text(stringResource(R.string.topic_open_link, link.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The most used first, as the sheet may open only half way and hide the last ones. */
@Composable
private fun TopicActions(
    topic: Conversation.Topic,
    realm: RealmState,
    link: String?,
    canMarkUnread: Boolean,
    viewModel: TopicSheetViewModel,
    onNavigate: (Screen) -> Unit,
    /** Null if no other topic is linked. */
    onShowLinked: (() -> Unit)?,
    onSummarize: () -> Unit,
    onCopy: (String) -> Unit,
) {
    val close = rememberSheetCloser()
    val goTo = rememberSheetLeaver()
    val channel = realm.channel(topic.channelId)
    var isExplaining by rememberSaveable { mutableStateOf(false) }
    // The sheet goes first: a feed opens anew under the topic's new name, and would take the sheet with it at once.
    val toggle = { close { viewModel.setResolved(topic, !topic.isResolved) } }
    // The web app offers it for any topic but the general chat, which has no name to put the check on.
    if (channel != null && realm.canResolveTopics(channel) && topic.topic.isNotEmpty()) {
        GroupRow(
            stringResource(if (topic.isResolved) R.string.topic_unresolve else R.string.topic_resolve),
            onClick = { if (topic.isResolved) toggle() else isExplaining = true },
            icon = if (topic.isResolved) R.drawable.ic_symbol_remove_done else R.drawable.ic_symbol_check,
        )
    }
    if (isExplaining) {
        QuestionDialog(
            Question.RESOLVE_TOPIC,
            stringResource(R.string.topic_resolve),
            stringResource(R.string.topic_resolve),
            {
                isExplaining = false
                // The web app explains it once, which this was.
                if (STEP_RESOLVE in realm.onboardingSteps) viewModel.markRead(STEP_RESOLVE)
                toggle()
            },
            { isExplaining = false },
        ) {
            val check = RESOLVED_TOPIC_PREFIX.trim()
            val spoken = stringResource(R.string.topic_resolve_explained, stringResource(R.string.check_spoken))
            Text(
                stringResource(R.string.topic_resolve_explained, check).withTopicCheck(RESOLVED_TOPIC_PREFIX),
                Modifier.semantics { contentDescription = spoken },
            )
        }
    }
    val isRename = when {
        channel == null -> null
        realm.canMoveOutOf(channel) -> false
        realm.canMoveWithin(channel) && !channel.isGeneralChatOnly -> true
        else -> null
    }
    if (isRename != null) {
        GroupRow(
            stringResource(if (isRename) R.string.topic_rename else R.string.topic_move),
            onClick = { goTo { onNavigate(Screen.MoveMessages(topic, isRename = isRename)) } },
            icon = if (isRename) R.drawable.ic_symbol_edit else R.drawable.ic_symbol_sync_alt,
        )
    }
    if (realm.canSummarizeTopics) {
        GroupRow(stringResource(R.string.topic_summarize), onClick = onSummarize, icon = R.drawable.ic_symbol_auto_awesome)
    }
    if (link != null) {
        GroupRow(
            stringResource(R.string.copy_link_to_topic),
            onClick = { onCopy(link) },
            icon = R.drawable.ic_symbol_link,
        )
    }
    if (onShowLinked != null) {
        GroupRow(stringResource(R.string.topic_linked_conversations), onClick = onShowLinked, icon = R.drawable.ic_symbol_dataset_linked)
    }
    // Rarely wanted, and a slip would be a nuisance, so it isn't where marking as read is.
    if (canMarkUnread) {
        GroupRow(
            stringResource(R.string.mark_all_unread),
            onClick = { close { viewModel.markUnread(topic) } },
            icon = R.drawable.ic_symbol_mark_chat_unread,
        )
    }
    // Last, as it may come a moment after the others.
    val hasStarred by produceState(false, topic) { value = viewModel.hasStarred(topic) }
    var isUnstarring by rememberSaveable { mutableStateOf(false) }
    if (hasStarred) {
        GroupRow(stringResource(R.string.topic_unstar_all), onClick = { isUnstarring = true }, icon = R.drawable.ic_symbol_star)
    }
    if (isUnstarring) {
        QuestionDialog(
            Question.UNSTAR_TOPIC,
            stringResource(R.string.topic_unstar_title),
            stringResource(R.string.action_unstar),
            {
                isUnstarring = false
                close { viewModel.unstarAll(topic) }
            },
            { isUnstarring = false },
        ) {
            Text(stringResource(R.string.topic_unstar_text))
            ConversationPath(topic, realm, maxLines = 5, style = LocalTextStyle.current)
        }
    }
}

/** What the server calls the explanation of resolving, which shows before the first time (onboarding_steps.py). */
private const val STEP_RESOLVE = "intro_resolve_topic"

/** What the sheet does to a topic, wherever it opens. It's closed by the time the server answers. */
@HiltViewModel
internal class TopicSheetViewModel @Inject constructor(shown: ShownLogin, private val unseenFailures: UnseenFailures) : ViewModel() {
    private val session = shown.get().session

    fun linkedConversations(topic: Conversation.Topic, realm: RealmState) = session.store.links.of(topic, realm)

    private var summary: Pair<Conversation.Topic, ServerContent<MessageContent>>? = null

    /** Asked for once until [forgetSummary], as the server may allow only so many. */
    fun summary(topic: Conversation.Topic): ServerContent<MessageContent> {
        summary?.let { (of, content) -> if (of == topic) return content }
        val content = ServerContent(viewModelScope, session.status) {
            val html = session.api.summary(topic, checkNotNull(session.state.value).selfUserId)
            withContext(Dispatchers.Default) { parseMessageContent(html) }
        }
        summary = topic to content
        return content
    }

    fun forgetSummary() {
        summary?.second?.close()
        summary = null
    }

    fun setResolved(topic: Conversation.Topic, resolved: Boolean) {
        val failure = if (resolved) R.string.unseen_resolve else R.string.unseen_unresolve
        val request = unseenFailures.request(viewModelScope, session, failure)
        request.close()
        request.start { session.moves.setResolved(topic, resolved) }
    }

    suspend fun hasStarred(topic: Conversation.Topic) = session.starredIn(topic).isNotEmpty()

    fun unstarAll(topic: Conversation.Topic) {
        val request = unseenFailures.request(viewModelScope, session, R.string.unseen_unstar_topic)
        request.close()
        request.start { session.unstarAll(topic) }
    }

    fun markUnread(topic: Conversation.Topic) {
        val request = unseenFailures.request(viewModelScope, session, R.string.unseen_read)
        request.close()
        request.start { session.markAllUnread(Narrow.InConversation(topic)) }
    }

    /** The explanation [step] was read. If the server doesn't get to know, it shows once more. */
    fun markRead(step: String) {
        viewModelScope.launch {
            try {
                session.api.markOnboardingStepRead(step)
            } catch (_: IOException) {
            } catch (_: ZulipException) {
            }
        }
    }
}

/** The topic, or the names in a direct conversation as the web app sorts them. */
@Composable
internal fun conversationName(conversation: Conversation, realm: RealmState): AnnotatedString = when (conversation) {
    is Conversation.Topic -> topicNameText(conversation.topic, realm)
    is Conversation.Direct -> directNameText(realm.directNames(conversation).joinToString(), conversation)
}
