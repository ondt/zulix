package dev.ondt.zulix.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.data.AccountStore
import dev.ondt.zulix.data.DraftStores
import dev.ondt.zulix.data.OrganizationList
import dev.ondt.zulix.data.organizationName
import dev.ondt.zulix.data.transfer.DataExport
import dev.ondt.zulix.data.transfer.DataImport
import dev.ondt.zulix.data.transfer.FileProblem
import dev.ondt.zulix.data.transfer.FileProblemException
import dev.ondt.zulix.data.transfer.NoRoomException
import dev.ondt.zulix.data.transfer.ReadyImport
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.ConfirmDialog
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.JoinedFields
import dev.ondt.zulix.ui.components.NoSidePadding
import dev.ondt.zulix.ui.components.PlainSwitch
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.SecretField
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.compose.FormButtons
import dev.ondt.zulix.ui.compose.SheetForm
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

/** What the passwords for files need at least, as new ones do on Zulip servers. */
private const val SHORTEST_PASSWORD = 12

@HiltViewModel
class DataExportViewModel @Inject constructor(private val export: DataExport) : ViewModel() {
    // Here and not in what Android saves of the screen, so they never get to the disk.
    val password = TextFieldState()
    val repeated = TextFieldState()

    var isEncrypted by mutableStateOf(true)

    var isOpen by mutableStateOf(false)
        private set
    var isDone by mutableStateOf(false)
        private set

    @get:StringRes
    var error by mutableStateOf<Int?>(null)
        private set

    private var job by mutableStateOf<Job?>(null)
    val isRunning get() = job != null

    private val isShort get() = password.text.length < SHORTEST_PASSWORD
    private val differs get() = !password.text.contentEquals(repeated.text)
    val canExport get() = !isEncrypted || (!isShort && !differs)

    // Whether someone was done with the field once. Before that, a password that's still being typed isn't wrong.
    var hasLeftPassword by mutableStateOf(false)
    var hasLeftRepeated by mutableStateOf(false)

    val showsShort get() = isShort && hasLeftPassword && password.text.isNotEmpty()

    /** Also as soon as it's as long as the password, as more letters can't make it right. One problem at a time. */
    val showsDiffers
        get() = differs && !showsShort && repeated.text.isNotEmpty() && (hasLeftRepeated || repeated.text.length >= password.text.length)

    fun open() {
        isOpen = true
        isDone = false
        isEncrypted = true
    }

    fun write(file: Uri?) {
        if (file == null || isRunning) return
        if (!isOpen || !canExport) {
            // Android ended the app while the file was chosen, and the password with it.
            viewModelScope.launch { export.discardEmpty(file) }
            isOpen = true
            error = R.string.export_interrupted
            return
        }
        error = null
        job = viewModelScope.launch {
            try {
                export.write(file, if (isEncrypted) password.text.toString() else null)
                isDone = true
            } catch (_: IOException) {
                error = R.string.export_failed
            } catch (_: FileProblemException) {
                error = R.string.transfer_no_memory
            } finally {
                job = null
            }
        }
    }

    fun close() {
        job?.cancel()
        isOpen = false
        error = null
        password.clearText()
        repeated.clearText()
        hasLeftPassword = false
        hasLeftRepeated = false
    }
}

