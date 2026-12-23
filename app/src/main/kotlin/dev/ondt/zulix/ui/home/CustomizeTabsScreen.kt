package dev.ondt.zulix.ui.home

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.HomeLayout
import dev.ondt.zulix.ui.components.AddButton
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.ReorderableRows
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.settings.SettingsPage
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

/** The tabs, then the views that are only under More, which can be added as tabs. */
@Composable
fun CustomizeTabsContent(layout: HomeLayout<HomeView>, onBack: () -> Unit, onChoose: (HomeLayout<HomeView>) -> Unit) = SettingsPage(
    stringResource(R.string.customize_tabs),
    onBack,
    actions = {
        TextAction(stringResource(R.string.reset), { onChoose(HomeView.defaultLayout) }, enabled = layout != HomeView.defaultLayout)
    },
) {
    GroupHeading(stringResource(R.string.customize_tabs_bar))
    Group {
        ReorderableRows(
            layout.tabs,
            { onChoose(layout.withTabs(it)) },
            name = { stringResource(it.title) },
            lead = { AppIcon(it.icon) },
            canBeEmpty = false,
        )
    }
    GroupNote(stringResource(R.string.customize_tabs_help, HomeLayout.MAX_TABS))

    GroupHeading(stringResource(R.string.customize_tabs_more))
    Group {
        for (view in layout.onlyUnderMore(HomeView.choosable)) {
            val title = stringResource(view.title)
            GroupRow(title, icon = view.icon, buttons = { AddButton(title, { onChoose(layout.addTab(view)) }, layout.canAddTab) })
        }
    }
}
