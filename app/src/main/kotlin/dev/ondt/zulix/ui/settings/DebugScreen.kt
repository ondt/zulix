package dev.ondt.zulix.ui.settings

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.AppScope
import dev.ondt.zulix.data.DebugOption
import dev.ondt.zulix.data.DebugOptions
import dev.ondt.zulix.data.DebugSettings
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.data.debug.Simulation
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.ChannelColorPicker
import dev.ondt.zulix.ui.channel.SwitchMotion
import dev.ondt.zulix.ui.components.FadeVisibility
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.PartVisibility
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.newconversation.NewMessageLayout
import dev.ondt.zulix.ui.person.ProfileLook
import dev.ondt.zulix.ui.search.RecentSearchesLook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** A page that the debug page opens. */
private class DebugPage(@param:DrawableRes val icon: Int, @param:StringRes val title: Int, val screen: Screen)

/** All of them, in order. */
private val Pages = listOf(
    DebugPage(R.drawable.ic_symbol_database, R.string.storage, Screen.Storage),
    DebugPage(R.drawable.ic_symbol_memory, R.string.memory, Screen.Memory),
    DebugPage(R.drawable.ic_symbol_public, R.string.connection_log, Screen.ConnectionLog),
    DebugPage(R.drawable.ic_symbol_notifications, R.string.push_log, Screen.PushLog),
    DebugPage(R.drawable.ic_symbol_timer, R.string.start_times, Screen.StartTimes),
    DebugPage(R.drawable.ic_symbol_error, R.string.crash_reports, Screen.CrashReports),
)

@HiltViewModel
class DebugViewModel @Inject constructor(
    private val options: DebugOptions,
    private val sessions: SessionManager,
    shown: ShownLogin,
    @param:AppScope private val appScope: CoroutineScope,
) : ViewModel() {
    val effective: StateFlow<DebugSettings> = options.effective
    val saved: StateFlow<DebugSettings> = options.saved

    private val login = shown.orNull

    /** Only for screens of a login. */
    val realm: StateFlow<RealmState?> get() = checkNotNull(login).session.state

    fun setOn(isOn: Boolean) = options.setOn(isOn)

    fun set(option: DebugOption, isOn: Boolean) = options.set(option, isOn)

    fun resetOptions() = options.reset()

    fun setSimulation(mode: Simulation) = options.setSimulation(mode)

    fun setSimulationForNextStart(isWanted: Boolean) = options.setSimulationForNextStart(isWanted)

    fun choose(motion: SwitchMotion) = options.choose(motion)

    fun choose(look: ProfileLook) = options.choose(look)

    fun choose(layout: NewMessageLayout) = options.choose(layout)

    fun choose(look: RecentSearchesLook) = options.choose(look)

    fun choose(picker: ChannelColorPicker) = options.choose(picker)

    fun setAnimationSpeed(speed: Float) = options.setAnimationSpeed(speed)

    // It closes this screen, so it can't run in this screen's scope.
    fun resetSavedData() {
        login?.let { appScope.launch { sessions.resetSavedData(it) } }
    }
}

/**
 * Pages for looking into the app itself, and a switch for each [DebugOption]. It's in every build.
 * Settings has it only with the main switch on, which [rememberDebugUnlock] does. Turned off here,
 * the rest is hidden and nothing made for debugging works, but the page stays until it's left.
 */
@Composable
fun DebugScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit, viewModel: DebugViewModel = hiltViewModel()) {
    val saved by viewModel.saved.collectAsStateWithLifecycle()
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    DebugContent(
        saved,
        realm?.featureLevel,
        onBack,
        onNavigate,
        viewModel::setOn,
        viewModel::set,
        onReset = viewModel::resetSavedData,
        onResetOptions = viewModel::resetOptions,
        onSimulation = viewModel::setSimulation,
        onSimulationForNextStart = viewModel::setSimulationForNextStart,
        onAnimationSpeed = viewModel::setAnimationSpeed,
        variants = { DebugVariants(saved, viewModel) },
    )
}

@Composable
fun DebugContent(
    settings: DebugSettings,
    featureLevel: Int?,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    onSetOn: (Boolean) -> Unit,
    onSet: (DebugOption, Boolean) -> Unit,
    onReset: () -> Unit,
    onResetOptions: () -> Unit,
    onSimulation: (Simulation) -> Unit,
    onSimulationForNextStart: (Boolean) -> Unit,
    onAnimationSpeed: (Float) -> Unit,
    variants: @Composable () -> Unit,
) {
    var isConfirming by rememberSaveable { mutableStateOf(false) }
    SettingsPage(
        stringResource(R.string.debug),
        onBack,
        actions = {
            FadeVisibility(settings.isOn && settings.simulation != Simulation.NORMAL) {
                EndSimulationButton { onSimulation(Simulation.NORMAL) }
            }
        },
    ) {
        MainSwitch(stringResource(R.string.debug_use), settings.isOn, onSetOn)
        PartVisibility(settings.isOn) {
            Group {
                for (page in Pages) {
                    GroupRow(
                        stringResource(page.title),
                        icon = page.icon,
                        onClick = { onNavigate(page.screen) },
                    )
                }
            }

            NetworkSimulationChoices(settings.simulation, settings.isSimulationForNextStart, onSimulation, onSimulationForNextStart)

            AnimationSpeedChoice(settings.animationSpeed, onAnimationSpeed)

            variants()

            GroupHeading(stringResource(R.string.debug_options))
            Group {
                for (option in DebugOption.entries) {
                    GroupSwitch(
                        stringResource(option.title),
                        option in settings,
                        { onSet(option, it) },
                        summary = stringResource(option.summary),
                    )
                }
            }
            Group {
                GroupRow(
                    stringResource(R.string.debug_options_reset),
                    icon = R.drawable.ic_symbol_restart_alt,
                    onClick = onResetOptions,
                    isEnabled = !settings.isDefault,
                )
            }
            Group {
                GroupRow(
                    stringResource(R.string.debug_reset),
                    icon = R.drawable.ic_symbol_delete,
                    summary = stringResource(R.string.debug_reset_summary),
                    onClick = { isConfirming = true },
                )
            }

            // At the end, where it moves nothing when the server is known late.
            if (featureLevel != null) GroupNote(stringResource(R.string.settings_server, featureLevel))
        }
    }
    if (isConfirming) {
        QuestionDialog(
            Question.RESET_SAVED_DATA,
            stringResource(R.string.debug_reset_title),
            stringResource(R.string.debug_reset_confirm),
            {
                isConfirming = false
                onReset()
            },
            { isConfirming = false },
            isDestructive = true,
        ) {
            Text(stringResource(R.string.debug_reset_goes))
            Text(stringResource(R.string.debug_reset_stays))
            Text(stringResource(R.string.debug_reset_offline))
        }
    }
}

/** Material's main switch: a filled bar across the top of a page whose rest depends on it. */
@Composable
private fun MainSwitch(title: String, isOn: Boolean, onChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val container by animateColorAsState(
        if (isOn) colors.secondaryContainer else colors.surfaceContainer,
        MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "main switch",
    )
    Row(
        Modifier.fillMaxWidth().padding(start = GroupMargin, end = GroupMargin, bottom = GroupMargin)
            .clip(MaterialTheme.shapes.extraLarge).background(container)
            .toggleable(isOn, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 72.dp).padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleLarge,
            color = if (isOn) colors.onSecondaryContainer else colors.onSurface,
        )
        Switch(isOn, onCheckedChange = null)
    }
}