@HiltViewModel
class DataImportViewModel @Inject constructor(
    private val import: DataImport,
    private val accounts: AccountStore,
    private val drafts: DraftStores,
) : ViewModel() {
    // As in DataExportViewModel.
    val password = TextFieldState()

    /** What the chosen file is called, or empty if that isn't known. Null while there's none that needs a password. */
    var fileName by mutableStateOf<String?>(null)
        private set

    /** Asks whether to go on, with what's lost by it: [drafts] of [isReplacing] logins. */
    class Replacing(val ready: ReadyImport, val isReplacing: Boolean, val drafts: Int)

    var replacing by mutableStateOf<Replacing?>(null)
        private set

    @get:StringRes
    var error by mutableStateOf<Int?>(null)
        private set

    /** Whether another password can't help. */
    var isHopeless by mutableStateOf(false)
        private set

    private var file: Uri? = null
    private var job by mutableStateOf<Job?>(null)
    val isRunning get() = job != null

    /** From here on it can't be stopped. */
    private var isReplacing = false

    fun choose(file: Uri?) {
        if (file == null || isRunning) return
        this.file = file
        run {
            val name = import.nameOf(file).orEmpty()
            try {
                if (import.isEncrypted(file)) fileName = name else readNow(file)
            } catch (e: Exception) {
                fileName = name // for the dialog that says why
                throw e
            }
        }
    }

    fun read() {
        val file = file ?: return
        if (password.text.isEmpty()) return
        run { readNow(file) }
    }

    private suspend fun readNow(file: Uri) {
        val ready = import.read(file, password.text.toString())
        val here = accounts.all()
        // Only someone who knew the password can have made an encrypted file, but a plain one can be from anyone.
        if (here.isEmpty() && ready.wasEncrypted) {
            replace(ready)
        } else {
            replacing = Replacing(ready, here.isNotEmpty(), here.sumOf { drafts.count(it.key) })
        }
    }

    fun replace() {
        val ready = replacing?.ready ?: return
        run { replace(ready) }
    }

    private suspend fun replace(ready: ReadyImport) {
        isReplacing = true
        try {
            import.replaceAll(ready)
        } finally {
            isReplacing = false
        }
    }

    private fun run(action: suspend () -> Unit) {
        if (isRunning) return
        error = null
        job = viewModelScope.launch {
            try {
                action()
            } catch (e: FileProblemException) {
                error = e.problem.text
                isHopeless = e.problem != FileProblem.WRONG_PASSWORD && e.problem != FileProblem.NO_MEMORY
            } catch (_: NoRoomException) {
                error = R.string.import_no_room
                isHopeless = true
            } catch (_: IOException) {
                error = R.string.import_unreadable
                isHopeless = true
            } finally {
                job = null
            }
        }
    }

    fun close() {
        if (isReplacing) return
        job?.cancel()
        import.discard()
        file = null
        fileName = null
        replacing = null
        error = null
        isHopeless = false
        password.clearText()
    }

    override fun onCleared() = close()
}

@get:StringRes
private val FileProblem.text
    get() = when (this) {
        FileProblem.NOT_ZULIX -> R.string.import_not_zulix
        FileProblem.NEWER -> R.string.import_newer
        FileProblem.DAMAGED -> R.string.import_damaged
        FileProblem.WRONG_PASSWORD -> R.string.import_wrong_password
        FileProblem.NO_MEMORY -> R.string.transfer_no_memory
    }

/** "Export data" and "Import data". */
@Composable
internal fun DataTransferRows(export: DataExportViewModel = hiltViewModel()) {
    val import = rememberDataImport()
    Group {
        GroupRow(
            stringResource(R.string.export_data),
            icon = R.drawable.ic_symbol_file_export,
            summary = stringResource(R.string.export_summary),
            onClick = export::open,
        )
        GroupRow(
            stringResource(R.string.import_data),
            icon = R.drawable.ic_symbol_file_open,
            summary = stringResource(R.string.import_summary),
            onClick = import,
        )
    }
    ExportSheet(export)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExportSheet(viewModel: DataExportViewModel) {
    val context = LocalContext.current
    val createEncrypted = rememberLauncherForActivityResult(CreateDocument(DataExport.ENCRYPTED_TYPE), viewModel::write)
    val createPlain = rememberLauncherForActivityResult(CreateDocument(DataExport.PLAIN_TYPE), viewModel::write)
    if (!viewModel.isOpen) return
    fun export() {
        if (!viewModel.canExport || viewModel.isRunning) return
        val create = if (viewModel.isEncrypted) createEncrypted else createPlain
        context.orToast { create.launch(DataExport.fileName(viewModel.isEncrypted)) }
    }
    val scope = rememberCoroutineScope()
    val sheet = rememberFullSheetState()
    fun close() {
        scope.launch { sheet.hide() }.invokeOnCompletion { viewModel.close() }
    }
    AppBottomSheet(viewModel::close, sheet, isSecret = true) {
        val autofill = LocalAutofillManager.current
        LaunchedEffect(viewModel.isDone) {
            if (!viewModel.isDone) return@LaunchedEffect
            if (viewModel.isEncrypted) autofill?.commit() // password managers offer to keep it
            Toast.makeText(context, R.string.export_done, Toast.LENGTH_SHORT).show()
            close()
        }
        SheetForm(
            stringResource(R.string.export_data),
            buttons = {
                FormButtons(stringResource(R.string.export_action), ::export, viewModel.canExport, viewModel.isRunning, ::close)
            },
        ) {
            Column(Modifier.padding(horizontal = SheetMargin), Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.export_text),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                PlainSwitch(
                    stringResource(R.string.export_encrypt),
                    viewModel.isEncrypted,
                    { viewModel.isEncrypted = it },
                    summary = if (viewModel.isEncrypted) {
                        pluralStringResource(R.plurals.export_password_note, SHORTEST_PASSWORD, SHORTEST_PASSWORD)
                    } else {
                        stringResource(R.string.export_plain_note)
                    },
                    isEnabled = !viewModel.isRunning,
                    contentPadding = NoSidePadding,
                )
                if (viewModel.isEncrypted) NewPassword(viewModel, ::export)
                viewModel.error?.let { RequestError(stringResource(it)) }
            }
        }
    }
}

