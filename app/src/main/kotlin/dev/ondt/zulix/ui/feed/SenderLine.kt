package dev.ondt.zulix.ui.feed

import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min

/**
 * The line with a message's sender, all on one baseline: [name] with the icons that belong to it, [notice] ("EDITED")
 * after them, and [star] and [time] at the end.
 *
 * With large text there isn't room for all of it. The web app cuts the name short there, down to a letter or two in a
 * narrow window. Here a name keeps [NAME_EMS], or all of it if it's shorter: what leaves it less goes to a second
 * line, first the [notice], and if that isn't enough, the [star] and the [time] too.
 *
 * For a /me message, [name] is its whole text, which starts with the name, so [nameWidth] says how wide that is.
 */
@Composable
internal fun SenderLine(
    modifier: Modifier,
    name: @Composable () -> Unit,
    notice: @Composable () -> Unit,
    star: @Composable () -> Unit,
    time: @Composable () -> Unit,
    nameWidth: (Measurable) -> Int = { it.maxIntrinsicWidth(Constraints.Infinity) },
) {
    val fontSize = LocalTextStyle.current.fontSize
    Layout(listOf(name, notice, star, time), modifier) { (names, notices, stars, times), constraints ->
        val width = constraints.maxWidth
        val loose = Constraints(maxWidth = width)
        val icons = names.drop(1).map { it.measure(loose) }
        val edited = notices.firstOrNull()?.measure(loose)
        val starred = stars.firstOrNull()?.measure(loose)
        val sent = times.first().measure(loose)

        val gap = EndGap.roundToPx()
        val editedWidth = if (edited == null) 0 else NoticeGap.roundToPx() + edited.width
        val starWidth = if (starred == null) 0 else gap + starred.width
        val endWidth = starWidth + gap + sent.width
        val iconsWidth = icons.sumOf { it.width }
        val room = width - iconsWidth
        val needed = min(nameWidth(names.first()), (NAME_EMS * fontSize.toPx()).toInt())
        val isNoticeBeside = room - endWidth - editedWidth >= needed
        val isEndBeside = room - endWidth >= needed

        val nameRoom = room - (if (isEndBeside) endWidth else 0) - (if (isNoticeBeside) editedWidth else 0)
        val text = names.first().measure(Constraints(maxWidth = max(0, nameRoom)))

        // The icons are centered on the name and the notice, and the star has its own place from the top.
        val besideName = listOfNotNull(text, edited.takeIf { isNoticeBeside })
        val nameBaseline = besideName.maxOf { it.baseline }
        val nameHeight = max(nameBaseline + besideName.maxOf { it.height - it.baseline }, icons.maxOfOrNull { it.height } ?: 0)
        val baseline = if (isEndBeside) max(nameBaseline, sent.baseline) else nameBaseline
        val top = baseline - nameBaseline
        var firstHeight = top + nameHeight
        if (isEndBeside) firstHeight = maxOf(firstHeight, baseline + sent.height - sent.baseline, starred?.height ?: 0)

        val below = listOfNotNull(edited.takeIf { !isNoticeBeside }, sent.takeIf { !isEndBeside })
        val belowBaseline = below.maxOfOrNull { it.baseline } ?: 0
        val belowHeight = below.maxOfOrNull { belowBaseline + it.height - it.baseline } ?: 0

        layout(width, firstHeight + belowHeight) {
            var x = 0
            text.placeRelative(x, baseline - text.baseline)
            x += text.width
            for (icon in icons) {
                icon.placeRelative(x, top + Alignment.CenterVertically.align(icon.height, nameHeight))
                x += icon.width
            }
            val belowLine = firstHeight + belowBaseline
            if (isNoticeBeside) {
                edited?.placeRelative(x + NoticeGap.roundToPx(), baseline - edited.baseline)
            } else {
                edited?.placeRelative(0, belowLine - edited.baseline)
            }
            sent.placeRelative(width - sent.width, (if (isEndBeside) baseline else belowLine) - sent.baseline)
            // As high beside the time on either line.
            starred?.placeRelative(width - endWidth + gap, if (isEndBeside) 0 else belowLine - baseline)
        }
    }
}

private val Placeable.baseline get() = this[FirstBaseline].takeIf { it != AlignmentLine.Unspecified } ?: 0

/** About 16 letters, so most names are whole. At the default text size that fits beside all the rest on most phones. */
private const val NAME_EMS = 8

/** The web app's 4px. */
private val NoticeGap = 4.5.dp

/** Before the star and the time. */
private val EndGap = 8.dp
