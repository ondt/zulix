package dev.ondt.zulix.ui.settings

import android.content.ClipData
import android.content.res.Resources
import android.os.Build
import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.BuildConfig
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.Trouble
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A page of one of the debug logs. [copy] makes the text that the Copy button gives, off the main
 * thread; null hides it. So does null [onClear] its button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LogPage(
    title: String,
    onBack: () -> Unit,
    copy: ((Resources) -> String)?,
    onClear: (() -> Unit)?,
    content: LazyListScope.() -> Unit,
) {
    var isConfirming by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val resources = LocalResources.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val copied = stringResource(R.string.copied)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { AppIconButton(R.drawable.ic_arrow_left, stringResource(R.string.back), onBack) },
                actions = {
                    if (copy != null) {
                        AppIconButton(R.drawable.ic_copy, stringResource(R.string.crash_copy), {
                            scope.launch {
                                val text = withContext(Dispatchers.Default) { "${header(title)}\n\n${copy(resources)}\n" }
                                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(title, text)))
                                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                    Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
                                }
                            }
                        })
                    }
                    if (onClear != null) AppIconButton(R.drawable.ic_trash, stringResource(R.string.log_clear), { isConfirming = true })
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ZulixTheme.colors.navigation),
            )
        },
        containerColor = ZulixTheme.colors.background,
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding, content = content)
    }
    if (isConfirming && onClear != null) {
        AlertDialog(
            onDismissRequest = { isConfirming = false },
            title = { Text(stringResource(R.string.log_clear_title)) },
            confirmButton = {
                TextButton({
                    isConfirming = false
                    onClear()
                }) { Text(stringResource(R.string.log_clear)) }
            },
            dismissButton = { TextButton({ isConfirming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private fun header(title: String) = "$title, Zulix ${BuildConfig.VERSION_NAME}, Android ${Build.VERSION.RELEASE}"

/** [entries], newest last, as rows with the newest first, under the day each group of them is from. */
internal fun <T> LazyListScope.logRows(entries: List<T>, at: (T) -> Long, row: @Composable (T) -> Unit) {
    val days = entries.asReversed().groupBy { Times.day(Instant.ofEpochMilli(at(it))) }
    for ((day, ofDay) in days) {
        item(contentType = "day") {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp)) {
                SectionHeading(Times.recentDate(day, withYear = true))
            }
        }
        items(ofDay.size, contentType = { "entry" }) { row(ofDay[it]) }
    }
}

/** One entry: what happened, then when, with [details] on it. TalkBack reads it as one. */
@Composable
internal fun LogRow(at: Long, title: String, details: List<String>) = Column(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).semantics(mergeDescendants = true) {},
    verticalArrangement = Arrangement.spacedBy(2.dp),
) {
    Text(title, style = MaterialTheme.typography.bodyLarge)
    Muted((listOf(clock(at)) + details).joinToString(", "))
}

@Composable
internal fun clock(at: Long): String = Times.timeWithSeconds(Instant.ofEpochMilli(at), DateFormat.is24HourFormat(LocalContext.current))

/** For copied text, where a time has to be exact and mean the same everywhere. */
internal fun exactTime(at: Long): String = ExactTime.format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))

private val ExactTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT)

/** Entries as copied: a line each, newest first. */
internal fun <T> logText(entries: List<T>, at: (T) -> Long, title: (T) -> String, details: (T) -> List<String>) =
    entries.asReversed().joinToString("\n") { exactTime(at(it)) + "  " + (listOf(title(it)) + details(it)).joinToString(", ") }

/** "0.12 s", "3.4 s", "42 s", "3 min 5 s" or "2 h 10 min". */
internal fun Resources.duration(millis: Long): String {
    val seconds = millis.coerceAtLeast(0) / 1000
    return when {
        millis < 1_000 -> getString(R.string.duration_seconds, "%.2f".format(millis.coerceAtLeast(0) / 1000.0))
        millis < 10_000 -> getString(R.string.duration_seconds, "%.1f".format(millis / 1000.0))
        seconds < 60 -> getString(R.string.duration_seconds, "$seconds")
        seconds < 3600 -> getString(R.string.duration_minutes, seconds / 60, seconds % 60)
        else -> getString(R.string.duration_hours, seconds / 3600, seconds / 60 % 60)
    }
}

internal fun Resources.trouble(trouble: Trouble, httpStatus: Int? = null): String {
    val text = getString(
        when (trouble) {
            Trouble.NO_NETWORK -> R.string.trouble_no_network
            Trouble.TIMEOUT -> R.string.trouble_timeout
            Trouble.NOT_FOUND -> R.string.trouble_not_found
            Trouble.UNREACHABLE -> R.string.trouble_unreachable
            Trouble.NOT_SECURE -> R.string.trouble_not_secure
            Trouble.BROKEN -> R.string.trouble_broken
            Trouble.SERVER_BUSY -> R.string.trouble_busy
            Trouble.SERVER_ERROR -> R.string.trouble_server_error
            Trouble.REFUSED -> R.string.trouble_refused
            Trouble.UNREADABLE -> R.string.trouble_unreadable
            Trouble.OTHER -> R.string.trouble_other
        },
    )
    return if (httpStatus == null) text else "$text (HTTP $httpStatus)"
}
