package dev.ondt.zulix.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.data.AnimationSpeeds
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

/** The debug page's slider for how fast animations are, see [dev.ondt.zulix.ui.AnimationSpeed]. */
@Composable
internal fun AnimationSpeedChoice(speed: Float, onSet: (Float) -> Unit) {
    val title = stringResource(R.string.animation_speed)
    val slider =
        rememberSliderState(AnimationSpeeds.indexOf(speed).toFloat(), AnimationSpeeds.size - 2, 0f..AnimationSpeeds.lastIndex.toFloat())
    // Until what was chosen last is saved, or the thumb would go back to one passed on the way.
    var asked by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(speed, asked) {
        if (asked == speed) asked = null
        if (asked == null) slider.value = AnimationSpeeds.indexOf(speed).toFloat()
    }
    val shown = AnimationSpeeds[slider.value.roundToInt()]
    val value = stringResource(R.string.animation_speed_value, NumberFormat.getNumberInstance(Locale.ENGLISH).format(shown))
    GroupHeading(title) {
        // The slider says it itself.
        Text(
            value,
            Modifier.padding(end = 16.dp).clearAndSetSemantics {},
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
    Group {
        GroupRow {
            Slider(
                slider,
                onValueChange = {
                    slider.value = it
                    val now = AnimationSpeeds[slider.value.roundToInt()]
                    if (now != (asked ?: speed)) {
                        asked = now
                        onSet(now)
                    }
                },
                Modifier.semantics {
                    contentDescription = title
                    stateDescription = value
                },
            )
        }
    }
    GroupNote(stringResource(R.string.animation_speed_note))
}
