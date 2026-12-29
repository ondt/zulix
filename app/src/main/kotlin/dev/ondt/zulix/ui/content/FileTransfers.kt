package dev.ondt.zulix.ui.content

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.Formatter
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.withResumed
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.R
import dev.ondt.zulix.data.FileDownloads
import dev.ondt.zulix.data.FileRefusedException
import dev.ondt.zulix.ui.components.TextAction
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

/** What can be done with a file in a message, for which all of it is loaded first. */
enum class FileAction { SAVE, SHARE, COPY }

/** Loads the files that are saved, shared or copied, one at a time, and keeps on as the screen turns. */
@HiltViewModel
class FileTransfers @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    class Transfer(val name: String, val action: FileAction)

    class Ready(val file: FileDownloads.Shared, val name: String, val action: FileAction)

    var running by mutableStateOf<Transfer?>(null)
        private set
    var progress by mutableStateOf<FileDownloads.Progress?>(null)
        private set

    /** Loaded for another app, and still to be handed over. */
    var ready by mutableStateOf<Ready?>(null)
    private var job: Job? = null

    init {
        viewModelScope.launch { FileDownloads.deleteShared(context, onlyOld = true) }
    }

    fun start(file: HeldFile, action: FileAction) {
        if (job?.isActive == true) return
        progress = null
        val name = file.shownName(context.resources)
        running = Transfer(name, action)
        job = viewModelScope.launch {
            try {
                if (action == FileAction.SAVE) {
                    toast(context.getString(R.string.file_saved, FileDownloads.save(context, file.url, name) { progress = it }))
                } else {
                    ready = Ready(FileDownloads.share(context, file.url, name) { progress = it }, name, action)
                }
            } catch (e: IOException) {
                // Not the message: it can have the address in it.
                Log.i(TAG, "Couldn't load a file: ${e.javaClass.simpleName}")
                toast(context.getString(reason(e)))
            } finally {
                running = null
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    private fun reason(e: IOException) = when ((e as? FileRefusedException)?.code) {
        403 -> R.string.upload_no_access
        404 -> R.string.upload_gone
        else -> R.string.file_load_failed
    }

    private fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    private companion object {
        const val TAG = "FileTransfers"
    }
}

private fun FileDownloads.Shared.clip(context: Context, name: String) = ClipData.newUri(context.contentResolver, name, uri)

/** Asks which app gets the file, and hands it over. */
internal suspend fun FileDownloads.Shared.send(context: Context, name: String, lifecycle: Lifecycle) {
    val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // Gives the permission, and the chooser its preview.
    send.clipData = clip(context, name)
    // Android lets an app open another one only while it's on screen.
    lifecycle.withResumed { context.startActivity(Intent.createChooser(send, null)) }
}

/** What [transfers] show: how far a file is that takes a while, and at the end the other app. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun FileTransferDialog(transfers: FileTransfers) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    transfers.ready?.let { ready ->
        LaunchedEffect(ready) {
            if (ready.action == FileAction.COPY) {
                clipboard.setClipEntry(ClipEntry(ready.file.clip(context, ready.name)))
                if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, R.string.copied, Toast.LENGTH_SHORT).show()
            } else {
                ready.file.send(context, ready.name, lifecycle)
            }
            transfers.ready = null
        }
    }
    val running = transfers.running ?: return
    // Most are done before anything has to be said.
    var isSlow by remember(running) { mutableStateOf(false) }
    LaunchedEffect(running) {
        delay(SLOW)
        isSlow = true
    }
    if (!isSlow) return
    AlertDialog(
        onDismissRequest = transfers::cancel,
        confirmButton = { TextAction(stringResource(R.string.cancel), transfers::cancel) },
        title = { Text(running.name, maxLines = 2, overflow = TextOverflow.MiddleEllipsis) },
        text = {
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                val progress = transfers.progress
                val total = progress?.total?.takeIf { it > 0 }
                if (total == null) {
                    LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    LinearWavyProgressIndicator({ progress.received.toFloat() / total }, Modifier.fillMaxWidth())
                }
                val received = Formatter.formatShortFileSize(context, progress?.received ?: 0)
                Text(
                    if (total == null) {
                        received
                    } else {
                        stringResource(R.string.file_received, received, Formatter.formatShortFileSize(context, total))
                    },
                )
            }
        },
        // A stray tap shouldn't end it.
        properties = DialogProperties(dismissOnClickOutside = false),
    )
}

private val SLOW = 400.milliseconds
