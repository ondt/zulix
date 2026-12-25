package dev.ondt.zulix.ui.image

import androidx.annotation.DrawableRes
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.SteadyMotion
import dev.ondt.zulix.ui.components.rememberHeldName
import dev.ondt.zulix.ui.theme.MessageTypography
import dev.ondt.zulix.ui.theme.ZulixTheme

// What the image viewer and the video player share. They're black in both themes and have a look of their own.

@Composable
fun ViewerTheme(content: @Composable () -> Unit) = MaterialTheme(
    // For the snackbar.
    colorScheme = if (ZulixTheme.colors.isDark) {
        MaterialTheme.colorScheme.copy(inverseSurface = Color(0xFFF7F7F7), inverseOnSurface = Color(0xFF262626))
    } else {
        MaterialTheme.colorScheme.copy(inverseSurface = Color(0xFF212121), inverseOnSurface = Color(0xFFDEDEDE))
    },
    // The picture and the bars fill the screen.
    motionScheme = SteadyMotion,
    typography = MessageTypography,
    content = content,
)

@Composable
internal fun ViewerButton(@DrawableRes icon: Int, label: String, onClick: () -> Unit) {
    val name = rememberHeldName()
    IconButton(onClick, name.hold()) {
        AppIcon(icon, tint = Color.White, contentDescription = label)
        name.Tooltip(label)
    }
}
