package dev.ondt.zulix.ui.media

import androidx.annotation.DrawableRes
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.SteadyMotion
import dev.ondt.zulix.ui.components.rememberHeldName
import dev.ondt.zulix.ui.theme.MessageTypography
import dev.ondt.zulix.ui.theme.OnPicture

// What the pages and bars of the media viewer share. They're black in both themes and have a look of their own.

/** The motion the app has around the viewer, for what has room to bounce in it: the filmstrip. */
internal val LocalAppMotion = staticCompositionLocalOf { SteadyMotion }

@Composable
fun ViewerTheme(content: @Composable () -> Unit) {
    val motion = MaterialTheme.motionScheme
    MaterialTheme(
        // The picture and the bars fill the screen.
        motionScheme = SteadyMotion,
        typography = MessageTypography,
    ) {
        CompositionLocalProvider(LocalAppMotion provides motion, content = content)
    }
}

@Composable
internal fun ViewerButton(@DrawableRes icon: Int, label: String, onClick: () -> Unit) {
    val name = rememberHeldName()
    IconButton(onClick, name.hold()) {
        AppIcon(icon, tint = OnPicture.text, contentDescription = label)
        name.Tooltip(label)
    }
}
