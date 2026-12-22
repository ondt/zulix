package dev.ondt.zulix.ui.settings

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.crash.CrashReports
import dev.ondt.zulix.core.store.HistoryLimits
import dev.ondt.zulix.data.AndroidStorage
import dev.ondt.zulix.data.ApkContents
import dev.ondt.zulix.data.AppStorage
import dev.ondt.zulix.data.MessageFile
import dev.ondt.zulix.data.PartUsage
import dev.ondt.zulix.data.StoragePart
import dev.ondt.zulix.data.StorageReport
import dev.ondt.zulix.data.VideoFrameFetcher
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.time.Instant
import javax.inject.Inject

/** Serves the storage page and each part's page; every page gets its own. */
@HiltViewModel
class StorageViewModel @Inject constructor(private val storage: AppStorage) : ViewModel() {
    val report: StateFlow<StorageReport?> = storage.report
    val android: StateFlow<AndroidStorage?> = storage.android

    /** For the messages' page. */
    val messageFiles = MutableStateFlow<List<MessageFile>>(emptyList())

    /** For the app's page. */
    val apk = MutableStateFlow<ApkContents?>(null)

    /** Whether the two above have been read, as far as the page needs them. */
    val isRead = MutableStateFlow(false)

    fun refresh() {
        viewModelScope.launch { storage.refresh() }
    }

    fun open(part: StoragePart) {
        viewModelScope.launch {
            when (part) {
                StoragePart.MESSAGES -> messageFiles.value = storage.messageFiles()
                StoragePart.APP -> apk.value = storage.apkContents()
                else -> Unit
            }
            isRead.value = true
        }
    }
}

/** From Debug: what the app stores on the phone, by part, largest first, and what Android says about it. */
@Composable
fun StorageScreen(onBack: () -> Unit, onOpen: (StoragePart) -> Unit, viewModel: StorageViewModel = hiltViewModel()) {
    val report by viewModel.report.collectAsStateWithLifecycle()
    val android by viewModel.android.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose {}
    }
    StorageContent(report, android, onBack, onOpen)
}

/** [report] and [android] are null until counted. What comes later only ever comes below what's shown. */
@Composable
fun StorageContent(report: StorageReport?, android: AndroidStorage?, onBack: () -> Unit, onOpen: (StoragePart) -> Unit) =
    SettingsPage(stringResource(R.string.storage), onBack) {
        Section {
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(stringResource(R.string.storage_total), color = ZulixTheme.colors.textMuted)
                Text(
                    report?.let { size(it.total) } ?: stringResource(R.string.storage_counting),
                    style = MaterialTheme.typography.headlineMedium,
                )
            }
            SharesBar(report)
        }
        if (report == null) return@SettingsPage
        for (usage in report.parts) PartRow(usage, report.total) { onOpen(usage.part) }

        if (android == null) return@SettingsPage
        SectionDivider()
        Section {
            SectionHeading(stringResource(R.string.storage_android))
            when (android) {
                AndroidStorage.Unknown -> Muted(stringResource(R.string.storage_android_unknown))

                is AndroidStorage.Known -> {
                    val (theirs, ours) = android.split to report.counted
                    AndroidRow(stringResource(R.string.storage_android_app), theirs.app, ours.app)
                    AndroidRow(stringResource(R.string.storage_android_data), theirs.data, ours.data)
                    AndroidRow(stringResource(R.string.storage_android_cache), theirs.cache, ours.cache)
                    AndroidRow(stringResource(R.string.storage_android_total), theirs.total, ours.total)
                    Muted(stringResource(R.string.storage_android_note))
                }
            }
        }
    }

/**
 * Each part's share, in the order of the list below, which says the same in words. Parts too small
 * to see are drawn together at the end, in the color of the small parts. Empty until counted.
 */
@Composable
private fun SharesBar(report: StorageReport?) {
    val shape = RoundedCornerShape(4.dp)
    val modifier = Modifier.fillMaxWidth().height(24.dp).clip(shape)
    if (report == null || report.total == 0L) {
        Box(modifier.background(ZulixTheme.colors.divider))
        return
    }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        val shares = report.parts.map { it.part to it.bytes.toFloat() / report.total }
        for ((part, share) in shares) {
            if (share >= SMALLEST_DRAWN) Box(Modifier.weight(share).fillMaxHeight().background(partColor(part)))
        }
        val rest = shares.filter { it.second < SMALLEST_DRAWN }.map { it.second }.sum()
        if (rest > 0) Box(Modifier.weight(rest.coerceAtLeast(SMALLEST_DRAWN)).fillMaxHeight().background(smallPartColor()))
    }
}