@Composable
private fun NewPassword(viewModel: DataExportViewModel, onDone: () -> Unit) {
    JoinedFields(
        { shape ->
            SecretField(
                viewModel.password,
                stringResource(R.string.account_password),
                Modifier.fillMaxWidth().onLeft { viewModel.hasLeftPassword = true }.semantics { contentType = ContentType.NewPassword },
                supportingText = if (viewModel.showsShort) {
                    { ProblemText(pluralStringResource(R.plurals.login_password_short, SHORTEST_PASSWORD, SHORTEST_PASSWORD)) }
                } else {
                    null
                },
                isError = viewModel.showsShort,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
                onKeyboardAction = { it() },
                shape = shape,
            )
        },
        { shape ->
            SecretField(
                viewModel.repeated,
                stringResource(R.string.export_password_repeat),
                Modifier.fillMaxWidth().onLeft { viewModel.hasLeftRepeated = true }.semantics { contentType = ContentType.NewPassword },
                supportingText = if (viewModel.showsDiffers) {
                    { ProblemText(stringResource(R.string.export_password_differs)) }
                } else {
                    null
                },
                isError = viewModel.showsDiffers,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                onKeyboardAction = {
                    viewModel.hasLeftRepeated = true
                    onDone()
                },
                shape = shape,
            )
        },
        isSplitAfter = { it == 0 && viewModel.showsShort },
    )
}

/** Scrolls to where it can be seen: with large text, the keyboard leaves little room. */
@Composable
private fun ProblemText(text: String) {
    val place = remember { BringIntoViewRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos {} // it has its place only then
        place.bringIntoView()
    }
    Text(text, Modifier.bringIntoViewRequester(place))
}

/** Calls [action] whenever the focus goes away from it. */
private fun Modifier.onLeft(action: () -> Unit): Modifier = composed {
    var hasFocus by remember { mutableStateOf(false) }
    onFocusChanged {
        if (hasFocus && !it.hasFocus) action()
        hasFocus = it.hasFocus
    }
}

/** Shows what an import asks, and returns what starts one by choosing its file. */
@Composable
internal fun rememberDataImport(viewModel: DataImportViewModel = hiltViewModel()): () -> Unit {
    val context = LocalContext.current
    val open = rememberLauncherForActivityResult(OpenDocument(), viewModel::choose)
    ImportDialogs(viewModel)
    // Which type a file has is up to the app that keeps it, so none can be left out.
    return remember(open, context) { { context.orToast { open.launch(arrayOf("*/*")) } } }
}

