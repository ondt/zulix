package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import dev.ondt.zulix.R

/** In place of a screen's top bar while [count] of its things are selected: what to do with all of them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SelectionTopBar(
    count: Int,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    // As Material's bar is with something under it, so that it stands out while choosing.
    containerColor: Color = TopAppBarDefaults.topAppBarColors().scrolledContainerColor,
    actions: @Composable RowScope.() -> Unit,
) = TopAppBar(
    title = { Text(stringResource(R.string.drafts_selected, count), maxLines = 1, overflow = TextOverflow.Ellipsis) },
    modifier = modifier,
    navigationIcon = { AppIconButton(R.drawable.ic_symbol_close, stringResource(R.string.drafts_cancel_selection), onCancel) },
    actions = actions,
    colors = TopAppBarDefaults.topAppBarColors(containerColor),
)