@Composable
private fun PartRow(usage: PartUsage, total: Long, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(14.dp),
) {
    Box(Modifier.padding(top = 5.dp).size(14.dp).background(partColor(usage.part), RoundedCornerShape(3.dp)))
    Column(Modifier.weight(1f)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(partName(usage.part), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(size(usage.bytes), style = MaterialTheme.typography.bodyLarge)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val muted = ZulixTheme.colors.textMuted
            Text(partSummary(usage), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = muted)
            Text(share(usage.bytes, total), style = MaterialTheme.typography.bodyMedium, color = muted)
        }
    }
}

@Composable
private fun AndroidRow(label: String, theirs: Long, ours: Long) =
    SizeRow(label, size(theirs), stringResource(R.string.storage_android_counted, size(ours)))

/** One part: how much, what for, its limit, and what it's made of. */
@Composable
fun StorageDetailsScreen(part: StoragePart, onBack: () -> Unit, viewModel: StorageViewModel = hiltViewModel()) {
    val report by viewModel.report.collectAsStateWithLifecycle()
    val messageFiles by viewModel.messageFiles.collectAsStateWithLifecycle()
    val apk by viewModel.apk.collectAsStateWithLifecycle()
    val isRead by viewModel.isRead.collectAsStateWithLifecycle()
    LifecycleResumeEffect(part) {
        viewModel.refresh()
        viewModel.open(part)
        onPauseOrDispose {}
    }
    StorageDetailsContent(part, report, messageFiles, apk, isRead, onBack)
}

@Composable
fun StorageDetailsContent(
    part: StoragePart,
    report: StorageReport?,
    messageFiles: List<MessageFile>,
    apk: ApkContents?,
    isRead: Boolean,
    onBack: () -> Unit,
) = SettingsPage(partName(part), onBack) {
    val usage = report?.parts?.find { it.part == part }
    if (report == null || usage == null) {
        Section { Muted(stringResource(if (report == null) R.string.storage_counting else R.string.storage_part_gone)) }
        return@SettingsPage
    }
    Section {
        Text(
            stringResource(R.string.storage_size_and_share, size(usage.bytes), share(usage.bytes, report.total)),
            style = MaterialTheme.typography.titleLarge,
        )
        Muted(partSummary(usage))
    }

    // First what's in it, once that's read, so that the files below don't move under your finger.
    if (!isRead) {
        SectionDivider()
        Section { Muted(stringResource(R.string.storage_counting)) }
        return@SettingsPage
    }
    if (part == StoragePart.MESSAGES) for (file in messageFiles) MessageFileSections(file)
    if (part == StoragePart.APP && apk != null) {
        SectionDivider()
        Section {
            SectionHeading(stringResource(R.string.storage_apk))
            listOf(
                R.string.storage_apk_code to apk.code,
                R.string.storage_apk_libraries to apk.libraries,
                R.string.storage_apk_emoji to apk.emoji,
                R.string.storage_apk_rest to apk.rest,
            ).sortedByDescending { it.second }.forEach { (name, bytes) -> SizeRow(stringResource(name), size(bytes)) }
        }
    }

    if (usage.count == 0) return@SettingsPage
    SectionDivider()
    Section {
        val more = usage.count - usage.largest.size
        SectionHeading(stringResource(if (more > 0) R.string.storage_largest_files else R.string.storage_files))
        for (file in usage.largest) SizeRow(file.path, size(file.bytes), isPath = true)
        if (more > 0) {
            val rest = usage.bytes - usage.largest.sumOf { it.bytes }
            Muted(pluralStringResource(R.plurals.storage_more_files, more, number(more.toLong()), size(rest)))
        }
    }
}

@Composable
private fun MessageFileSections(file: MessageFile) {
    SectionDivider()
    Section {
        SizeRow(stringResource(R.string.storage_database), number(file.messages))
        file.completeSince?.let { SizeRow(stringResource(R.string.storage_database_complete), date(it)) }
        file.oldest?.let { SizeRow(stringResource(R.string.storage_database_oldest), date(it)) }
        SizeRow(stringResource(R.string.storage_database_free), size(file.freeBytes))
    }
    SectionDivider()
    Section {
        SectionHeading(stringResource(R.string.storage_tables))
        if (file.tables.any { it.bytes == null }) Muted(stringResource(R.string.storage_tables_unknown))
        for (table in file.tables) {
            val kind = table.rows?.let { pluralStringResource(R.plurals.storage_rows, it.toInt(), number(it)) }
                ?: stringResource(R.string.storage_index)
            SizeRow(table.name, table.bytes?.let { size(it) }.orEmpty(), kind)
        }
    }
}

/** A name with its size, or another value, at the end of the line, and [note] below. */
@Composable
internal fun SizeRow(name: String, value: String, note: String? = null, isPath: Boolean = false) = Row(
    Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.Top,
) {
    val style = if (isPath) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge
    Column(Modifier.weight(1f)) {
        Text(name, style = style)
        note?.let { Muted(it) }
    }
    Text(value, style = style)
}

@Composable
internal fun Muted(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = ZulixTheme.colors.textMuted)

