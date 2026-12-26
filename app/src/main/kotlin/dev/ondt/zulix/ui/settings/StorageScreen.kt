package dev.ondt.zulix.ui.settings

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.core.graphics.toColorInt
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
import dev.ondt.zulix.ui.channel.ChannelPalette
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.TextWithLink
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
        Group { TotalRow(stringResource(R.string.storage_total), report?.let { size(it.total) }) { SharesBar(report) } }
        if (report == null) return@SettingsPage
        val colors = report.colors()
        Group {
            for (usage in report.parts) PartRow(usage, report.total, colors.getValue(usage.part)) { onOpen(usage.part) }
        }

        if (android == null) return@SettingsPage
        GroupHeading(stringResource(R.string.storage_android))
        when (android) {
            AndroidStorage.Unknown -> GroupNote(stringResource(R.string.storage_android_unknown))

            is AndroidStorage.Known -> {
                val (theirs, ours) = android.split to report.counted
                Group {
                    AndroidRow(stringResource(R.string.storage_android_app), theirs.app, ours.app)
                    AndroidRow(stringResource(R.string.storage_android_data), theirs.data, ours.data)
                    AndroidRow(stringResource(R.string.storage_android_cache), theirs.cache, ours.cache)
                    AndroidRow(stringResource(R.string.storage_android_total), theirs.total, ours.total)
                }
                GroupNote(stringResource(R.string.storage_android_note))
            }
        }
    }

/** What it all comes to, as the page's first row, with [below] under it. "Counting" until [value] is there. */
@Composable
internal fun TotalRow(label: String, value: String?, below: @Composable () -> Unit = {}) = GroupRow {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.spacedBy(12.dp)) {
        Column {
            Muted(label)
            Text(value ?: stringResource(R.string.storage_counting), style = MaterialTheme.typography.headlineMedium)
        }
        below()
    }
}

/**
 * Each part's share, in the order of the list below, which says the same in words. Parts too small
 * to see are drawn together at the end, in the color of the small parts. Empty until counted.
 */
@Composable
private fun SharesBar(report: StorageReport?) {
    val shape = MaterialTheme.shapes.extraSmall
    val modifier = Modifier.fillMaxWidth().height(24.dp).clip(shape)
    if (report == null || report.total == 0L) {
        Box(modifier.background(MaterialTheme.colorScheme.outlineVariant))
        return
    }
    val colors = report.colors()
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        val shares = report.parts.map { it.part to it.bytes.toFloat() / report.total }
        for ((part, share) in shares) {
            if (share >= SMALLEST_DRAWN) Box(Modifier.weight(share).fillMaxHeight().background(colors.getValue(part)))
        }
        val rest = shares.filter { it.second < SMALLEST_DRAWN }.map { it.second }.sum()
        if (rest > 0) Box(Modifier.weight(rest.coerceAtLeast(SMALLEST_DRAWN)).fillMaxHeight().background(MaterialTheme.colorScheme.outline))
    }
}

