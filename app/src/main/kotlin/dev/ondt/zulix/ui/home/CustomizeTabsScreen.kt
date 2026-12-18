package dev.ondt.zulix.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.ondt.zulix.core.model.HomeLayout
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
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.theme.ZulixTheme
import sh.calvin.reorderable.ReorderableColumn
import javax.inject.Inject

@HiltViewModel
class CustomizeTabsViewModel @Inject constructor(private val homeTabs: HomeTabs) : ViewModel() {
    val layout = homeTabs.chosen
    fun choose(layout: HomeLayout<HomeView>) = homeTabs.choose(layout)
}

@Composable
fun CustomizeTabsScreen(onBack: () -> Unit, viewModel: CustomizeTabsViewModel = hiltViewModel()) {
    val layout by viewModel.layout.collectAsStateWithLifecycle()
    layout?.let { CustomizeTabsContent(it, onBack, viewModel::choose) }
}

/** The tabs, then the top bar's buttons, then the views that are only under More, which can be added to either. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomizeTabsContent(layout: HomeLayout<HomeView>, onBack: () -> Unit, onChoose: (HomeLayout<HomeView>) -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.customize_tabs)) },
                navigationIcon = { AppIconButton(R.drawable.ic_arrow_left, stringResource(R.string.back), onBack) },
                actions = {
                    TextButton({ onChoose(HomeView.defaultLayout) }, enabled = layout != HomeView.defaultLayout) {
                        Text(stringResource(R.string.reset))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ZulixTheme.colors.navigation))
        },
        containerColor = ZulixTheme.colors.background,
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            SectionTitle(stringResource(R.string.customize_tabs_bar))
            ReorderableViews(layout.tabs, canRemove = layout.tabs.size > 1,
                onReorder = { onChoose(layout.withTabs(it)) }, onRemove = { onChoose(layout.remove(it)) })
            Help(stringResource(R.string.customize_tabs_help, HomeLayout.MAX_TABS))

            SectionTitle(stringResource(R.string.customize_top_bar))
            ReorderableViews(layout.topBar, canRemove = true,
                onReorder = { onChoose(layout.withTopBar(it)) }, onRemove = { onChoose(layout.remove(it)) })
            Help(stringResource(R.string.customize_top_bar_help, HomeLayout.MAX_TOP_BAR))

            SectionTitle(stringResource(R.string.customize_tabs_more))
            (HomeView.choosable - layout.tabs.toSet() - layout.topBar.toSet()).forEach { view ->
                ViewRow(view) { AddMenu(view, layout, onChoose) }
            }
        }
    }
}

/** Drag handles to reorder, with the same moves as actions for a screen reader, where dragging doesn't work. */
@Composable
private fun ReorderableViews(
    views: List<HomeView>, canRemove: Boolean, onReorder: (List<HomeView>) -> Unit, onRemove: (HomeView) -> Unit,
) = ReorderableColumn(views, onSettle = { from, to -> onReorder(views.moved(from, to)) }) { index, view, isDragging ->
    val moveUp = stringResource(R.string.move_up)
    val moveDown = stringResource(R.string.move_down)
    ReorderableItem {
        Surface(shadowElevation = if (isDragging) 6.dp else 0.dp) {
            ViewRow(view, Modifier.semantics {
                customActions = listOfNotNull(
                    CustomAccessibilityAction(moveUp) { onReorder(views.moved(index, index - 1)); true }.takeIf { index > 0 },
                    CustomAccessibilityAction(moveDown) { onReorder(views.moved(index, index + 1)); true }
                        .takeIf { index < views.lastIndex })
            }) {
                AppIconButton(R.drawable.ic_minus, stringResource(R.string.remove_tab, stringResource(view.title)),
                    { onRemove(view) }, enabled = canRemove)
                AppIconButton(R.drawable.ic_grip_vertical, stringResource(R.string.move_tab, stringResource(view.title)),
                    onClick = {}, modifier = Modifier.draggableHandle())
            }
        }
    }
}

/** One plus button per view, with a choice of where it goes. A place that's full can't be chosen. */
@Composable
private fun AddMenu(view: HomeView, layout: HomeLayout<HomeView>, onChoose: (HomeLayout<HomeView>) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        AppIconButton(R.drawable.ic_plus, stringResource(R.string.add_tab, stringResource(view.title)),
            { isOpen = true }, enabled = layout.canAddTab || layout.canAddToTopBar)
        DropdownMenu(isOpen, { isOpen = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.add_to_tabs)) },
                onClick = { isOpen = false; onChoose(layout.addTab(view)) },
                enabled = layout.canAddTab)
            DropdownMenuItem(
                text = { Text(stringResource(R.string.add_to_top_bar)) },
                onClick = { isOpen = false; onChoose(layout.addToTopBar(view)) },
                enabled = layout.canAddToTopBar)
        }
    }
}

@Composable
private fun Help(text: String) = Text(text, Modifier.padding(16.dp),
    style = MaterialTheme.typography.bodySmall, color = ZulixTheme.colors.textMuted)

private fun <T> List<T>.moved(from: Int, to: Int) = toMutableList().apply { add(to, removeAt(from)) }

@Composable
internal fun ViewRow(view: HomeView, modifier: Modifier = Modifier, end: @Composable RowScope.() -> Unit = {}) =
    MenuRow(view.icon, stringResource(view.title), modifier, end)

@Composable
internal fun MenuRow(icon: Int, title: String, modifier: Modifier = Modifier, end: @Composable RowScope.() -> Unit = {}) = Row(
    modifier.fillMaxWidth().background(ZulixTheme.colors.row).heightIn(min = 52.dp).padding(start = 16.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    AppIcon(icon, size = 20.dp, tint = ZulixTheme.colors.icon)
    Text(title, Modifier.weight(1f).padding(start = 14.dp, end = 8.dp), style = MaterialTheme.typography.bodyLarge)
    end()
}
