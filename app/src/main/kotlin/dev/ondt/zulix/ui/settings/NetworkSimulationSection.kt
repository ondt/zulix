package dev.ondt.zulix.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.data.debug.Simulation
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupChoice
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupSwitch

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

/**
 * In the debug page's top bar while the network isn't the real one, in red, or it would look like a bug. There it's seen
 * wherever the page is scrolled, and moves nothing as it comes and goes.
 */
@Composable
internal fun EndSimulationButton(onEnd: () -> Unit) = Button(
    onEnd,
    ButtonDefaults.shapes(),
    Modifier.padding(end = 8.dp), // the bar's end is made for icons, which bring space of their own: so it's in line with the groups
    colors = with(MaterialTheme.colorScheme) { ButtonDefaults.buttonColors(errorContainer, onErrorContainer) },
) { Text(stringResource(R.string.simulation_end)) }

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
    // Always there, or the page would move as it comes and goes, and it would be easy to miss.
    Group {
        GroupSwitch(
            stringResource(R.string.simulation_next_start),
            isAlsoNextStart,
            onSetAlsoNextStart,
            summary = stringResource(R.string.simulation_next_start_summary),
            isEnabled = mode != Simulation.NORMAL,
        )
    }
    GroupNote(stringResource(R.string.simulation_note))
}
