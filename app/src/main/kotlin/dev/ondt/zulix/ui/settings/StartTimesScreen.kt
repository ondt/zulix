package dev.ondt.zulix.ui.settings

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.data.debug.DebugLogs
import dev.ondt.zulix.data.debug.StartEntry
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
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
            val medians =
                resources.medians(all).joinToString("\n") { (name, value, note) -> "$name: $value\n$note".replace("\n", "\n    ") }
            medians + "\n\n" + logText(all, { it.at }, resources::title, resources::details)
        }
    }
    val columns = rememberColumns(entries.orEmpty())
    LogPage(stringResource(R.string.start_times), onBack, copy, onClear.takeUnless { entries.isNullOrEmpty() }) {
        item { GroupNote(stringResource(R.string.start_times_note)) }
        if (entries == null) return@LogPage
        if (entries.isEmpty()) {
            item { GroupNote(stringResource(R.string.start_times_empty)) }
            return@LogPage
        }
        val medians = resources.medians(entries)
        if (medians.isNotEmpty()) {
            item {
                GroupHeading(stringResource(R.string.start_median))
                Group { for ((name, value, note) in medians) SizeRow(name, value, note) }
            }
        }
        // The longest that isn't far from the usual fills the width. Longer ones are cut off, or the rest would be too short to compare.
        val totals = entries.map { it.total }.filter { it > 0 }
        val typical = totals.median() ?: 1
        val scale = totals.filter { it <= typical * 2 }.maxOrNull() ?: 1
        logRows(entries, { it.at }) { entry, shapes ->
            if (entry.kind == StartEntry.Kind.NOT_RECORDED) {
                LogRow(entry.at, resources.title(entry), emptyList(), shapes)
            } else {
                GroupRow(shapes = shapes) { Start(entry, scale, columns) }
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
    Triple(getString(group.title), duration(content), listOfNotNull(server, count).joinToString("\n") { it.capitalized() })
}

private fun Resources.title(entry: StartEntry): String {
    if (entry.kind == StartEntry.Kind.NOT_RECORDED) return getString(R.string.log_not_recorded)
    val name = getString(StartGroup.entries.first { it.has(entry) }.title)
    return if (entry.content == null) name else getString(R.string.start_title, name, duration(entry.content))
}

private fun Resources.points(entry: StartEntry): List<String> = listOfNotNull(
    entry.firstFrame?.let { getString(R.string.start_first_frame, duration(it)) },
    entry.server?.let { getString(R.string.start_server, duration(it)) },
)

private fun Resources.simulated(entry: StartEntry) = listOfNotNull(getString(R.string.start_simulated).takeIf { entry.isSimulated })

private fun String.capitalized() = replaceFirstChar { it.uppercase() }

/** All of it in words, for copying. */
private fun Resources.details(entry: StartEntry): List<String> =
    points(entry) + entry.parts().map { (part, time) -> getString(R.string.start_part, getString(part.title), duration(time)) } +
        simulated(entry)

/** How wide the names of the parts and their times get, so that the bars of all starts line up. */
private class PartColumns(val names: Dp, val times: Dp)

@Composable
private fun rememberColumns(entries: List<StartEntry>): PartColumns {
    val resources = LocalResources.current
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodyMedium
    return remember(entries, resources, density, measurer, style) {
        fun widest(texts: List<String>) = with(density) { (texts.maxOfOrNull { measurer.measure(it, style).size.width } ?: 0).toDp() }
        PartColumns(
            names = widest(StartPart.entries.map { resources.getString(it.title) }),
            times = widest(entries.flatMap { it.parts() }.map { (_, time) -> resources.duration(time) }.distinct()),
        )
    }
}

/** One start, with each of its parts on a line of its own, beginning where the one before ended. TalkBack reads it as one. */
@Composable
private fun Start(entry: StartEntry, scale: Long, columns: PartColumns) {
    val resources = LocalResources.current
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        // Large text leaves too little next to it, so the bars go below it.
        val isBeside = maxWidth - columns.names - columns.times - PART_GAP * 2 >= NARROWEST_BARS
        Column {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    resources.title(entry).withUnbrokenTimes(),
                    Modifier.weight(1f).alignByBaseline(),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    clock(entry.at),
                    Modifier.alignByBaseline(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            for (fact in resources.points(entry) + resources.simulated(entry)) Muted(fact.capitalized().withUnbrokenTimes())
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(if (isBeside) 4.dp else 8.dp)) {
                var begin = 0L
                for ((part, time) in entry.parts()) {
                    PartLine(part, begin, time, scale, columns.takeIf { isBeside })
                    begin += time
                }
            }
        }
    }
}

/** With [columns], the bar is between the name and the time, else below them. */
@Composable
private fun PartLine(part: StartPart, begin: Long, time: Long, scale: Long, columns: PartColumns?) {
    val name = @Composable { modifier: Modifier ->
        Text(
            stringResource(part.title),
            modifier,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    val duration = @Composable { modifier: Modifier ->
        Text(
            LocalResources.current.duration(time),
            modifier,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.End,
            maxLines = 1,
        )
    }
    if (columns != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(PART_GAP), verticalAlignment = Alignment.CenterVertically) {
            name(Modifier.width(columns.names))
            PartBar(part, begin, time, scale, Modifier.weight(1f))
            duration(Modifier.width(columns.times))
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(PART_GAP)) {
                name(Modifier.weight(1f))
                duration(Modifier)
            }
            PartBar(part, begin, time, scale, Modifier.fillMaxWidth())
        }
    }
}

/**
 * [scale] is the time that fills the width. A part that goes on beyond it ends in a point there.
 * Waiting for the server is hatched, as it isn't Zulix's own work.
 */
@Composable
private fun PartBar(part: StartPart, begin: Long, time: Long, scale: Long, modifier: Modifier) {
    val color = with(MaterialTheme.colorScheme) { if (part == StartPart.WAITING) onSurfaceVariant else primary }
    Canvas(modifier.height(12.dp)) {
        val isCut = begin + time > scale
        val narrowest = (if (isCut) 14.dp else 3.dp).toPx()
        val left = (size.width * begin / scale).coerceAtMost(size.width - narrowest).coerceAtLeast(0f)
        val right = if (isCut) size.width else (size.width * (begin + time) / scale).coerceAtLeast(left + narrowest)
        val isHatched = part == StartPart.WAITING
        val line = 1.5.dp.toPx()
        // An outline is drawn half on each side of its path.
        val inset = if (isHatched) line / 2 else 0f
        val bounds = Rect(left + inset, inset, right - inset, size.height - inset)
        val shape = if (isCut) pointed(bounds, 6.dp.toPx()) else rounded(bounds, 3.dp.toPx())
        if (!isHatched) return@Canvas drawPath(shape, color)
        clipPath(shape) {
            var x = left - size.height
            while (x < right) {
                drawLine(color, Offset(x, size.height), Offset(x + size.height, 0f), line)
                x += 7.dp.toPx()
            }
        }
        drawPath(shape, color, style = Stroke(line))
    }
}

private fun rounded(bounds: Rect, radius: Float) = Path().apply { addRoundRect(RoundRect(bounds, CornerRadius(radius))) }

private fun pointed(bounds: Rect, point: Float) = Path().apply {
    moveTo(bounds.left, bounds.top)
    lineTo(bounds.right - point, bounds.top)
    lineTo(bounds.right, bounds.center.y)
    lineTo(bounds.right - point, bounds.bottom)
    lineTo(bounds.left, bounds.bottom)
    close()
}

/** Keeps each number on the same line as its unit. */
private fun String.withUnbrokenTimes() = replace(Regex("(?<=\\d) "), "\u00A0")

private val PART_GAP = 8.dp

/** With less room for them than this, the bars go below the names. */
private val NARROWEST_BARS = 96.dp
