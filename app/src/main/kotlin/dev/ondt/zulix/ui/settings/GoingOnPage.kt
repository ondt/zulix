package dev.ondt.zulix.ui.settings

import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupChoice
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.feed.EndOfUnread
import dev.ondt.zulix.ui.feed.GoingOnChoices
import dev.ondt.zulix.ui.feed.GoingOnViewModel
import dev.ondt.zulix.ui.feed.ReadingStep

/** How the button over the messages goes through unread ones, and what leads on to the next conversation. */
@Composable
fun GoingOnScreen(onBack: () -> Unit, viewModel: GoingOnViewModel = hiltViewModel()) {
    val choices by viewModel.choices.collectAsStateWithLifecycle()
    GoingOnContent(choices, viewModel::change, onBack)
}

@Composable
fun GoingOnContent(choices: GoingOnChoices, onChange: ((GoingOnChoices) -> GoingOnChoices) -> Unit, onBack: () -> Unit) =
    SettingsPage(stringResource(R.string.going_on), onBack) {
        GroupHeading(stringResource(R.string.going_on_step))
        Group(Modifier.selectableGroup()) {
            for (step in ReadingStep.entries) {
                GroupChoice(
                    stringResource(step.title),
                    step == choices.step,
                    { onChange { it.copy(step = step) } },
                    stringResource(step.summary),
                )
            }
        }
        Group {
            GroupSwitch(
                stringResource(R.string.going_on_opens_long),
                choices.opensLong,
                { isOn -> onChange { it.copy(opensLong = isOn) } },
                summary = stringResource(R.string.going_on_opens_long_summary),
            )
        }
        GroupNote(stringResource(R.string.going_on_hold_note))

        GroupHeading(stringResource(R.string.going_on_end))
        Group(Modifier.selectableGroup()) {
            for (end in EndOfUnread.entries) {
                GroupChoice(
                    stringResource(end.title),
                    end == choices.end,
                    { onChange { it.copy(end = end) } },
                    end.summary?.let { stringResource(it) },
                )
            }
        }
        Group {
            GroupSwitch(
                stringResource(R.string.settings_swipe_bar),
                choices.hasSwipe,
                { isOn -> onChange { it.copy(hasSwipe = isOn) } },
                summary = stringResource(R.string.settings_swipe_bar_summary),
            )
            // Last, so that nothing moves when it comes or goes.
            if (choices.end == EndOfUnread.ARROW) {
                GroupSwitch(
                    stringResource(R.string.going_on_pause),
                    choices.hasPause,
                    { isOn -> onChange { it.copy(hasPause = isOn) } },
                    summary = stringResource(R.string.going_on_pause_summary),
                )
            }
        }
    }
