package dev.ondt.zulix.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.GifApi
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.compose.FileLink
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.model.AccountSettings
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.FileSource
import dev.ondt.zulix.ui.LocalPlace
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.LocalKeyboardTurn
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.UnfinishedForms
import dev.ondt.zulix.ui.components.pillFieldColor
import dev.ondt.zulix.ui.feed.EmojiChoices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Instant

/** What a view model holds for its message box, besides the text. */
@Stable
class MessageBoxParts(
    /** Who writes in it. */
    val account: AccountKey,
    val state: MessageBoxState,
    val settings: ComposeSettings,
    val suggestions: SuggestionData,
    val checks: MessageChecks,
    val emoji: EmojiChoices,
    /** Has the server format a message. */
    val preview: (String) -> ServerContent<MessageContent>,
    /** Has the server send a message to a conversation later. */
    val schedule: suspend (Conversation, String, Instant) -> Unit,
    val api: ZulipApi,
    val realm: StateFlow<RealmState?>,
    val gifs: GifApi,
    /** For what's typed in the box's sheets. */
    val forms: UnfinishedForms.OfAccount,
    /** Its failure is told as the text it's given says, if the screen is gone by then. */
    val newRequest: (Int) -> ServerRequest,
    /** You, rather than the app, changed the text, which is or is about to be blank or not. */
    val onWritten: (MessageText, isBlank: Boolean) -> Unit,
    /** Files left the text. It can take them back for a while. */
    val onFilesRemoved: (MessageText, RemovedFiles) -> Unit,
    /** For what goes on without the screen. */
    val scope: CoroutineScope,
)

/** Shows [parts]' box, or the preview of what's written in it. */
@Composable
internal fun MessageBoxOrPreview(
    text: MessageText,
    use: MessageBoxUse,
    parts: MessageBoxParts,
    realm: RealmState,
    /** Where the message goes, if that's known. */
    to: Conversation?,
    focus: FocusRequester,
    header: @Composable () -> Unit = {},
    notices: List<Notice> = emptyList(),
    /** Where the message goes, right above the text. */
    recipient: @Composable () -> Unit = {},
) {
    val state = parts.state
    val limit = realm.uploadLimit
    FollowFiles(text, limit) { parts.onFilesRemoved(text, it) }
    val addFiles = { files: List<FileSource> -> if (!use.isReadOnly) text.add(files, limit) }
    val headers = @Composable {
        header()
        val others = boxNotices(text, realm.maxUploadSize, { addFiles(listOf(it)) }, { text.retry(it, limit) }) { huge ->
            val conversion = PasteConversion(realm, huge.pasted, huge.html, text.field.writing, text.uploads.realmUrl)
            parts.scope.launch { text.paste(conversion.await() ?: huge.pasted) }
        }
        val email = parts.api.credentials.email
        // The others offer to change the text.
        Notices(
            notices + others.takeIf { !use.isReadOnly }.orEmpty() + listOfNotNull(callNotice(text, email, realm.calls.isGoogleInternal)),
        )
        recipient()
    }
    val keyboard = LocalSoftwareKeyboardController.current
    var goesOn by remember { mutableStateOf(false) }
    state.snippets?.let { picker ->
        SnippetSheet(
            picker,
            realm,
            parts,
            written = { text.copied(text.field.text) },
            onPick = {
                text.field.insertWord(text.withFiles(it))
                goesOn = true
            },
        ) { state.snippets = null }
    }
    state.gifs?.let { picker ->
        GifSheet(
            picker,
            onPick = {
                // Without words, as the web app has it.
                text.insertLines(FileLink("", it.url, isShown = false).markdown)
                goesOn = true
            },
        ) { state.gifs = null }
    }
    val resources = LocalResources.current
    val tools by parts.settings.tools.collectAsStateWithLifecycle()
    val enterSends by parts.settings.enterSends.collectAsStateWithLifecycle()
    MessageBox(
        text,
        use,
        state,
        parts.account,
        parts.settings,
        tools,
        entersSend = enterSends.isOn(realm.settings[AccountSettings.ENTER_SENDS]),
        realm,
        parts.suggestions,
        parts.checks,
        parts.emoji,
        focus,
        addFiles,
        onFindGif = {
            realm.gifs.source?.let { state.gifs = GifPicker(it, parts.gifs, realm.settings.language, parts.scope) }
        },
        newForm = { WidgetForm(it, parts.forms, to) },
        onCall = { isVoice -> addCall(text, isVoice, to, realm, parts, resources) },
        onWritten = { parts.onWritten(text, it) },
        header = headers,
    )
    if (goesOn) {
        val place = LocalPlace.current
        val window = LocalWindowInfo.current
        val turn = LocalKeyboardTurn.current
        LaunchedEffect(Unit) {
            place?.untilShown()
            turn.await(window)
            focus.requestFocus()
            keyboard?.show()
            goesOn = false
        }
    }
}

