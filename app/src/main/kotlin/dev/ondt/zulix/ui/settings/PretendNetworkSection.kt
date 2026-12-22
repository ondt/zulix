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
import dev.ondt.zulix.data.debug.Pretend
import dev.ondt.zulix.ui.theme.ZulixTheme

@get:StringRes
internal val Pretend.title: Int
    get() = when (this) {
        Pretend.NORMAL -> R.string.pretend_normal
        Pretend.OFFLINE -> R.string.pretend_offline
        Pretend.UNREACHABLE -> R.string.pretend_unreachable
        Pretend.SLOW_1500 -> R.string.pretend_slow_1500
        Pretend.SLOW_5000 -> R.string.pretend_slow_5000
        Pretend.SLOW_10000 -> R.string.pretend_slow_10000
    }

/** On top of the debug page while the network isn't the real one, or it would look like a bug. */
@Composable
internal fun PretendNetworkMark(mode: Pretend, onEnd: () -> Unit) = Section {
    Column(
        Modifier.fillMaxWidth().background(ZulixTheme.colors.errorBackground, RoundedCornerShape(8.dp))
            .padding(start = 12.dp, end = 12.dp, top = 10.dp),
    ) {
        Text(stringResource(R.string.pretend_on, stringResource(mode.title)))
        TextButton(onEnd, Modifier.align(Alignment.End)) { Text(stringResource(R.string.pretend_end)) }
    }
}

/** The debug page's choice of a network that's worse than the real one. */
@Composable
internal fun PretendNetworkChoices(
    mode: Pretend,
    isAlsoNextStart: Boolean,
    onSet: (Pretend) -> Unit,
    onSetAlsoNextStart: (Boolean) -> Unit,
) = Section {
    SectionHeading(stringResource(R.string.pretend_network))
    Muted(stringResource(R.string.pretend_note))
    Column(Modifier.selectableGroup()) {
        for (choice in Pretend.entries) {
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
    if (mode != Pretend.NORMAL) {
        SwitchRow(
            stringResource(R.string.pretend_next_start),
            isAlsoNextStart,
            onSetAlsoNextStart,
            stringResource(R.string.pretend_next_start_summary),
        )
    }
}
