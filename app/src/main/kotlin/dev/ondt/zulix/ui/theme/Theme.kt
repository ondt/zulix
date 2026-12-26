package dev.ondt.zulix.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import dev.ondt.zulix.core.model.ColorScheme

private val LocalZulixColors = staticCompositionLocalOf { LightColors }
private val LocalMessageFont = staticCompositionLocalOf { MessageFont.ROBOTO }
private val LocalDifferences = staticCompositionLocalOf { Differences() }

object ZulixTheme {
    val colors: ZulixColors
        @Composable @ReadOnlyComposable
        get() = LocalZulixColors.current

    val messageFont: MessageFont
        @Composable @ReadOnlyComposable
        get() = LocalMessageFont.current

    val differences: Differences
        @Composable @ReadOnlyComposable
        get() = LocalDifferences.current
}

/** Follows the theme chosen in your Zulip settings, or the phone's if that's automatic. */
@Composable
fun ZulixTheme(
    scheme: ColorScheme = ColorScheme.AUTOMATIC,
    feedLook: FeedLook = FeedLook.MESSAGES,
    counterLook: CounterLook = CounterLook.STEP,
    messageFont: MessageFont = MessageFont.ROBOTO,
    isBouncy: Boolean = false,
    differences: Differences = Differences(),
    content: @Composable () -> Unit,
) {
    val isDark = when (scheme) {
        ColorScheme.AUTOMATIC -> isSystemInDarkTheme()
        ColorScheme.DARK -> true
        ColorScheme.LIGHT -> false
    }
    CompositionLocalProvider(
        LocalZulixColors provides remember(isDark, feedLook, counterLook) {
            ZulixColors(if (isDark) DarkPalette else LightPalette, feedLook, counterLook)
        },
        LocalMessageFont provides messageFont,
        LocalDifferences provides differences,
    ) {
        MaterialTheme(
            colorScheme = if (isDark) DarkRoles else LightRoles,
            motionScheme = if (isBouncy) MotionScheme.expressive() else MotionScheme.standard(),
            typography = ZulixTypography,
            content = content,
        )
    }
}
