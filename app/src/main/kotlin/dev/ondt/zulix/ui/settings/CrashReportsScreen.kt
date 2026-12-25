package dev.ondt.zulix.ui.settings

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.crash.CrashFile
import dev.ondt.zulix.core.crash.CrashKind
import dev.ondt.zulix.data.CrashStore
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.ConfirmDialog
import dev.ondt.zulix.ui.components.FullScreenDialog
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.theme.monospaceStyle
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject

@HiltViewModel
class CrashReportsViewModel @Inject constructor(private val store: CrashStore) : ViewModel() {
    val all: StateFlow<List<CrashFile>> = store.all
    val unseen: StateFlow<List<CrashFile>> = store.unseen

    suspend fun read(file: CrashFile): String? = store.readAll(listOf(file)).takeIf { it.isNotEmpty() }
    suspend fun readAll(files: List<CrashFile>) = store.readAll(files)
    fun markSeen() {
        viewModelScope.launch { store.markSeen() }
    }
    fun delete(file: CrashFile) {
        viewModelScope.launch { store.delete(file) }
    }
    fun deleteAll() {
        viewModelScope.launch { store.deleteAll() }
    }
}

/**
 * At the start after a crash: says so, and offers the details to copy. Shown over whatever is on
 * screen, logged in or not; once answered, it doesn't come again for the same crashes.
 */
@Composable
fun CrashPrompt(viewModel: CrashReportsViewModel = hiltViewModel()) {
    val unseen by viewModel.unseen.collectAsStateWithLifecycle()
    var shown by rememberSaveable { mutableStateOf<List<String>?>(null) }
    if (unseen.isNotEmpty() && shown == null) {
        ConfirmDialog(
            title = if (unseen.size == 1) {
                stringResource(R.string.crash_prompt_title)
            } else {
                stringResource(R.string.crash_prompt_title_several, unseen.size)
            },
            action = stringResource(R.string.crash_show_details),
            onConfirm = {
                shown = unseen.map { it.name }
                viewModel.markSeen()
            },
            onDismiss = viewModel::markSeen,
            dismiss = stringResource(R.string.dismiss),
            // It's the only way to the report while the debug page is hidden, so no stray tap may close it.
            properties = DialogProperties(dismissOnClickOutside = false),
        ) { Text(stringResource(R.string.crash_prompt_text)) }
    }
    shown?.let { names ->
        val files = remember(names) { names.mapNotNull(CrashFile::parse) }
        val text by produceState<String?>(null, files) { value = viewModel.readAll(files) }
        FullScreenDialog({ shown = null }) {
            CrashReportPage(
                title = stringResource(if (files.size == 1) R.string.crash_report else R.string.crash_reports),
                text = text,
                onBack = { shown = null },
            )
        }
    }
}

/** From Debug: the saved reports, newest first. */
@Composable
fun CrashReportsScreen(onBack: () -> Unit, onOpen: (String) -> Unit, viewModel: CrashReportsViewModel = hiltViewModel()) {
    val all by viewModel.all.collectAsStateWithLifecycle()
    var confirmDelete by remember { mutableStateOf(false) }
    val context = LocalContext.current
    SettingsPage(stringResource(R.string.crash_reports), onBack) {
        GroupNote(stringResource(R.string.crash_reports_note))
        if (all.isEmpty()) {
            GroupNote(stringResource(R.string.crash_reports_none))
            return@SettingsPage
        }
        Group {
            for (file in all) {
                GroupRow(
                    Times.dateAndTime(Instant.ofEpochMilli(file.timeMillis), DateFormat.is24HourFormat(context)),
                    summary = kindName(file.kind),
                    onClick = { onOpen(file.name) },
                )
            }
        }
        Group {
            GroupRow(
                stringResource(R.string.crash_reports_delete_all),
                icon = R.drawable.ic_symbol_delete,
                color = MaterialTheme.colorScheme.error,
                onClick = { confirmDelete = true },
            )
        }
    }
    if (confirmDelete) {
        QuestionDialog(
            Question.DELETE_ALL_CRASH_REPORTS,
            stringResource(R.string.crash_reports_delete_all_title),
            stringResource(R.string.crash_reports_delete),
            {
                confirmDelete = false
                viewModel.deleteAll()
            },
            { confirmDelete = false },
            isDestructive = true,
        )
    }
}

/** One saved report, by its file name. */
@Composable
fun CrashReportScreen(name: String, onBack: () -> Unit, viewModel: CrashReportsViewModel = hiltViewModel()) {
    val file = remember(name) { CrashFile.parse(name) }
    val text by produceState<String?>(null, name) {
        value = file?.let { viewModel.read(it) } ?: ""
    }
    var confirmDelete by remember { mutableStateOf(false) }
    CrashReportPage(
        stringResource(R.string.crash_report),
        text,
        onBack,
        onDelete = if (file != null) ({ confirmDelete = true }) else null,
    )
    if (confirmDelete && file != null) {
        QuestionDialog(
            Question.DELETE_CRASH_REPORT,
            stringResource(R.string.crash_report_delete_title),
            stringResource(R.string.crash_reports_delete),
            {
                confirmDelete = false
                viewModel.delete(file)
                onBack()
            },
            { confirmDelete = false },
            isDestructive = true,
        )
    }
}

@Composable
private fun kindName(kind: CrashKind) = stringResource(
    when (kind) {
        CrashKind.JAVA -> R.string.crash_kind_java
        CrashKind.NATIVE -> R.string.crash_kind_native
        CrashKind.ANR -> R.string.crash_kind_anr
        CrashKind.CRASH -> R.string.crash_kind_crash
    },
)

/**
 * A report exactly as Copy and Share give it: monospace, selectable, scrolling both ways so that
 * stack trace lines stay whole. [text] is null while it's read, empty if it's gone.
 */
@Composable
private fun CrashReportPage(title: String, text: String?, onBack: () -> Unit, onDelete: (() -> Unit)? = null) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val copied = stringResource(R.string.copied)
    val label = stringResource(R.string.crash_report)
    Scaffold(
        topBar = { PageTopBar(title, onBack) },
        bottomBar = {
            if (!text.isNullOrEmpty()) {
                // Not Material's bottom app bar, which is for icons.
                Surface {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                    ) {
                        if (onDelete != null) {
                            TextAction(stringResource(R.string.crash_reports_delete), onDelete, color = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.weight(1f))
                        }
                        OutlinedButton({ share(context, text, label) }, ButtonDefaults.shapes()) {
                            Text(stringResource(R.string.crash_share))
                        }
                        MainButton(stringResource(R.string.crash_copy), {
                            scope.launch {
                                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, text)))
                                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                    Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
                                }
                            }
                        })
                    }
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Text(
                stringResource(R.string.crash_report_note),
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            HorizontalDivider()
            when {
                text == null -> Unit

                text.isEmpty() -> Text(stringResource(R.string.crash_report_gone), Modifier.padding(16.dp))

                else -> SelectionContainer(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()),
                ) {
                    Text(
                        text,
                        Modifier.padding(16.dp),
                        softWrap = false,
                        style = monospaceStyle,
                    )
                }
            }
        }
    }
}

private fun share(context: Context, text: String, subject: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, subject)
    context.startActivity(Intent.createChooser(send, null))
}
