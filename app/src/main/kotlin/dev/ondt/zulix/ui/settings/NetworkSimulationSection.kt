package dev.ondt.zulix.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.data.debug.Simulation
import dev.ondt.zulix.ui.theme.ZulixTheme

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
internal fun NetworkSimulationMark(mode: Simulation, onEnd: () -> Unit) = Section {
    Column(
        Modifier.fillMaxWidth().background(ZulixTheme.colors.errorBackground, RoundedCornerShape(8.dp))
            .padding(start = 12.dp, end = 12.dp, top = 10.dp),
    ) {
        Text(stringResource(R.string.simulation_on, stringResource(mode.title)))
        TextButton(onEnd, Modifier.align(Alignment.End)) { Text(stringResource(R.string.simulation_end)) }
    }
}

/** The debug page's choice of a network that's worse than the real one. */
@Composable
internal fun NetworkSimulationChoices(
    mode: Simulation,
    isAlsoNextStart: Boolean,
    onSet: (Simulation) -> Unit,
    onSetAlsoNextStart: (Boolean) -> Unit,
) = Section {
    SectionHeading(stringResource(R.string.network_simulation))
    Muted(stringResource(R.string.simulation_note))
    Column(Modifier.selectableGroup()) {
        for (choice in Simulation.entries) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .selectable(choice == mode, role = Role.RadioButton, onClick = { onSet(choice) }),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(choice == mode, onClick = null)
                Text(stringResource(choice.title), Modifier.weight(1f))
            }
        }
    }
    if (mode != Simulation.NORMAL) {
        SwitchRow(
            stringResource(R.string.simulation_next_start),
            isAlsoNextStart,
            onSetAlsoNextStart,
            stringResource(R.string.simulation_next_start_summary),
        )
    }
}
