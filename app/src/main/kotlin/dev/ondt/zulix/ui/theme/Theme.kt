package dev.ondt.zulix.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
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
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    val other = if (isDark) LightColors else DarkColors
    // Each role follows what the web app uses for the same job (app_variables.css, modal.css).
    // On a colored fill: white on the light theme, the dark background on the dark one.
    val onColor = if (isDark) colors.background else colors.messageBackground
    val material = base.copy(
        // Text buttons, progress, toggles, tab indicators, the cursor: --color-text-brand-text-action-button.
        primary = colors.brandText,
        onPrimary = onColor,
        // Floating action buttons and the chosen one of connected buttons (ZulixColors.fab).
        primaryContainer = colors.fab,
        onPrimaryContainer = colors.onFab,
        inversePrimary = other.brandText,
        // The open tab's name.
        secondary = colors.brandText,
        onSecondary = onColor,
        // Nothing uses this yet.
        tertiary = colors.link,
        onTertiary = onColor,
        // The open tab's pill, selected chips, tonal buttons and the rest of a progress bar.
        secondaryContainer = colors.selected,
        onSecondaryContainer = colors.onSelected,
        background = colors.background,
        onBackground = colors.text,
        surface = colors.background,
        onSurface = colors.text,
        surfaceVariant = colors.composeArea,
        onSurfaceVariant = colors.textMuted,
        surfaceTint = colors.background,
        inverseSurface = other.navigation,
        inverseOnSurface = other.text,
        surfaceContainerLowest = colors.messageBackground,
        surfaceContainerLow = colors.navigation,
        // Dropdown menus: --color-background-popover-menu.
        surfaceContainer = colors.popover,
        // Dialogs, like sheets.
        surfaceContainerHigh = colors.sheet,
        // Switches that are off and the clock of a time picker: a step away from sheets and cards.
        surfaceContainerHighest = colors.sheetButton,
        outline = colors.textMuted,
        outlineVariant = colors.outlineVariant,
        // --color-text-danger-text-action-button, on --color-background-danger-banner.
        error = colors.error,
        onError = onColor,
        errorContainer = colors.errorBackground,
        onErrorContainer = colors.error,
    )
    CompositionLocalProvider(
        LocalZulixColors provides remember(colors, feedLook) { feedLook.on(colors) },
        LocalMessageFont provides messageFont,
    ) {
        MaterialTheme(colorScheme = material, typography = ZulixTypography, content = content)
    }
}

/**
 * Material fills a [Button] with primary, which is a text color here, light on the dark theme. The main
 * button of a screen has the floating button's violet instead.
 */
@Composable
fun mainButtonColors(): ButtonColors = ButtonDefaults.buttonColors(
    containerColor = ZulixTheme.colors.fab,
    contentColor = ZulixTheme.colors.onFab,
)

/** [mainButtonColors] where the design is still the web app's: its send button's color and white text. */
@Composable
fun filledButtonColors(): ButtonColors = ButtonDefaults.buttonColors(
    containerColor = ZulixTheme.colors.sendButton,
    contentColor = ZulixTheme.colors.onSendButton,
)

/** A focused field gets a neutral border and label, as in the web app (--color-outline-input-focus). */
@Composable
fun textFieldColors(): TextFieldColors = ZulixTheme.colors.inputFocus.let {
    OutlinedTextFieldDefaults.colors(focusedBorderColor = it, focusedLabelColor = it)
}
