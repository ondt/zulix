package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.ReportType
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.ContainerTransform
import dev.ondt.zulix.ui.LocalContainerTransform
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.FullScreenDialog
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.home.loadingSemantics
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.textFieldColors
import dev.ondt.zulix.ui.widget.LocalWidgetHost
import dev.ondt.zulix.ui.widget.copyText

/** What you've filled in to report [message]. */
@Stable
class MessageReport(message: Message, val request: DialogRequest) {
    /** As it is now, or as it was last if it's gone. */
    var message by mutableStateOf(message)

    /** The key of a [ReportType]. The web app starts with this one. */
    var type by mutableStateOf("spam")
    val description = TextFieldState()

    /** Hidden at first: you may not want to see it again. */
    var showsMessage by mutableStateOf(false)

    val length: Int get() = description.text.trim().let { Character.codePointCount(it, 0, it.length) }
    val lacksExplanation: Boolean get() = type == ReportType.OTHER && length == 0
    val isTooLong: Boolean get() = length > ReportType.MAX_DESCRIPTION_LENGTH
    val canSubmit: Boolean get() = !lacksExplanation && !isTooLong && !request.isRunning && !request.isDone
}

/**
 * Reports a message to the moderators, as the web app's dialog (message_report.ts,
 * report_message_modal.hbs). It closes once the server has taken the report, and Notification
 * Bot then confirms it in a direct message.
 */
@Composable
fun ReportMessageDialog(report: MessageReport, viewModel: FeedViewModel, onDismiss: () -> Unit) {
    fun close() {
        report.request.close()
        onDismiss()
    }

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val realm = state?.realm ?: return
    val latest = state?.feed?.messages?.find { it.id == report.message.id }
    LaunchedEffect(latest) { if (latest != null) report.message = latest }
    LaunchedEffect(report.request.isDone) { if (report.request.isDone) close() }

    val widgets = remember(viewModel) { viewModel.widgets.readOnly() }
    CompositionLocalProvider(LocalWidgetHost provides widgets) {
        FullScreenDialog(::close) {
            ReportForm(
                report,
                realm,
                onSubmit = {
                    report.request.start { viewModel.report(report.message, report.type, report.description.text.trim().toString()) }
                },
                onClose = ::close,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReportForm(report: MessageReport, realm: RealmState, onSubmit: () -> Unit, onClose: () -> Unit) = Scaffold(
    topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.report_title)) },
            navigationIcon = { AppIconButton(R.drawable.ic_close, stringResource(R.string.cancel), onClose) },
            actions = {
                TextButton(onSubmit, enabled = report.canSubmit) {
                    if (report.request.isRunning) {
                        CircularProgressIndicator(Modifier.size(20.dp).loadingSemantics(), strokeWidth = 2.dp)
                    } else {
                        Text(stringResource(R.string.report_submit))
                    }
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = ZulixTheme.colors.navigation),
        )
    },
    containerColor = ZulixTheme.colors.background,
) { padding ->
    Column(
        Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Above what scrolls, so it's in view wherever you are.
        report.request.error?.let {
            Text(
                errorMessage(it),
                Modifier.fillMaxWidth().background(ZulixTheme.colors.errorBackground).padding(horizontal = 16.dp, vertical = 12.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                color = ZulixTheme.colors.error,
            )
        }
        Column(
            Modifier.verticalScroll(rememberScrollState()).widthIn(max = 640.dp).fillMaxWidth().padding(16.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.report_intro))
            Preview(report, realm)
            Column {
                Question(stringResource(R.string.report_type))
                Types(realm.messageRules.reportTypes, report.type) { report.type = it }
            }
            Explanation(report)
        }
    }
}

@Composable
private fun Question(text: String) = Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)

/** The conversation and the message, whose content shows when you ask for it. Nothing in it can be used. */
@Composable
private fun Preview(report: MessageReport, realm: RealmState) {
    val message = report.message
    val item = remember(message) { FeedItem.Posted(message, showSender = true) }
    val shape = RoundedCornerShape(8.dp)
    val time = Times.time(message.sentAt, LocalContentEnvironment.current.use24HourTime)
    val description = if (report.showsMessage) {
        stringResource(R.string.message_in_menu, message.senderName, time, copyText(message, realm))
    } else {
        "${message.senderName}, $time"
    }
    Column(
        Modifier.fillMaxWidth().clip(shape).background(messageBackground(item)).border(1.dp, ZulixTheme.colors.divider, shape),
    ) {
        RecipientHeader(message.conversation, Times.day(message.sentAt), realm, showChannel = true, onClick = null)
        Box(Modifier.clearAndSetSemantics { contentDescription = description }) {
            // The pictures' places belong to the row in the feed, for the image viewer.
            CompositionLocalProvider(LocalContainerTransform provides remember { ContainerTransform() }) {
                WholeMessage(
                    item,
                    realm.users[message.senderId],
                    realm.statusEmojiOf(message.senderId),
                    isContentHidden = !report.showsMessage,
                )
            }
            // Takes the taps.
            Box(Modifier.matchParentSize().pointerInput(Unit) {})
        }
        TextButton({ report.showsMessage = !report.showsMessage }, Modifier.align(Alignment.CenterHorizontally)) {
            Text(stringResource(if (report.showsMessage) R.string.report_hide_message else R.string.report_show_message))
        }
    }
}

@Composable
private fun Types(types: List<ReportType>, chosen: String, onChoose: (String) -> Unit) = Column(Modifier.selectableGroup()) {
    for (type in types) {
        val isSelected = type.key == chosen
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .selectable(isSelected, role = Role.RadioButton, onClick = { onChoose(type.key) }).padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(isSelected, onClick = null)
            Text(type.name, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Explanation(report: MessageReport) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val question = stringResource(R.string.report_description)
    Question(question)
    OutlinedTextField(
        report.description,
        Modifier.fillMaxWidth().semantics { contentDescription = question },
        readOnly = report.request.isRunning,
        isError = report.isTooLong,
        supportingText = {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(if (report.lacksExplanation) stringResource(R.string.report_needs_explanation) else "", Modifier.weight(1f))
                Text(stringResource(R.string.report_length, report.length, ReportType.MAX_DESCRIPTION_LENGTH))
            }
        },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 4, maxHeightInLines = 8),
        colors = textFieldColors(),
    )
}
