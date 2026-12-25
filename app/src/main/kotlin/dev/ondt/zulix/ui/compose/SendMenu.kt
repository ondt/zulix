package dev.ondt.zulix.ui.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.AppMenu
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.currentMinute
import dev.ondt.zulix.ui.components.menuColor
import dev.ondt.zulix.ui.components.onHold
import java.time.Instant

/**
 * Gives the [button] that sends a new message the menu that the web app has beside it (send_later_popover.hbs), when it's
 * held. As there, it opens also while the message can't be sent yet.
 */
@Composable
internal fun WithSendMenu(
    use: MessageBoxUse,
    /** The messages that wait to be sent, in all conversations. */
    scheduled: Int,
    /** The time chosen last. */
    last: Instant?,
    onUse: (Tool) -> Unit,
    toolState: @Composable (Tool) -> ToolState,
    entersSend: Boolean,
    button: @Composable (Modifier) -> Unit,
) {
    if (use.purpose != Purpose.SEND) return button(Modifier)
    var isOpen by remember { mutableStateOf(false) }

    @Composable
    fun action(tool: Tool, group: Int, isChecked: Boolean? = null, end: (@Composable () -> Unit)? = null) =
        MenuAction(stringResource(tool.fullLabel), tool.icon, toolState(tool).isEnabled, isChecked, end, group) { onUse(tool) }

    Box {
        val label = stringResource(R.string.send_options)
        button(
            Modifier.onHold { isOpen = true }.semantics {
                onLongClick(label) {
                    isOpen = true
                    true
                }
            },
        )
        val schedule = action(Tool.SCHEDULE, group = 2)
        val again = last?.takeIf { it > currentMinute() }
        val onScheduleFor = use.onScheduleFor
        AppMenu(
            isOpen,
            { isOpen = false },
            // What's used most is nearest to the button.
            listOfNotNull(
                action(Tool.ENTER_SENDS, group = 0, isChecked = entersSend),
                action(Tool.SCHEDULED, group = 1) {
                    UnreadCount(scheduled, background = menuColor, description = R.plurals.scheduled_count)
                },
                action(Tool.DRAFTS, group = 1) { UnreadCount(use.drafts, background = menuColor, description = R.plurals.draft_count) },
                schedule,
                if (again != null && onScheduleFor != null) {
                    MenuAction(scheduleForLabel(again), R.drawable.ic_symbol_calendar_clock, schedule.isEnabled, group = schedule.group) {
                        onScheduleFor(again)
                    }
                } else {
                    null
                },
                action(Tool.NEW_MESSAGE, group = 2).takeIf { it.isEnabled },
            ),
            isAbove = true,
        )
    }
}
