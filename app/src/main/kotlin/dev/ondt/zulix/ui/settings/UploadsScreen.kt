package dev.ondt.zulix.ui.settings

import android.text.format.Formatter
import android.webkit.MimeTypeMap
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ApiAttachment
import dev.ondt.zulix.core.api.ApiAttachments
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.FileDownloads
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.EmptyMessage
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.ServerContentView
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.emptyItem
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.itemBelowEmpty
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetCloser
import dev.ondt.zulix.ui.components.rememberSheetLeaver
import dev.ondt.zulix.ui.compose.iconOf
import dev.ondt.zulix.ui.content.FileAction
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.file
import dev.ondt.zulix.ui.toMessage
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject

private const val MIB = 1024L * 1024

@HiltViewModel
class UploadsViewModel @Inject constructor(shown: ShownLogin, private val failures: UnseenFailures) : ViewModel() {
    private val login = shown.get()
    private val session = login.session
    val realm: StateFlow<RealmState?> = session.state
    val files = ServerContent(viewModelScope, session.status) { session.api.attachments() }

    /** Of the question, if it's open. */
    var deleting by mutableStateOf(failures.request(viewModelScope, session, R.string.unseen_upload_delete))
        private set

    /** Looks for where a message is. */
    var finding by mutableStateOf(failures.request(viewModelScope, session, R.string.unseen_upload_message))
        private set

    /** Where to go, once that's known. */
    var found by mutableStateOf<Screen?>(null)
        private set

    /** Those that the open file is in, once you ask for them. */
    var messages by mutableStateOf<FileMessages?>(null)
        private set

    init {
        viewModelScope.launch { session.uploadsChanged.collect { if (files.isAnswered) files.load() } }
    }

    fun delete(file: ApiAttachment) = deleting.start {
        session.api.deleteAttachment(file.id)
        files.load()
    }

    fun find(messageId: Long) {
        val self = realm.value?.selfUserId ?: return
        val asked = finding
        asked.start {
            val place = session.savedPlace(messageId) ?: session.api.message(messageId).place(self)
            // Its sheet may be closed by now, and another file's open.
            if (finding === asked) found = place.conversation.toMessage(messageId)
        }
    }

    /** Finds out about the messages that [file] is in, unless that's under way. */
    fun lookUp(file: ApiAttachment) {
        if (messages == null) messages = FileMessages(file.messageIds, session, login.account.userId, viewModelScope)
    }

    fun closeMessages() {
        messages?.close()
        messages = null
    }

    fun closeQuestion() {
        deleting.close()
        deleting = failures.request(viewModelScope, session, R.string.unseen_upload_delete)
    }

    fun closeFile() {
        finding.close()
        finding = failures.request(viewModelScope, session, R.string.unseen_upload_message)
        found = null
        closeMessages()
    }
}

private enum class UploadOrder(@param:StringRes val label: Int, val order: Comparator<ApiAttachment>) {
    NEWEST(R.string.uploads_sort_newest, compareByDescending { it.createdAt }),
    NAME(R.string.uploads_sort_name, compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }),
    SIZE(R.string.uploads_sort_size, compareByDescending { it.size }),
}

/** The files you uploaded, wherever they are: to open them or their messages, and to delete them. */
@Composable
fun UploadsScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit, viewModel: UploadsViewModel = hiltViewModel()) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val filter = rememberTextFieldState()
    val query = filter.text.trim().toString()
    var order by rememberSaveable { mutableStateOf(UploadOrder.NEWEST) }
    var openedId by rememberSaveable { mutableStateOf<Int?>(null) }
    var deletedId by rememberSaveable { mutableStateOf<Int?>(null) }
    val all = viewModel.files.value
    ListPage(stringResource(R.string.uploads), onBack, filter) {
        if (all == null) {
            item(key = "loading") {
                ServerContentView(viewModel.files, Modifier.fillParentMaxSize(), stringResource(R.string.uploads_failed)) {}
            }
        } else {
            files(all, realm, order, { order = it }, query, { ListFilterField(filter, stringResource(R.string.uploads_filter)) }) {
                openedId = it.id
            }
        }
    }
    all?.attachments?.find { it.id == openedId }?.let { file ->
        FileSheet(file, realm, viewModel, onNavigate, { deletedId = file.id }) {
            openedId = null
            viewModel.closeFile()
        }
    }
    all?.attachments?.find { it.id == deletedId }?.let { file ->
        DeleteQuestion(file, viewModel) {
            deletedId = null
            viewModel.closeQuestion()
        }
    }
    LaunchedEffect(viewModel.deleting.isDone) {
        if (viewModel.deleting.isDone) {
            deletedId = null
            viewModel.closeQuestion()
        }
    }
}