@Composable
private fun PartRow(usage: PartUsage, total: Long, color: Color, onClick: () -> Unit) = GroupRow(
    onClick = onClick,
    lead = { Box(Modifier.size(16.dp).background(color, MaterialTheme.shapes.extraSmall)) },
    below = { Text(partSummary(usage)) },
    end = {
        Column(horizontalAlignment = Alignment.End) {
            Value(size(usage.bytes), MaterialTheme.typography.bodyLarge)
            Muted(share(usage.bytes, total))
        }
    },
) { Text(partName(usage.part)) }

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
        GroupNote(stringResource(if (report == null) R.string.storage_counting else R.string.storage_part_gone))
        return@SettingsPage
    }
    Group {
        GroupRow(below = { Text(partSummary(usage)) }) {
            Text(
                stringResource(R.string.storage_size_and_share, size(usage.bytes), share(usage.bytes, report.total)),
                style = MaterialTheme.typography.titleLarge,
            )
        }
    }

    // First what's in it, once that's read, so that the files below don't move under your finger.
    if (!isRead) {
        GroupNote(stringResource(R.string.storage_counting))
        return@SettingsPage
    }
    if (part == StoragePart.MESSAGES) for (file in messageFiles) MessageFileSections(file)
    if (part == StoragePart.APP && apk != null) {
        GroupHeading(stringResource(R.string.storage_apk))
        Group {
            listOf(
                R.string.storage_apk_code to apk.code,
                R.string.storage_apk_libraries to apk.libraries,
                R.string.storage_apk_emoji to apk.emoji,
                R.string.storage_apk_rest to apk.rest,
            ).sortedByDescending { it.second }.forEach { (name, bytes) -> SizeRow(stringResource(name), size(bytes)) }
        }
    }

    if (usage.count == 0) return@SettingsPage
    val more = usage.count - usage.largest.size
    GroupHeading(stringResource(if (more > 0) R.string.storage_largest_files else R.string.storage_files))
    Group { for (file in usage.largest) SizeRow(file.path, size(file.bytes), isPath = true) }
    if (more > 0) {
        val rest = usage.bytes - usage.largest.sumOf { it.bytes }
        GroupNote(pluralStringResource(R.plurals.storage_more_files, more, number(more.toLong()), size(rest)))
    }
}

@Composable
private fun MessageFileSections(file: MessageFile) {
    Group {
        SizeRow(stringResource(R.string.storage_database), number(file.messages))
        file.completeSince?.let { SizeRow(stringResource(R.string.storage_database_complete), date(it)) }
        file.oldest?.let { SizeRow(stringResource(R.string.storage_database_oldest), date(it)) }
        SizeRow(stringResource(R.string.storage_database_free), size(file.freeBytes))
    }
    GroupHeading(stringResource(R.string.storage_tables))
    if (file.tables.any { it.bytes == null }) GroupNote(stringResource(R.string.storage_tables_unknown))
    Group {
        for (table in file.tables) {
            val kind = table.rows?.let { pluralStringResource(R.plurals.storage_rows, it.toInt(), number(it)) }
                ?: stringResource(R.string.storage_index)
            SizeRow(table.name, table.bytes?.let { size(it) }.orEmpty(), kind)
        }
    }
}

/** A name with its size, or another value, at the end of the line, and [note] below, whose part [link] does [onOpenLink]. */
@Composable
internal fun SizeRow(
    name: String,
    value: String,
    note: String? = null,
    isPath: Boolean = false,
    link: String? = null,
    onOpenLink: () -> Unit = {},
) {
    val style = if (isPath) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge
    GroupRow(
        below = note?.let {
            {
                if (link ==
                    null
                ) {
                    Text(it)
                } else {
                    TextWithLink(it, link, onOpenLink)
                }
            }
        },
        end = { Value(value, style) },
    ) { Text(name, style = style) }
}

/** The size in a row is as important as its name, and not a small note as Material's text at the end of a row. */
@Composable
private fun Value(text: String, style: TextStyle) = Text(text, color = MaterialTheme.colorScheme.onSurface, style = style)

@Composable
internal fun Muted(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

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

/** Of the largest parts, by their size. They're channel colors as they are, as darker ones for light would turn the yellow brown. */
private val PartColors: List<Color> = listOf(
    ChannelPalette[2][3], // blue
    ChannelPalette[1][0], // light green
    ChannelPalette[1][5], // yellow
    ChannelPalette[0][3], // orange red
    ChannelPalette[3][4], // purple
).map { Color(it.toColorInt()) }

/** The largest parts have a color each, by their place in the list, and the small ones are all grey. */
@Composable
private fun StorageReport.colors(): Map<StoragePart, Color> {
    val rest = MaterialTheme.colorScheme.outline
    return parts.withIndex().associate { (index, usage) ->
        val isDrawn = usage.bytes >= total * SMALLEST_DRAWN
        usage.part to (PartColors.getOrNull(index)?.takeIf { isDrawn } ?: rest)
    }
}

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
