package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.R

/**
 * A page's top bar. It stays in the page's own color when something scrolls under it: Material's other color is the one of
 * the groups on it (Groups.kt), which would run into the bar. [isForm]: going back leaves something unsent, so it's a cross.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageTopBar(title: String, onBack: (() -> Unit)?, isForm: Boolean = false, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = { PageTitle(title, isTab = onBack == null) },
        navigationIcon = {
            when {
                onBack == null -> {}
                isForm -> AppIconButton(R.drawable.ic_symbol_close, stringResource(R.string.cancel), onBack)
                else -> AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.back), onBack)
            }
        },
        actions = actions,
    )
}

/** The title of a page's top bar. With a large system font a long one shrinks before it's cut off. */
@Composable
internal fun PageTitle(title: String, isTab: Boolean, about: ViewAbout? = null) = ViewTitle(title, about) { modifier ->
    val style = pageTitleStyle(isTab)
    Text(
        title,
        modifier,
        autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize * 0.6f, maxFontSize = style.fontSize, stepSize = 0.5.sp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = style,
    )
}

/** Larger than Material's where the page [isTab], one of the places everything else is opened from. The bar has room for it. */
@Composable
internal fun pageTitleStyle(isTab: Boolean): TextStyle =
    with(MaterialTheme.typography) { if (isTab) headlineSmallEmphasized else titleLarge }
