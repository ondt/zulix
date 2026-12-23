package dev.ondt.zulix.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.ondt.zulix.R
import dev.ondt.zulix.data.debug.Simulation
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupChoice
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.TextAction

@get:StringRes
internal val Simulation.title: Int
    get() = when (this) {
        Simulation.NORMAL -> R.string.simulation_normal
        Simulation.OFFLINE -> R.string.simulation_offline
        Simulation.UNREACHABLE -> R.string.simulation_unreachable
        Simulation.SLOW_1500 -> R.string.simulation_slow_1500
        Simulation.SLOW_5000 -> R.string.simulation_slow_5000
        Simulation.SLOW_10000 -> R.string.simulation_slow_10000
    }

/** On top of the debug page while the network isn't the real one, or it would look like a bug. */
@Composable
internal fun NetworkSimulationMark(mode: Simulation, onEnd: () -> Unit) = Group {
    GroupRow(container = MaterialTheme.colorScheme.errorContainer) {
        Column(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.simulation_on, stringResource(mode.title)))
            TextAction(stringResource(R.string.simulation_end), onEnd, Modifier.align(Alignment.End))
        }
    }
}

/** The debug page's choice of a network that's worse than the real one. */
@Composable
internal fun NetworkSimulationChoices(
    mode: Simulation,
    isAlsoNextStart: Boolean,
    onSet: (Simulation) -> Unit,
    onSetAlsoNextStart: (Boolean) -> Unit,
) {
    GroupHeading(stringResource(R.string.network_simulation))
    Group(Modifier.selectableGroup()) {
        for (choice in Simulation.entries) GroupChoice(stringResource(choice.title), choice == mode, { onSet(choice) })
    }
    if (mode != Simulation.NORMAL) {
        Group {
            GroupSwitch(
                stringResource(R.string.simulation_next_start),
                isAlsoNextStart,
                onSetAlsoNextStart,
                summary = stringResource(R.string.simulation_next_start_summary),
            )
        }
    }
    GroupNote(stringResource(R.string.simulation_note))
}
