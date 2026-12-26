package dev.ondt.zulix.ui.feed

import androidx.annotation.StringRes
import dev.ondt.zulix.R

/**
 * What a step to a message goes by, all in pixels and down from the top of what shows of the feed, below the bar stuck there.
 * [height] is the room down to the message box, and [free] down to the button, under which nothing counts as seen.
 */
internal class StepView(
    val height: Int,
    val free: Int,
    /** The message's own height, or 0 while it's not known. */
    val size: Int,
    /** Where in the message the part begins that hasn't been on the screen. */
    val unseen: Int,
    /** Two lines, which show again above that part. */
    val repeated: Int,
) {
    val isTall get() = size > free

    /** For the next part of a tall message, or its start. */
    val nextPart get() = -(unseen - repeated).coerceAtLeast(0)

    /** For all of it to be just above the button. */
    val justWhole get() = free - size
}

/**
 * How far a tap on the button over the messages goes: [place] says where the top of the next message is to be, from the top of
 * the feed. The list never moves back up for it, and only as far as its end.
 */
enum class ReadingStep(
    @param:StringRes val title: Int,
    @param:StringRes val summary: Int,
    /** Whether only the message a tap goes to becomes read, whatever else is on the screen, until you scroll yourself. */
    val isOneByOne: Boolean = false,
    internal val place: (StepView) -> Int,
) {
    ONE(R.string.going_on_step_one, R.string.going_on_step_one_summary, isOneByOne = true, place = {
        if (it.isTall) it.nextPart else minOf(it.height * 2 / 5, it.justWhole)
    }),
    TOP(R.string.going_on_step_top, R.string.going_on_step_top_summary, place = { if (it.isTall) it.nextPart else 0 }),
    FIT(R.string.going_on_step_fit, R.string.going_on_step_fit_summary, place = {
        if (it.isTall) maxOf(it.nextPart, it.justWhole) else it.justWhole
    }),
}