/** Why Send doesn't send yet, for TalkBack, or null if it does. */
@Composable
internal fun whyNotSendable(text: MessageText): String? = when {
    text.hasAllFiles -> null
    text.shownFiles.any { it.second.isUnderWay } -> stringResource(R.string.files_uploading_short)
    else -> stringResource(R.string.files_failed_short)
}

/** The box to write a new message in. */
@Composable
internal fun ComposeBox(
    text: MessageText,
    placeholder: AnnotatedString,
    title: @Composable () -> Unit,
    parts: MessageBoxParts,
    realm: RealmState,
    /** Null while that's still to be chosen. */
    to: Conversation?,
    /** What keeps the message from being sent. */
    obstacle: Obstacle?,
    /** What else there is to say about writing here. */
    notices: List<Notice>,
    /** Also empties the box. */
    onSend: (String) -> Unit,
    /** Does what the text says if it's a command, wherever the message would go. False if it's a message. */
    onCommand: (String) -> Boolean,
    drafts: Int,
    /** The messages for later that go here. */
    scheduled: Int,
    onOpen: (BoxPage) -> Unit,
    /** Asks where the message goes, and then, if it's for that, when to send it. */
    onSendTo: (forTime: Boolean) -> Unit,
    /** The sheet that asks where the message goes is open, and shows [ScheduleStep] after that. */
    isChoosing: Boolean,
    /** Something else has to be settled before that sheet can ask when to send it. */
    onNotReady: () -> Unit,
    /** Null while there's no draft to keep. */
    onStartNew: (() -> Unit)?,
    focus: FocusRequester,
    /** Where the message goes, if the screen doesn't say it. */
    recipient: (@Composable () -> Unit)? = null,
    /** A message is being fetched to quote here. */
    isQuoting: Boolean = false,
    /** Says what's missing for [to], where that's chosen on the screen and not in a sheet. */
    onIncomplete: (() -> Unit)? = null,
) {
    val state = parts.state
    val window = LocalWindowInfo.current
    val isScheduling = state.schedule?.isRunning == true
    fun send() = onSend(text.markdown.trim())

    fun schedule(at: Instant?) {
        val target = to ?: return
        val written = text.markdown.trim()
        val form = ScheduleForm(parts.newRequest(R.string.unseen_schedule)) { parts.schedule(target, written, it) }
        state.schedule = form
        if (at == null) form.isOpen = true else form.schedule(at)
    }

    fun isReadyTo(purpose: Purpose, at: Instant? = null): Boolean {
        val question = realm.everyoneQuestion(to, text.markdown, parts.checks, purpose, at)
        when {
            // Or it would go twice.
            isScheduling -> Unit

            // Also instead of scheduling it, as in the web app (compose.ts finish).
            purpose != Purpose.SAVE && onCommand(text.markdown.trim()) -> Unit

            to == null && onIncomplete != null -> onIncomplete()

            to == null -> onSendTo(purpose == Purpose.SCHEDULE && at == null)

            obstacle != null -> text.closed -= obstacle

            question != null -> text.question = question

            else -> return true
        }
        return false
    }

    fun scheduleAgain(at: Instant?) {
        if (realm.isComplete(text) && isReadyTo(Purpose.SCHEDULE, at)) schedule(at)
    }

    val checked = checkNotices(text, to, realm, parts.checks, obstacle)
    EveryoneDialog(text, realm) { question ->
        // It may have been changed since the question came.
        if (isScheduling || !realm.isComplete(text)) return@EveryoneDialog
        if (question.purpose == Purpose.SCHEDULE) return@EveryoneDialog schedule(question.at)
        state.closeTray()
        send()
    }
    val unscheduled = (text.notice as? BoxNotice.Unscheduled)?.let { notice ->
        unscheduledNotice(notice.at, isBusy = isScheduling, { text.notice = null }) { scheduleAgain(it) }
    }
    // Its sheet was closed meanwhile.
    val scheduling = if (isScheduling && state.schedule?.isOpen == false) {
        Notice(
            "scheduling",
            Notice.Kind.NEWS,
            R.drawable.ic_symbol_calendar_month,
            AnnotatedString(stringResource(R.string.scheduling)),
            isBusy = true,
        )
    } else {
        null
    }
    MessageBoxOrPreview(
        text,
        MessageBoxUse(
            label = placeholder.text,
            placeholder = placeholder,
            title = title,
            isReadyTo = ::isReadyTo,
            onSend = ::send,
            isSendable = text.field.text.isNotBlank() && !isScheduling,
            waitsFor = if (isScheduling) stringResource(R.string.scheduling) else obstacle?.let { stringResource(it.text) },
            drafts = drafts,
            onPreview = { parts.state.preview = parts.preview(text.previewed) },
            onOpen = onOpen,
            onSchedule = { schedule(null) },
            onSendTo = { onSendTo(false) },
            onStartNew = onStartNew,
            onScheduleFor = { scheduleAgain(it) },
        ),
        parts,
        realm,
        to,
        focus,
        header = {
            if (scheduled > 0 && !state.expansion.hasPage) ScheduledHere(scheduled) { onOpen(BoxPage.SCHEDULED) }
            if (isQuoting) QuotingNotice()
        },
        notices = notices + checked + listOfNotNull(unscheduled ?: scheduling),
        // Expanded, the title says it.
        recipient = { if (!state.expansion.hasPage) recipient?.invoke() },
    )
    state.schedule?.let { form ->
        LaunchedEffect(form, form.isDone, form.error) {
            // It explains what went wrong, and has other times to choose.
            if (form.error != null && !form.isOpen) {
                // Never over something else that's open.
                snapshotFlow { window.isWindowFocused }.first { it }
                form.isOpen = true
            }
            if (form.isDone && !form.isOpen) state.schedule = null
        }
    }
    if (state.asksForTime) {
        LaunchedEffect(Unit) {
            state.asksForTime = false
            if (isReadyTo(Purpose.SCHEDULE)) schedule(null) else onNotReady()
        }
    }
    if (!isChoosing) ScheduleStep(parts)
}

