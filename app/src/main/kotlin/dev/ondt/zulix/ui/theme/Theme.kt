package dev.ondt.zulix.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.ColorScheme

private fun variable(resource: Int, weight: FontWeight, style: FontStyle = FontStyle.Normal) = Font(
    resource,
    weight,
    style,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

val SourceSans = FontFamily(
    variable(R.font.source_sans, FontWeight.Normal),
    variable(R.font.source_sans, FontWeight.Medium),
    variable(R.font.source_sans, FontWeight.SemiBold),
    variable(R.font.source_sans, FontWeight.Bold),
    variable(R.font.source_sans_italic, FontWeight.Normal, FontStyle.Italic),
    variable(R.font.source_sans_italic, FontWeight.SemiBold, FontStyle.Italic),
    variable(R.font.source_sans_italic, FontWeight.Bold, FontStyle.Italic),
)

val SourceCode = FontFamily(
    variable(R.font.source_code, FontWeight.Normal),
    variable(R.font.source_code, FontWeight.Bold),
)

/*
 * The base, bodyLarge, is the web app's default text: Source Sans 3 at 16px on a 140% line
 * (WEB_FONT_SIZE_PX_DEFAULT and WEB_LINE_HEIGHT_PERCENT_DEFAULT), so 16sp on 22.5sp. Zulix
 * doesn't follow your web font size setting; the phone's font size applies on top instead.
 * Where the web app has the same kind of text, a style keeps its size relative to 16px:
 * - titleLarge: a modal's title, 1.25em on a 1.2 line (modal.css .modal__title).
 * - titleMedium: the sidebars' action headings, 1.0625em (--font-size-sidebar-action-heading).
 * - bodySmall: the recipient bar's date, 0.857em of the bar's 1.0714em (.recipient_row_date). The
 *   message time has a 15sp style of its own (MessageRow.kt, .message-time).
 * - labelLarge: buttons, the base size on a 1.25 line (buttons.css .action-button).
 * - labelMedium: date dividers, 12/14em on a 17px line (message_row.css .date-divider-content).
 * - labelSmall: the EDITED marker, 0.7143em (message_row.css .message_edit_notice).
 * The rest have nothing quite like them there and keep the size they had next to the
 * old 17sp base, times 16/17.
 */
private val AppTypography = Typography().run {
    fun TextStyle.source(size: Double, line: Double, weight: FontWeight = FontWeight.Normal) =
        copy(fontFamily = SourceSans, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = 0.sp)
    Typography(
        displayLarge = displayLarge.copy(fontFamily = SourceSans),
        displayMedium = displayMedium.copy(fontFamily = SourceSans),
        displaySmall = displaySmall.copy(fontFamily = SourceSans),
        headlineLarge = headlineLarge.copy(fontFamily = SourceSans),
        headlineMedium = headlineMedium.source(26.0, 32.0, FontWeight.SemiBold),
        headlineSmall = headlineSmall.source(22.5, 28.0, FontWeight.SemiBold),
        titleLarge = titleLarge.source(20.0, 24.0, FontWeight.SemiBold),
        titleMedium = titleMedium.source(17.0, 20.5, FontWeight.SemiBold),
        titleSmall = titleSmall.source(14.0, 19.0, FontWeight.SemiBold),
        bodyLarge = bodyLarge.source(16.0, 22.5),
        bodyMedium = bodyMedium.source(15.0, 20.0),
        bodySmall = bodySmall.source(14.0, 18.0),
        labelLarge = labelLarge.source(16.0, 20.0, FontWeight.SemiBold),
        labelMedium = labelMedium.source(13.5, 17.0, FontWeight.Medium),
        labelSmall = labelSmall.source(11.5, 14.0, FontWeight.Medium),
    )
}

private val LocalZulixColors = staticCompositionLocalOf { LightColors }

object ZulixTheme {
    val colors: ZulixColors
        @Composable @ReadOnlyComposable
        get() = LocalZulixColors.current
}

/** Follows the theme chosen in your Zulip settings, or the phone's if that's automatic. */
@Composable
fun ZulixTheme(scheme: ColorScheme = ColorScheme.AUTOMATIC, content: @Composable () -> Unit) {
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
        // Nothing uses these yet. The sidebar's icon color and the link color, should something start to.
        secondary = colors.icon,
        onSecondary = onColor,
        tertiary = colors.link,
        onTertiary = onColor,
        // Selected chips: --color-background-input-pill. The navigation bar and the redesigned screens
        // name ZulixColors.selected instead, until the other screens have it too.
        secondaryContainer = colors.inputPill,
        onSecondaryContainer = colors.text,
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
        // Dialogs: --color-background-modal.
        surfaceContainerHigh = colors.modal,
        surfaceContainerHighest = colors.composeArea,
        outline = colors.textMuted,
        outlineVariant = colors.divider,
        // --color-text-danger-text-action-button, on --color-background-danger-banner.
        error = colors.error,
        onError = onColor,
        errorContainer = colors.errorBackground,
        onErrorContainer = colors.error,
    )
    CompositionLocalProvider(LocalZulixColors provides colors) {
        MaterialTheme(colorScheme = material, typography = AppTypography, content = content)
    }
}

/**
 * Material fills a [Button] with primary, which is a text color here, light on the dark
 * theme. The web app fills its main actions with the send button's color and white text.
 */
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
