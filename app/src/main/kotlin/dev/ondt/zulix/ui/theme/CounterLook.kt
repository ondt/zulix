package dev.ondt.zulix.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The colors of unread counters, on rows and tabs alike, of the @ beside them and of the time in unread rows. Only one
 * of the two is violet, the counter or the time. [ZulixTheme] puts the chosen ones into [ZulixColors], and nothing else
 * knows which are chosen. What's muted is the same in both, [ZulixColors.mutedCounter].
 *
 * TODO: Only one of these will stay. Then its colors go into [LightColors] and [DarkColors], and this file, the
 * parameter of [ZulixTheme] and the row in the settings (CounterLookRow) go.
 */
enum class CounterLook(internal val dark: CounterColors, internal val light: CounterColors) {
    GRAY(
        dark = CounterColors(
            fill = Color(0xFF4B4B4D),
            digits = Color(0xFFE4E4E5),
            mention = Color(0xFFA3A3A5),
            time = DarkRoles.primary,
        ),
        light = CounterColors(
            fill = Color(0xFFD2D2D3),
            digits = Color(0xFF1E1E1F),
            mention = Color(0xFF737375),
            time = LightRoles.primary,
        ),
    ),
    VIOLET(
        dark = violet(DarkRoles, mention = Color(0xFF8A7FDA)),
        light = violet(LightRoles, mention = Color(0xFF6462BE)),
    ),
    ;

    fun on(colors: ZulixColors): ZulixColors = colors.copy(counter = if (colors.isDark) dark else light)
}

private fun violet(roles: ColorScheme, mention: Color) = CounterColors(
    fill = roles.primaryContainer,
    digits = roles.onPrimaryContainer,
    mention = mention,
    time = roles.onSurfaceVariant,
)

/** The chosen [CounterLook], kept on this phone. */
@Singleton
class CounterLooks @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.COUNTER_LOOK]

    val chosen: StateFlow<CounterLook> =
        store.state { saved -> CounterLook.entries.find { it.name == saved[LOOK] } ?: CounterLook.GRAY }

    fun choose(look: CounterLook) = store.change { it[LOOK] = look.name }

    private companion object {
        val LOOK = stringPreferencesKey("look")
    }
}

@HiltViewModel
class CounterLookViewModel @Inject constructor(private val looks: CounterLooks) : ViewModel() {
    val chosen: StateFlow<CounterLook> = looks.chosen

    fun choose(look: CounterLook) = looks.choose(look)
}