@Composable
private fun partName(part: StoragePart) = stringResource(
    when (part) {
        StoragePart.MESSAGES -> R.string.storage_messages
        StoragePart.PICTURES -> R.string.storage_pictures
        StoragePart.EMOJI -> R.string.storage_emoji
        StoragePart.VIDEO_FRAMES -> R.string.storage_video_frames
        StoragePart.ACCOUNT -> R.string.storage_account
        StoragePart.DRAFTS -> R.string.storage_drafts
        StoragePart.SETTINGS -> R.string.storage_settings
        StoragePart.CRASH_REPORTS -> R.string.crash_reports
        StoragePart.DEBUG_LOGS -> R.string.storage_debug_logs
        StoragePart.BACKGROUND -> R.string.storage_background
        StoragePart.APP -> R.string.storage_app
        StoragePart.COMPILED -> R.string.storage_compiled
        StoragePart.OTHER -> R.string.storage_other
    },
)

/** What a part is, and what it can grow to if that's limited. */
@Composable
private fun partSummary(usage: PartUsage): String {
    val summary = stringResource(
        when (usage.part) {
            StoragePart.MESSAGES -> R.string.storage_messages_summary
            StoragePart.PICTURES -> R.string.storage_pictures_summary
            StoragePart.EMOJI -> R.string.storage_emoji_summary
            StoragePart.VIDEO_FRAMES -> R.string.storage_video_frames_summary
            StoragePart.ACCOUNT -> R.string.storage_account_summary
            StoragePart.DRAFTS -> R.string.storage_drafts_summary
            StoragePart.SETTINGS -> R.string.storage_settings_summary
            StoragePart.CRASH_REPORTS -> R.string.storage_crash_reports_summary
            StoragePart.DEBUG_LOGS -> R.string.storage_debug_logs_summary
            StoragePart.BACKGROUND -> R.string.storage_background_summary
            StoragePart.APP -> R.string.storage_app_summary
            StoragePart.COMPILED -> R.string.storage_compiled_summary
            StoragePart.OTHER -> R.string.storage_other_summary
        },
    )
    val limit = when (usage.part) {
        StoragePart.MESSAGES ->
            stringResource(R.string.storage_messages_limit, number(HISTORY.cap.toLong()), number(HISTORY.days.toLong()))

        StoragePart.VIDEO_FRAMES -> stringResource(R.string.storage_video_frames_limit, number(VideoFrameFetcher.MAX_FILES.toLong()))

        StoragePart.CRASH_REPORTS -> stringResource(R.string.storage_crash_reports_limit, number(CrashReports.KEEP.toLong()))

        else -> usage.limit?.let { stringResource(R.string.storage_limit, size(it)) }
    }
    return listOfNotNull(summary, limit).joinToString(" ")
}

/** The session keeps to the defaults. */
private val HISTORY = HistoryLimits()

/** Parts with less of the total than this are drawn as one: about 4 dp of the bar on a phone. */
private const val SMALLEST_DRAWN = 0.01f

/**
 * Colors for the parts that can be large. Any two of them differ clearly, for people with
 * color blindness too, as largest first puts any two side by side. The rest share one grey.
 */
@Composable
private fun partColor(part: StoragePart): Color {
    val isDark = ZulixTheme.colors.isDark
    return when (part) {
        StoragePart.MESSAGES -> if (isDark) Color(0xFF2F5FEE) else Color(0xFF2F6FEE)
        StoragePart.APP -> if (isDark) Color(0xFFA33EA3) else Color(0xFFB927A1)
        StoragePart.PICTURES -> if (isDark) Color(0xFFDE3B12) else Color(0xFF89240B)
        StoragePart.EMOJI -> if (isDark) Color(0xFFF2E2A6) else Color(0xFFECAB13)
        StoragePart.COMPILED -> if (isDark) Color(0xFF12DEDE) else Color(0xFF125454)
        StoragePart.VIDEO_FRAMES -> if (isDark) Color(0xFF38C41C) else Color(0xFF0B890B)
        StoragePart.ACCOUNT -> if (isDark) Color(0xFFCF84F5) else Color(0xFFDAA1F7)
        else -> smallPartColor()
    }
}

@Composable
private fun smallPartColor() = if (ZulixTheme.colors.isDark) Color(0xFF8F8F8F) else Color(0xFF8A8A8A)

@Composable
private fun size(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

/** In whole percent, and "<1%" for anything less. */
private fun share(bytes: Long, total: Long): String {
    val percent = NumberFormat.getPercentInstance()
    val share = if (total == 0L) 0.0 else bytes.toDouble() / total
    return if (share < 0.01) "<" + percent.format(0.01) else percent.format(share)
}

private fun number(count: Long): String = NumberFormat.getIntegerInstance().format(count)

private fun date(instant: Instant): String = Times.recentDate(Times.day(instant), withYear = true)