@Composable
private fun ImportDialogs(viewModel: DataImportViewModel) {
    val error = viewModel.error?.let { stringResource(it) }
    val replacing = viewModel.replacing
    if (replacing != null) return ReplaceDialog(replacing, viewModel, error)
    val fileName = viewModel.fileName ?: return if (viewModel.isRunning) ReadingDialog(viewModel::close) else Unit
    if (viewModel.isHopeless) {
        return ConfirmDialog(
            stringResource(R.string.import_data),
            stringResource(R.string.close),
            viewModel::close,
            viewModel::close,
            dismiss = null,
        ) {
            if (fileName.isNotEmpty()) Text(fileName)
            Text(error.orEmpty())
        }
    }
    val focus = remember { FocusRequester() }
    ConfirmDialog(
        stringResource(R.string.import_data),
        stringResource(R.string.import_action),
        viewModel::read,
        viewModel::close,
        isBusy = viewModel.isRunning,
        isEnabled = viewModel.password.text.isNotEmpty(),
        properties = Secret,
    ) {
        LaunchedEffect(Unit) { focus.requestFocus() }
        Text(
            if (fileName.isEmpty()) {
                stringResource(R.string.import_password_nameless)
            } else {
                stringResource(R.string.import_password_note, fileName)
            },
        )
        val isWrong = viewModel.error == R.string.import_wrong_password
        SecretField(
            viewModel.password,
            stringResource(R.string.account_password),
            Modifier.fillMaxWidth().focusRequester(focus).semantics { contentType = ContentType.Password },
            supportingText = if (isWrong) {
                { RequestError(error.orEmpty()) }
            } else {
                null
            },
            isError = isWrong,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
            onKeyboardAction = { viewModel.read() },
        )
        if (error != null && !isWrong) RequestError(error)
    }
}

/** For a file without a password, which is read as soon as it's chosen. Mostly it's done before this shows. */
@Composable
private fun ReadingDialog(onDismiss: () -> Unit) {
    var isLong by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(500.milliseconds)
        isLong = true
    }
    if (isLong) ConfirmDialog(stringResource(R.string.import_data), stringResource(R.string.import_action), {}, onDismiss, isBusy = true)
}

/** Without a "Don't ask again", as the answer would be replaced too. */
@Composable
private fun ReplaceDialog(replacing: DataImportViewModel.Replacing, viewModel: DataImportViewModel, error: String?) = ConfirmDialog(
    stringResource(if (replacing.isReplacing) R.string.import_replace_title else R.string.import_first_title),
    stringResource(if (replacing.isReplacing) R.string.import_replace_action else R.string.import_action),
    viewModel::replace,
    viewModel::close,
    isDestructive = replacing.isReplacing,
    isBusy = viewModel.isRunning,
) {
    val file = replacing.ready
    val list = OrganizationList(file.accounts, open = null)
    Text(stringResource(R.string.import_file, Times.longDate(Times.day(file.exportedAt))))
    // With the addresses, as a file can give any server any name.
    Text(
        file.accounts.joinToString("\n") { account ->
            val name = organizationName(account.realmName.onOneLine(), account.realmUrl)
            val email = account.email.onOneLine().takeIf { list.needsEmail(account) }
            val details = listOfNotNull(account.serverAddress.takeIf { name != null }, email)
            (name ?: account.serverAddress) + if (details.isEmpty()) "" else details.joinToString(prefix = " (", postfix = ")")
        },
    )
    val drafts = replacing.drafts
    if (replacing.isReplacing) {
        Text(
            if (drafts == 0) {
                stringResource(R.string.import_replace_goes)
            } else {
                pluralStringResource(R.plurals.import_replace_goes_drafts, drafts, drafts)
            },
        )
    }
    error?.let { RequestError(it) }
}

/** Without what could make it look like something else in the list, as a file can have any name. */
private fun String.onOneLine() = filterNot { it.isISOControl() || it.category in UNSEEN }.take(60)

private val UNSEEN = setOf(CharCategory.FORMAT, CharCategory.LINE_SEPARATOR, CharCategory.PARAGRAPH_SEPARATOR)

/** A phone may have no app for choosing files. */
private fun Context.orToast(open: () -> Unit) = try {
    open()
} catch (_: ActivityNotFoundException) {
    Toast.makeText(this, R.string.transfer_no_picker, Toast.LENGTH_LONG).show()
}
