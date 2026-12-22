package dev.ondt.zulix.ui.settings

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.data.debug.DebugLogs
import dev.ondt.zulix.data.debug.StartEntry
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class StartTimesViewModel @Inject constructor(private val logs: DebugLogs) : ViewModel() {
    /** Oldest first, or null until read. */
    val entries: StateFlow<List<StartEntry>?> =
        logs.starts.entries.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun clear() {
        viewModelScope.launch { logs.starts.clear() }
    }
}

/** From Debug: how long the last starts took, and on what. */
@Composable
fun StartTimesScreen(onBack: () -> Unit, viewModel: StartTimesViewModel = hiltViewModel()) {
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    StartTimesContent(entries, onBack, viewModel::clear)
}

/** What a start spends its time on, one after another. */
private enum class StartPart(@param:StringRes val title: Int) {
    STARTING(R.string.start_part_starting),
    READING(R.string.start_part_reading),
    DRAWING(R.string.start_part_drawing),
    WAITING(R.string.start_part_waiting),
}

/** The parts with their times in milliseconds, in the order they came. */
private fun StartEntry.parts(): List<Pair<StartPart, Long>> {
    val points = buildList {
        add(StartPart.STARTING to created)
        add(StartPart.READING to opened)
        // With nothing saved, there's nothing to draw before the server answers.
        if (hadSaved == false) add(StartPart.WAITING to server)
        add(StartPart.DRAWING to (content ?: firstFrame)) // none if a page of Settings opened again
        if (hadSaved != false) add(StartPart.WAITING to server)
    }
    var end = 0L
    return points.mapNotNull { (part, at) ->
        if (at == null) return@mapNotNull null
        (part to at - end).takeIf { it.second > 0 }?.also { end = at }
    }
}

private val StartEntry.total get() = parts().sumOf { it.second }

/** Starts that compare with each other. */
private enum class StartGroup(@param:StringRes val title: Int, val has: (StartEntry) -> Boolean) {
    COLD(R.string.start_cold, { it.kind == StartEntry.Kind.COLD && it.hadSaved != false }),
    COLD_WITHOUT_SAVED(R.string.start_cold_without_saved, { it.kind == StartEntry.Kind.COLD && it.hadSaved == false }),
    WARM(R.string.start_warm, { it.kind == StartEntry.Kind.WARM }),
}

private fun List<Long>.median(): Long? = sorted().let { all ->
    if (all.isEmpty()) null else (all[(all.size - 1) / 2] + all[all.size / 2]) / 2
}

@Composable
fun StartTimesContent(entries: List<StartEntry>?, onBack: () -> Unit, onClear: () -> Unit) {
    val resources = LocalResources.current
    val copy = entries?.takeIf { it.isNotEmpty() }?.let { all ->
        { resources: Resources ->
            val medians = resources.medians(all).joinToString("\n") { (name, value, note) -> "$name: $value ($note)" }
            medians + "\n\n" + logText(all, { it.at }, resources::title, resources::details)
        }
    }
    LogPage(stringResource(R.string.start_times), onBack, copy, onClear.takeUnless { entries.isNullOrEmpty() }) {
        item { PageNote(stringResource(R.string.start_times_note)) }
        if (entries == null) return@LogPage
        if (entries.isEmpty()) {
            item { Section { Muted(stringResource(R.string.start_times_empty)) } }
            return@LogPage
        }
        val medians = resources.medians(entries)
        if (medians.isNotEmpty()) {
            item {
                SectionDivider()
                Section {
                    SectionHeading(stringResource(R.string.start_median))
                    for ((name, value, note) in medians) SizeRow(name, value, note)
                }
                SectionDivider()
            }
        }
        item { Section { Legend() } }
        // One that took much longer than the rest is cut off rather than making the others too short to compare.
        val typical = entries.map { it.total }.filter { it > 0 }.median() ?: 1
        val scale = minOf(entries.maxOf { it.total }, typical * 3).coerceAtLeast(1)
        logRows(entries, { it.at }) { entry ->
            Column {
                LogRow(entry.at, resources.title(entry), resources.details(entry))
                if (entry.kind != StartEntry.Kind.NOT_RECORDED) PartsBar(entry, scale)
            }
        }
    }
}

/** Name, time to the first content, and what else there is to say, for each group with any. */
private fun Resources.medians(entries: List<StartEntry>): List<Triple<String, String, String>> = StartGroup.entries.mapNotNull { group ->
    val starts = entries.filter { !it.isSimulated && it.content != null && group.has(it) }
    val content = starts.mapNotNull { it.content }.median() ?: return@mapNotNull null
    val count = getQuantityString(R.plurals.start_count, starts.size, starts.size)
    val server = starts.mapNotNull { it.server }.median()?.let { getString(R.string.start_server, duration(it)) }
    Triple(getString(group.title), duration(content), listOfNotNull(server, count).joinToString(", "))
}

private fun Resources.title(entry: StartEntry): String {
    if (entry.kind == StartEntry.Kind.NOT_RECORDED) return getString(R.string.log_not_recorded)
    val name = getString(StartGroup.entries.first { it.has(entry) }.title)
    return if (entry.content == null) name else getString(R.string.start_title, name, duration(entry.content))
}

private fun Resources.details(entry: StartEntry): List<String> = listOfNotNull(
    entry.firstFrame?.let { getString(R.string.start_first_frame, duration(it)) },
    entry.server?.let { getString(R.string.start_server, duration(it)) },
) + entry.parts().map { (part, time) -> getString(R.string.start_part, getString(part.title), duration(time)) } +
    listOfNotNull(getString(R.string.start_simulated).takeIf { entry.isSimulated })

/** The words above it say the same. */
@Composable
private fun PartsBar(entry: StartEntry, scale: Long) {
    val parts = entry.parts()
    val total = entry.total
    if (total <= 0) return
    Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp).clearAndSetSemantics {}) {
        Row(
            Modifier.fillMaxWidth((total.toFloat() / scale).coerceIn(0.01f, 1f)).height(12.dp).clip(RoundedCornerShape(3.dp)),
        ) {
            for ((part, time) in parts) Box(Modifier.weight(time.toFloat()).fillMaxHeight().background(color(part)))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend() = FlowRow(
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    for (part in StartPart.entries) {
        Row(
            Modifier.semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(12.dp).background(color(part), RoundedCornerShape(3.dp)))
            Text(stringResource(part.title), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** From the storage page's bar, whose colors any two of can be told apart, for people with color blindness too. */
@Composable
private fun color(part: StartPart): Color {
    val isDark = ZulixTheme.colors.isDark
    return when (part) {
        StartPart.STARTING -> if (isDark) Color(0xFF8F8F8F) else Color(0xFF8A8A8A)
        StartPart.READING -> if (isDark) Color(0xFFA33EA3) else Color(0xFFB927A1)
        StartPart.DRAWING -> if (isDark) Color(0xFFF2E2A6) else Color(0xFFECAB13)
        StartPart.WAITING -> if (isDark) Color(0xFF2F5FEE) else Color(0xFF2F6FEE)
    }
}
