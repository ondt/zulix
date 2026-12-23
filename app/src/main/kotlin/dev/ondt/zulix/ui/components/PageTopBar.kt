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
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.pageTitleStyle

/**
 * The top bar of a page of groups (Groups.kt). It has the page's own color, as Material's has, and
 * another once something is under it ([isScrolled]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageTopBar(title: String, isScrolled: Boolean, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit = {}) {
    val colors = ZulixTheme.colors
    val container by animateColorAsState(
        if (isScrolled) colors.navigation else colors.background,
        MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "top bar",
    )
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
        colors = TopAppBarDefaults.topAppBarColors(containerColor = container, scrolledContainerColor = container),
    )
}