private fun LazyListScope.files(
    all: ApiAttachments,
    realm: RealmState?,
    order: UploadOrder,
    onOrder: (UploadOrder) -> Unit,
    query: String,
    filter: @Composable () -> Unit,
    onOpen: (ApiAttachment) -> Unit,
) {
    if (all.attachments.isEmpty()) {
        emptyItem { EmptyMessage(R.drawable.ic_symbol_attach_file, stringResource(R.string.uploads_none)) }
        return
    }
    val shown = all.attachments.filter { it.name.contains(query, ignoreCase = true) }.sortedWith(order.order)
    if (all.attachments.size >= FILTERED_FROM) item(key = "filter") { filter() }
    item(key = "order") {
        Group {
            DialogChoiceRow(
                stringResource(R.string.uploads_sort),
                order,
                UploadOrder.entries,
                { stringResource(it.label) },
                onOrder,
            )
        }
    }
    groupItems(shown, key = { it.id }, contentType = { "file" }, modifier = { Modifier.animateItem() }) { file, shapes ->
        GroupRow(
            onClick = { onOpen(file) },
            onLongClick = { onOpen(file) },
            onLongClickLabel = stringResource(R.string.more_options),
            shapes = shapes,
            lead = { AppIcon(file.icon) },
            below = { Text(dateOf(file)) },
            end = {
                Column(horizontalAlignment = Alignment.End) {
                    Value(sizeOf(file.size), MaterialTheme.typography.bodyLarge)
                    unused(file)?.let { Muted(it) }
                }
            },
        ) { Text(file.name) }
    }
    if (shown.isEmpty()) emptyItem(isAtTop = true) { NoMatches() }
    val quota = realm?.accountRules?.uploadQuota?.takeIf { realm.users[realm.selfUserId]?.role != User.ROLE_GUEST }
    if (quota != null) {
        itemBelowEmpty(key = "quota") {
            GroupNote(
                stringResource(R.string.uploads_quota, sizeOf(all.spaceUsed), sizeOf(quota * MIB)),
                // Under what's centered, it is too.
                textAlign = TextAlign.Center.takeIf { shown.isEmpty() },
            )
        }
    }
}

private val ApiAttachment.icon: Int
    get() {
        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
        return if (type?.startsWith("image/") == true) R.drawable.ic_symbol_image else iconOf(type)
    }

@Composable
private fun sizeOf(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

@Composable
private fun dateOf(file: ApiAttachment) = Times.recentDate(Times.day(Instant.ofEpochSecond(file.createdAt)), withYear = true)

@Composable
private fun unused(file: ApiAttachment) = if (file.messageIds.isEmpty()) stringResource(R.string.uploads_unused) else null

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileSheet(
    file: ApiAttachment,
    realm: RealmState?,
    viewModel: UploadsViewModel,
    onNavigate: (Screen) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) = AppBottomSheet(onDismiss, rememberFullSheetState(), title = file.name) {
    val environment = LocalContentEnvironment.current
    val close = rememberSheetCloser()
    val goTo = rememberSheetLeaver()
    val finding = viewModel.finding
    val found = viewModel.found
    var showsMessages by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(found) { if (found != null) goTo { onNavigate(found) } }
    val link = "/user_uploads/${file.path}"
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).fillMaxWidth().padding(bottom = 4.dp)) {
        SheetTitle(file.name)
        val facts = listOfNotNull(sizeOf(file.size), dateOf(file), unused(file))
        Text(facts.joinToString("\n"), Modifier.padding(horizontal = SheetMargin).padding(bottom = 12.dp))
        Group {
            GroupRow(
                stringResource(R.string.uploads_open),
                onClick = { close { environment.onOpenLink(link) } },
                icon = R.drawable.ic_symbol_open_in_new,
            )
            val count = file.messageIds.size
            if (count == 1) {
                GroupRow(
                    stringResource(R.string.uploads_message),
                    onClick = { viewModel.find(file.messageIds.single()) },
                    icon = R.drawable.ic_symbol_chat,
                    isEnabled = !finding.isRunning,
                )
            } else if (count > 1) {
                GroupRow(
                    pluralStringResource(R.plurals.uploads_messages, count, count),
                    onClick = { showsMessages = true },
                    icon = R.drawable.ic_symbol_chat,
                )
            }
        }
        finding.error?.let { RequestError(errorMessage(it), Modifier.padding(horizontal = SheetMargin).padding(bottom = 12.dp)) }
        Group {
            val held = environment.file(link, file.name)
            if (FileDownloads.canSave) {
                GroupRow(
                    stringResource(R.string.file_save),
                    onClick = { close { environment.onFile(held, FileAction.SAVE) } },
                    icon = R.drawable.ic_symbol_download,
                )
            }
            GroupRow(
                stringResource(R.string.file_share),
                onClick = { close { environment.onFile(held, FileAction.SHARE) } },
                icon = R.drawable.ic_symbol_share,
            )
            GroupRow(
                stringResource(R.string.delete),
                onClick = { close(onDelete) },
                icon = R.drawable.ic_symbol_delete,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
    if (showsMessages && realm != null) {
        LaunchedEffect(Unit) { viewModel.lookUp(file) }
        FileMessagesSheet(viewModel.messages, realm, onNavigate) {
            showsMessages = false
            viewModel.closeMessages()
        }
    }
}

@Composable
private fun DeleteQuestion(file: ApiAttachment, viewModel: UploadsViewModel, onDismiss: () -> Unit) = QuestionDialog(
    Question.DELETE_UPLOAD,
    stringResource(R.string.uploads_delete_title),
    stringResource(R.string.delete),
    { viewModel.delete(file) },
    onDismiss,
    isDestructive = true,
    isBusy = viewModel.deleting.isRunning,
    hasFailed = viewModel.deleting.error != null,
) {
    val text = if (file.messageIds.isEmpty()) R.string.uploads_delete_text_unused else R.string.uploads_delete_text
    Text(stringResource(text, file.name))
    viewModel.deleting.error?.let { RequestError(errorMessage(it)) }
}
