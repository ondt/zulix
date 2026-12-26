package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.DirectProblem
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canWriteIn
import dev.ondt.zulix.core.session.directProblem
import dev.ondt.zulix.ui.LocalPlace
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.ChannelSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.components.withTopicCheck
import dev.ondt.zulix.ui.compose.BoxPage
import dev.ondt.zulix.ui.compose.ComposeBox
import dev.ondt.zulix.ui.compose.EditBox
import dev.ondt.zulix.ui.compose.MessageBoxState
import dev.ondt.zulix.ui.compose.NoPostingNotice
import dev.ondt.zulix.ui.compose.composeTarget
import dev.ondt.zulix.ui.compose.obstacle
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.home.ChannelTaps
import dev.ondt.zulix.ui.home.ConversationPath
import dev.ondt.zulix.ui.home.ConversationSheet
import dev.ondt.zulix.ui.home.HeldConversation
import dev.ondt.zulix.ui.home.composeDirectNames
import dev.ondt.zulix.ui.home.nameStyle
import dev.ondt.zulix.ui.organizations.LocalWayBack
import dev.ondt.zulix.ui.toScreen
import kotlinx.coroutines.flow.first

/** The box below a feed: to write a message, or to edit one of yours. */
@Composable
internal fun FeedBox(
    viewModel: FeedViewModel,
    realm: RealmState,
    /** Whether the feed's own conversation surely has no messages. */
    isKnownEmpty: Boolean,
    /** Whether the feed has messages that aren't in the conversation written to. */
    hasOthers: Boolean,
    onNavigate: (Screen) -> Unit,
    /** Whether the box is to open the keyboard. */
    takesFocus: Boolean,
    onTakesFocus: (Boolean) -> Unit,
) {
    val writing = viewModel.writing
    val edit by viewModel.edit.collectAsStateWithLifecycle()
    val drafts by writing.draftCount.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    val current = edit
    val home = viewModel.conversation
    val to = writing.to
    HeldSheet(writing.box.state, realm, onNavigate)
    val open = { page: BoxPage ->
        onNavigate(
            when (page) {
                BoxPage.DRAFTS -> Screen.Drafts(if (current == null) to else home)
                BoxPage.SCHEDULED -> Screen.Scheduled
                BoxPage.HELP -> Screen.FormattingHelp
            },
        )
    }
    if (current != null && home != null) {
        // What was being written shows again after it.
        EditBox(
            current,
            remember(current.id, current.source) { viewModel.editText(current) },
            realm,
            { ConversationTitle(home, realm) },
            writing.box,
            drafts,
            listOfNotNull(behindEditNotice(writing.text)),
            open,
            takeFocus = { viewModel.takeEditFocus(current) },
            onSave = { viewModel.saveEdit(current, it) },
            onCancel = { viewModel.cancelEdit(current) },
            onRetry = { viewModel.retryEdit(current) },
        )
        return
    }
    val go = to?.let { { onNavigate(it.toScreen()) } }
    val recipient: (@Composable () -> Unit)? = if (writing.showsRecipient) {
        {
            RecipientRow(
                to,
                realm,
                onChange = { writing.chooseRecipient() },
                onGo = go,
                onClose = writing::close,
            )
        }
    } else {
        null
    }
    val isEmpty = to == home && isKnownEmpty
    if (to != null && !realm.canWriteIn(to, isEmpty)) {
        val problem = (to as? Conversation.Direct)?.let { realm.directProblem(it, isEmpty) }
        Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
            recipient?.invoke()
            val help = LocalContentEnvironment.current.onOpenLink
            val isRule = problem == DirectProblem.DISABLED || problem == DirectProblem.NOBODY_MAY || problem == DirectProblem.MAY_NOT_START
            NoPostingNotice(
                stringResource(problem?.text ?: R.string.cannot_post),
                drafts,
                onViewDrafts = { open(BoxPage.DRAFTS) },
                onLearnMore = { help("/help/restrict-direct-messages") }.takeIf { isRule },
            )
        }
        LaunchedEffect(takesFocus) { onTakesFocus(false) }
        LaunchedEffect(writing.box.state.asksForTime) { if (writing.box.state.asksForTime) writing.stopAsking() }
        return
    }
    val wayBack = LocalWayBack.current
    val obstacle = realm.obstacle(to, writing.text.markdown, isEmpty)
    val isQuoting by writing.isQuoting.collectAsStateWithLifecycle()
    ComposeBox(
        writing.text,
        if (to == null) AnnotatedString(stringResource(R.string.compose_placeholder_unknown)) else composePlaceholder(to, realm),
        title = { if (to == null) Text(stringResource(R.string.send_to_choose)) else ConversationTitle(to, realm) },
        writing.box,
        realm,
        to,
        obstacle,
        writingNotices(writing, realm, obstacle, hasOthers, isPartial = viewModel.narrow.isPartial && writing.showsRecipient, go),
        onSend = {
            writing.send(it)
            wayBack?.onDismiss?.invoke()
        },
        drafts,
        remember(realm.scheduledMessages, to) { if (to == null) 0 else realm.scheduledIn(to).size },
        open,
        onSendTo = { writing.chooseRecipient(channelId = null, forTime = it) },
        isChoosing = writing.sendTo?.goesOn == true,
        onNotReady = writing::stopAsking,
        onStartNew = {
            writing.startNew()
            onTakesFocus(true)
        }.takeIf { writing.canStartNew() },
        focus = focus,
        recipient = recipient,
        isQuoting = isQuoting,
    )
    if (takesFocus && writing.sendTo == null) {
        val keyboard = LocalSoftwareKeyboardController.current
        val window = LocalWindowInfo.current
        val place = LocalPlace.current
        LaunchedEffect(Unit) {
            place?.untilShown()
            // A card or sheet that just closed has the keyboard until its window is gone.
            snapshotFlow { window.isWindowFocused }.first { it }
            focus.requestFocus()
            keyboard?.show()
            onTakesFocus(false)
        }
    }
}

