package dev.ondt.zulip.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulip.R
import dev.ondt.zulip.ui.components.AppIcon
import dev.ondt.zulip.ui.components.AppIconButton
import dev.ondt.zulip.ui.theme.ZulipTheme
import sh.calvin.reorderable.ReorderableColumn
import javax.inject.Inject

@HiltViewModel
class CustomizeTabsViewModel @Inject constructor(private val homeTabs: HomeTabs) : ViewModel() {
    val tabs = homeTabs.chosen
    fun choose(tabs: List<HomeView>) = homeTabs.choose(tabs)
}

@Composable
fun CustomizeTabsScreen(onBack: () -> Unit, viewModel: CustomizeTabsViewModel = hiltViewModel()) {
    val tabs by viewModel.tabs.collectAsStateWithLifecycle()
    tabs?.let { CustomizeTabsContent(it, onBack, viewModel::choose) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomizeTabsContent(tabs: List<HomeView>, onBack: () -> Unit, onChoose: (List<HomeView>) -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.customize_tabs)) },
                navigationIcon = { AppIconButton(R.drawable.ic_arrow_left, stringResource(R.string.back), onBack) },
                actions = {
                    TextButton({ onChoose(HomeView.defaultTabs) }, enabled = tabs != HomeView.defaultTabs) {
                        Text(stringResource(R.string.reset))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ZulipTheme.colors.navigation))
        },
        containerColor = ZulipTheme.colors.background,
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            SectionTitle(stringResource(R.string.customize_tabs_bar))
            ReorderableColumn(tabs, onSettle = { from, to -> onChoose(tabs.moved(from, to)) }) { index, view, isDragging ->
                // Dragging doesn't work with a screen reader, so it gets the same moves as actions.
                val moveUp = stringResource(R.string.move_up)
                val moveDown = stringResource(R.string.move_down)
                ReorderableItem {
                    Surface(shadowElevation = if (isDragging) 6.dp else 0.dp) {
                        ViewRow(view, Modifier.semantics {
                            customActions = listOfNotNull(
                                CustomAccessibilityAction(moveUp) { onChoose(tabs.moved(index, index - 1)); true }.takeIf { index > 0 },
                                CustomAccessibilityAction(moveDown) { onChoose(tabs.moved(index, index + 1)); true }
                                    .takeIf { index < tabs.lastIndex })
                        }) {
                            AppIconButton(R.drawable.ic_minus, stringResource(R.string.remove_tab, stringResource(view.title)),
                                { onChoose(tabs - view) }, enabled = tabs.size > 1)
                            AppIconButton(R.drawable.ic_grip_vertical, stringResource(R.string.move_tab, stringResource(view.title)),
                                onClick = {}, modifier = Modifier.draggableHandle())
                        }
                    }
                }
            }
            Text(stringResource(R.string.customize_tabs_help, HomeView.MAX_TABS), Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodySmall, color = ZulipTheme.colors.textMuted)

            SectionTitle(stringResource(R.string.customize_tabs_more))
            (HomeView.choosable - tabs.toSet()).forEach { view ->
                ViewRow(view) {
                    AppIconButton(R.drawable.ic_plus, stringResource(R.string.add_tab, stringResource(view.title)),
                        { onChoose(tabs + view) }, enabled = tabs.size < HomeView.MAX_TABS)
                }
            }
        }
    }
}

private fun <T> List<T>.moved(from: Int, to: Int) = toMutableList().apply { add(to, removeAt(from)) }

@Composable
internal fun ViewRow(view: HomeView, modifier: Modifier = Modifier, end: @Composable RowScope.() -> Unit = {}) =
    MenuRow(view.icon, stringResource(view.title), modifier, end)

@Composable
internal fun MenuRow(icon: Int, title: String, modifier: Modifier = Modifier, end: @Composable RowScope.() -> Unit = {}) = Row(
    modifier.fillMaxWidth().background(ZulipTheme.colors.row).heightIn(min = 52.dp).padding(start = 16.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    AppIcon(icon, size = 20.dp, tint = ZulipTheme.colors.icon)
    Text(title, Modifier.weight(1f).padding(start = 14.dp, end = 8.dp), style = MaterialTheme.typography.bodyLarge)
    end()
}
