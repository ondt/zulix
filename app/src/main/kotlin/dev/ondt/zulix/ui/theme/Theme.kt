package dev.ondt.zulix.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import dev.ondt.zulix.core.model.ColorScheme

private val LocalZulixColors = staticCompositionLocalOf { LightColors }
private val LocalMessageFont = staticCompositionLocalOf { MessageFont.ROBOTO }

object ZulixTheme {
    val colors: ZulixColors
        @Composable @ReadOnlyComposable
        get() = LocalZulixColors.current

    val messageFont: MessageFont
        @Composable @ReadOnlyComposable
        get() = LocalMessageFont.current
}

/** Follows the theme chosen in your Zulip settings, or the phone's if that's automatic. */
@Composable
fun ZulixTheme(
    scheme: ColorScheme = ColorScheme.AUTOMATIC,
    feedLook: FeedLook = FeedLook.MESSAGES,
    messageFont: MessageFont = MessageFont.ROBOTO,
    content: @Composable () -> Unit,
) {
    val isDark = when (scheme) {
        ColorScheme.AUTOMATIC -> isSystemInDarkTheme()
        ColorScheme.DARK -> true
        ColorScheme.LIGHT -> false
    }
    val colors = if (isDark) DarkColors else LightColors
    CompositionLocalProvider(
        LocalZulixColors provides remember(colors, feedLook) { feedLook.on(colors) },
        LocalMessageFont provides messageFont,
    ) {
        MaterialTheme(colorScheme = if (isDark) DarkRoles else LightRoles, typography = ZulixTypography, content = content)
    }
}

/**
 * Material fills a [Button] with primary, which is a text color here, light on the dark theme. The main
 * button of a screen has the floating button's violet instead.
 */
@Composable
fun mainButtonColors(): ButtonColors = ButtonDefaults.buttonColors(
    containerColor = MaterialTheme.colorScheme.primaryContainer,
    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
)
