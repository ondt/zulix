package dev.ondt.zulix.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.theme.pageTitleStyle

/**
 * The top bar of a page of groups (Groups.kt). It stays in the page's own color when something scrolls under it: Material's
 * other color is the one of the groups, which would run into the bar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageTopBar(title: String, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = {
            // With a large system font a long title shrinks before it's cut off.
            val style = pageTitleStyle
            Text(
                title,
                autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize * 0.6f, maxFontSize = style.fontSize, stepSize = 0.5.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = style,
            )
        },
        navigationIcon = {
            if (onBack != null) AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.back), onBack, iconSize = 24.dp)
        },
        actions = actions,
    )
}
