package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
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
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.PathText
import dev.ondt.zulix.ui.components.withTopicCheck
import dev.ondt.zulix.ui.compose.BoxPage
import dev.ondt.zulix.ui.compose.ComposeBox
import dev.ondt.zulix.ui.compose.EditBox
import dev.ondt.zulix.ui.compose.NoPostingNotice
import dev.ondt.zulix.ui.compose.composeTarget
import dev.ondt.zulix.ui.compose.obstacle
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.home.ConversationPath
import dev.ondt.zulix.ui.home.composeDirectNames
import dev.ondt.zulix.ui.home.conversationName
import dev.ondt.zulix.ui.home.nameStyle
import dev.ondt.zulix.ui.organizations.LocalWayBack
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.opensHeld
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
            { ConversationTitle(home, realm, viewModel.presence) },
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
                onClose = writing::close,
                Modifier.onSizeChanged { writing.recipientHeight = it.height },
            )
            DisposableEffect(writing) { onDispose { writing.recipientHeight = 0 } }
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
        title = { if (to == null) Text(stringResource(R.string.send_to_choose)) else ConversationTitle(to, realm, viewModel.presence) },
        writing.box,
        realm,
        to,
        obstacle,
        writingNotices(writing, realm, obstacle, hasOthers, isPartial = viewModel.narrow.isPartial && writing.showsRecipient, go),
        onSend = {
            writing.send(it)
            wayBack?.onDismiss?.invoke()
        },
        onCommand = writing::runCommand,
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

/**
 * Where the text goes, for a feed that doesn't say it (compose.hbs compose-recipient). Null [to] is still to be chosen. The gaps are
 * those around the pill of the text below, up to the edge of the button and not of its touch area.
 */
@Composable
private fun RecipientRow(to: Conversation?, realm: RealmState, onChange: () -> Unit, onClose: () -> Unit, modifier: Modifier) =
    // Touches reach as far without it, only the layout doesn't.
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        val colors = MaterialTheme.colorScheme
        // The cross is right above the button that sends.
        Row(
            modifier.fillMaxWidth().padding(start = 8.dp, top = 8.dp, end = 16.dp),
            Arrangement.SpaceBetween,
            Alignment.CenterVertically,
        ) {
            val height = ButtonDefaults.MinHeight
            OutlinedButton(
                onChange,
                // Not fully round: over several lines, that would cut into the text.
                ButtonDefaults.shapes(MaterialTheme.shapes.largeIncreased),
                Modifier.weight(1f, fill = false).opensHeld(to?.let(HasSheet::Talk)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = if (to == null) colors.primary else colors.onSurface),
                // The default one is too faint to show where the button is.
                border = ButtonDefaults.outlinedButtonBorder().copy(brush = SolidColor(colors.outline)),
                contentPadding = ButtonDefaults.contentPaddingFor(height, hasEndIcon = true),
            ) {
                val iconSize = ButtonDefaults.iconSizeFor(height)
                if (to == null) {
                    AppIcon(R.drawable.ic_symbol_forward, size = iconSize)
                    Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(height)))
                    Text(stringResource(R.string.send_to_choose), Modifier.weight(1f, fill = false))
                } else {
                    Recipient(to, realm, Modifier.weight(1f, fill = false))
                }
                Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(height)))
                AppIcon(R.drawable.ic_symbol_arrow_drop_down, size = iconSize, tint = colors.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            AppIconButton(R.drawable.ic_symbol_close, stringResource(R.string.compose_close), onClose, tint = colors.onSurfaceVariant)
        }
    }

/** A name of a few lines, with the icon of a group in its text as a channel's is. */
@Composable
private fun Recipient(to: Conversation, realm: RealmState, modifier: Modifier) {
    // Only the topic or the names are as bold as the rest of a button.
    val style = LocalTextStyle.current.copy(fontWeight = FontWeight.Normal)
    val names = conversationName(to, realm)
    if (to is Conversation.Direct && to.otherUserIds.size > 1) {
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        PathText("", names, spokenName = "", modifier, RECIPIENT_LINES, style, symbol = {
            AppIcon(R.drawable.ic_symbol_group, size = it, tint = color)
        })
    } else {
        ConversationPath(to, realm, modifier, RECIPIENT_LINES, style, names = names)
    }
}

private const val RECIPIENT_LINES = 3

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
internal fun composePlaceholder(conversation: Conversation, realm: RealmState): AnnotatedString {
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