/** The sheet that asks when to send the message, if it's open: on its own, or after the one that asks where it goes. */
@Composable
internal fun ScheduleStep(parts: MessageBoxParts) {
    val state = parts.state
    val form = state.schedule?.takeIf { it.isOpen } ?: return
    ScheduleSheet(form, parts.settings.lastScheduled(parts.account)) {
        form.isOpen = false
        if (!form.isRunning) state.schedule = null
    }
}

/**
 * In place of the box where you may not write. Like the web app's disabled reply button, with the [reason] it gives in a
 * tooltip. What you wrote before is still in the drafts, and in the box once you may write again.
 */
@Composable
fun NoPostingNotice(reason: String, draftCount: Int, onViewDrafts: () -> Unit, onLearnMore: (() -> Unit)? = null) = Column(
    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).navigationBarsPadding().padding(8.dp)
        // As the pill of the text.
        .background(pillFieldColor(isActive = false), RoundedCornerShape(28.dp)).padding(start = 20.dp, end = 12.dp),
) {
    val drafts = @Composable { if (draftCount > 0) TextAction(stringResource(R.string.tool_drafts, draftCount), onViewDrafts) }
    Row(Modifier.heightIn(min = 56.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        AppIcon(R.drawable.ic_symbol_lock, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            reason,
            Modifier.weight(1f).padding(vertical = 8.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (onLearnMore == null) drafts()
    }
    if (onLearnMore != null) {
        FlowRow(Modifier.fillMaxWidth(), Arrangement.End) {
            drafts()
            TextAction(stringResource(R.string.learn_more), onLearnMore)
        }
    }
}

@Composable
private fun QuotingNotice() = Text(
    stringResource(R.string.quoting),
    Modifier.padding(start = 28.dp, top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.bodySmall,
)
