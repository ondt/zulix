package dev.ondt.zulix.ui.home

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.RESOLVED_TOPIC_PREFIX
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.isResolved
import dev.ondt.zulix.core.recent.directNames
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canMoveOutOf
import dev.ondt.zulix.core.session.canMoveWithin
import dev.ondt.zulix.core.session.canResolveTopics
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.ChoiceGroup
import dev.ondt.zulix.ui.components.PlainRow
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.rememberCopy
import dev.ondt.zulix.ui.components.rememberNotYet
import dev.ondt.zulix.ui.components.rememberSheetCloser
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.components.withTopicCheck
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

/**
 * The web app's topic menu (left_sidebar_topic_actions_popover.hbs), from a long press on a topic in a
 * list: its visibility, then what else can be done with it. For a direct message, only marking it read.
 * [link] is the topic's address, if it has one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TopicSheet(
    conversation: Conversation,
    realm: RealmState,
    link: String?,
    sheet: SheetState,
    onVisibility: (Conversation.Topic, TopicVisibility) -> Unit,
    onMarkRead: () -> Unit,
    onNavigate: (Screen) -> Unit,
    onDismiss: () -> Unit,
    viewModel: TopicSheetViewModel = hiltViewModel(),
) {
    val scope = rememberCoroutineScope()
    val copy = rememberCopy(R.string.link_copied)
    val notYet = rememberNotYet()
    fun close(then: suspend () -> Unit = {}) {
        scope.launch {
            then()
            sheet.hide()
            onDismiss()
        }
    }
    val topic = conversation as? Conversation.Topic
    val channel = topic?.let { realm.channel(it.channelId) }
    val isOpen = channel?.isArchived == false
    // As it opened. The rows below would move as you go to touch them.
    val hasUnread = remember(conversation) { realm.unreads.count(conversation) > 0 }
    AppBottomSheet(onDismiss, sheet) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            SheetTitle { modifier ->
                val style = MaterialTheme.typography.titleLarge
                ConversationPath(conversation, realm, modifier, maxLines = 5, style, names = conversationName(conversation, realm))
            }
            // The web app's switcher; Unmute only where it means something, as there. Since Zulip 7.0.
            if (topic != null && isOpen && topic.channelId in realm.channels && realm.featureLevel >= 170) {
                val visibility = realm.visibility(topic)
                val choices = listOfNotNull(
                    TopicVisibility.MUTED,
                    TopicVisibility.INHERIT,
                    TopicVisibility.UNMUTED.takeIf { channel.isMuted || visibility == TopicVisibility.UNMUTED },
                    TopicVisibility.FOLLOWED,
                )
                Column(Modifier.padding(horizontal = SheetMargin)) {
                    ChoiceGroup(
                        choices.map { it to stringResource(it.label) },
                        visibility,
                        { onVisibility(topic, it) },
                        icon = { it.symbol },
                    )
                }
            }
            Column(Modifier.padding(top = 8.dp, bottom = 8.dp)) {
                if (hasUnread) {
                    PlainRow(
                        stringResource(R.string.mark_all_read),
                        { close(then = { onMarkRead() }) },
                        icon = R.drawable.ic_symbol_mark_chat_read,
                    )
                }
                if (topic != null) {
                    TopicActions(topic, realm, link, viewModel, onNavigate, notYet) {
                        copy(it)
                        close()
                    }
                }
            }
        }
    }
}

// TODO: build what only says it isn't available yet: a topic's links and unstarring all of its messages. The web
//  app hides them where there's nothing to show or unstar.

/** The most used first, as the sheet may open only half way and hide the last ones. */
@Composable
private fun TopicActions(
    topic: Conversation.Topic,
    realm: RealmState,
    link: String?,
    viewModel: TopicSheetViewModel,
    onNavigate: (Screen) -> Unit,
    notYet: () -> Unit,
    onCopy: (String) -> Unit,
) {
    val close = rememberSheetCloser()
    val channel = realm.channel(topic.channelId)
    var isExplaining by rememberSaveable { mutableStateOf(false) }
    // The sheet goes first: a feed opens anew under the topic's new name, and would take the sheet with it at once.
    val toggle = { close { viewModel.setResolved(topic, !topic.isResolved) } }
    // The web app offers it for any topic but the general chat, which has no name to put the check on.
    if (channel != null && realm.canResolveTopics(channel) && topic.topic.isNotEmpty()) {
        PlainRow(
            stringResource(if (topic.isResolved) R.string.topic_unresolve else R.string.topic_resolve),
            { if (topic.isResolved) toggle() else isExplaining = true },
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
        PlainRow(
            stringResource(if (isRename) R.string.topic_rename else R.string.topic_move),
            { close { onNavigate(Screen.MoveMessages(topic, isRename = isRename)) } },
            icon = if (isRename) R.drawable.ic_symbol_edit else R.drawable.ic_symbol_sync_alt,
        )
    }
    if (link != null) {
        PlainRow(
            stringResource(R.string.copy_link_to_topic),
            { onCopy(link) },
            icon = R.drawable.ic_symbol_link,
        )
    }
    PlainRow(stringResource(R.string.topic_view_links), notYet, icon = R.drawable.ic_symbol_dataset_linked)
    if (realm.starred.isNotEmpty()) PlainRow(stringResource(R.string.topic_unstar_all), notYet, icon = R.drawable.ic_symbol_star)
}

/** What the server calls the explanation of resolving, which shows before the first time (onboarding_steps.py). */
private const val STEP_RESOLVE = "intro_resolve_topic"

/** What the sheet does to a topic, wherever it opens. It's closed by the time the server answers. */
@HiltViewModel
internal class TopicSheetViewModel @Inject constructor(shown: ShownLogin, private val unseenFailures: UnseenFailures) : ViewModel() {
    private val session = shown.get().session

    fun setResolved(topic: Conversation.Topic, resolved: Boolean) {
        val failure = if (resolved) R.string.unseen_resolve else R.string.unseen_unresolve
        val request = unseenFailures.request(viewModelScope, session, failure)
        request.close()
        request.start { session.moves.setResolved(topic, resolved) }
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
    is Conversation.Direct -> AnnotatedString(realm.directNames(conversation).joinToString(", "))
}

@get:DrawableRes
internal val TopicVisibility.symbol get() = when (this) {
    TopicVisibility.MUTED -> R.drawable.ic_mute
    TopicVisibility.UNMUTED -> R.drawable.ic_unmute
    TopicVisibility.INHERIT -> R.drawable.ic_inherit
    TopicVisibility.FOLLOWED -> R.drawable.ic_follow
}

private val TopicVisibility.label get() = when (this) {
    TopicVisibility.MUTED -> R.string.topic_visibility_mute
    TopicVisibility.INHERIT -> R.string.topic_visibility_default
    TopicVisibility.UNMUTED -> R.string.topic_visibility_unmute
    TopicVisibility.FOLLOWED -> R.string.topic_visibility_follow
}
