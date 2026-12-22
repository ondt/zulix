package dev.ondt.zulix.ui.settings

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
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
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.theme.SourceCode
import dev.ondt.zulix.ui.theme.ZulixTheme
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
        AlertDialog(
            onDismissRequest = viewModel::markSeen,
            // It's the only way to the report while the debug page is hidden, so no stray tap may close it.
            properties = DialogProperties(dismissOnClickOutside = false),
            title = {
                Text(
                    if (unseen.size == 1) {
                        stringResource(R.string.crash_prompt_title)
                    } else {
                        stringResource(R.string.crash_prompt_title_several, unseen.size)
                    },
                )
            },
            text = { Text(stringResource(R.string.crash_prompt_text)) },
            confirmButton = {
                TextButton({
                    shown = unseen.map { it.name }
                    viewModel.markSeen()
                }) { Text(stringResource(R.string.crash_show_details)) }
            },
            dismissButton = { TextButton(viewModel::markSeen) { Text(stringResource(R.string.dismiss)) } },
        )
    }
    shown?.let { names ->
        val files = remember(names) { names.mapNotNull(CrashFile::parse) }
        val text by produceState<String?>(null, files) { value = viewModel.readAll(files) }
        Dialog(onDismissRequest = { shown = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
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
        PageNote(stringResource(R.string.crash_reports_note))
        SectionDivider()
        if (all.isEmpty()) {
            Section { Text(stringResource(R.string.crash_reports_none), color = ZulixTheme.colors.textMuted) }
            return@SettingsPage
        }
        for (file in all) {
            Column(
                Modifier.fillMaxWidth().clickable { onOpen(file.name) }.heightIn(min = 64.dp)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text(
                    Times.dateAndTime(Instant.ofEpochMilli(file.timeMillis), DateFormat.is24HourFormat(context)),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(kindName(file.kind), style = MaterialTheme.typography.bodyMedium, color = ZulixTheme.colors.textMuted)
            }
        }
        SectionDivider()
        Section {
            OutlinedButton({ confirmDelete = true }) { Text(stringResource(R.string.crash_reports_delete_all)) }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.crash_reports_delete_all_title)) },
            confirmButton = {
                TextButton({
                    confirmDelete = false
                    viewModel.deleteAll()
                }) { Text(stringResource(R.string.crash_reports_delete)) }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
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
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.crash_report_delete_title)) },
            confirmButton = {
                TextButton({
                    confirmDelete = false
                    viewModel.delete(file)
                    onBack()
                }) { Text(stringResource(R.string.crash_reports_delete)) }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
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
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CrashReportPage(title: String, text: String?, onBack: () -> Unit, onDelete: (() -> Unit)? = null) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val copied = stringResource(R.string.copied)
    val label = stringResource(R.string.crash_report)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { AppIconButton(R.drawable.ic_arrow_left, stringResource(R.string.back), onBack) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ZulixTheme.colors.navigation),
            )
        },
        bottomBar = {
            if (!text.isNullOrEmpty()) {
                Surface(color = ZulixTheme.colors.navigation) {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, androidx.compose.ui.Alignment.End),
                    ) {
                        if (onDelete != null) {
                            TextButton(onDelete) { Text(stringResource(R.string.crash_reports_delete)) }
                            Spacer(Modifier.weight(1f))
                        }
                        OutlinedButton({ share(context, text, label) }) { Text(stringResource(R.string.crash_share)) }
                        Button({
                            scope.launch {
                                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, text)))
                                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                    Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }) { Text(stringResource(R.string.crash_copy)) }
                    }
                }
            }
        },
        containerColor = ZulixTheme.colors.background,
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Text(
                stringResource(R.string.crash_report_note),
                Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = ZulixTheme.colors.textMuted,
            )
            HorizontalDivider(color = ZulixTheme.colors.divider)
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
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = SourceCode, fontSize = 12.sp, lineHeight = 17.sp),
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