/** The sheet of a channel or topic held among the suggestions. The message is as it was after it, with the keyboard if that was open. */
@Composable
private fun HeldSheet(state: MessageBoxState, realm: RealmState, onNavigate: (Screen) -> Unit) {
    val place = LocalPlace.current
    var returnsToKeyboard by remember { mutableStateOf(false) }
    state.held?.let { held ->
        val onDismiss = {
            returnsToKeyboard = held.hadKeyboard
            state.held = null
        }
        if (held.topic == null) {
            ChannelSheet(held.channelId, realm, onNavigate, onDismiss, views = ChannelTaps.views)
        } else {
            val topic = Conversation.Topic(held.channelId, held.topic)
            ConversationSheet(HeldConversation(topic, messageId = null), realm, onNavigate, onDismiss)
        }
    }
    if (returnsToKeyboard) {
        val keyboard = LocalSoftwareKeyboardController.current
        val window = LocalWindowInfo.current
        LaunchedEffect(Unit) {
            snapshotFlow { window.isWindowFocused }.first { it }
            // Not where the sheet led to.
            if (place?.isShown != false) keyboard?.show()
            returnsToKeyboard = false
        }
    }
}

/** Where the text goes, for a feed that doesn't say it (compose.hbs compose-recipient). Null [to] is still to be chosen. */
@Composable
private fun RecipientRow(to: Conversation?, realm: RealmState, onChange: () -> Unit, onGo: (() -> Unit)?, onClose: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(start = 12.dp, top = if (isLargeFont()) 8.dp else 0.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val colors = MaterialTheme.colorScheme
    AssistChip(
        onChange,
        label = {
            Box(Modifier.padding(vertical = 4.dp)) {
                if (to == null) {
                    Text(stringResource(R.string.send_to_choose))
                } else {
                    // A second line only where large text leaves no room for the topic in the first.
                    ConversationPath(to, realm, maxLines = if (isLargeFont()) 2 else 1, style = MaterialTheme.typography.labelLarge)
                }
            }
        },
        Modifier.weight(1f, fill = false).semantics { onClick(null) { false } },
        leadingIcon = if (to == null) ({ AppIcon(R.drawable.ic_symbol_forward, size = AssistChipDefaults.IconSize) }) else null,
        trailingIcon = {
            AppIcon(R.drawable.ic_symbol_arrow_drop_down, size = AssistChipDefaults.IconSize, tint = colors.onSurfaceVariant)
        },
    )
    Spacer(Modifier.weight(0.01f))
    if (onGo != null) {
        AppIconButton(R.drawable.ic_symbol_arrow_forward, stringResource(R.string.compose_go), onGo, tint = colors.onSurfaceVariant)
    }
    AppIconButton(R.drawable.ic_symbol_close, stringResource(R.string.compose_close), onClose, tint = colors.onSurfaceVariant)
}

/** In the web app's words. */
private val DirectProblem.text: Int
    get() = when (this) {
        DirectProblem.DISABLED -> R.string.direct_disabled
        DirectProblem.NOBODY_MAY -> R.string.direct_nobody_may
        DirectProblem.MAY_NOT_START -> R.string.direct_may_not_start
        DirectProblem.TO_DELETED -> R.string.direct_to_deleted
        DirectProblem.TO_DEACTIVATED -> R.string.direct_to_deactivated
    }

/**
 * "Message #design > general chat", with the empty topic's name in italics like everywhere else.
 * To one other person with a status text, "Message Aaron (In a meeting)", to several "Message
 * Aaron, Bea, and Cleo" (see [composeDirectNames]), and to
 * yourself "Write yourself a note", as the web app's compose_ui.ts compute_placeholder_text.
 */
@Composable
private fun composePlaceholder(conversation: Conversation, realm: RealmState): AnnotatedString {
    if (conversation is Conversation.Direct && conversation.otherUserIds.isEmpty()) {
        return AnnotatedString(stringResource(R.string.compose_placeholder_self))
    }
    val status = (conversation as? Conversation.Direct)?.otherUserIds?.singleOrNull()?.let(realm::statusText).orEmpty()
    val target = if (conversation is Conversation.Direct) composeDirectNames(conversation, realm) else composeTarget(conversation, realm)
    val text = if (status.isNotEmpty()) {
        stringResource(R.string.compose_placeholder_status, target, status)
    } else {
        stringResource(R.string.compose_placeholder, target)
    }
    val style = conversation.nameStyle ?: return text.withTopicCheck((conversation as? Conversation.Topic)?.topic)
    val start = text.lastIndexOf(realm.emptyTopicName).takeIf { it >= 0 } ?: return AnnotatedString(text)
    return AnnotatedString(text, listOf(AnnotatedString.Range(SpanStyle(fontStyle = style), start, start + realm.emptyTopicName.length)))
}
